package com.ran.kk_music_player

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import androidx.palette.graphics.Palette
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.request.RequestOptions.bitmapTransform
import com.ran.kk_music_player.data.cover.CloudCoverRepository
import com.ran.kk_music_player.data.cover.CoverCache
import com.ran.kk_music_player.data.local.LocalMusicRepository
import com.ran.kk_music_player.data.lyrics.LyricEffect
import com.ran.kk_music_player.data.lyrics.LyricEffectPrefs
import com.ran.kk_music_player.data.lyrics.LyricsRepository
import com.ran.kk_music_player.data.model.Song
import com.ran.kk_music_player.data.webdav.CloudQueueCache
import com.ran.kk_music_player.data.webdav.WebDavSession
import com.ran.kk_music_player.databinding.ActivityPlayerBinding
import com.ran.kk_music_player.playback.MediaItemFactory
import com.ran.kk_music_player.playback.PlayerUiState
import com.ran.kk_music_player.playback.PlayerViewModel
import com.ran.kk_music_player.ui.lumiere.LumiereLyricsView
import com.ran.kk_music_player.ui.lumiere.LumiereProgramCompiler
import com.ran.kk_music_player.ui.lumiere.LumiereScene
import com.ran.kk_music_player.ui.lumiere.LumiereSceneBuilder
import com.ran.kk_music_player.ui.sonnet.SonnetLine
import com.ran.kk_music_player.ui.sonnet.SonnetLyricsView
import com.ran.kk_music_player.ui.sonnet.SonnetParagraphScenes
import com.ran.kk_music_player.ui.sonnet.SonnetProgram
import com.ran.kk_music_player.ui.sonnet.SonnetProgramCompiler
import com.ran.kk_music_player.ui.sonnet.SonnetSceneBuilder
import com.ran.kk_music_player.ui.sonnet.SonnetTextMeasurer
import java.io.File
import java.util.Locale
import jp.wasabeef.glide.transformations.BlurTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private val playerViewModel: PlayerViewModel by viewModels()

    private var isTrackingTouch = false
    private var lastRenderedUrl: String? = null
    private var coverJob: Job? = null
    private var pendingCoverUrl: String? = null
    private var navCoverKey: String? = null
    private lateinit var navFold: com.ran.kk_music_player.ui.glass.NavFold
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeDownOnBar = false
    private var slideHiddenAtDown = false
    private var swipeHandled = false
    private var expandTapConsumed = false
    private var rightSwipeTracking = false
    private var rightSwipeTriggered = false
    private var rightSwipeStartX = 0f
    private var rightSwipeStartY = 0f
    private val swipeSlop by lazy { Math.round(24f * resources.displayMetrics.density) }
    private val rightSwipeDistance by lazy { Math.round(72f * resources.displayMetrics.density) }

    private var lyricsJob: Job? = null
    private var sceneBuildJob: Job? = null
    private var currentEffect: LyricEffect = LyricEffect.SONNET
    private var currentSourceLines: List<SonnetLine> = emptyList()
    private var currentDurationSec: Double = 180.0
    private var currentProgram: SonnetProgram? = null
    private var currentBuiltScenes: List<SonnetParagraphScenes> = emptyList()
    private var currentBuiltW = 0
    private var currentBuiltH = 0
    private var currentBuiltStageH = 0
    private var currentLumiereScene: LumiereScene? = null
    private var currentBuiltLumiereW = 0
    private var currentBuiltLumiereH = 0
    private var currentBuiltLumiereTop = 0f
    private var systemBarTopPx = 0f
    private var lastLumiereStageH = 0
    private var lastSonnetLayoutH = 0
    private var currentAlbumName: String? = null
    private var currentAccentColor: Int = DEFAULT_ACCENT
    private var isInstrumentalLyrics = false
    private var lyricsLoadedWithKnownDuration = false

    private val measurePaint = object : ThreadLocal<Paint>() {
        override fun initialValue(): Paint = Paint(Paint.ANTI_ALIAS_FLAG)
    }
    private val backgroundMeasurer = SonnetTextMeasurer { text, fontSizePx, weight ->
        val p = measurePaint.get()!!
        p.typeface = if (weight >= 800) android.graphics.Typeface.DEFAULT_BOLD else if (weight >= 600) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        p.textSize = fontSizePx
        p.measureText(text)
    }
    private val lumiereMeasurer: (String, Float) -> Float = { text, fontSizePx ->
        val p = measurePaint.get()!!
        p.typeface = LumiereLyricsView.TYPEFACE
        p.textSize = fontSizePx
        p.measureText(text)
    }

    /** 当前生效的歌词舞台。 */
    private val stageView: android.view.View
        get() = if (currentEffect == LyricEffect.LUMIERE) binding.lumiereLyrics else binding.sonnetLyrics

    private val rebuildScenesRunnable = Runnable { rebuildScenesIfNeeded(force = true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.ran.kk_music_player.ui.theme.ThemeColor.applyToViewTree(binding.root)
        applyStatusBarPreference()

        currentEffect = LyricEffectPrefs.effect(this)
        applyEffectVisibility()

        setupGlassAndInsets()
        setupControls()
        setupPlayerNavBar()

        handlePlayRequest(intent, savedInstanceState)

        playerViewModel.uiState.observe(this) { state -> renderState(state) }
        playerViewModel.playbackError.observe(this) { msg ->
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePlayRequest(intent, null)
    }

    /** 按设置隐藏或恢复顶部状态栏；隐藏时支持顶部下滑临时呼出。 */
    private fun applyStatusBarPreference() {
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (com.ran.kk_music_player.ui.glass.NavPrefs.statusBarHidden(this)) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
        binding.root.post { ViewCompat.requestApplyInsets(binding.root) }
    }

    override fun onResume() {
        super.onResume()
        applyStatusBarPreference()
        applyModeButtonsVisibility()
        playerViewModel.refreshPosition()
        navFold.onResume()
        val fallback = com.ran.kk_music_player.data.lyrics.LyricPrefs.captionFallbackOriginal(this)
        binding.sonnetLyrics.captionFallbackOriginal = fallback
        binding.lumiereLyrics.captionFallbackOriginal = fallback
        navCoverKey = null
        playerViewModel.uiState.value?.let { renderPlayerNavCover(it) }

        // 设置页切换歌词动效后立即生效：换舞台并重建。
        val effect = LyricEffectPrefs.effect(this)
        if (effect != currentEffect) {
            currentEffect = effect
            applyEffectVisibility()
            if (lastRenderedUrl != null) rebuildScenesIfNeeded(force = true)
        }
    }

    /** 商籁与绘光两个舞台二选一。 */
    private fun applyEffectVisibility() {
        val lumiere = currentEffect == LyricEffect.LUMIERE
        binding.sonnetLyrics.visibility = if (lumiere) android.view.View.GONE else android.view.View.VISIBLE
        binding.lumiereLyrics.visibility = if (lumiere) android.view.View.VISIBLE else android.view.View.GONE
        stageView.post { updateSonnetTopMask() }
    }

    override fun onPause() {
        navFold.onPause()
        super.onPause()
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (expandTapConsumed) {
            if (ev.actionMasked == android.view.MotionEvent.ACTION_UP ||
                ev.actionMasked == android.view.MotionEvent.ACTION_CANCEL
            ) {
                expandTapConsumed = false
            }
            return true
        }
        if (rightSwipeTriggered) {
            if (ev.actionMasked == android.view.MotionEvent.ACTION_UP ||
                ev.actionMasked == android.view.MotionEvent.ACTION_CANCEL
            ) {
                rightSwipeTriggered = false
            }
            return true
        }
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                rightSwipeTracking = isRightSwipeBackZone(ev.rawX, ev.rawY)
                rightSwipeStartX = ev.rawX
                rightSwipeStartY = ev.rawY
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> rightSwipeTracking = false
            android.view.MotionEvent.ACTION_MOVE -> {
                if (rightSwipeTracking) {
                    val dx = ev.rawX - rightSwipeStartX
                    val dy = ev.rawY - rightSwipeStartY
                    if (dx >= rightSwipeDistance && dx > kotlin.math.abs(dy) * 1.5f) {
                        rightSwipeTracking = false
                        rightSwipeTriggered = true
                        val cancel = android.view.MotionEvent.obtain(ev).apply {
                            action = android.view.MotionEvent.ACTION_CANCEL
                        }
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        finish()
                        return true
                    }
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                rightSwipeTracking = false
            }
        }
        if (::navFold.isInitialized) {
            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN &&
                navFold.isCollapsed() && !navFold.isSlideHidden() &&
                navFold.containsFullBarPoint(ev.rawX, ev.rawY)
            ) {
                navFold.poke()
                navFold.showSlide()
                expandTapConsumed = true
                return true
            }
            navFold.poke()
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    swipeStartX = ev.rawX
                    swipeStartY = ev.rawY
                    swipeDownOnBar = navFold.containsRawPoint(ev.rawX, ev.rawY)
                    slideHiddenAtDown = navFold.isSlideHidden()
                    swipeHandled = false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!swipeHandled) {
                        val dx = ev.rawX - swipeStartX
                        val dy = ev.rawY - swipeStartY
                        if (kotlin.math.abs(dy) > swipeSlop && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f) {
                            val triggered = when {
                                swipeDownOnBar && dy > 0f -> {
                                    navFold.onDownSwipe()
                                    true
                                }
                                swipeDownOnBar || (slideHiddenAtDown && dy < 0f) -> {
                                    navFold.beginGestureShow()
                                    true
                                }
                                else -> false
                            }
                            if (triggered) {
                                swipeHandled = true
                                val cancel = android.view.MotionEvent.obtain(ev).apply {
                                    action = android.view.MotionEvent.ACTION_CANCEL
                                }
                                super.dispatchTouchEvent(cancel)
                                cancel.recycle()
                            }
                        }
                    }
                    if (swipeHandled) return true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    navFold.endGestureHold()
                    if (swipeHandled) {
                        swipeHandled = false
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (::navFold.isInitialized) navFold.poke()
        return super.dispatchKeyEvent(event)
    }

    private fun isRightSwipeBackZone(x: Float, y: Float): Boolean {
        if (!::navFold.isInitialized || navFold.containsRawPoint(x, y)) return false
        val loc = IntArray(2)
        val edge = 24f * resources.displayMetrics.density
        val stage = stageView
        stage.getLocationOnScreen(loc)
        val left = loc[0]
        val top = loc[1]
        val right = left + stage.width
        val bottom: Float
        val zoneTop: Float
        if (currentEffect == LyricEffect.LUMIERE) {
            zoneTop = top + binding.lumiereLyrics.stageTopPx
            bottom = top + binding.lumiereLyrics.lyricStageBottom()
        } else {
            zoneTop = top + binding.sonnetLyrics.stageTopPx
            bottom = top + binding.sonnetLyrics.lyricStageBottom()
        }
        return x >= left && x <= right && y >= zoneTop + edge && y <= bottom - edge
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    private fun setupGlassAndInsets() {
        val glasses = listOf(
            binding.seqGlass, binding.shuffleGlass, binding.playerNavGlass
        )
        glasses.forEach { it.setSource(binding.playerGlassSource) }
        com.ran.kk_music_player.ui.glass.LiquidNavBar.applyPlayerBar(
            binding.playerNavGlass,
            binding.playerNavBar
        )
        navFold = com.ran.kk_music_player.ui.glass.NavFold(
            binding.playerNavGlass,
            binding.playerNavBar
        )

        val dp = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(binding.playerRoot) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.playerTopBar.updateLayoutParams<android.view.ViewGroup.MarginLayoutParams> {
                topMargin = bars.top + (4 * dp).toInt()
            }
            // 商籁与绘光两个 View 都全幅铺满父容器，不留状态栏或底栏边距，避免特效在 View 边缘被硬裁；
            // 歌词排版所需的舞台边界单独通过 stageTopPx / stageBottomPx 传入。
            systemBarTopPx = bars.top.toFloat()
            binding.sonnetLyrics.stageTopPx = systemBarTopPx
            binding.lumiereLyrics.stageTopPx = systemBarTopPx
            binding.playerNavGlass.updateLayoutParams<android.view.ViewGroup.MarginLayoutParams> {
                bottomMargin = bars.bottom + (12 * dp).toInt()
            }
            binding.playerControls.post { updateSonnetTopMask() }
            insets
        }
        binding.playerRoot.requestApplyInsets()

        binding.playerSeekBar.progressTintList = null
        binding.playerSeekBar.progressBackgroundTintList = null
        binding.playerSeekBar.thumbTintList = null

        binding.sonnetLyrics.onActiveLineChanged = { text -> updateLyricCaption(text) }
        binding.lumiereLyrics.onActiveLineChanged = { text -> updateLyricCaption(text) }
        val stageLayoutListener = android.view.View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val w = right - left
            val h = bottom - top
            val oldW = oldRight - oldLeft
            val oldH = oldBottom - oldTop
            updateSonnetTopMask()
            if (w > 0 && h > 0 && (w != oldW || h != oldH) && lastRenderedUrl != null) {
                if (!hasStageContent() || needsStageRebuild(w, h)) {
                    stageView.removeCallbacks(rebuildScenesRunnable)
                    stageView.postDelayed(rebuildScenesRunnable, 160)
                }
            }
        }
        binding.sonnetLyrics.addOnLayoutChangeListener(stageLayoutListener)
        binding.lumiereLyrics.addOnLayoutChangeListener(stageLayoutListener)
        binding.playerControls.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateSonnetTopMask()
        }
    }

    private fun hasStageContent(): Boolean =
        if (currentEffect == LyricEffect.LUMIERE) currentLumiereScene != null else currentProgram != null

    private fun needsStageRebuild(w: Int, h: Int): Boolean =
        if (currentEffect == LyricEffect.LUMIERE) {
            val stageH = binding.lumiereLyrics.lyricStageHeight().toInt()
            kotlin.math.abs(w - currentBuiltLumiereW) > 24 || kotlin.math.abs(stageH - currentBuiltLumiereH) > 4 ||
                kotlin.math.abs(binding.lumiereLyrics.topMaskHeightPx - currentBuiltLumiereTop) > 4f
        } else {
            val layoutH = binding.sonnetLyrics.lyricLayoutHeight()
            val stageH = SonnetLyricsView.computeStageHeight(layoutH, binding.sonnetLyrics.topMaskHeightPx).toInt()
            kotlin.math.abs(w - currentBuiltW) > 24 || kotlin.math.abs(stageH - currentBuiltStageH) > 4
        }

    private fun updateSonnetTopMask() {
        val dp = resources.displayMetrics.density
        if (currentEffect == LyricEffect.LUMIERE) {
            val view = binding.lumiereLyrics
            view.stageTopPx = systemBarTopPx
            val bottom = (binding.playerControls.top - 4f * dp).coerceAtLeast(systemBarTopPx + 1f)
            view.stageBottomPx = bottom
            val stageH = view.lyricStageHeight()
            if (stageH <= 1f || binding.playerTopBar.height <= 0) return
            val overlap = (binding.playerTopBar.bottom - view.stageTopPx).coerceAtLeast(0f)
            val target = (overlap + 36 * dp).coerceAtMost(stageH * 0.34f)
            val stageHInt = stageH.toInt()
            val stageChanged = kotlin.math.abs(stageHInt - lastLumiereStageH) > 4
            val maskChanged = kotlin.math.abs(target - view.topMaskHeightPx) > 4f
            lastLumiereStageH = stageHInt
            if (maskChanged) view.topMaskHeightPx = target
            if ((stageChanged || maskChanged) && lastRenderedUrl != null) {
                view.removeCallbacks(rebuildScenesRunnable)
                view.postDelayed(rebuildScenesRunnable, 120)
            }
            return
        }

        val view = binding.sonnetLyrics
        view.stageTopPx = systemBarTopPx
        view.stageBottomPx = (binding.playerControls.top - 4f * dp).coerceAtLeast(view.stageTopPx + 1f)
        val h = view.lyricLayoutHeight()
        if (h <= 1f || binding.playerTopBar.height <= 0) return
        val overlap = (binding.playerTopBar.bottom - view.stageTopPx).coerceAtLeast(0f)
        val target = (overlap + 36 * dp).coerceAtMost(h * 0.34f)
        val hInt = h.toInt()
        val layoutChanged = kotlin.math.abs(hInt - lastSonnetLayoutH) > 4
        val maskChanged = kotlin.math.abs(target - view.topMaskHeightPx) > 4f
        lastSonnetLayoutH = hInt
        if (maskChanged) view.topMaskHeightPx = target
        if ((layoutChanged || maskChanged) && lastRenderedUrl != null) {
            view.removeCallbacks(rebuildScenesRunnable)
            view.postDelayed(rebuildScenesRunnable, 120)
        }
    }

    private var lastPlayIconRes = -1

    private var navLensSession = 0

    private fun setupPlayerNavBar() {
        // 常驻小玻璃胶囊默认固定在播放/暂停槽；切歌反馈结束后也回到这里。
        binding.playerNavGlass.post {
            if (!isFinishing && !isDestroyed) {
                binding.playerNavGlass.tabAnchorView = binding.navToggleSlot
            }
        }

        binding.navPrevSlot.setOnClickListener {
            playPlayerBarFeedback(binding.navPrevSlot, -1)
            playerViewModel.previous()
        }
        binding.navToggleSlot.setOnClickListener {
            playPlayerBarFeedback(binding.navToggleSlot, 0)
            playerViewModel.togglePlayPause()
        }
        binding.navNextSlot.setOnClickListener {
            playPlayerBarFeedback(binding.navNextSlot, 1)
            playerViewModel.next()
        }
        binding.navCoverSlot.setOnClickListener { finish() }

        val dp = resources.displayMetrics.density
        binding.playerControls.translationY = -24f * dp
        binding.playerControls.animate()
            .translationY(0f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    /**
     * 底栏果冻晃动 + 小玻璃胶囊反馈：
     * - 播放/暂停：胶囊在播放/暂停槽原地弹性放大后收回；
     * - 上一首/下一首：小胶囊透镜先弹向目标槽，随即弹回播放/暂停槽，最终常驻胶囊始终停在暂停槽。
     */
    private fun playPlayerBarFeedback(targetSlot: android.view.View, direction: Int) {
        val bar = binding.playerNavGlass
        val pauseSlot = binding.navToggleSlot
        val isPauseTarget = targetSlot === pauseSlot
        com.ran.kk_music_player.ui.glass.NavLens.jiggle(bar, direction)

        if (com.ran.kk_music_player.ui.glass.NavLens.supported(this) && bar.width > 0) {
            val session = ++navLensSession
            bar.suppressTabGlass = true
            if (isPauseTarget) {
                val pauseX = com.ran.kk_music_player.ui.glass.NavLens.centreInBar(pauseSlot, bar)
                binding.navLens.play(bar, pauseX, pauseSlot) {
                    bar.post {
                        if (session != navLensSession || isFinishing || isDestroyed) return@post
                        bar.tabAnchorView = pauseSlot
                        bar.suppressTabGlass = false
                        bar.invalidate()
                    }
                }
            } else {
                val fromX = com.ran.kk_music_player.ui.glass.NavLens.centreInBar(pauseSlot, bar)
                binding.navLens.play(bar, fromX, targetSlot) {
                    bar.post {
                        if (session != navLensSession || isFinishing || isDestroyed) return@post
                        val backFromX = com.ran.kk_music_player.ui.glass.NavLens.centreInBar(targetSlot, bar)
                        binding.navLens.play(bar, backFromX, pauseSlot) {
                            bar.post {
                                if (session != navLensSession || isFinishing || isDestroyed) return@post
                                bar.tabAnchorView = pauseSlot
                                bar.suppressTabGlass = false
                                bar.invalidate()
                            }
                        }
                    }
                }
            }
        } else {
            bar.tabAnchorView = pauseSlot
            bar.suppressTabGlass = false
            bar.invalidate()
        }
    }

    private fun applyModeButtonsVisibility() {
        val visible = com.ran.kk_music_player.playback.PlaybackPrefs.loadShuffleButtonsVisible(this)
        val targetVisibility = if (visible) android.view.View.VISIBLE else android.view.View.GONE
        binding.seqGlass.visibility = targetVisibility
        binding.shuffleGlass.visibility = targetVisibility
        binding.playerControls.post { updateSonnetTopMask() }
    }

    private fun renderPlayerNavCover(state: PlayerUiState) {
        val iconView = binding.navCoverIcon
        val hasSong = state.hasSong && state.mediaUrl != null
        val coverFile = state.mediaUrl?.let { CoverCache.coverFile(this, it) }?.takeIf { it.exists() }
        val coverKey = if (hasSong) {
            "${state.mediaUrl}|${state.artUri}|${coverFile?.lastModified() ?: 0L}"
        } else {
            "placeholder"
        }
        if (coverKey == navCoverKey) return
        navCoverKey = coverKey

        val source: Any? = if (!hasSong) {
            null
        } else if (state.isCloud) {
            coverFile ?: state.artUri
        } else if (state.albumId > 0L) {
            MediaItemFactory.albumArtUri(state.albumId)
        } else {
            state.artUri
        }

        if (::navFold.isInitialized) navFold.setCover(source)
        iconView.imageTintList = null
        iconView.colorFilter = null
        if (source == null) {
            iconView.imageTintList = ColorStateList.valueOf(Color.argb(160, 255, 255, 255))
            iconView.setImageResource(R.drawable.ic_music_note_24)
            return
        }
        val radiusPx = (7 * resources.displayMetrics.density).toInt()
        val placeholder = ContextCompat.getDrawable(this, R.drawable.ic_music_note_24)?.mutate()?.apply {
            setTint(Color.argb(160, 255, 255, 255))
        }
        Glide.with(this)
            .load(source)
            .transform(CenterCrop(), RoundedCorners(radiusPx))
            .placeholder(placeholder)
            .error(placeholder)
            .into(iconView)
    }

    /**
     * 只有显式携带 source_type 的启动请求才会设置新播放队列；
     * 迷你播放条、通知栏跳转或屏幕旋转重建都只复用当前会话，不会重播歌曲。
     */
    private fun handlePlayRequest(sourceIntent: Intent, savedInstanceState: Bundle?) {
        val sourceType = sourceIntent.getStringExtra(EXTRA_SOURCE_TYPE)
        if (sourceType != null) {
            intent.removeExtra(EXTRA_SOURCE_TYPE)
        }
        if (sourceType == null || savedInstanceState != null) return

        when (sourceType) {
            SOURCE_LOCAL -> startLocalQueue(sourceIntent)
            SOURCE_WEBDAV -> startCloudQueue(sourceIntent)
        }
    }

    private fun startLocalQueue(sourceIntent: Intent) {
        val startSongId = sourceIntent.getLongExtra(EXTRA_START_SONG_ID, -1L)
        val fallbackIndex = sourceIntent.getIntExtra(EXTRA_START_INDEX, 0)
        lifecycleScope.launch {
            val songs = LocalMusicRepository.getInstance(applicationContext).loadSongs()
            if (songs.isEmpty()) {
                Toast.makeText(this@PlayerActivity, "未找到本地歌曲", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            val foundIndex = songs.indexOfFirst { it.id == startSongId }
            val startIndex = if (foundIndex >= 0) foundIndex
            else fallbackIndex.coerceIn(0, songs.lastIndex)
            val items = songs.map { MediaItemFactory.fromSong(applicationContext, it) }
            playerViewModel.playQueue(items, startIndex)
        }
    }

    private fun startCloudQueue(sourceIntent: Intent) {
        val folderPath = sourceIntent.getStringExtra(EXTRA_FOLDER_PATH).orEmpty().ifEmpty { "/" }
        val startUrl = sourceIntent.getStringExtra(EXTRA_START_URL).orEmpty()

        lifecycleScope.launch {
            val client = WebDavSession.currentClient(applicationContext)
            if (client == null) {
                Toast.makeText(this@PlayerActivity, "云音乐连接已失效，请重新登录", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            try {
                val files = CloudQueueCache.get(client.baseUrl, folderPath) ?: withContext(Dispatchers.IO) {
                    client.listFiles(folderPath)
                        .filter { !it.isDirectory && it.isAudioFile() }
                        .sortedBy { it.name.lowercase(Locale.ROOT) }
                }
                val songs = withContext(Dispatchers.IO) {
                    val list = ArrayList<Song>()
                    for (cf in files) {
                        if (cf.isDirectory || !cf.isAudioFile()) continue
                        val url = client.getDirectUrl(cf.href)
                        cf.directUrl = url
                        list.add(
                            Song(
                                id = url.hashCode().toLong(),
                                title = cf.displayTitle(),
                                artist = cf.displayArtist(),
                                data = url,
                                albumId = 0L
                            )
                        )
                    }
                    list
                }
                if (songs.isEmpty()) {
                    Toast.makeText(this@PlayerActivity, "目录中没有可播放的文件", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val startIndex = songs.indexOfFirst { it.data == startUrl }.coerceAtLeast(0)
                val items = songs.map { MediaItemFactory.fromSong(applicationContext, it) }
                playerViewModel.playQueue(items, startIndex)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(
                    this@PlayerActivity,
                    "云音乐目录加载失败: ${e.localizedMessage.orEmpty()}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun setupControls() {
        binding.buttonSequential.setOnClickListener { playerViewModel.setShuffleEnabled(false) }
        binding.buttonShuffle.setOnClickListener { playerViewModel.setShuffleEnabled(true) }
        listOf(binding.buttonSequential, binding.buttonShuffle).forEach { it.imageTintList = null }
        applyModeButtonsVisibility()

        binding.playerSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val duration = playerViewModel.uiState.value?.duration ?: 0L
                    if (duration > 0) {
                        val seekPosition = duration * progress / 1000L
                        playerViewModel.seekToPosition(seekPosition)
                        binding.textElapsed.text = formatTime((seekPosition / 1000L).toInt())
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                isTrackingTouch = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                isTrackingTouch = false
                playerViewModel.refreshPosition()
            }
        })
    }

    private fun renderState(state: PlayerUiState) {
        binding.textTitle.text = state.title.ifBlank { "No Title" }
        binding.textArtist.text = state.artist.ifBlank { "No Artist" }
        title = state.title.ifBlank { getString(R.string.app_name) }

        val playIconRes = if (state.isPlaying) R.drawable.ic_pause_24 else R.drawable.ic_play_arrow_24
        if (playIconRes != lastPlayIconRes) {
            lastPlayIconRes = playIconRes
            binding.navToggleIcon.imageTintList = ColorStateList.valueOf(Color.WHITE)
            binding.navToggleIcon.setImageResource(playIconRes)
        }
        renderPlayerNavCover(state)
        val isSequential = !state.shuffleEnabled
        binding.buttonSequential.setImageResource(
            if (isSequential) R.drawable.ic_sequential_on_24 else R.drawable.ic_sequential_24
        )
        binding.buttonShuffle.setImageResource(
            if (state.shuffleEnabled) R.drawable.ic_shuffle_on_24 else R.drawable.ic_shuffle_24
        )

        if (!isTrackingTouch && state.duration > 0L) {
            binding.playerSeekBar.progress = ((state.position * 1000L) / state.duration).toInt().coerceIn(0, 1000)
        }
        if (!isTrackingTouch) {
            binding.textElapsed.text = formatTime((state.position / 1000L).toInt())
        }
        binding.textDuration.text = formatTime((state.duration / 1000L).toInt())

        if (currentEffect == LyricEffect.LUMIERE) {
            if (currentLumiereScene != null && binding.lumiereLyrics.width > 0) {
                binding.lumiereLyrics.updatePlayback(state.position, state.isPlaying)
            }
        } else if (currentProgram != null && binding.sonnetLyrics.width > 0) {
            binding.sonnetLyrics.updatePlayback(state.position, state.isPlaying)
        }

        if (state.mediaUrl != lastRenderedUrl) {
            lastRenderedUrl = state.mediaUrl
            updateCover(state)
            loadLyrics(state)
        } else if (state.duration > 0L && !lyricsLoadedWithKnownDuration) {
            loadLyrics(state)
        }
    }

    private fun loadLyrics(state: PlayerUiState) {
        lyricsLoadedWithKnownDuration = state.duration > 0L
        lyricsJob?.cancel()
        sceneBuildJob?.cancel()
        binding.sonnetLyrics.removeCallbacks(rebuildScenesRunnable)
        binding.lumiereLyrics.removeCallbacks(rebuildScenesRunnable)

        val url = state.mediaUrl
        currentProgram = null
        currentBuiltScenes = emptyList()
        currentLumiereScene = null
        currentSourceLines = emptyList()
        currentAlbumName = null
        isInstrumentalLyrics = false
        if (url == null) {
            binding.sonnetLyrics.setProgram(null, emptyList(), "", "", null)
            binding.lumiereLyrics.setScene(null, "", "", null)
            binding.textSonnetCaption.alpha = 0f
            return
        }

        binding.sonnetLyrics.setProgram(null, emptyList(), state.title, state.artist, null)
        binding.lumiereLyrics.setScene(null, state.title, state.artist, null)
        binding.textSonnetCaption.text = "加载歌词…"
        binding.textSonnetCaption.alpha = 1f

        lyricsJob = lifecycleScope.launch {
            val res = LyricsRepository.load(applicationContext, url, state.isCloud, state.duration)
            if (lastRenderedUrl != url || isFinishing || isDestroyed) return@launch

            currentDurationSec = if (state.duration > 0L) state.duration / 1000.0 else 180.0
            isInstrumentalLyrics = res.lines.isEmpty()
            currentSourceLines = res.lines
            currentAlbumName = res.album
            rebuildScenesIfNeeded(force = true)
            stageView.post { rebuildScenesIfNeeded(force = false) }
        }
    }

    /** 按当前动效把编译好的舞台推给对应的 View。 */
    private fun pushScenesToView(title: String, artist: String) {
        val state = playerViewModel.uiState.value
        val fallback = com.ran.kk_music_player.data.lyrics.LyricPrefs.captionFallbackOriginal(this)
        if (currentEffect == LyricEffect.LUMIERE) {
            val scene = currentLumiereScene ?: return
            binding.lumiereLyrics.captionFallbackOriginal = fallback
            binding.lumiereLyrics.setScene(scene, title, artist, currentAlbumName, currentAccentColor)
            binding.lumiereLyrics.updatePlayback(state?.position ?: 0L, state?.isPlaying ?: false)
            if (isInstrumentalLyrics) {
                updateLyricCaption("♪")
            } else {
                updateLyricCaption(
                    scene.program.activeTranslationAt(
                        (state?.position ?: 0L) / 1000.0,
                        binding.lumiereLyrics.captionFallbackOriginal
                    )
                )
            }
            return
        }
        val program = currentProgram ?: return
        binding.sonnetLyrics.captionFallbackOriginal = fallback
        binding.sonnetLyrics.setProgram(program, currentBuiltScenes, title, artist, currentAlbumName, currentAccentColor)
        binding.sonnetLyrics.updatePlayback(state?.position ?: 0L, state?.isPlaying ?: false)
        if (isInstrumentalLyrics) {
            updateLyricCaption("♪")
        } else {
            updateLyricCaption(
                program.activeTranslationAt(
                    (state?.position ?: 0L) / 1000.0,
                    binding.sonnetLyrics.captionFallbackOriginal
                )
            )
        }
    }

    private fun rebuildScenesIfNeeded(force: Boolean) {
        val url = lastRenderedUrl ?: return
        val view = stageView
        val w = view.width
        val h = view.height
        if (w < 100 || h < 100) return
        val state = playerViewModel.uiState.value
        val title = state?.title.orEmpty()
        val artist = state?.artist.orEmpty()
        val effect = currentEffect
        if (!force && !needsStageRebuild(w, h) && hasStageContent()) return

        sceneBuildJob?.cancel()
        sceneBuildJob = lifecycleScope.launch {
            if (effect == LyricEffect.LUMIERE) {
                val topInset = binding.lumiereLyrics.topMaskHeightPx
                val sceneH = binding.lumiereLyrics.lyricStageHeight().toInt().coerceAtLeast(1)
                val scene = withContext(Dispatchers.Default) {
                    val program = LumiereProgramCompiler.compile(currentSourceLines, url, currentDurationSec)
                    LumiereSceneBuilder.build(program, w, sceneH, topInset, LumiereLyricsView.TYPEFACE, lumiereMeasurer)
                }
                if (!isStageStillValid(url, effect)) return@launch
                currentLumiereScene = scene
                currentBuiltLumiereW = w
                currentBuiltLumiereH = sceneH
                currentBuiltLumiereTop = topInset
                lastLumiereStageH = sceneH
                pushScenesToView(title, artist)
            } else {
                val sourceLines = if (currentSourceLines.isNotEmpty()) {
                    currentSourceLines
                } else {
                    val count = kotlin.math.ceil(currentDurationSec / 8.0).toInt().coerceIn(6, 60)
                    SonnetProgramCompiler.virtualInstrumentalLines(count)
                }
                val layoutH = binding.sonnetLyrics.lyricLayoutHeight()
                val stageH = SonnetLyricsView.computeStageHeight(layoutH, binding.sonnetLyrics.topMaskHeightPx).toInt()
                val portrait = layoutH >= w
                val program = currentProgram ?: withContext(Dispatchers.Default) {
                    SonnetProgramCompiler.compile(
                        sourceLines, url,
                        maxLinesPerShot = if (portrait) 2 else 4,
                        maxShotSeconds = if (portrait) 5.5 else 6.0
                    )
                }
                val scenes = withContext(Dispatchers.Default) {
                    SonnetSceneBuilder.build(program, w, stageH, backgroundMeasurer)
                }
                if (!isStageStillValid(url, effect)) return@launch
                currentProgram = program
                currentBuiltScenes = scenes
                currentBuiltW = w
                currentBuiltH = layoutH.toInt()
                currentBuiltStageH = stageH
                lastSonnetLayoutH = layoutH.toInt()
                pushScenesToView(title, artist)
            }
        }
    }

    private fun isStageStillValid(url: String, effect: LyricEffect): Boolean =
        lastRenderedUrl == url && currentEffect == effect && !isFinishing && !isDestroyed

    private fun updateLyricCaption(text: String?) {
        // 始终保持占位与高度不变，只用 alpha 淡入淡出，避免歌词间隙上下 UI 抖动与舞台高度重建
        val captionView = binding.textSonnetCaption
        val emptyLabel = if (currentEffect == LyricEffect.LUMIERE) "暂无歌词 · 绘光" else "暂无歌词 · Sonnet"
        val targetAlpha: Float = when {
            isInstrumentalLyrics -> {
                if (captionView.text.toString() != emptyLabel) captionView.text = emptyLabel
                1f
            }
            text.isNullOrBlank() -> 0f
            else -> {
                if (captionView.text.toString() != text) captionView.text = text
                1f
            }
        }
        captionView.visibility = android.view.View.VISIBLE
        if (captionView.alpha != targetAlpha || targetAlpha == 0f) {
            captionView.animate().alpha(targetAlpha).setDuration(120L).start()
        }
    }

    private fun updateCover(state: PlayerUiState) {
        coverJob?.cancel()
        pendingCoverUrl = state.mediaUrl

        val url = state.mediaUrl
        if (url == null) {
            binding.bgAlbumArt.setImageResource(R.drawable.gradient_bg)
            return
        }
        if (!state.isCloud) {
            if (state.albumId > 0L) {
                val albumArtUri = MediaItemFactory.albumArtUri(state.albumId)
                loadBackgroundCover(albumArtUri)
            } else {
                binding.bgAlbumArt.setImageResource(R.drawable.gradient_bg)
            }
            return
        }

        val cached = CoverCache.coverFile(this, url)
        if (cached.exists()) {
            loadBackgroundCover(cached)
            return
        }

        coverJob = lifecycleScope.launch {
            val file = CloudCoverRepository(applicationContext).getOrFetchCoverFile(url)
            if (file != null && file.exists() && pendingCoverUrl == url && lastRenderedUrl == url) {
                loadBackgroundCover(file)
            }
        }
    }

    private fun loadBackgroundCover(source: Any) {
        Glide.with(this)
            .load(source)
            .apply(bitmapTransform(BlurTransformation(18, 4)))
            .placeholder(R.drawable.gradient_bg)
            .error(R.drawable.gradient_bg)
            .into(binding.bgAlbumArt)

        val expectedUrl = lastRenderedUrl
        lifecycleScope.launch {
            val accent = withContext(Dispatchers.IO) { extractAccentColor(source) }
            if (accent != null && lastRenderedUrl == expectedUrl) {
                currentAccentColor = accent
                binding.sonnetLyrics.setAccentColor(accent)
                binding.lumiereLyrics.setAccentColor(accent)
            }
        }
    }

    private fun extractAccentColor(source: Any): Int? {
        return runCatching {
            val opts = BitmapFactory.Options()
            val bmp: Bitmap? = when (source) {
                is File -> {
                    opts.inJustDecodeBounds = true
                    BitmapFactory.decodeFile(source.absolutePath, opts)
                    opts.inSampleSize = calculateInSampleSize(opts, 160)
                    opts.inJustDecodeBounds = false
                    BitmapFactory.decodeFile(source.absolutePath, opts)
                }
                is Uri -> {
                    contentResolver.openInputStream(source)?.use { input ->
                        val bytes = input.readBytes()
                        opts.inJustDecodeBounds = true
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                        opts.inSampleSize = calculateInSampleSize(opts, 160)
                        opts.inJustDecodeBounds = false
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    }
                }
                else -> null
            }
            val palette = Palette.from(bmp ?: return null).generate()
            val rgb = palette.vibrantSwatch?.rgb
                ?: palette.lightVibrantSwatch?.rgb
                ?: palette.mutedSwatch?.rgb
                ?: return null
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(rgb, hsl)
            hsl[1] = hsl[1].coerceIn(0.45f, 0.95f)
            hsl[2] = hsl[2].coerceIn(0.64f, 0.78f)
            ColorUtils.HSLToColor(hsl)
        }.getOrNull()
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqSize: Int): Int {
        val h = options.outHeight
        val w = options.outWidth
        var size = 1
        while ((h / size) > reqSize || (w / size) > reqSize) size *= 2
        return size.coerceAtLeast(1)
    }

    private fun formatTime(seconds: Int): String =
        String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)

    override fun onDestroy() {
        if (::navFold.isInitialized) navFold.onDestroy()
        coverJob?.cancel()
        lyricsJob?.cancel()
        sceneBuildJob?.cancel()
        binding.sonnetLyrics.removeCallbacks(rebuildScenesRunnable)
        binding.lumiereLyrics.removeCallbacks(rebuildScenesRunnable)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SOURCE_TYPE = "source_type"
        const val SOURCE_LOCAL = "local"
        const val SOURCE_WEBDAV = "webdav"
        const val EXTRA_START_SONG_ID = "start_song_id"
        const val EXTRA_START_INDEX = "start_index"
        const val EXTRA_FOLDER_PATH = "folder_path"
        const val EXTRA_START_URL = "start_url"
        private val DEFAULT_ACCENT = Color.parseColor("#7CF6D2")
    }
}
