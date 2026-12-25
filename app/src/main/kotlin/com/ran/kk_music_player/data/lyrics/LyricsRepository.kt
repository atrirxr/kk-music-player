/*
 * Portions adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/utils/lyrics/ and src/services/localMusicService.ts (TypeScript).
 * Copyright (c) chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin for kk player's local/embedded song lyric parsing.
 */

package com.ran.kk_music_player.data.lyrics

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import com.ran.kk_music_player.data.webdav.CloudFile
import com.ran.kk_music_player.data.webdav.WebDavPathUtils
import com.ran.kk_music_player.data.webdav.WebDavSession
import com.ran.kk_music_player.ui.sonnet.LrcParser
import com.ran.kk_music_player.ui.sonnet.SonnetLine
import java.io.File
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LyricsLoadResult(
    val lines: List<SonnetLine>,
    val album: String? = null,
    val isInstrumentalFallback: Boolean = false
)

/** 本地/云端歌词仓库：sidecar 多格式优先、文件解码、内嵌多轨与解析。 */
object LyricsRepository {
    private data class RawLyricsSource(
        val localContent: String? = null,
        val localTranslation: String? = null,
        val localFormat: LyricParseFormat? = null,
        val embeddedTags: List<EmbeddedLyricTag>? = null,
        val album: String? = null
    )

    private data class LocalSidecarEntry(
        var file: File? = null,
        var itemUri: Uri? = null
    ) {
        fun read(context: Context): ByteArray? {
            val local = file
            if (local != null && local.isFile) {
                runCatching { local.readBytes() }.getOrNull()?.let { return it }
            }
            val uri = itemUri ?: return null
            return runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
        }
    }

    private val cache = LruCache<String, RawLyricsSource>(32)
    private val MAX_SIDECAR_BYTES = 4 * 1024 * 1024
    private val PLAIN_TIMED_HINT = Regex("\\[\\d+,\\d+]|<\\d{2}:\\d{2}|-->")

    suspend fun load(
        context: Context,
        mediaUrl: String,
        isCloud: Boolean,
        durationMs: Long,
        loadEmbeddedFallback: Boolean = true,
        includeInterludes: Boolean = true
    ): LyricsLoadResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val formatOrder = LyricPrefs.formatOrder(appContext)
        val cacheKey = "${if (isCloud) "cloud" else "local"}|$mediaUrl|$loadEmbeddedFallback|${formatOrder.joinToString(",")}"
        val durationSec = if (durationMs > 0L) durationMs / 1000.0 else 0.0

        val cached = synchronized(cache) { cache.get(cacheKey) }
        val source = if (cached != null) {
            cached
        } else if (isCloud) {
            val (loaded, cacheable) = loadCloudSource(appContext, mediaUrl, formatOrder)
            if (cacheable) synchronized(cache) { cache.put(cacheKey, loaded) }
            loaded
        } else {
            val (loaded, cacheable) = loadLocalSource(appContext, mediaUrl, loadEmbeddedFallback, formatOrder)
            if (cacheable) synchronized(cache) { cache.put(cacheKey, loaded) }
            loaded
        }

        buildResult(source, durationSec, includeInterludes)
    }

    fun clearMemoryCache() = synchronized(cache) { cache.evictAll() }

    private fun buildResult(
        source: RawLyricsSource,
        durationSec: Double,
        includeInterludes: Boolean
    ): LyricsLoadResult {
        val localContent = source.localContent
        if (!localContent.isNullOrEmpty()) {
            val parsed = runCatching {
                LyricParserFactory.parseLocal(
                    RawLocalFileLyric(
                        lrcContent = localContent,
                        tLrcContent = source.localTranslation,
                        formatHint = source.localFormat
                    ),
                    includeInterludes
                )
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) return LyricsLoadResult(parsed, source.album)
        }

        val tags = source.embeddedTags
        if (!tags.isNullOrEmpty()) {
            val parsed = runCatching {
                LyricParserFactory.parseEmbedded(RawEmbeddedLyric(usltTags = tags), includeInterludes)
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) return LyricsLoadResult(parsed, source.album)

            val embeddedMain = EmbeddedLrcNormalization.normalizeEmbeddedUsltTags(tags).mainText
            if (isLikelyPlainText(embeddedMain)) {
                val plainLines = runCatching { LrcParser.fromPlainText(embeddedMain, durationSec) }.getOrDefault(emptyList())
                if (plainLines.isNotEmpty()) return LyricsLoadResult(plainLines, source.album)
            }
        }
        return LyricsLoadResult(emptyList(), source.album, isInstrumentalFallback = true)
    }

    private fun isLikelyPlainText(text: String): Boolean {
        if (text.isBlank()) return false
        if (LrcParser.looksLikeLrc(text)) return false
        val detected = LyricFormatDetection.detect(text)
        if (detected != LyricParseFormat.LRC) return false
        return !PLAIN_TIMED_HINT.containsMatchIn(text)
    }

    private suspend fun loadCloudSource(
        context: Context,
        mediaUrl: String,
        formatOrder: List<String>
    ): Pair<RawLyricsSource, Boolean> {
        val client = WebDavSession.currentClient(context) ?: return RawLyricsSource() to false
        return try {
            val rawPath = runCatching { URI(mediaUrl).path.orEmpty() }.getOrDefault("")
            val fullDecoded = WebDavPathUtils.percentDecode(rawPath)
            val relative = client.relativizePath(fullDecoded)
            val folderRel = relative.substringBeforeLast('/', "").ifEmpty { "/" }
            val fileName = relative.substringAfterLast('/')
            val parentFull = fullDecoded.substringBeforeLast('/', "")

            val listed = runCatching { client.listFiles(folderRel) }.getOrNull()
            var cacheable = listed != null
            var sidecarName: String? = null
            var translationRef: String? = null
            val listedFiles = listed?.filter { !it.isDirectory }.orEmpty()
            if (listedFiles.isNotEmpty()) {
                val selection = SidecarLyricLocator.selectSidecarNames(
                    listedFiles.map { it.name }, fileName, formatOrder
                )
                val mainFile = selection.main?.let { name -> listedFiles.firstOrNull { it.name == name } }
                if (mainFile != null) {
                    sidecarName = mainFile.name
                    translationRef = selection.translation
                        ?.let { name -> listedFiles.firstOrNull { it.name == name } }
                        ?.let { it.href.ifBlank { "$parentFull/${it.name}" } }
                }
            }

            var localContent: String? = null
            var localFormat: LyricParseFormat? = null
            var localTranslation: String? = null

            if (sidecarName != null) {
                val mainFile = listedFiles.firstOrNull { it.name == sidecarName }
                val ref = mainFile?.href?.ifBlank { null } ?: "$parentFull/$sidecarName"
                localContent = downloadLyricText(client, ref)?.also {
                    localFormat = LyricFormatDetection.resolveExplicitFileFormat(sidecarName)
                }
            }
            if (localContent == null && listed == null) {
                for (candidateName in SidecarLyricLocator.fallbackCandidateNames(fileName, formatOrder, translation = false)) {
                    val text = downloadLyricText(client, "$parentFull/$candidateName") ?: continue
                    localContent = text
                    localFormat = LyricFormatDetection.resolveExplicitFileFormat(candidateName)
                    break
                }
            }

            if (translationRef != null) {
                localTranslation = downloadLyricText(client, translationRef!!)
            }
            if (localTranslation == null && listed == null) {
                for (candidateName in SidecarLyricLocator.fallbackCandidateNames(fileName, formatOrder, translation = true)) {
                    val text = downloadLyricText(client, "$parentFull/$candidateName") ?: continue
                    localTranslation = text
                    break
                }
            }

            val parsedLocal = if (localContent != null) {
                runCatching {
                    LyricParserFactory.parseLocal(
                        RawLocalFileLyric(localContent.orEmpty(), localTranslation, formatHint = localFormat)
                    )
                }.getOrNull()
            } else {
                null
            }
            if (!parsedLocal.isNullOrEmpty()) {
                return RawLyricsSource(localContent, localTranslation, localFormat) to true
            }

            val embedded = runCatching {
                EmbeddedLyricsExtractor.extractTagsFromWebDav(client, mediaUrl)
            }.getOrNull()?.takeIf { it.isNotEmpty() }
            cacheable = cacheable || localContent != null || embedded != null
            RawLyricsSource(localContent, localTranslation, localFormat, embedded) to cacheable
        } catch (_: Exception) {
            RawLyricsSource() to false
        }
    }

    private suspend fun downloadLyricText(client: com.ran.kk_music_player.data.webdav.WebDavClient, ref: String): String? {
        val bytes = runCatching { client.downloadBytes(ref, MAX_SIDECAR_BYTES) }.getOrNull() ?: return null
        val text = runCatching { LyricFileDecoding.decodeLyricFileBytes(bytes) }.getOrNull() ?: return null
        return text.takeIf { it.isNotBlank() }
    }

    private fun loadLocalSource(
        context: Context,
        mediaUrl: String,
        embeddedFallback: Boolean,
        formatOrder: List<String>
    ): Pair<RawLyricsSource, Boolean> {
        val audioUri = Uri.parse(mediaUrl)
        var album: String? = null
        var embeddedTags: List<EmbeddedLyricTag>? = null
        var metadataReadOk = false

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, audioUri)
            metadataReadOk = true
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
        } finally {
            runCatching { retriever.release() }
        }
        if (embeddedFallback) {
            embeddedTags = runCatching { EmbeddedLyricsExtractor.extractTags(context, audioUri) }
                .getOrNull()?.takeIf { it.isNotEmpty() }
        }
        val sidecar = runCatching { readLocalSidecar(context, mediaUrl, formatOrder) }.getOrNull()
        val cacheable = metadataReadOk || sidecar?.content != null || embeddedTags != null
        return RawLyricsSource(
            localContent = sidecar?.content,
            localTranslation = sidecar?.translation,
            localFormat = sidecar?.format,
            embeddedTags = embeddedTags,
            album = album
        ) to cacheable
    }

    private data class LocalSidecarData(
        val content: String?,
        val translation: String?,
        val format: LyricParseFormat?
    )

    private fun readLocalSidecar(
        context: Context,
        mediaUrl: String,
        formatOrder: List<String>
    ): LocalSidecarData? {
        val dataPath = queryAudioDataPath(context, mediaUrl) ?: return null
        val audioFile = File(dataPath)
        val dir = audioFile.parentFile ?: return null
        val entries = listLocalSidecarEntries(context, dir)
        if (entries.isEmpty()) return null

        val selection = SidecarLyricLocator.selectSidecarNames(entries.keys.toList(), audioFile.name, formatOrder)
        val mainName = selection.main ?: return null
        val mainBytes = entries[mainName]?.read(context) ?: return null
        val content = runCatching { LyricFileDecoding.decodeLyricFileBytes(mainBytes) }.getOrNull()?.takeIf { it.isNotBlank() }
        val translation = selection.translation?.let { name ->
            entries[name]?.read(context)?.let { bytes ->
                runCatching { LyricFileDecoding.decodeLyricFileBytes(bytes) }.getOrNull()?.takeIf { it.isNotBlank() }
            }
        }
        return LocalSidecarData(
            content = content,
            translation = translation,
            format = LyricFormatDetection.resolveExplicitFileFormat(mainName)
        )
    }

    private fun queryAudioDataPath(context: Context, mediaUrl: String): String? {
        return try {
            context.contentResolver.query(
                Uri.parse(mediaUrl), arrayOf(MediaStore.Audio.Media.DATA), null, null, null
            )?.use { cursor ->
                val idx = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getString(idx) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun listLocalSidecarEntries(context: Context, dir: File): Map<String, LocalSidecarEntry> {
        val entries = LinkedHashMap<String, LocalSidecarEntry>()

        runCatching { dir.listFiles() }.getOrNull()?.forEach { file ->
            if (file.isFile && (SidecarLyricLocator.isLyricFile(file.name) || SidecarLyricLocator.isTranslationLyricFile(file.name))) {
                val entry = entries.getOrPut(file.name) { LocalSidecarEntry() }
                entry.file = file
            }
        }

        runCatching {
            val filesUri = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.DATA
            )
            val dirPath = dir.absolutePath.trimEnd('/') + "/"
            val escaped = dirPath.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            val selection = "${MediaStore.Files.FileColumns.DATA} LIKE ? ESCAPE '\\'"
            context.contentResolver.query(filesUri, projection, selection, arrayOf("$escaped%"), null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val dataIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx) ?: continue
                    if (!SidecarLyricLocator.isLyricFile(name) && !SidecarLyricLocator.isTranslationLyricFile(name)) continue
                    val data = if (dataIdx >= 0 && !cursor.isNull(dataIdx)) cursor.getString(dataIdx) else null
                    if (data != null && File(data).parentFile?.absolutePath != dir.absolutePath) continue
                    val entry = entries.getOrPut(name) { LocalSidecarEntry() }
                    if (entry.itemUri == null) {
                        entry.itemUri = Uri.withAppendedPath(filesUri, cursor.getLong(idIdx).toString())
                    }
                }
            }
        }

        return entries
    }
}
