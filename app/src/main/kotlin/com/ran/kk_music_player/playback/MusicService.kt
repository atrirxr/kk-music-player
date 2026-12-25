package com.ran.kk_music_player.playback

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.collect.ImmutableList
import com.ran.kk_music_player.PlayerActivity
import com.ran.kk_music_player.data.webdav.WebDavSession

@OptIn(markerClass = [UnstableApi::class])
class MusicService : MediaSessionService() {

    companion object {
        const val ACTION_NOTIFICATION_SETTINGS_CHANGED =
            "com.ran.kk_music_player.action.NOTIFICATION_SETTINGS_CHANGED"
    }

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private val notificationHandler = Handler(Looper.getMainLooper())
    private val pendingHideTasks = ArrayList<Runnable>()
    private val knownNotificationIds = LinkedHashSet<Int>().apply {
        add(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID)
    }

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
        // 包装默认媒体通知 Provider：保留 Media3 的前台服务与样式逻辑，
        // 但在关闭“通知栏播放控制”时，在每次通知（含封面异步加载后的刷新）发布后立即移除。
        setMediaNotificationProvider(ControllableNotificationProvider())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_NOTIFICATION_SETTINGS_CHANGED) {
            notificationHandler.post {
                if (PlaybackPrefs.loadNotificationBarEnabled(this)) {
                    cancelPendingHideTasks()
                    triggerNotificationUpdate()
                } else {
                    scheduleHideNotification()
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        // 始终让 Media3 正常管理前台服务与 isPlaybackOngoing 状态，避免后台播放被系统回收；
        // 关闭通知栏时只把发出来的媒体卡片撤掉，服务本身仍保持前台运行。
        super.onUpdateNotification(session, startInForegroundRequired)
        if (PlaybackPrefs.loadNotificationBarEnabled(this)) {
            cancelPendingHideTasks()
        } else {
            scheduleHideNotification()
        }
    }

    private fun scheduleHideNotification(notificationId: Int? = null) {
        notificationId?.let { knownNotificationIds.add(it) }
        cancelPendingHideTasks()
        hideMediaNotificationNow()
        for (delay in longArrayOf(0L, 120L, 400L, 1000L)) {
            val task = Runnable { hideMediaNotificationNow() }
            pendingHideTasks.add(task)
            notificationHandler.postDelayed(task, delay)
        }
    }

    private fun cancelPendingHideTasks() {
        pendingHideTasks.forEach { notificationHandler.removeCallbacks(it) }
        pendingHideTasks.clear()
    }

    private fun hideMediaNotificationNow() {
        if (PlaybackPrefs.loadNotificationBarEnabled(this)) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        for (id in knownNotificationIds) nm.cancel(id)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                nm.activeNotifications?.forEach { statusBar ->
                    val n = statusBar.notification
                    if (statusBar.packageName == packageName &&
                        (n.category == Notification.CATEGORY_TRANSPORT ||
                            n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION))
                    ) {
                        nm.cancel(statusBar.id)
                    }
                }
            }
        }
    }

    private inner class ControllableNotificationProvider(
        private val delegate: MediaNotification.Provider =
            DefaultMediaNotificationProvider.Builder(this@MusicService).build()
    ) : MediaNotification.Provider {

        override fun createNotification(
            mediaSession: MediaSession,
            mediaButtonPreferences: ImmutableList<CommandButton>,
            actionFactory: MediaNotification.ActionFactory,
            onNotificationChangedCallback: MediaNotification.Provider.Callback
        ): MediaNotification {
            val notification = delegate.createNotification(
                mediaSession,
                mediaButtonPreferences,
                actionFactory,
                object : MediaNotification.Provider.Callback {
                    override fun onNotificationChanged(notification: MediaNotification) {
                        onNotificationChangedCallback.onNotificationChanged(notification)
                        if (!PlaybackPrefs.loadNotificationBarEnabled(this@MusicService)) {
                            scheduleHideNotification(notification.notificationId)
                        }
                    }
                }
            )
            if (!PlaybackPrefs.loadNotificationBarEnabled(this@MusicService)) {
                scheduleHideNotification(notification.notificationId)
            }
            return notification
        }

        override fun handleCustomCommand(
            session: MediaSession,
            action: String,
            extras: Bundle
        ): Boolean = delegate.handleCustomCommand(session, action, extras)

        override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
            delegate.notificationChannelInfo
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
        cancelPendingHideTasks()
        notificationHandler.removeCallbacksAndMessages(null)
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        super.onDestroy()
    }
}
