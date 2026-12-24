package com.ran.kk_music_player.data.lyrics

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import com.ran.kk_music_player.data.webdav.WebDavPathUtils
import com.ran.kk_music_player.data.webdav.WebDavSession
import com.ran.kk_music_player.ui.sonnet.LrcParser
import com.ran.kk_music_player.ui.sonnet.SonnetLine
import java.io.File
import java.net.URI
import java.nio.charset.Charset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LyricsLoadResult(
    val lines: List<SonnetLine>,
    val album: String? = null,
    val isInstrumentalFallback: Boolean = false
)

object LyricsRepository {
    private data class RawLyricsSource(
        val sidecarText: String?,
        val embeddedText: String?,
        val album: String? = null
    )

    private val cache = LruCache<String, RawLyricsSource>(32)

    suspend fun load(
        context: Context,
        mediaUrl: String,
        isCloud: Boolean,
        durationMs: Long,
        loadEmbeddedFallback: Boolean = true
    ): LyricsLoadResult = withContext(Dispatchers.IO) {
        val key = "${if (isCloud) "cloud" else "local"}|$mediaUrl|$loadEmbeddedFallback"
        val durationSec = if (durationMs > 0L) durationMs / 1000.0 else 0.0
        val appContext = context.applicationContext

        val cached = synchronized(cache) { cache.get(key) }
        val source = if (cached != null) {
            cached
        } else if (isCloud) {
            val (loaded, cacheable) = loadCloudSource(appContext, mediaUrl, durationSec)
            if (cacheable) synchronized(cache) { cache.put(key, loaded) }
            loaded
        } else {
            val (loaded, cacheable) = loadLocalSource(appContext, mediaUrl, loadEmbeddedFallback)
            if (cacheable) synchronized(cache) { cache.put(key, loaded) }
            loaded
        }

        buildResult(source, durationSec)
    }

    fun clearMemoryCache() = synchronized(cache) { cache.evictAll() }

    private fun buildResult(source: RawLyricsSource, durationSec: Double): LyricsLoadResult {
        val sidecarLines = parseLrcText(source.sidecarText, durationSec)
        if (sidecarLines.isNotEmpty()) return LyricsLoadResult(sidecarLines, source.album)

        val embeddedLrcLines = parseLrcText(source.embeddedText, durationSec)
        if (embeddedLrcLines.isNotEmpty()) return LyricsLoadResult(embeddedLrcLines, source.album)

        val embedded = source.embeddedText
        if (!embedded.isNullOrBlank() && !LrcParser.looksLikeLrc(embedded)) {
            val plainLines = runCatching { LrcParser.fromPlainText(embedded, durationSec) }.getOrDefault(emptyList())
            if (plainLines.isNotEmpty()) return LyricsLoadResult(plainLines, source.album)
        }
        return LyricsLoadResult(emptyList(), source.album, isInstrumentalFallback = true)
    }

    private fun parseLrcText(text: String?, durationSec: Double): List<SonnetLine> {
        if (text.isNullOrBlank() || !LrcParser.looksLikeLrc(text)) return emptyList()
        return runCatching { LrcParser.parseLrc(text, durationSec) }.getOrDefault(emptyList())
    }

    private suspend fun loadCloudSource(
        context: Context,
        mediaUrl: String,
        durationSec: Double
    ): Pair<RawLyricsSource, Boolean> {
        val client = WebDavSession.currentClient(context) ?: return RawLyricsSource(null, null) to false
        return try {
            val rawPath = runCatching { URI(mediaUrl).path.orEmpty() }.getOrDefault("")
            val fullDecoded = WebDavPathUtils.percentDecode(rawPath)
            val relative = client.relativizePath(fullDecoded)
            val folderRel = relative.substringBeforeLast('/', "").ifEmpty { "/" }
            val fileName = relative.substringAfterLast('/')
            val stem = fileName.substringBeforeLast('.', fileName)

            val listed = runCatching { client.listFiles(folderRel) }.getOrNull()
            var cacheable = listed != null
            val candidate = listed?.firstOrNull {
                !it.isDirectory && it.name.equals("$stem.lrc", ignoreCase = true)
            }
            var sidecarText = if (candidate != null) {
                runCatching { client.downloadText(candidate.href) }.getOrNull()
            } else {
                null
            }

            if (parseLrcText(sidecarText, durationSec).isEmpty()) {
                val parentFull = fullDecoded.substringBeforeLast('/', "")
                val guessed = "$parentFull/$stem.lrc"
                val guessedText = runCatching { client.downloadText(guessed) }.getOrNull()
                if (!guessedText.isNullOrBlank() && parseLrcText(guessedText, durationSec).isNotEmpty()) {
                    sidecarText = guessedText
                } else if (sidecarText == null) {
                    sidecarText = guessedText
                }
            }

            if (parseLrcText(sidecarText, durationSec).isNotEmpty()) {
                return RawLyricsSource(sidecarText, null) to cacheable
            }

            val embedded = runCatching {
                EmbeddedLyricsExtractor.extractFromWebDav(client, mediaUrl)
            }.getOrNull()
            RawLyricsSource(sidecarText, embedded) to (cacheable && (sidecarText != null || embedded != null))
        } catch (_: Exception) {
            RawLyricsSource(null, null) to false
        }
    }

    private fun loadLocalSource(
        context: Context,
        mediaUrl: String,
        embeddedFallback: Boolean
    ): Pair<RawLyricsSource, Boolean> {
        val audioUri = Uri.parse(mediaUrl)
        var album: String? = null
        var embedded: String? = null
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
            embedded = runCatching { EmbeddedLyricsExtractor.extract(context, audioUri) }.getOrNull()
        }
        val sidecarText = runCatching { readSidecarLrc(context, mediaUrl) }.getOrNull()
        return RawLyricsSource(sidecarText, embedded, album) to (metadataReadOk || sidecarText != null || embedded != null)
    }

    private fun readSidecarLrc(context: Context, mediaUrl: String): String? {
        val cr = context.contentResolver
        var dataPath: String? = null
        try {
            cr.query(Uri.parse(mediaUrl), arrayOf(MediaStore.Audio.Media.DATA), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(MediaStore.Audio.Media.DATA)
                if (idx >= 0 && c.moveToFirst() && !c.isNull(idx)) dataPath = c.getString(idx)
            }
        } catch (_: Exception) {
        }

        val dp = dataPath ?: return null
        val file = File(dp)
        val dir = file.parentFile ?: return null
        val stem = file.nameWithoutExtension

        runCatching {
            val direct = File(dir, "$stem.lrc")
            if (direct.isFile && direct.canRead()) return decodeBytes(direct.readBytes())
        }

        val candidates = listOf("$stem.lrc", "$stem.LRC", "$stem.Lrc")
        for (name in candidates) {
            try {
                val filesUri = MediaStore.Files.getContentUri("external")
                val projection = arrayOf(MediaStore.Files.FileColumns._ID)
                val selection = "${MediaStore.Files.FileColumns.DATA} = ?"
                cr.query(filesUri, projection, selection, arrayOf(File(dir, name).absolutePath), null)?.use { c ->
                    if (c.moveToFirst()) {
                        val id = c.getLong(0)
                        val itemUri = Uri.withAppendedPath(filesUri, id.toString())
                        cr.openInputStream(itemUri)?.use { input -> return decodeBytes(input.readBytes()) }
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun decodeBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        fun decodeWith(name: String, offset: Int): String? = runCatching {
            String(bytes, offset, bytes.size - offset, Charset.forName(name))
        }.getOrNull()
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) return decodeWith("UTF-8", 3) ?: ""
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return decodeWith("UTF-16LE", 2) ?: ""
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return decodeWith("UTF-16BE", 2) ?: ""
        val utf8 = decodeWith("UTF-8", 0) ?: ""
        if (utf8.contains('�')) return decodeWith("GB18030", 0) ?: utf8
        return utf8
    }
}
