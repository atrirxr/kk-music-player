package com.ran.kk_music_player.data.cover

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object CoverCache {
    private val albumCoverMap = ConcurrentHashMap<String, String>()

    fun getAlbumUrlHash(albumKey: String): String? = albumCoverMap[albumKey]

    fun hasAlbum(albumKey: String): Boolean = albumCoverMap.containsKey(albumKey)

    fun registerAlbum(albumKey: String, urlHash: String) {
        albumCoverMap.putIfAbsent(albumKey, urlHash)
    }

    fun buildAlbumKey(artist: String?, album: String?): String? {
        if (album.isNullOrBlank()) return null
        val a = if (artist.isNullOrBlank()) "Unknown" else artist.trim()
        return "$a ⏑ ${album.trim()}"
    }

    fun coverDir(context: Context): File = File(context.cacheDir, "album_covers")

    fun coverFile(context: Context, urlString: String): File {
        return File(coverDir(context), "${urlString.hashCode()}.jpg")
    }

    fun clear() {
        albumCoverMap.clear()
    }
}
