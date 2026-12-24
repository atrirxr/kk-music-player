package com.ran.kk_music_player.data.local

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import com.ran.kk_music_player.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LocalMusicRepository private constructor(context: Context) {

    private val appContext = context.applicationContext

    @Volatile
    private var cachedSongs: List<Song> = emptyList()

    fun getCachedSongs(): List<Song> = cachedSongs

    suspend fun loadSongs(forceRefresh: Boolean = false): List<Song> {
        if (!forceRefresh && cachedSongs.isNotEmpty()) return cachedSongs
        val loaded = withContext(Dispatchers.IO) { queryMediaStore() }
        cachedSongs = loaded
        return loaded
    }

    private fun queryMediaStore(): List<Song> {
        val songs = ArrayList<Song>()
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM_ID
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sortOrder = "${MediaStore.Audio.Media.ARTIST} ASC, ${MediaStore.Audio.Media.ALBUM} ASC"

        appContext.contentResolver.query(uri, projection, selection, null, sortOrder)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val playUri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id
                ).toString()
                songs.add(
                    Song(
                        id = id,
                        title = cursor.getString(titleCol).orEmpty(),
                        artist = cursor.getString(artistCol).orEmpty(),
                        data = playUri,
                        albumId = cursor.getLong(albumIdCol)
                    )
                )
            }
        }
        return songs
    }

    companion object {
        @Volatile
        private var instance: LocalMusicRepository? = null

        fun getInstance(context: Context): LocalMusicRepository {
            return instance ?: synchronized(this) {
                instance ?: LocalMusicRepository(context).also { instance = it }
            }
        }
    }
}
