package com.ran.kk_music_player.playback

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.lifecycle.viewModelScope

data class PlayerUiState(
    val hasSong: Boolean = false,
    val mediaUrl: String? = null,
    val title: String = "",
    val artist: String = "",
    val isCloud: Boolean = false,
    val albumId: Long = 0L,
    val artUri: Uri? = null,
    val isPlaying: Boolean = false,
    val position: Long = 0L,
    val duration: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_ALL
)

class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(application)

    private val _uiState = MutableLiveData(PlayerUiState())
    val uiState: LiveData<PlayerUiState> = _uiState

    private val _playbackError = MutableLiveData<String>()
    val playbackError: LiveData<String> = _playbackError

    private var mediaController: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var pendingQueue: Pair<List<MediaItem>, Int>? = null

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncFromController(positionHint = 0L)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            syncFromController()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            syncFromController()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            syncFromController()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            syncFromController()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            syncFromController()
        }

        override fun onPlayerError(error: PlaybackException) {
            _playbackError.value = error.message ?: "Playback Error"
        }
    }

    private val positionTicker: Job

    init {
        val sessionToken = SessionToken(appContext, ComponentName(appContext, MusicService::class.java))
        val future = MediaController.Builder(appContext, sessionToken).buildAsync()
        controllerFuture = future

        Futures.addCallback(future, object : FutureCallback<MediaController> {
            override fun onSuccess(controller: MediaController) {
                controller.addListener(playerListener)
                mediaController = controller
                controller.shuffleModeEnabled = PlaybackPrefs.loadShuffle(appContext)
                syncFromController()
                pendingQueue?.let { (items, index) ->
                    pendingQueue = null
                    applyQueue(controller, items, index)
                }
            }

            override fun onFailure(t: Throwable) {
                _playbackError.value = "无法连接播放服务: ${t.message.orEmpty()}"
            }
        }, mainExecutor)

        // 唯一的进度更新协程，生命周期结束自动取消，不会出现 Handler 重复 post 叠加
        positionTicker = viewModelScope.launch {
            while (isActive) {
                val controller = mediaController
                if (controller != null && controller.isPlaying) {
                    val duration = controller.duration.coerceAtLeast(0L)
                    _uiState.value = _uiState.value?.copy(
                        position = controller.currentPosition.coerceAtLeast(0L),
                        duration = duration,
                        isPlaying = true
                    )
                    delay(300)
                } else {
                    delay(500)
                }
            }
        }
    }

    private fun applyQueue(controller: MediaController, items: List<MediaItem>, startIndex: Int) {
        if (items.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, items.lastIndex)
        controller.setMediaItems(items, safeIndex, 0L)
        controller.repeatMode = PlaybackPrefs.loadRepeatMode(appContext)
        controller.shuffleModeEnabled = PlaybackPrefs.loadShuffle(appContext)
        controller.prepare()
        controller.play()
    }

    fun playQueue(items: List<MediaItem>, startIndex: Int) {
        val controller = mediaController
        if (controller != null) {
            applyQueue(controller, items, startIndex)
        } else {
            pendingQueue = items to startIndex
        }
    }

    fun togglePlayPause() {
        val controller = mediaController ?: return
        if (controller.isPlaying) controller.pause() else controller.play()
        syncFromController()
    }

    fun seekToPosition(positionMs: Long) {
        val controller = mediaController ?: return
        val dur = controller.duration
        val target = if (dur > 0) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
        controller.seekTo(target)
        _uiState.value = _uiState.value?.copy(position = target)
    }

    fun next() {
        mediaController?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
    }

    fun previous() {
        mediaController?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0) }
    }

    fun setShuffleEnabled(enabled: Boolean) {
        val controller = mediaController ?: return
        controller.shuffleModeEnabled = enabled
        if (enabled && controller.repeatMode == Player.REPEAT_MODE_OFF) {
            controller.repeatMode = Player.REPEAT_MODE_ALL
        }
        PlaybackPrefs.saveShuffle(appContext, enabled)
        PlaybackPrefs.saveRepeatMode(appContext, controller.repeatMode)
        syncFromController()
    }

    fun refreshPosition() {
        syncFromController()
    }

    private fun syncFromController(positionHint: Long? = null) {
        val controller = mediaController ?: return
        val mediaItem = controller.currentMediaItem
        val metadata = mediaItem?.mediaMetadata
        val extras = metadata?.extras
        val duration = controller.duration.coerceAtLeast(0L)
        val position = positionHint ?: controller.currentPosition.coerceAtLeast(0L)
        val previous = _uiState.value

        val state = PlayerUiState(
            hasSong = mediaItem != null,
            mediaUrl = mediaItem?.localConfiguration?.uri?.toString(),
            title = metadata?.title?.toString().orEmpty(),
            artist = metadata?.artist?.toString().orEmpty(),
            isCloud = extras?.getBoolean(MediaItemFactory.EXTRA_IS_CLOUD, false) ?: false,
            albumId = extras?.getLong(MediaItemFactory.EXTRA_ALBUM_ID, 0L) ?: 0L,
            artUri = metadata?.artworkUri,
            isPlaying = controller.isPlaying,
            position = position,
            duration = duration,
            shuffleEnabled = controller.shuffleModeEnabled,
            repeatMode = controller.repeatMode
        )
        if (state != previous || positionHint != null) {
            _uiState.value = state
        }
    }

    override fun onCleared() {
        positionTicker.cancel()
        val future = controllerFuture
        if (future != null && !future.isDone) {
            future.cancel(true)
        }
        val controller = mediaController
        mediaController = null
        if (controller != null) {
            controller.removeListener(playerListener)
            mainExecutor.execute { controller.release() }
        }
        super.onCleared()
    }
}
