package com.ran.kk_music_player.data.cover

import android.content.Context
import android.media.MediaMetadataRetriever
import com.ran.kk_music_player.data.webdav.WebDavClient
import com.ran.kk_music_player.data.webdav.WebDavSession
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CloudCoverRepository(private val context: Context) {

    private val appContext = context.applicationContext

    data class ExtractResult(
        val artist: String,
        val album: String,
        val title: String = "",
        val coverFile: File?
    )

    /**
     * 下载音频头部，提取内嵌封面与歌手/专辑标签，并按专辑去重缓存封面。
     * 若该歌曲封面已缓存但仍需补充元数据，可传 skipHeaderIfCoverExists=false。
     */
    suspend fun extractHeaderAndCacheCover(
        client: WebDavClient,
        filePathForDownload: String,
        directUrl: String,
        maxHeaderBytes: Int = 2 * 1024 * 1024
    ): ExtractResult? = withContext(Dispatchers.IO) {
        val coverFile = CoverCache.coverFile(appContext, directUrl)
        var tempFile: File? = null
        try {
            val header = client.downloadAudioHeader(filePathForDownload, maxHeaderBytes)
                ?.takeIf { it.isNotEmpty() } ?: return@withContext null

            val cacheDir = CoverCache.coverDir(appContext).apply { mkdirs() }
            tempFile = File.createTempFile("meta_", ".tmp", cacheDir)
            FileOutputStream(tempFile).use { it.write(header) }

            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(tempFile.absolutePath)
                val album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                val artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                val art = mmr.getEmbeddedPicture()
                val albumKey = CoverCache.buildAlbumKey(artist, album)

                if (!coverFile.exists()) {
                    when {
                        art != null -> {
                            FileOutputStream(coverFile).use { it.write(art) }
                            if (albumKey != null) CoverCache.registerAlbum(albumKey, directUrl.hashCode().toString())
                        }
                        albumKey != null -> copyFromAlbumCache(albumKey, coverFile)
                    }
                }

                ExtractResult(
                    artist = artist.orEmpty(),
                    album = album.orEmpty(),
                    title = title.orEmpty(),
                    coverFile = if (coverFile.exists()) coverFile else null
                )
            } finally {
                mmr.release()
            }
        } catch (_: Exception) {
            null
        } finally {
            tempFile?.let { if (it.exists()) it.delete() }
        }
    }

    /** 获取歌曲封面文件（优先缓存，否则下载头部提取），供播放页与迷你播放条使用。 */
    suspend fun getOrFetchCoverFile(directUrl: String): File? = withContext(Dispatchers.IO) {
        val coverFile = CoverCache.coverFile(appContext, directUrl)
        if (coverFile.exists()) return@withContext coverFile

        val client = WebDavSession.currentClient(appContext) ?: return@withContext null
        val result = extractHeaderAndCacheCover(client, directUrl, directUrl)
        result?.coverFile?.takeIf { it.exists() }
    }

    private fun copyFromAlbumCache(albumKey: String, target: File) {
        val cachedHash = CoverCache.getAlbumUrlHash(albumKey) ?: return
        val source = File(CoverCache.coverDir(appContext), "$cachedHash.jpg")
        if (source.exists()) {
            target.parentFile?.mkdirs()
            FileInputStream(source).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
        }
    }
}
