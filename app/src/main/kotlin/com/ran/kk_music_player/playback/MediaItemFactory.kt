package com.ran.kk_music_player.playback

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.ran.kk_music_player.data.cover.CoverCache
import com.ran.kk_music_player.data.model.Song

object MediaItemFactory {
    const val EXTRA_IS_CLOUD = "is_cloud"
    const val EXTRA_ALBUM_ID = "album_id"

    fun fromSong(context: Context, song: Song): MediaItem {
        val isCloud = isCloudUrl(song.data)
        val artworkUri: Uri? = if (isCloud) {
            val cached = CoverCache.coverFile(context, song.data)
            if (cached.exists()) Uri.fromFile(cached) else null
        } else {
            if (song.albumId > 0L) albumArtUri(song.albumId) else null
        }

        val extras = Bundle().apply {
            putBoolean(EXTRA_IS_CLOUD, isCloud)
            putLong(EXTRA_ALBUM_ID, song.albumId)
        }

        val metadata = MediaMetadata.Builder()
            .setTitle(song.title.ifBlank { null })
            .setArtist(song.artist.ifBlank { null })
            .setArtworkUri(artworkUri)
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setUri(song.data)
            .setMediaMetadata(metadata)
            .build()
    }

    fun isCloudUrl(url: String?): Boolean {
        return url != null && (url.startsWith("http://") || url.startsWith("https://"))
    }

    fun albumArtUri(albumId: Long): Uri = ContentUris.withAppendedId(
        Uri.parse("content://media/external/audio/albumart"), albumId
    )
}
