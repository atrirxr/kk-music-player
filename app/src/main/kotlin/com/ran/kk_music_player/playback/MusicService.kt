package com.ran.kk_music_player.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.ran.kk_music_player.PlayerActivity
import com.ran.kk_music_player.data.webdav.WebDavSession

@OptIn(markerClass = [UnstableApi::class])
class MusicService : MediaSessionService() {

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onCreate() {
        super.onCreate()
        WebDavSession.restoreFromPrefsIfNeeded(applicationContext)

        val httpFactory = OkHttpDataSource.Factory(
            WebDavSession.playbackCallFactory(applicationContext)
        )
        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        exoPlayer.shuffleModeEnabled = PlaybackPrefs.loadShuffle(this)
        exoPlayer.repeatMode = PlaybackPrefs.loadRepeatMode(this)
        exoPlayer.addListener(object : Player.Listener {
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                PlaybackPrefs.saveShuffle(applicationContext, shuffleModeEnabled)
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                PlaybackPrefs.saveRepeatMode(applicationContext, repeatMode)
            }
        })

        player = exoPlayer
        mediaSession = MediaSession.Builder(this, exoPlayer)
            .setSessionActivity(createSessionActivityPendingIntent())
            .build()
        // 不覆写 onUpdateNotification，使用 Media3 默认媒体样式通知，
        // 自动展示 MediaMetadata 标题/歌手/封面和控制按钮，并正确处理前台服务启动。
    }

    private fun createSessionActivityPendingIntent(): PendingIntent {
        val intent = Intent(this, PlayerActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_only", true)
        }
        return PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    override fun onDestroy() {
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        super.onDestroy()
    }
}
