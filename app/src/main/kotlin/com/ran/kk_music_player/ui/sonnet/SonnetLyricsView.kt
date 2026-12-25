/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/sonnet/ (TypeScript / PixiJS).
 * Copyright (c) chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android Canvas for kk player; modified for native rendering,
 * LRC parsing, WebDAV embedded lyrics and bilingual original/translation separation.
 */

package com.ran.kk_music_player.ui.sonnet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.util.AttributeSet
import android.view.View
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

class SonnetLyricsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onActiveLineChanged: ((String?) -> Unit)? = null

    var captionFallbackOriginal: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private var program: SonnetProgram? = null
    private var paragraphs: List<SonnetParagraphScenes> = emptyList()
    private var songTitle: String = ""
    private var songArtist: String = ""
    private var songAlbum: String = ""

    private var primaryColor = Color.WHITE
    private var accentColor = Color.parseColor("#7CF6D2")
    private var secondaryColor = Color.parseColor("#B9E8DC")

    private val tfBlack = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 900, false) else Typeface.DEFAULT_BOLD
    private val tfBold = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 700, false) else Typeface.DEFAULT_BOLD
    private val tfLight = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 300, false) else Typeface.DEFAULT

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val strokeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textAlign = Paint.Align.CENTER
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val caCyanPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.rgb(0, 255, 255) }
    private val caRedPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.rgb(255, 0, 68) }
    private val layerPaint = Paint().apply { alpha = 255 }
    private val tearPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }

    private val strokePath = Path()
    private val fillPath = Path()
    private val tempRectF = RectF()
    private val srcRect = Rect()
    private val dstRectF = RectF()

    private var glitchBitmap: Bitmap? = null
    private var glitchCanvas: Canvas? = null

    private var bandBitmap: Bitmap? = null
    private var bandCanvas: Canvas? = null
    private var bandCompositeBitmap: Bitmap? = null
    private var bandCompositeCanvas: Canvas? = null
    private val bandMips = arrayOfNulls<Bitmap>(4)
    private val bandMipCanvases = arrayOfNulls<Canvas>(4)
    private val bandLevelFulls = arrayOfNulls<Bitmap>(4)
    private val bandLevelFullCanvases = arrayOfNulls<Canvas>(4)
    private val bandUpHalf = arrayOfNulls<Bitmap>(2)
    private val bandUpHalfCanvases = arrayOfNulls<Canvas>(2)
    private val bandUpQuarter = arrayOfNulls<Bitmap>(2)
    private val bandUpQuarterCanvases = arrayOfNulls<Canvas>(2)
    private val bandUpEighth = arrayOfNulls<Bitmap>(2)
    private val bandUpEighthCanvases = arrayOfNulls<Canvas>(2)
    private val bandMaskPaint = Paint()
    private val bandScalePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }
    private val bandBlendPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bandSrcRect = Rect()
    private val bandDstRect = Rect()
    private val bandSrcMode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    private val bandAddMode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private var bandHeight = 0

    var topMaskHeightPx: Float = 0f
        set(value) {
            val v = value.coerceAtLeast(0f)
            if (abs(v - field) > 1f) {
                field = v
                rebuildBandResources(width, height)
                invalidate()
            }
        }

    /** 原歌词舞台在全幅 View 内的顶/底边（相对 View 顶部像素）；只约束文字排版，不限制特效延伸。 */
    var stageTopPx: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                rebuildCreditsLayout()
                invalidate()
            }
        }
    var stageBottomPx: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                rebuildCreditsLayout()
                invalidate()
            }
        }

    private fun resolvedStageTop(): Float = stageTopPx.coerceIn(0f, height.toFloat())

    /** 原歌词舞台底边（相对 View 顶部），供手势区域计算使用。 */
    fun lyricStageBottom(): Float {
        val top = resolvedStageTop()
        return if (stageBottomPx > top + 1f) stageBottomPx.coerceAtMost(height.toFloat()) else height.toFloat()
    }

    /** 原歌词舞台高度（未全幅前的高度），保证字号、镜头与安全区位置不变。 */
    fun lyricLayoutHeight(): Float = (lyricStageBottom() - resolvedStageTop()).coerceAtLeast(1f)

    companion object {
        fun computeStageHeight(fullHeight: Float, maskHeight: Float): Float =
            (fullHeight - maskHeight).coerceAtLeast(fullHeight * 0.5f)
    }

    private var anchorPositionSec = 0.0
    private var anchorElapsedMs = SystemClock.elapsedRealtime()
    private var isPlaying = false
    private var frameLoopRunning = false

    private var lastCaptionText: String? = null
    private var lastAppliedBlurPx = -1f

    private var creditsTitleLayout: StaticLayout? = null
    private var creditsTitleTopY = 0f
    private var creditsLeft = 0f
    private var creditsRight = 0f
    private var creditsArtistSize = 16f
    private var creditsAlbumSize = 14f

    private val laFoliaSteps = intArrayOf(6, 6, 7, 5, 5, 5, 6, 6, 6, 7, 7, 7, 8, 8, 8, 7, 7, 7, 6, 6, 5, 6)
    private val laFoliaBeats = doubleArrayOf(1.0, 1.5, 0.5, 1.0, 1.0, 1.0, 1.0, 1.5, 0.5, 1.0, 1.0, 1.0, 1.0, 1.5, 0.5, 1.0, 1.0, 1.0, 1.0, 1.5, 0.5, 3.0)
    private val laFoliaSharp = booleanArrayOf(false, false, false, true, true, true, false, false, false, false, false, false, false, false, false, false, false, false, false, false, true, false)
    private val laFoliaTotalBeats = laFoliaBeats.sum()
    private val laFoliaCycleSeconds = 8.0

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) { frameLoopRunning = false; return }
            invalidate()
            if (isPlaying && windowVisibility == VISIBLE) {
                postOnAnimation(this)
            } else {
                frameLoopRunning = false
            }
        }
    }

    private fun startLoop() {
        if (!frameLoopRunning) {
            frameLoopRunning = true
            postOnAnimation(frameRunnable)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameRunnable)
        frameLoopRunning = false
        clearGpuBlurSafely()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && isPlaying) startLoop()
    }

    fun setProgram(
        program: SonnetProgram?,
        scenes: List<SonnetParagraphScenes>,
        title: String,
        artist: String,
        album: String?,
        accentColor: Int? = null
    ) {
        this.program = program
        this.paragraphs = scenes
        this.songTitle = title.trim()
        this.songArtist = artist.trim()
        this.songAlbum = album?.trim().orEmpty()
        if (accentColor != null) setAccentColor(accentColor)
        creditsTitleLayout = null
        rebuildCreditsLayout()
        lastCaptionText = null
        invalidate()
        if (isPlaying) startLoop()
    }

    fun setAccentColor(color: Int) {
        accentColor = color
        secondaryColor = blendColor(color, Color.WHITE, 0.42f)
        invalidate()
    }

    fun updatePlayback(positionMs: Long, isPlaying: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val posSec = positionMs.coerceAtLeast(0L) / 1000.0
        val wasPlaying = this.isPlaying
        if (!isPlaying) {
            anchorPositionSec = posSec
            anchorElapsedMs = now
            this.isPlaying = false
            removeCallbacks(frameRunnable)
            frameLoopRunning = false
            invalidate()
            return
        }
        if (!wasPlaying) {
            anchorPositionSec = posSec
            anchorElapsedMs = now
            this.isPlaying = true
            startLoop()
        } else {
            val predicted = anchorPositionSec + (now - anchorElapsedMs) / 1000.0
            if (abs(predicted - posSec) > 0.28) {
                anchorPositionSec = posSec
                anchorElapsedMs = now
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        rebuildCreditsLayout()
        rebuildBandResources(w, h)
        if (glitchBitmap?.width != w || glitchBitmap?.height != h) {
            glitchBitmap?.recycle()
            glitchBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            glitchCanvas = Canvas(glitchBitmap!!)
        }
    }

    private fun rebuildCreditsLayout() {
        val w = width.takeIf { it > 0 } ?: return
        val h = if (height > 0) lyricLayoutHeight() else w * 2f
        creditsLeft = max(38f, w * 0.105f)
        creditsRight = max(38f, w * 0.09f)
        val contentW = max(220f, w - creditsLeft - creditsRight)
        creditsArtistSize = (w * 0.022f).coerceIn(16f, 28f)
        creditsAlbumSize = creditsArtistSize * 0.92f
        val titleSize = (w * 0.088f * (1080f / max(w, 1)).coerceIn(0.6f, 1.2f)).coerceIn(40f, 92f)
        val title = songTitle.ifBlank { songArtist.ifBlank { "SONNET" } }
        val p = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tfBold
            textSize = titleSize
            color = primaryColor
            letterSpacing = -0.02f
        }
        creditsTitleTopY = h * 0.285f
        creditsTitleLayout = StaticLayout.Builder.obtain(title, 0, title.length, p, (contentW * 0.88f).toInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.05f)
            .setIncludePad(false)
            .build()
    }

    private fun currentTimeSec(): Double =
        if (isPlaying) anchorPositionSec + (SystemClock.elapsedRealtime() - anchorElapsedMs) / 1000.0
        else anchorPositionSec

    private fun typefaceFor(weight: Int) = when {
        weight >= 850 -> tfBlack
        weight >= 600 -> tfBold
        else -> tfLight
    }

    private fun colorForRole(role: Int): Int = when (role) {
        0 -> primaryColor
        1 -> accentColor
        else -> secondaryColor
    }

    private fun blendColor(a: Int, b: Int, ratio: Float): Int {
        val inv = 1f - ratio
        return Color.rgb(
            (Color.red(a) * ratio + Color.red(b) * inv).toInt(),
            (Color.green(a) * ratio + Color.green(b) * inv).toInt(),
            (Color.blue(a) * ratio + Color.blue(b) * inv).toInt()
        )
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val prog = program ?: return
        if (paragraphs.isEmpty() || width <= 0 || height <= 0) return
        val w = width.toFloat()
        val viewH = height.toFloat()
        // 歌词排版仍使用原舞台高度 layoutH 与原点 originY，位置/字号与之前完全一致；
        // 但画布不被限制在 [0, layoutH] 内，线条/几何/粒子/转场可自由延伸到状态栏与底部控制区。
        val originY = resolvedStageTop()
        val h = lyricLayoutHeight()
        val localTop = -originY
        val localBottom = viewH - originY
        val time = currentTimeSec()

        val translation = prog.activeTranslationAt(time, captionFallbackOriginal)
        if (translation != lastCaptionText) {
            lastCaptionText = translation
            onActiveLineChanged?.invoke(translation)
        }

        val pIndex = prog.paragraphIndexAt(time)
        val pScene = paragraphs.getOrNull(pIndex) ?: return
        if (pScene.shots.isEmpty()) return

        val unitScale = (w / 1080f).coerceIn(0.75f, 2.0f)

        val credits = resolveCreditsFrame(time, prog.paragraphs.lastOrNull()?.endTime ?: Double.POSITIVE_INFINITY)
        val shotIndex = findActiveShotIndex(pScene, time)
        val shotScene = pScene.shots[shotIndex]
        val transition = resolveSceneTransition(pScene, pIndex, shotIndex, time)
        val sceneAlpha = (transition.alpha * credits.lyricAlpha).toFloat().coerceIn(0f, 1f)

        val transitionBlurPx = if (transition.blur > 0.05) (transition.blur * unitScale * 1.4f).toFloat() else 0f
        applyGpuBlurSafely(transitionBlurPx)

        canvas.save()
        canvas.translate(0f, originY)

        if (sceneAlpha <= 0.005f) {
            clearGpuBlurSafely()
            if (credits.active) drawCredits(canvas, time, credits, unitScale)
            canvas.restore()
            return
        }

        val useTopBand = topMaskHeightPx > 4f && bandHeight >= 8 && bandBitmap != null && credits.lyricBlur <= 0.2
        if (useTopBand) {
            drawTopMaskBand(canvas, shotScene, shotIndex, time, w, h, unitScale, sceneAlpha)
        }
        val outerSave = if (useTopBand) {
            val sc = canvas.save()
            // 只裁掉顶部模糊带内的锐利副本，下边界放到整块 View 底边，特效可一路延伸到底部 UI 下方
            canvas.clipRect(0f, bandHeight.toFloat(), w, localBottom)
            sc
        } else -1

        if (credits.lyricBlur > 0.2 && glitchCanvas != null && glitchBitmap != null) {
            val gCanvas = glitchCanvas!!
            gCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            gCanvas.save()
            gCanvas.translate(0f, originY)
            drawActiveShot(gCanvas, shotScene, shotIndex, time, w, h, unitScale, 1f)
            gCanvas.restore()
            val radius = (credits.lyricBlur * unitScale * 0.9).toFloat().coerceIn(2f, 26f)
            val tapAlpha = ((sceneAlpha / 9f) * 255f).toInt().coerceIn(0, 255)
            bitmapPaint.colorFilter = null
            bitmapPaint.alpha = tapAlpha
            canvas.drawBitmap(glitchBitmap!!, 0f, localTop, bitmapPaint)
            for (i in 0 until 8) {
                val a = i * (PI.toFloat() / 4f)
                canvas.drawBitmap(glitchBitmap!!, cos(a) * radius, localTop + sin(a) * radius, bitmapPaint)
            }
            bitmapPaint.alpha = 255
        } else if (transition.glitch > 0.01 && glitchCanvas != null && glitchBitmap != null) {
            val gCanvas = glitchCanvas!!
            gCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            gCanvas.save()
            gCanvas.translate(0f, originY)
            drawActiveShot(gCanvas, shotScene, shotIndex, time, w, h, unitScale, 1f)
            gCanvas.restore()
            drawGlitchBlit(canvas, transition.glitch, transition.glitchSeed, sceneAlpha, w, localTop)
        } else {
            val saveCount: Int
            if (sceneAlpha < 0.995f) {
                layerPaint.alpha = (sceneAlpha * 255f).toInt()
                val layerTop = if (useTopBand) bandHeight.toFloat() else localTop
                saveCount = canvas.saveLayer(0f, layerTop, w, localBottom, layerPaint)
            } else {
                saveCount = canvas.save()
            }
            drawActiveShot(canvas, shotScene, shotIndex, time, w, h, unitScale, sceneAlpha)
            canvas.restoreToCount(saveCount)
        }
        if (outerSave >= 0) canvas.restoreToCount(outerSave)

        if (credits.active) drawCredits(canvas, time, credits, unitScale)
        canvas.restore()
    }

    private fun rebuildBandResources(w: Int, h: Int) {
        bandBitmap?.recycle()
        bandBitmap = null
        bandCanvas = null
        bandCompositeBitmap?.recycle()
        bandCompositeBitmap = null
        bandCompositeCanvas = null
        for (i in bandMips.indices) {
            bandMips[i]?.recycle()
            bandMips[i] = null
            bandMipCanvases[i] = null
            bandLevelFulls[i]?.recycle()
            bandLevelFulls[i] = null
            bandLevelFullCanvases[i] = null
        }
        for (i in bandUpHalf.indices) {
            bandUpHalf[i]?.recycle()
            bandUpHalf[i] = null
            bandUpHalfCanvases[i] = null
            bandUpQuarter[i]?.recycle()
            bandUpQuarter[i] = null
            bandUpQuarterCanvases[i] = null
            bandUpEighth[i]?.recycle()
            bandUpEighth[i] = null
            bandUpEighthCanvases[i] = null
        }
        bandHeight = 0
        bandMaskPaint.shader = null
        if (w <= 0 || h <= 0 || topMaskHeightPx < 8f) return

        val bh = min(h, topMaskHeightPx.toInt())
        bandHeight = bh
        val band = Bitmap.createBitmap(w, bh, Bitmap.Config.ARGB_8888)
        bandBitmap = band
        bandCanvas = Canvas(band)
        val comp = Bitmap.createBitmap(w, bh, Bitmap.Config.ARGB_8888)
        bandCompositeBitmap = comp
        bandCompositeCanvas = Canvas(comp)
        bandMaskPaint.shader = LinearGradient(
            0f, 0f, 0f, bh.toFloat(),
            intArrayOf(Color.TRANSPARENT, Color.WHITE, Color.WHITE),
            floatArrayOf(0f, 0.85f, 1f),
            Shader.TileMode.CLAMP
        )
        bandMaskPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)

        var div = 2
        for (i in 0..3) {
            val mw = max(1, w / div)
            val mh = max(1, bh / div)
            val mip = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
            bandMips[i] = mip
            bandMipCanvases[i] = Canvas(mip)
            val full = Bitmap.createBitmap(w, bh, Bitmap.Config.ARGB_8888)
            bandLevelFulls[i] = full
            bandLevelFullCanvases[i] = Canvas(full)
            div *= 2
        }
        for (i in 0..1) {
            val hw = max(1, w / 2)
            val hh = max(1, bh / 2)
            bandUpHalf[i] = Bitmap.createBitmap(hw, hh, Bitmap.Config.ARGB_8888)
            bandUpHalfCanvases[i] = Canvas(bandUpHalf[i]!!)
            val qw = max(1, w / 4)
            val qh = max(1, bh / 4)
            bandUpQuarter[i] = Bitmap.createBitmap(qw, qh, Bitmap.Config.ARGB_8888)
            bandUpQuarterCanvases[i] = Canvas(bandUpQuarter[i]!!)
            val ew = max(1, w / 8)
            val eh = max(1, bh / 8)
            bandUpEighth[i] = Bitmap.createBitmap(ew, eh, Bitmap.Config.ARGB_8888)
            bandUpEighthCanvases[i] = Canvas(bandUpEighth[i]!!)
        }
    }

    private fun drawTopMaskBand(
        canvas: Canvas, shotScene: SonnetShotScene, shotIndex: Int,
        time: Double, w: Float, h: Float, unitScale: Float, sceneAlpha: Float
    ) {
        val band = bandBitmap ?: return
        val bc = bandCanvas ?: return
        val comp = bandCompositeBitmap ?: return
        val cc = bandCompositeCanvas ?: return
        val bh = bandHeight

        bc.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        drawActiveShot(bc, shotScene, shotIndex, time, w, h, unitScale, 1f)

        var prev: Bitmap = band
        for (i in 0..3) {
            val mip = bandMips[i] ?: break
            val mc = bandMipCanvases[i] ?: break
            dstRectF.set(0f, 0f, mip.width.toFloat(), mip.height.toFloat())
            mc.drawBitmap(prev, null, dstRectF, bandScalePaint)
            prev = mip
        }
        // Progressive 2x up-sampling chain (Gaussian pyramid reconstruction) so each
        // blur level is a full-resolution smooth Gaussian image rather than blocky pixels.
        // SRC mode replaces destination pixels (alpha included), preventing frame-to-frame buildup.
        fun drawStep(srcBmp: Bitmap, dstCanvas: Canvas, dw: Int, dh: Int) {
            dstRectF.set(0f, 0f, dw.toFloat(), dh.toFloat())
            dstCanvas.drawBitmap(srcBmp, null, dstRectF, bandScalePaint)
        }
        val fullW = w.toInt()
        for (level in 0..3) {
            val srcMip = bandMips[level] ?: continue
            val dstFullC = bandLevelFullCanvases[level] ?: continue
            when (level) {
                0 -> drawStep(srcMip, dstFullC, fullW, bh)
                1 -> {
                    val uh = bandUpHalf[0] ?: continue
                    val uhc = bandUpHalfCanvases[0] ?: continue
                    drawStep(srcMip, uhc, uh.width, uh.height)
                    drawStep(uh, dstFullC, fullW, bh)
                }
                2 -> {
                    val uq = bandUpQuarter[0] ?: continue
                    val uqc = bandUpQuarterCanvases[0] ?: continue
                    val uh = bandUpHalf[1] ?: continue
                    val uhc = bandUpHalfCanvases[1] ?: continue
                    drawStep(srcMip, uqc, uq.width, uq.height)
                    drawStep(uq, uhc, uh.width, uh.height)
                    drawStep(uh, dstFullC, fullW, bh)
                }
                else -> {
                    val ue = bandUpEighth[0] ?: continue
                    val uec = bandUpEighthCanvases[0] ?: continue
                    val uq = bandUpQuarter[1] ?: continue
                    val uqc = bandUpQuarterCanvases[1] ?: continue
                    val uh = bandUpHalf[0] ?: continue
                    val uhc = bandUpHalfCanvases[0] ?: continue
                    drawStep(srcMip, uec, ue.width, ue.height)
                    drawStep(ue, uqc, uq.width, uq.height)
                    drawStep(uq, uhc, uh.width, uh.height)
                    drawStep(uh, dstFullC, fullW, bh)
                }
            }
        }

        cc.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val sources = arrayOf(
            band,
            bandLevelFulls[0] ?: band,
            bandLevelFulls[1] ?: band,
            bandLevelFulls[2] ?: band,
            bandLevelFulls[3] ?: band
        )
        val strips = 32
        for (i in 0 until strips) {
            val iy0 = bh * i / strips
            val iy1 = max(iy0 + 1, bh * (i + 1) / strips)
            val t = (i + 0.5f) / strips
            val falloff = (1f - (t / 0.85f).coerceIn(0f, 1f)).toDouble().pow(1.3).toFloat()
            val level = falloff * 4f
            val l0 = floor(level).toInt().coerceIn(0, 4)
            val l1 = min(4, l0 + 1)
            val frac = (level - l0).coerceIn(0f, 1f)
            bandSrcRect.set(0, iy0, w.toInt(), iy1)
            bandDstRect.set(0, iy0, w.toInt(), iy1)
            bandBlendPaint.alpha = ((1f - frac) * 255f).toInt().coerceIn(0, 255)
            bandBlendPaint.xfermode = bandSrcMode
            cc.drawBitmap(sources[l0], bandSrcRect, bandDstRect, bandBlendPaint)
            if (frac > 0.004f) {
                bandBlendPaint.alpha = (frac * 255f).toInt().coerceIn(0, 255)
                bandBlendPaint.xfermode = bandAddMode
                cc.drawBitmap(sources[l1], bandSrcRect, bandDstRect, bandBlendPaint)
            }
        }
        bandBlendPaint.xfermode = null
        bandBlendPaint.alpha = 255
        cc.drawRect(0f, 0f, w, bh.toFloat(), bandMaskPaint)

        bitmapPaint.alpha = (sceneAlpha.coerceIn(0f, 1f) * 255f).toInt()
        canvas.drawBitmap(comp, 0f, 0f, bitmapPaint)
        bitmapPaint.alpha = 255
    }

    private class CreditsFrame(
        val active: Boolean, val lyricAlpha: Float, val lyricBlur: Double,
        val posterAlpha: Float, val posterOffsetY: Float, val posterScale: Float
    )

    private fun resolveCreditsFrame(time: Double, finalEnd: Double): CreditsFrame {
        val elapsed = time - finalEnd
        if (elapsed <= 0) return CreditsFrame(false, 1f, 0.0, 0f, 0.04f, 0.965f)
        val lyricExit = SonnetMath.easeInOut(SonnetMath.clamp01(elapsed / 1.25))
        val posterEnter = SonnetMath.easeInOut(SonnetMath.clamp01((elapsed - 0.38) / 1.55))
        return CreditsFrame(
            true,
            (1.0 - lyricExit).toFloat(),
            lyricExit * 18.0,
            posterEnter.toFloat(),
            ((1.0 - posterEnter) * 0.04).toFloat(),
            (0.965 + posterEnter * 0.035).toFloat()
        )
    }

    private fun findActiveShotIndex(pScene: SonnetParagraphScenes, time: Double): Int {
        for (i in pScene.shots.indices.reversed()) {
            if (time >= pScene.shots[i].shot.startTime) return i
        }
        return 0
    }

    private fun resolveSceneTransition(pScene: SonnetParagraphScenes, pIndex: Int, shotIndex: Int, time: Double): SonnetMath.TransitionFrame {
        val seed = (SonnetMath.fnvHash(pScene.paragraph.id).toLong() and 0xffff).toDouble()
        val shotT = SonnetMath.resolveShotBoundaryTransition(pScene.shotStarts, shotIndex, time)
        if (shotT != null) return shotT

        val prog = program
        val prevTransition = if (prog != null && pIndex > 0) prog.paragraphs.getOrNull(pIndex - 1)?.transitionOut else null
        if (prevTransition != null) {
            val enterDuration = max(0.16, min(0.3, prevTransition.endTime - prevTransition.startTime))
            val enterEnd = pScene.paragraph.startTime + enterDuration
            if (time in pScene.paragraph.startTime..enterEnd) {
                return SonnetMath.paragraphTransition(prevTransition.kind, false, (time - pScene.paragraph.startTime) / enterDuration, seed)
            }
        }
        val out = pScene.paragraph.transitionOut
        if (out != null && time >= out.startTime) {
            val p = (time - out.startTime) / max(out.endTime - out.startTime, 0.001)
            return SonnetMath.paragraphTransition(out.kind, true, p, seed)
        }
        return SonnetMath.TransitionFrame()
    }

    private fun drawActiveShot(
        canvas: Canvas, scene: SonnetShotScene, shotIndex: Int,
        time: Double, w: Float, h: Float, unitScale: Float, sceneAlpha: Float
    ) {
        val shot = scene.shot
        val kind = shot.kind
        val linearProgress = SonnetMath.clamp01((time - shot.startTime) / max(shot.endTime - shot.startTime, 0.001))
        var cam = SonnetMath.resolveShotMotionFrame(kind, linearProgress)

        val gapTime = max(0.0, time - shot.endTime)
        if (gapTime > 0) {
            val tail = SonnetMath.resolveShotMotionFrame(kind, 0.8)
            val drift = (1.0 - exp(-gapTime * 0.4)) * 2.0
            cam = SonnetMath.ShotMotionFrame(
                cam.x + (cam.x - tail.x) * drift,
                cam.y + (cam.y - tail.y) * drift,
                cam.scale + (cam.scale - tail.scale) * drift,
                cam.rotation + (cam.rotation - tail.rotation) * drift
            )
        }

        val bw = SonnetMath.resolveBreathWeight(time, scene.revealDoneTime)
        if (bw > 0) {
            val breath = SonnetMath.resolveCameraBreath(time, scene.breathPhase)
            cam = SonnetMath.ShotMotionFrame(
                cam.x + breath.x * bw, cam.y + breath.y * bw,
                cam.scale + breath.scale * bw, cam.rotation + breath.rotation * bw
            )
        }

        var pivotX = scene.basePivotX
        var pivotY = scene.basePivotY
        if (scene.trackChannels.isNotEmpty() && scene.focusRanges.isNotEmpty()) {
            val focusTime = time.coerceIn(shot.startTime, shot.endTime)
            val focus = smoothedFocus(scene, focusTime)
            pivotX = focus.first.coerceIn(-w * 0.14, w * 0.14)
            pivotY = focus.second.coerceIn(-h * 0.10, h * 0.10)
        }

        val pop = SonnetMath.resolveCuePop(scene.cueTimes, time)
        var scale = (shot.cameraZoom * cam.scale * pop.zoom).toFloat()
        val rotationRad = shot.cameraRotation + cam.rotation + pop.rotationRad

        val stageH = computeStageHeight(h, topMaskHeightPx)
        val baseX = w * (if (kind == SonnetMath.ShotKind.POSTER_BLOCKS) 0.5f else (0.5 + shot.cameraX).toFloat())
        val baseY = topMaskHeightPx + stageH * (if (kind == SonnetMath.ShotKind.POSTER_BLOCKS) 0.5f else (0.48 + shot.cameraY + (if (shotIndex % 2 == 1) 0.025 else -0.025)).toFloat())
        var posX = baseX + (cam.x * w).toFloat()
        var posY = baseY + (cam.y * stageH).toFloat()

        val cb = scene.contentBounds
        if (!cb.isEmpty) {
            val cosA = cos(rotationRad).toFloat()
            val sinA = sin(rotationRad).toFloat()
            val pivotXF = pivotX.toFloat()
            val pivotYF = pivotY.toFloat()
            var minSX = Float.MAX_VALUE
            var maxSX = -Float.MAX_VALUE
            var minSY = Float.MAX_VALUE
            var maxSY = -Float.MAX_VALUE
            for (i in 0 until 4) {
                val lx = if (i and 1 == 0) cb.left else cb.right
                val ly = if (i and 2 == 0) cb.top else cb.bottom
                val dx = scale * (lx - pivotXF)
                val dy = scale * (ly - pivotYF)
                val sx = posX + dx * cosA - dy * sinA
                val sy = posY + dx * sinA + dy * cosA
                if (sx < minSX) minSX = sx
                if (sx > maxSX) maxSX = sx
                if (sy < minSY) minSY = sy
                if (sy > maxSY) maxSY = sy
            }
            val safeL = w * 0.035f
            val safeR = w * 0.965f
            val safeT = topMaskHeightPx + stageH * 0.015f
            val safeB = h - stageH * 0.025f
            val availW = safeR - safeL
            val availH = safeB - safeT
            val rawBW = maxSX - minSX
            val rawBH = maxSY - minSY
            val fitFactor = min(1f, min(availW / max(1f, rawBW), availH / max(1f, rawBH)))
            if (fitFactor < 1f) {
                scale *= fitFactor
                minSX = Float.MAX_VALUE
                maxSX = -Float.MAX_VALUE
                minSY = Float.MAX_VALUE
                maxSY = -Float.MAX_VALUE
                for (i in 0 until 4) {
                    val lx = if (i and 1 == 0) cb.left else cb.right
                    val ly = if (i and 2 == 0) cb.top else cb.bottom
                    val dx = scale * (lx - pivotXF)
                    val dy = scale * (ly - pivotYF)
                    val sx = posX + dx * cosA - dy * sinA
                    val sy = posY + dx * sinA + dy * cosA
                    if (sx < minSX) minSX = sx
                    if (sx > maxSX) maxSX = sx
                    if (sy < minSY) minSY = sy
                    if (sy > maxSY) maxSY = sy
                }
            }
            if (maxSX - minSX >= safeR - safeL) {
                posX += (safeL + safeR) * 0.5f - (minSX + maxSX) * 0.5f
            } else if (minSX < safeL) {
                posX += safeL - minSX
            } else if (maxSX > safeR) {
                posX += safeR - maxSX
            }
            if (maxSY - minSY >= safeB - safeT) {
                posY += (safeT + safeB) * 0.5f - (minSY + maxSY) * 0.5f
            } else if (minSY < safeT) {
                posY += safeT - minSY
            } else if (maxSY > safeB) {
                posY += safeB - maxSY
            }
        }

        canvas.save()
        canvas.translate(posX, posY)
        canvas.rotate(Math.toDegrees(rotationRad).toFloat())
        canvas.scale(scale, scale)
        canvas.translate(-pivotX.toFloat(), -pivotY.toFloat())

        val lastCueAt = shot.cues.lastOrNull()?.at ?: (shot.startTime + (shot.endTime - shot.startTime) * 0.95)
        val targetFinish = min(shot.endTime, max(lastCueAt, shot.startTime + (shot.endTime - shot.startTime) * 0.95))
        val drawDuration = max(1.0, targetFinish - shot.startTime)
        val rawProgress = ((time - shot.startTime) / drawDuration).coerceIn(0.0, 1.0).toFloat()

        drawProgressiveShapes(canvas, scene.hudShapes, rawProgress, unitScale)

        if (scene.fixedGeoShapes.isNotEmpty()) {
            canvas.save()
            canvas.rotate(-Math.toDegrees(rotationRad).toFloat())
            drawProgressiveShapes(canvas, scene.fixedGeoShapes, rawProgress, unitScale)
            drawProgressiveShapes(canvas, scene.fixedGeoHatches, rawProgress, unitScale)
            canvas.restore()
        }
        if (scene.geoShapes.isNotEmpty()) drawProgressiveShapes(canvas, scene.geoShapes, rawProgress, unitScale)

        drawParticles(canvas, scene, time, cam, pop, unitScale)

        for (seg in scene.segments) {
            if (!seg.isStaff) drawGuide(canvas, seg, time, unitScale)
        }

        for (geo in scene.textFixedGeos) drawTextFixedGeo(canvas, geo, scene, time)

        for (seg in scene.segments) {
            val fd = seg.frameDecor ?: continue
            drawFrameDecor(canvas, seg, fd, time, unitScale)
        }

        val parallaxScale = unitScale
        for (dec in scene.decorations) {
            drawSegmentGlyphs(canvas, dec, scene, time, cam, pop, unitScale, parallaxScale, true)
        }
        for (seg in scene.segments) {
            if (seg.isStaff) drawStaff(canvas, seg, time, w, unitScale)
            else drawSegmentGlyphs(canvas, seg, scene, time, cam, pop, unitScale, parallaxScale, false)
        }

        canvas.restore()
    }

    private fun smoothedFocus(scene: SonnetShotScene, time: Double): Pair<Double, Double> {
        val start = scene.shot.startTime
        val end = scene.shot.endTime
        val radius = 0.12
        val offsets = doubleArrayOf(-1.0, -0.5, 0.0, 0.5, 1.0)
        val weights = intArrayOf(1, 4, 6, 4, 1)
        val maxBlend = max(40.0, 96.0 * (width / 1080.0))
        val maxDistSq = maxBlend * maxBlend

        fun sample(t: Double): Pair<Double, Double> {
            val clamped = t.coerceIn(start, end)
            val wArr = SonnetMath.focusWeights(scene.focusRanges, clamped)
            var fx = 0.0
            var fy = 0.0
            for (i in scene.trackChannels.indices) {
                val w = wArr.getOrElse(i) { 0.0 }
                if (w <= 0.0) continue
                val seg = scene.trackChannels[i]
                val p = SonnetMath.segmentFocus(seg.trackX, seg.trackY, seg.trackTimes, clamped)
                fx += p.x * w
                fy += p.y * w
            }
            return fx to fy
        }

        val center = sample(time)
        var sumX = 0.0
        var sumY = 0.0
        var totalW = 0.0
        for (i in offsets.indices) {
            val pt = sample(time + offsets[i] * radius)
            val dx = pt.first - center.first
            val dy = pt.second - center.second
            if (dx * dx + dy * dy > maxDistSq) continue
            sumX += pt.first * weights[i]
            sumY += pt.second * weights[i]
            totalW += weights[i]
        }
        return if (totalW > 0) (sumX / totalW) to (sumY / totalW) else center
    }

    private fun drawProgressiveShapes(canvas: Canvas, cmds: List<ProgressiveCmd>, rawProgress: Float, unitScale: Float) {
        for (cmd in cmds) {
            val localRaw = ((rawProgress - cmd.delay) / cmd.span).coerceIn(0f, 1f)
            if (localRaw <= 0f) continue
            val lp = (1.0 - (1.0 - localRaw).toDouble().pow(3)).toFloat()
            val baseColor = colorForRole(cmd.colorRole)
            when (cmd.type) {
                0 -> {
                    val target = cmd.totalLength * lp
                    if (target <= 0.01f) continue
                    val pts = cmd.coords
                    val cum = cmd.cumLengths ?: continue
                    strokePath.reset()
                    var currentLen = 0f
                    for (i in 1 until cum.size) {
                        val segLen = cum[i] - cum[i - 1]
                        val sx = pts[(i - 1) * 2]
                        val sy = pts[(i - 1) * 2 + 1]
                        if (target >= cum[i] - 0.001f || currentLen >= target) {
                            if (target >= cum[i] - 0.001f) {
                                strokePath.moveTo(sx, sy)
                                strokePath.lineTo(pts[i * 2], pts[i * 2 + 1])
                                currentLen = cum[i]
                            } else break
                        } else {
                            val ratio = if (segLen > 0f) ((target - currentLen) / segLen).coerceIn(0f, 1f) else 0f
                            strokePath.moveTo(sx, sy)
                            strokePath.lineTo(sx + (pts[i * 2] - sx) * ratio, sy + (pts[i * 2 + 1] - sy) * ratio)
                            break
                        }
                    }
                    linePaint.strokeWidth = cmd.strokeWidth
                    linePaint.style = Paint.Style.STROKE
                    linePaint.color = withAlpha(baseColor, cmd.alpha)
                    canvas.drawPath(strokePath, linePaint)
                }
                1 -> {
                    val cx = cmd.coords[0]; val cy = cmd.coords[1]; val r = cmd.coords[2]
                    tempRectF.set(cx - r, cy - r, cx + r, cy + r)
                    linePaint.strokeWidth = cmd.strokeWidth
                    linePaint.style = Paint.Style.STROKE
                    linePaint.color = withAlpha(baseColor, cmd.alpha)
                    canvas.drawArc(tempRectF, -90f, 360f * lp, false, linePaint)
                }
                2 -> {
                    val alphaProgress = (1.0 - (1.0 - min(1f, localRaw * 2)).toDouble().pow(3)).toFloat()
                    fillPaint.color = withAlpha(baseColor, cmd.alpha * alphaProgress)
                    canvas.drawCircle(cmd.coords[0], cmd.coords[1], cmd.coords[2], fillPaint)
                }
                3 -> {
                    val x = cmd.coords[0]; val y = cmd.coords[1]; val rw = cmd.coords[2]; val rh = cmd.coords[3]
                    fillPaint.color = withAlpha(baseColor, cmd.alpha)
                    canvas.drawRect(x, y, x + rw * lp, y + rh, fillPaint)
                }
                else -> {
                    val alphaProgress = (1.0 - (1.0 - min(1f, localRaw * 2)).toDouble().pow(3)).toFloat()
                    fillPath.reset()
                    val c = cmd.coords
                    fillPath.moveTo(c[0], c[1])
                    for (i in 2 until c.size step 2) fillPath.lineTo(c[i], c[i + 1])
                    fillPath.close()
                    fillPaint.color = withAlpha(baseColor, cmd.alpha * alphaProgress)
                    canvas.drawPath(fillPath, fillPaint)
                }
            }
        }
    }

    private fun drawParticles(canvas: Canvas, scene: SonnetShotScene, time: Double, cam: SonnetMath.ShotMotionFrame, pop: SonnetMath.CuePop, unitScale: Float) {
        val shot = scene.shot
        val sceneDuration = max(0.01, shot.endTime - shot.startTime)
        val parallaxX = (cam.x * width * 0.4).toFloat()
        val parallaxY = (cam.y * height * 0.4).toFloat()
        val layerRot = Math.toDegrees((time - shot.startTime) * 0.05).toFloat()
        val layerScale = (1.0 + (cam.scale - 1.0) * 0.3).toFloat()

        canvas.save()
        canvas.translate(parallaxX, parallaxY)
        canvas.rotate(layerRot)
        canvas.scale(layerScale, layerScale)

        for (p in scene.particles) {
            val entryDur = min(min(p.preferredDuration, max(0.08, sceneDuration * 0.18)), sceneDuration)
            val entryDelay = p.entryPhase * max(0.0, sceneDuration - entryDur)
            val entryProgress = ((time - shot.startTime - entryDelay) / entryDur).coerceIn(0.0, 1.0)
            if (entryProgress <= 0.0) continue
            val entryEased = (1.0 - (1.0 - entryProgress).pow(3)).toFloat()
            val loopPulse = ((sin((time - shot.startTime) * PI * 0.7 + p.phase) + 1.0) * 0.5).toFloat()
            val s = (0.72f + entryEased * 0.28f) * pop.iconScale.toFloat() * (1f + loopPulse * 0.025f)
            val alpha = min(1f, p.alpha * entryEased * (0.72f + loopPulse * 0.08f))
            if (alpha <= 0.01f) continue

            canvas.save()
            canvas.translate(p.x, p.y)
            canvas.rotate(Math.toDegrees(p.rotation.toDouble()).toFloat())
            canvas.scale(s, s)
            drawParticleShape(canvas, p.shape, p.size, colorForRole(p.colorRole), alpha)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun drawParticleShape(canvas: Canvas, shape: Int, r: Float, color: Int, alpha: Float) {
        val c = withAlpha(color, alpha)
        when (shape) {
            1 -> {
                fillPath.reset()
                fillPath.moveTo(0f, -r); fillPath.lineTo(r, 0f); fillPath.lineTo(0f, r); fillPath.lineTo(-r, 0f); fillPath.close()
                fillPaint.color = c
                canvas.drawPath(fillPath, fillPaint)
            }
            2 -> {
                val k = r * 1.5f
                fillPath.reset()
                fillPath.moveTo(0f, -k)
                fillPath.quadTo(0f, 0f, k, 0f)
                fillPath.quadTo(0f, 0f, 0f, k)
                fillPath.quadTo(0f, 0f, -k, 0f)
                fillPath.quadTo(0f, 0f, 0f, -k)
                fillPaint.color = c
                canvas.drawPath(fillPath, fillPaint)
            }
            3 -> {
                val arm = r * 0.34f
                fillPaint.color = c
                canvas.drawRect(-r, -arm, r, arm, fillPaint)
                canvas.drawRect(-arm, -r, arm, r, fillPaint)
            }
            4 -> {
                linePaint.strokeWidth = max(1f, r * 0.22f)
                linePaint.color = c
                canvas.drawCircle(0f, 0f, r, linePaint)
            }
            5 -> {
                fillPath.reset()
                fillPath.moveTo(0f, -r); fillPath.lineTo(r * 0.9f, r * 0.7f); fillPath.lineTo(-r * 0.9f, r * 0.7f); fillPath.close()
                fillPaint.color = c
                canvas.drawPath(fillPath, fillPaint)
            }
            6 -> {
                strokePath.reset()
                for (j in 0..6) {
                    val a = (j * PI) / 3.0
                    val x = (sin(a) * r).toFloat()
                    val y = (-cos(a) * r).toFloat()
                    if (j == 0) strokePath.moveTo(x, y) else strokePath.lineTo(x, y)
                }
                linePaint.strokeWidth = max(1f, r * 0.16f)
                linePaint.color = c
                canvas.drawPath(strokePath, linePaint)
            }
            7 -> {
                fillPaint.color = c
                canvas.drawRect(-r, -r * 0.18f, r, r * 0.18f, fillPaint)
            }
            8 -> {
                fillPaint.color = c
                canvas.drawCircle(0f, 0f, r * 0.34f, fillPaint)
            }
            9 -> {
                linePaint.strokeWidth = max(1.5f, r * 0.2f)
                linePaint.color = c
                linePaint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(-r * 0.5f, -r * 0.55f, r * 0.35f, 0f, linePaint)
                canvas.drawLine(r * 0.35f, 0f, -r * 0.5f, r * 0.55f, linePaint)
                linePaint.strokeCap = Paint.Cap.BUTT
            }
            else -> {
                fillPaint.color = c
                canvas.drawRect(-r / 2, -r / 2, r / 2, r / 2, fillPaint)
            }
        }
    }

    private fun bezierPoint(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, t: Double): Pair<Float, Float> {
        val mt = 1.0 - t
        val x = mt * mt * mt * x0 + 3 * mt * mt * t * x1 + 3 * mt * t * t * x2 + t * t * t * x3
        val y = mt * mt * mt * y0 + 3 * mt * mt * t * y1 + 3 * mt * t * t * y2 + t * t * t * y3
        return x.toFloat() to y.toFloat()
    }

    private fun drawGuide(canvas: Canvas, seg: SegmentSceneModel, time: Double, unitScale: Float) {
        val g = seg.guide
        if (time < g.startTime || time > g.endTime) return
        val progress = ((time - g.startTime) / max(0.001, g.endTime - g.startTime)).coerceIn(0.0, 1.0)
        val drawProgress = min(1.0, max(0.0, progress / 0.35))
        val fadeOut = (1.0 - min(1.0, max(0.0, (progress - 0.4) / 0.3))).toFloat()
        val color = if (g.isHero) accentColor else secondaryColor
        val strokeAlpha = (if (g.isHero) 0.82f else 0.55f) * fadeOut * g.maxAlpha
        val baseStrokeW = (if (g.isHero) 2.5f else 1.5f) * unitScale * 0.85f

        canvas.save()
        canvas.translate(seg.x, seg.y)

        if (drawProgress > 0.0 && fadeOut > 0f) {
            var prev = bezierPoint(g.p0x, g.p0y, g.p1x, g.p1y, g.p2x, g.p2y, 0f, 0f, 0.0)
            val steps = 20
            for (i in 1..steps) {
                val t = (i.toDouble() / steps) * drawProgress
                val pt = bezierPoint(g.p0x, g.p0y, g.p1x, g.p1y, g.p2x, g.p2y, 0f, 0f, t)
                val intensity = (i.toDouble() / steps).pow(2)
                linePaint.strokeWidth = baseStrokeW + intensity.toFloat() * (if (g.isHero) 4f else 2.5f) * unitScale
                linePaint.color = withAlpha(color, (intensity * strokeAlpha * 1.4).toFloat())
                canvas.drawLine(prev.first, prev.second, pt.first, pt.second, linePaint)
                prev = pt
            }
            val head = bezierPoint(g.p0x, g.p0y, g.p1x, g.p1y, g.p2x, g.p2y, 0f, 0f, drawProgress)
            fillPaint.color = withAlpha(color, 0.5f * fadeOut)
            canvas.drawCircle(head.first, head.second, (if (g.isHero) 12f else 8f) * unitScale * 0.7f, fillPaint)
            fillPaint.color = withAlpha(Color.WHITE, fadeOut)
            canvas.drawCircle(head.first, head.second, (if (g.isHero) 4.5f else 3f) * unitScale * 0.8f, fillPaint)
        }

        for (tr in g.trails) {
            val localProg = (progress - tr.delay) / 0.55
            if (localProg <= 0.0 || localProg >= 1.3 || fadeOut <= 0f) continue
            val headT = min(1.0, localProg)
            val tailT = max(0.0, localProg - 0.35)
            if (headT > tailT) {
                val steps = 25
                var prev = bezierPoint(tr.p0x, tr.p0y, tr.p1x, tr.p1y, tr.p2x, tr.p2y, tr.p3x, tr.p3y, tailT)
                for (i in 1..steps) {
                    val st = tailT + (i.toDouble() / steps) * (headT - tailT)
                    val pt = bezierPoint(tr.p0x, tr.p0y, tr.p1x, tr.p1y, tr.p2x, tr.p2y, tr.p3x, tr.p3y, st)
                    val intensity = (i.toDouble() / steps).pow(2)
                    linePaint.strokeWidth = (if (g.isHero) 2f else 1f) + intensity.toFloat() * (if (g.isHero) 4f else 2.2f)
                    linePaint.color = withAlpha(color, (intensity * strokeAlpha * 0.8).toFloat())
                    canvas.drawLine(prev.first, prev.second, pt.first, pt.second, linePaint)
                    prev = pt
                }
            }
            if (headT in 0.0..1.0) {
                val hp = bezierPoint(tr.p0x, tr.p0y, tr.p1x, tr.p1y, tr.p2x, tr.p2y, tr.p3x, tr.p3y, headT)
                fillPaint.color = withAlpha(color, 0.9f * fadeOut)
                canvas.drawCircle(hp.first, hp.second, (if (g.isHero) 7f else 4f) * unitScale * 0.8f, fillPaint)
                fillPaint.color = withAlpha(Color.WHITE, fadeOut)
                canvas.drawCircle(hp.first, hp.second, (if (g.isHero) 2.5f else 1.5f) * unitScale, fillPaint)
                linePaint.strokeWidth = unitScale
                linePaint.color = withAlpha(color, 0.4f * fadeOut)
                canvas.drawCircle(hp.first, hp.second, (if (g.isHero) 20f else 12f) * unitScale, linePaint)
            }
        }

        val rs = g.rectSpline
        if (rs != null) {
            val localProg = (progress - g.rectDelay) / g.rectDuration
            if (localProg in 0.0..1.3 && fadeOut > 0f) {
                val headT = min(1.0, max(0.0, localProg * 1.5))
                val tailT = min(1.0, max(0.0, (localProg - 0.3) * 1.5))
                if (headT > tailT) {
                    val hx = (rs[0] + (rs[2] - rs[0]) * headT).toFloat()
                    val hy = (rs[1] + (rs[3] - rs[1]) * headT).toFloat()
                    val tx = (rs[0] + (rs[2] - rs[0]) * tailT).toFloat()
                    val ty = (rs[1] + (rs[3] - rs[1]) * tailT).toFloat()
                    linePaint.strokeWidth = g.rectThickness * unitScale
                    linePaint.color = withAlpha(color, strokeAlpha * 0.7f)
                    canvas.drawLine(tx, ty, hx, hy, linePaint)
                    linePaint.strokeWidth = g.rectThickness * unitScale * 0.3f
                    linePaint.color = withAlpha(Color.WHITE, strokeAlpha * 0.9f)
                    canvas.drawLine(tx, ty, hx, hy, linePaint)
                }
            }
        }

        if (progress > 0.3) {
            val burstProgress = min(1.0, max(0.0, (progress - 0.3) / 0.7))
            val ease = (1.0 - (1.0 - burstProgress).pow(3)).toFloat()
            val spreadScale = (seg.fontSize / 45f).coerceIn(0.8f, 2.5f)
            for (b in g.bursts) {
                val bx = (cos(b.angle) * b.speed * ease * spreadScale).toFloat()
                val by = (sin(b.angle) * b.speed * ease * spreadScale).toFloat()
                val alpha = (1.0 - burstProgress).toFloat() * (if (g.isHero) 1f else 0.8f) * g.maxAlpha
                if (alpha <= 0.01f) continue
                canvas.save()
                canvas.translate(bx, by)
                canvas.rotate(Math.toDegrees(b.rotSpeed * burstProgress).toFloat())
                drawParticleShape(canvas, when (b.type) { 0 -> 8; 1 -> 0; 2 -> 3; else -> 1 }, b.size * unitScale, color, alpha)
                canvas.restore()
            }
        }
        canvas.restore()
    }

    private fun drawTextFixedGeo(canvas: Canvas, geo: TextFixedGeoModel, scene: SonnetShotScene, time: Double) {
        if (time < geo.startTime) return
        val p = SonnetMath.segmentProgress(geo.startTime, geo.settleTime, time).toFloat()
        if (p <= 0f) return
        val seg = scene.segments.firstOrNull { it.textFixedGeo === geo } ?: return
        val w = geo.width
        val h = geo.height
        val alpha = geo.alpha * p
        val color = colorForRole(geo.colorRole)
        val strokeW = (geo.fontSize * 0.02f).coerceIn(1.5f, 6f)

        canvas.save()
        canvas.translate(seg.x, seg.y)
        canvas.rotate(Math.toDegrees(seg.placementRotation.toDouble()).toFloat() + Math.toDegrees(geo.rotation.toDouble()).toFloat())
        canvas.scale(0.86f + 0.14f * p, 0.86f + 0.14f * p)

        when (geo.variant) {
            2 -> {
                val r = min(w, h) * 0.46f
                linePaint.strokeWidth = 1.5f
                linePaint.color = withAlpha(color, alpha)
                canvas.drawCircle(0f, 0f, r, linePaint)
                val sec = secondaryColor
                linePaint.strokeWidth = 1f
                linePaint.color = withAlpha(sec, alpha * 0.72f)
                canvas.drawCircle(-w * 0.17f, 0f, r * 0.72f, linePaint)
                canvas.drawCircle(w * 0.17f, 0f, r * 0.72f, linePaint)
                linePaint.color = withAlpha(color, alpha * 0.64f)
                canvas.drawLine(-w * 0.62f, 0f, w * 0.62f, 0f, linePaint)
                canvas.drawLine(0f, -h * 0.62f, 0f, h * 0.62f, linePaint)
            }
            3 -> {
                val halfW = w * 0.46f
                val ar = min(w * 0.34f, h * 0.52f) * 0.72f
                for ((idx, dir) in listOf(-1f, 1f).withIndex()) {
                    val cx = dir * halfW * 0.42f
                    strokePath.reset()
                    strokePath.moveTo(cx - ar, h * 0.42f)
                    strokePath.lineTo(cx - ar, 0f)
                    strokePath.addArc(RectF(cx - ar, -ar, cx + ar, ar), 180f, 180f)
                    strokePath.lineTo(cx + ar, h * 0.42f)
                    linePaint.strokeWidth = 1.5f
                    linePaint.color = withAlpha(if (idx == 0) color else secondaryColor, alpha)
                    canvas.drawPath(strokePath, linePaint)
                    linePaint.strokeWidth = 1f
                    linePaint.color = withAlpha(color, alpha * 0.5f)
                    tempRectF.set(cx - ar * 0.66f, -ar * 0.66f, cx + ar * 0.66f, ar * 0.66f)
                    canvas.drawArc(tempRectF, 180f, 180f, false, linePaint)
                }
                linePaint.strokeWidth = 2f
                linePaint.color = withAlpha(color, alpha * 0.72f)
                canvas.drawLine(-halfW, h * 0.42f, halfW, h * 0.42f, linePaint)
            }
            4 -> {
                val heights = floatArrayOf(0.24f, 0.35f, 0.2f, 0.82f, 0.3f, 0.1f, 0.23f, 0.16f)
                val spacing = w / (heights.size + 1)
                heights.forEachIndexed { index, hr ->
                    val x = -w / 2 + spacing * (index + 1)
                    val baseline = h * (0.12f - index * 0.035f)
                    linePaint.strokeWidth = max(2f, h * 0.025f)
                    linePaint.color = withAlpha(colorForRole(if (index % 2 == 0) 1 else 2), alpha * 0.75f)
                    canvas.drawLine(x - spacing * 0.12f, baseline - h * hr * 0.5f, x + spacing * 0.12f, baseline + h * hr * 0.5f, linePaint)
                }
            }
            5 -> {
                for (i in 0 until 5) {
                    val x = -w * 0.34f + i * w * 0.17f
                    val topY = -h * (0.42f - i * 0.035f)
                    val elbowY = -h * (0.08f - i * 0.025f)
                    val bottomY = h * (0.35f + i * 0.035f)
                    linePaint.strokeWidth = max(2f, h * 0.022f)
                    linePaint.color = withAlpha(colorForRole(if (i % 2 == 0) 1 else 2), alpha * 0.75f)
                    strokePath.reset()
                    strokePath.moveTo(x - w * 0.16f, topY)
                    strokePath.lineTo(x, elbowY)
                    strokePath.lineTo(x - w * 0.015f, bottomY)
                    canvas.drawPath(strokePath, linePaint)
                }
            }
            6 -> {
                val r = w * 0.5f
                fillPaint.color = withAlpha(color, alpha * 0.18f)
                canvas.drawCircle(0f, 0f, r, fillPaint)
                linePaint.strokeWidth = 1.5f
                linePaint.color = withAlpha(color, alpha * 0.6f)
                val spacing = max(4f, w * 0.05f)
                var offset = -r
                while (offset < r) {
                    val lh = kotlin.math.sqrt(max(0f, r * r - offset * offset))
                    canvas.drawLine(offset + r * 0.4f, -lh + r * 0.4f, offset + r * 0.4f, lh + r * 0.4f, linePaint)
                    offset += spacing
                }
            }
            else -> {
                val fw = if (geo.variant == 1) w * 0.8f else w
                val fh = if (geo.variant == 1) h * 0.8f else h
                linePaint.strokeWidth = strokeW
                linePaint.color = withAlpha(color, alpha)
                canvas.drawRect(-fw / 2, -fh / 2, fw / 2, fh / 2, linePaint)
                linePaint.strokeWidth = 1f
                linePaint.color = withAlpha(color, alpha * 0.5f)
                canvas.drawRect(-fw * 0.6f, -fh * 0.6f, fw * 0.6f, fh * 0.6f, linePaint)
            }
        }
        canvas.restore()
    }

    private fun drawFrameDecor(canvas: Canvas, seg: SegmentSceneModel, fd: FrameDecorModel, time: Double, unitScale: Float) {
        if (time < fd.startTime || time > fd.endTime) return
        val raw = ((time - fd.startTime) / max(0.001, fd.endTime - fd.startTime)).coerceIn(0.0, 1.0)
        val eased = SonnetMath.easeExpoOut(raw)
        if (eased <= 0.0) return

        val hw = fd.halfW
        val hh = fd.halfH
        val gap = fd.cornerGap
        val pad = fd.pad
        val strokeW = (seg.fontSize * 0.03f).coerceIn(1.4f, 2.8f) * (unitScale.coerceIn(0.85f, 1.2f))
        val color = blendColor(primaryColor, secondaryColor, 0.3f)
        val colA = withAlpha(color, 0.85f)

        val cx = floatArrayOf(-hw, hw, hw, -hw)
        val cy = floatArrayOf(-hh, -hh, hh, hh)
        val sx = floatArrayOf(-1f, 1f, 1f, -1f)
        val sy = floatArrayOf(-1f, -1f, 1f, 1f)

        canvas.save()
        canvas.translate(seg.x, seg.y)
        canvas.rotate(Math.toDegrees(seg.placementRotation.toDouble()).toFloat())
        linePaint.strokeWidth = strokeW

        for (side in 0 until 4) {
            val sp = ((eased - side * 0.2) / 0.4).coerceIn(0.0, 1.0)
            if (sp <= 0) continue
            val fromX = cx[side]; val fromY = cy[side]
            val toX = cx[(side + 1) % 4]; val toY = cy[(side + 1) % 4]
            val insetX = if (toX == fromX) 0f else gap * (if (toX > fromX) 1f else -1f)
            val insetY = if (toY == fromY) 0f else gap * (if (toY > fromY) 1f else -1f)
            val sX = fromX + insetX; val sY = fromY + insetY
            val eX = toX - insetX; val eY = toY - insetY
            if (fd.variant != 3) {
                linePaint.color = colA
                canvas.drawLine(sX, sY, (sX + (eX - sX) * sp).toFloat(), (sY + (eY - sY) * sp).toFloat(), linePaint)
            } else {
                val sideLen = kotlin.math.hypot((eX - sX).toDouble(), (eY - sY).toDouble())
                if (sideLen >= 1) {
                    val ux = ((eX - sX) / sideLen).toFloat()
                    val uy = ((eY - sY) / sideLen).toFloat()
                    val dash = (seg.fontSize * 0.14f).coerceIn(5f, 8f)
                    val step = dash * 1.7f
                    val traced = sideLen * sp
                    linePaint.color = colA
                    var off = 0.0
                    while (off + dash <= traced + 0.001) {
                        canvas.drawLine((sX + ux * off).toFloat(), (sY + uy * off).toFloat(), (sX + ux * (off + dash)).toFloat(), (sY + uy * (off + dash)).toFloat(), linePaint)
                        off += step
                    }
                }
            }
        }

        fun ornamentProgress(e: Double, corner: Int) = SonnetMath.easeElasticOut(SonnetMath.clamp01((e - 0.35 - corner * 0.14) / 0.3))
        linePaint.color = withAlpha(color, 0.9f)
        when (fd.variant) {
            0 -> {
                val arm = (pad * 0.8f).coerceIn(5f, 12f)
                for (i in 0..3) {
                    val op = ornamentProgress(eased, i)
                    if (op <= 0.02) continue
                    val ix = cx[i] + sx[i] * 3f; val iy = cy[i] + sy[i] * 3f
                    strokePath.reset()
                    strokePath.moveTo((ix + sx[i] * arm * op).toFloat(), iy)
                    strokePath.lineTo(ix, iy)
                    strokePath.lineTo(ix, (iy + sy[i] * arm * op).toFloat())
                    canvas.drawPath(strokePath, linePaint)
                }
            }
            1 -> {
                val radius = (pad * 0.55f).coerceIn(4f, 9f)
                for (i in 0..3) {
                    val op = ornamentProgress(eased, i)
                    if (op <= 0.02) continue
                    val petal = radius * 0.44f * op.toFloat()
                    val r = radius
                    fillPaint.color = withAlpha(color, 0.8f)
                    canvas.drawCircle(cx[i] - r, cy[i], petal, fillPaint)
                    canvas.drawCircle(cx[i] + r, cy[i], petal, fillPaint)
                    canvas.drawCircle(cx[i], cy[i] - r, petal, fillPaint)
                    canvas.drawCircle(cx[i], cy[i] + r, petal, fillPaint)
                    fillPaint.color = withAlpha(Color.WHITE, 0.5f)
                    canvas.drawCircle(cx[i], cy[i], r * 0.3f * op.toFloat(), fillPaint)
                }
            }
            2 -> {
                val arm = pad.coerceIn(6f, 14f)
                linePaint.strokeWidth = strokeW * 1.4f
                linePaint.color = withAlpha(color, 0.9f)
                for (i in 0..3) {
                    val op = ornamentProgress(eased, i)
                    if (op <= 0.02) continue
                    val ix = cx[i] + sx[i] * 2.5f; val iy = cy[i] + sy[i] * 2.5f
                    strokePath.reset()
                    strokePath.moveTo((ix + sx[i] * arm * op).toFloat(), iy)
                    strokePath.lineTo(ix, iy)
                    strokePath.lineTo(ix, (iy + sy[i] * arm * op).toFloat())
                    canvas.drawPath(strokePath, linePaint)
                }
                linePaint.strokeWidth = strokeW
                for (side in 0..3) {
                    val op = ornamentProgress(eased, side)
                    if (op <= 0.02) continue
                    val size = (pad * 0.45f).coerceIn(3.5f, 7f) * op.toFloat()
                    val mx = (cx[side] + cx[(side + 1) % 4]) / 2
                    val my = (cy[side] + cy[(side + 1) % 4]) / 2
                    fillPath.reset()
                    fillPath.moveTo(mx, my - size); fillPath.lineTo(mx + size, my)
                    fillPath.lineTo(mx, my + size); fillPath.lineTo(mx - size, my); fillPath.close()
                    fillPaint.color = colA
                    canvas.drawPath(fillPath, fillPaint)
                }
            }
            else -> {
                val size = (pad * 0.6f).coerceIn(4f, 9f)
                val diag = 0.70710678f
                for (i in 0..3) {
                    val op = ornamentProgress(eased, i)
                    if (op <= 0.02) continue
                    val ox = sx[i] * diag
                    val oy = sy[i] * diag
                    val perpX = sx[i] * diag
                    val perpY = -sy[i] * diag
                    val dist = (2f + size * op).toFloat()
                    val tipX = cx[i] + ox * dist
                    val tipY = cy[i] + oy * dist
                    val baseX = cx[i] + ox * 2f
                    val baseY = cy[i] + oy * 2f
                    val half = (size * 0.7 * op).toFloat()
                    fillPath.reset()
                    fillPath.moveTo(tipX, tipY)
                    fillPath.lineTo(baseX + perpX * half, baseY + perpY * half)
                    fillPath.lineTo(baseX - perpX * half, baseY - perpY * half)
                    fillPath.close()
                    fillPaint.color = withAlpha(color, 0.85f)
                    canvas.drawPath(fillPath, fillPaint)
                    fillPaint.color = colA
                    canvas.drawCircle(cx[i], cy[i], strokeW, fillPaint)
                }
            }
        }
        canvas.restore()
    }

    private fun drawSegmentGlyphs(
        canvas: Canvas, seg: SegmentSceneModel, scene: SonnetShotScene,
        time: Double, cam: SonnetMath.ShotMotionFrame,
        pop: SonnetMath.CuePop, unitScale: Float, parallaxScale: Float, isDecoration: Boolean
    ) {
        val isTypeImpact = scene.shot.kind == SonnetMath.ShotKind.TYPE_IMPACT
        val caCyan = caCyanPaint
        val caRed = caRedPaint

        for (g in seg.glyphs) {
            if (time < g.startTime) continue
            val p = SonnetMath.segmentProgress(g.startTime, g.settleTime, time).toFloat()
            val offset = 1f - p
            val coreAlpha = (0.16f + p * 0.84f) * (if (isDecoration) 0.42f else 1f)
            if (coreAlpha <= 0.005f) continue

            val scale = if (!isDecoration && (seg.role == SonnetRole.HERO || seg.role == SonnetRole.SEMI_HERO) && isTypeImpact) {
                0.52f + p * 0.48f
            } else 0.86f + p * 0.14f

            val depthScale = 1f + g.zDepth * 0.45f
            val parallaxX = (cam.x * width * g.zDepth * 2.5 * parallaxScale).toFloat()
            val parallaxY = (cam.y * height * g.zDepth * 2.5 * parallaxScale).toFloat()
            val x = g.baseX + g.enterX * offset + parallaxX
            val y = g.baseY + g.enterY * offset + parallaxY
            val rotDeg = Math.toDegrees((g.rotation + g.entryRotation * offset).toDouble()).toFloat()

            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(rotDeg)
            val s = scale * depthScale
            canvas.scale(s, s)

            if (!isDecoration && seg.role == SonnetRole.SEMI_HERO && g.startTime > Double.NEGATIVE_INFINITY) {
                val gp = ((time - g.startTime) / seg.ghostDuration).coerceIn(0.0, 1.0)
                if (gp > 0.0 && gp < 1.0) {
                    val envelope = (if (gp <= 0.2) gp / 0.2 else ((1.0 - (gp - 0.2) / 0.8).pow(2))).toFloat()
                    val spread = ((1.0 - (1.0 - gp).pow(3)) * g.fontSize * 0.85).toFloat()
                    val glowColor = accentColor
                    strokeTextPaint.typeface = typefaceFor(g.weight)
                    strokeTextPaint.textSize = g.fontSize
                    strokeTextPaint.strokeWidth = (g.fontSize * 0.006f).coerceIn(1.2f, 6f)
                    for (spec in listOf(1f to 0.3f, 1.7f to 0.16f)) {
                        val factor = spec.first
                        val ab = spec.second
                        strokeTextPaint.color = withAlpha(glowColor, (envelope * ab * coreAlpha * 2.5f).coerceIn(0f, 1f))
                        val dirX = seg.ghostNormalX * seg.ghostSide * factor * spread
                        val dirY = seg.ghostNormalY * seg.ghostSide * factor * spread
                        canvas.drawText(g.char, dirX, -(strokeTextPaint.ascent() + strokeTextPaint.descent()) * 0.5f + dirY, strokeTextPaint)
                    }
                }
            }

            if (!isDecoration) {
                val merge = SonnetMath.easeInOut(p.toDouble())
                val curOff = (g.caOffset * (1.0 - merge * 0.8)).toFloat()
                if (curOff > 0.3f) {
                    caCyan.typeface = typefaceFor(g.weight)
                    caRed.typeface = typefaceFor(g.weight)
                    caCyan.textSize = g.fontSize
                    caRed.textSize = g.fontSize
                    val caAlpha = (coreAlpha * (if (seg.role == SonnetRole.HERO || seg.role == SonnetRole.SEMI_HERO) 0.75f else 0.45f)).coerceIn(0f, 1f)
                    caCyan.color = withAlpha(Color.rgb(0, 255, 255), caAlpha)
                    caRed.color = withAlpha(Color.rgb(255, 0, 68), caAlpha)
                    val baseline = -(caCyan.ascent() + caCyan.descent()) * 0.5f
                    canvas.drawText(g.char, -curOff, baseline + curOff * 0.5f, caCyan)
                    canvas.drawText(g.char, curOff, baseline - curOff * 0.5f, caRed)
                }
            }

            if (isDecoration) {
                strokeTextPaint.typeface = tfLight
                strokeTextPaint.textSize = g.fontSize
                strokeTextPaint.strokeWidth = (g.fontSize * 0.006f).coerceIn(1.5f, 8f)
                strokeTextPaint.color = withAlpha(accentColor, coreAlpha)
                canvas.drawText(g.char, 0f, -(strokeTextPaint.ascent() + strokeTextPaint.descent()) * 0.5f, strokeTextPaint)
            } else {
                textPaint.style = Paint.Style.FILL
                textPaint.typeface = typefaceFor(g.weight)
                textPaint.textSize = g.fontSize
                if (seg.role == SonnetRole.HERO) {
                    textPaint.setShadowLayer(g.fontSize * 0.12f, 0f, 0f, withAlpha(primaryColor, 0.5f * coreAlpha))
                }
                textPaint.color = withAlpha(primaryColor, coreAlpha)
                canvas.drawText(g.char, 0f, -(textPaint.ascent() + textPaint.descent()) * 0.5f, textPaint)
                if (seg.role == SonnetRole.HERO) textPaint.setShadowLayer(0f, 0f, 0f, 0)
            }
            canvas.restore()
        }
    }

    private fun drawStaff(canvas: Canvas, seg: SegmentSceneModel, time: Double, viewW: Float, unitScale: Float) {
        val startTime = seg.segment.startTime
        val p = SonnetMath.segmentProgress(startTime, startTime + 0.5, time).toFloat()
        if (time < startTime || p <= 0.01f) return
        val alpha = 0.16f + p * 0.84f

        val staffWidth = max(300f, viewW * 0.6f)
        val lineSpacing = seg.baseFontSize * 0.25f
        val totalHeight = lineSpacing * 4
        val halfW = staffWidth / 2
        val halfH = totalHeight / 2
        val playableWidth = staffWidth * 0.92f
        val beatWidth = playableWidth / laFoliaTotalBeats.toFloat()

        canvas.save()
        canvas.translate(seg.x, seg.y)
        canvas.rotate(Math.toDegrees(seg.placementRotation.toDouble()).toFloat())
        canvas.scale(0.86f + 0.14f * p, 0.86f + 0.14f * p)

        linePaint.strokeWidth = 2f * unitScale
        linePaint.color = withAlpha(primaryColor, 0.3f * alpha)
        for (i in 0 until 5) {
            val y = -halfH + i * lineSpacing
            canvas.drawLine(-halfW, y, halfW, y, linePaint)
        }
        linePaint.strokeWidth = unitScale
        linePaint.color = withAlpha(primaryColor, 0.16f * alpha)
        for (bar in 1 until 8) {
            val x = -playableWidth / 2 + beatWidth * bar * 3
            canvas.drawLine(x, -halfH, x, halfH, linePaint)
        }
        linePaint.strokeWidth = 4f * unitScale
        linePaint.color = withAlpha(primaryColor, 0.5f * alpha)
        canvas.drawLine(-halfW + 10, -halfH, -halfW + 10, halfH, linePaint)
        linePaint.strokeWidth = 2f * unitScale
        canvas.drawLine(halfW - 10, -halfH, halfW - 10, halfH, linePaint)
        linePaint.strokeWidth = 5f * unitScale
        canvas.drawLine(halfW - 4, -halfH, halfW - 4, halfH, linePaint)

        val cycleElapsed = ((time - seg.segment.startTime) % laFoliaCycleSeconds + laFoliaCycleSeconds) % laFoliaCycleSeconds
        val beatPosition = (cycleElapsed / laFoliaCycleSeconds * laFoliaTotalBeats).toFloat()
        val cursorX = -playableWidth / 2 + beatWidth * beatPosition
        linePaint.strokeWidth = 1.5f * unitScale
        linePaint.color = withAlpha(accentColor, 0.34f * alpha)
        canvas.drawLine(cursorX, -halfH - lineSpacing * 0.8f, cursorX, halfH + lineSpacing * 0.8f, linePaint)

        var beatCursor = 0.0
        for (i in laFoliaSteps.indices) {
            val noteStart = beatCursor
            val noteBeats = laFoliaBeats[i]
            beatCursor += noteBeats
            val isActive = beatPosition >= noteStart && beatPosition < noteStart + noteBeats
            val pulse = if (isActive) ((sin(cycleElapsed * PI * 5 + i * 0.4) + 1.0) * 0.5).toFloat() else 0f
            val noteScale = if (isActive) 1f + pulse * 0.12f else 1f
            val rx = lineSpacing * 0.42f * noteScale
            val ry = lineSpacing * 0.29f * noteScale
            val x = -playableWidth / 2 + beatWidth * (noteStart.toFloat() + noteBeats.toFloat() * 0.5f)
            val y = halfH - laFoliaSteps[i] * lineSpacing * 0.5f
            val na = (if (isActive) 0.78 + pulse * 0.16 else 0.28 + (i % 3) * 0.03) * alpha
            fillPaint.color = withAlpha(accentColor, na.toFloat())
            tempRectF.set(x - rx, y - ry, x + rx, y + ry)
            canvas.drawOval(tempRectF, fillPaint)
            val stemDown = laFoliaSteps[i] >= 6
            val stemX = x + (if (stemDown) -rx else rx)
            val stemEndY = y + (if (stemDown) lineSpacing * 3.1f else -lineSpacing * 3.1f)
            linePaint.strokeWidth = 1.6f * unitScale
            linePaint.color = withAlpha(primaryColor, (min(0.9, na + 0.08)).toFloat())
            canvas.drawLine(stemX, y, stemX, stemEndY, linePaint)

            if (noteBeats <= 0.5) {
                val dir = if (stemDown) -1f else 1f
                strokePath.reset()
                strokePath.moveTo(stemX, stemEndY)
                strokePath.quadTo(stemX + lineSpacing * 1.1f, stemEndY + lineSpacing * 0.55f * dir, stemX + lineSpacing * 0.1f, stemEndY + lineSpacing * dir)
                canvas.drawPath(strokePath, linePaint)
            }
            if (laFoliaSharp[i]) {
                val sx = x - rx * 2.3f
                val sh = lineSpacing * 1.15f
                linePaint.strokeWidth = 1.2f * unitScale
                canvas.drawLine(sx - lineSpacing * 0.16f, y - sh * 0.5f, sx - lineSpacing * 0.16f, y + sh * 0.5f, linePaint)
                canvas.drawLine(sx + lineSpacing * 0.16f, y - sh * 0.5f, sx + lineSpacing * 0.16f, y + sh * 0.5f, linePaint)
                canvas.drawLine(sx - lineSpacing * 0.34f, y - sh * 0.12f, sx + lineSpacing * 0.34f, y - sh * 0.28f, linePaint)
                canvas.drawLine(sx - lineSpacing * 0.34f, y + sh * 0.28f, sx + lineSpacing * 0.34f, y + sh * 0.12f, linePaint)
            }
        }
        canvas.restore()
    }

    private fun drawGlitchBlit(canvas: Canvas, amount: Double, seed: Double, alpha: Float, w: Float, topOffset: Float) {
        val bmp = glitchBitmap ?: return
        val h = bmp.height.toFloat()
        val bandPaint = bitmapPaint
        for (f in 0 until 58) {
            val localY0 = (h * f / 58f)
            val localY1 = (h * (f + 1) / 58f)
            val coarseBand = ((localY0 / (h / 14f)).toInt()).coerceIn(0, 13)
            val (shift, bright) = SonnetMath.glitchBandShift(coarseBand, f, amount, seed, w)
            val iy0 = localY0.toInt().coerceIn(0, bmp.height - 1)
            val iy1 = localY1.toInt().coerceIn(iy0 + 1, bmp.height)
            srcRect.set(0, iy0, w.toInt(), iy1)
            val y0 = topOffset + localY0
            val y1 = topOffset + localY1
            dstRectF.set(shift, y0 - 0.8f, shift + w, y1 + 0.8f)
            bandPaint.alpha = (alpha * 255f).toInt()
            bandPaint.colorFilter = when {
                bright > 1.02f -> {
                    val a = ((bright - 1f) * 200f).toInt().coerceIn(0, 80)
                    LightingColorFilter(0xFFFFFF, (a shl 16) or (a shl 8) or a)
                }
                bright < 0.98f -> {
                    val m = (bright * 255f).toInt().coerceIn(0, 255)
                    LightingColorFilter((m shl 16) or (m shl 8) or m, 0)
                }
                else -> null
            }
            canvas.drawBitmap(bmp, srcRect, dstRectF, bandPaint)
        }
        bandPaint.colorFilter = null
        bandPaint.alpha = 255
        // A couple of crisp white glitch hairlines sell the cut.
        fillPaint.color = withAlpha(Color.WHITE, (amount * 0.18).toFloat().coerceIn(0f, 0.2f) * alpha)
        for (i in 0 until 5) {
            val y = topOffset + ((sin(seed * 13.7 + i * 7.3) * 0.5 + 0.5) * h).toFloat()
            canvas.drawRect(0f, y, w, y + 2f * (w / 1080f), fillPaint)
        }
    }

    private fun drawCredits(canvas: Canvas, time: Double, credits: CreditsFrame, unitScale: Float) {
        if (credits.posterAlpha <= 0.005f) return
        val w = width.toFloat()
        val h = lyricLayoutHeight()
        val layout = creditsTitleLayout ?: return
        val left = creditsLeft
        val right = creditsRight

        canvas.save()
        canvas.translate(w / 2, h / 2 + credits.posterOffsetY * h)
        canvas.scale(credits.posterScale, credits.posterScale)
        canvas.translate(-w / 2, -h / 2)

        val alpha = credits.posterAlpha
        fillPaint.color = withAlpha(accentColor, 0.95f * alpha)
        canvas.drawRect(left, h * 0.155f, left + max(42f, w * 0.075f), h * 0.155f + 5f * unitScale, fillPaint)
        fillPaint.color = withAlpha(primaryColor, 0.22f * alpha)
        canvas.drawRect(left, h * 0.155f, left + 2f, h * 0.725f, fillPaint)
        fillPaint.color = withAlpha(secondaryColor, 0.32f * alpha)
        canvas.drawRect(w - right - 8f, h * 0.225f, w - right, h * 0.565f, fillPaint)
        linePaint.strokeWidth = unitScale
        linePaint.color = withAlpha(primaryColor, 0.36f * alpha)
        canvas.drawLine(left, h * 0.79f, w - right, h * 0.79f, linePaint)

        if (songArtist.isNotEmpty()) {
            textPaint.style = Paint.Style.FILL
            textPaint.typeface = tfBold
            textPaint.textSize = creditsArtistSize
            textPaint.letterSpacing = 0.18f
            textPaint.color = withAlpha(accentColor, alpha)
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(songArtist.uppercase(Locale.getDefault()), left + 20, h * 0.205f + creditsArtistSize, textPaint)
            textPaint.letterSpacing = 0f
        }

        canvas.save()
        canvas.translate(left + 16, creditsTitleTopY)
        val layerCount = if (alpha < 0.99f) {
            layerPaint.alpha = (alpha * 255f).toInt()
            canvas.saveLayer(0f, 0f, layout.width.toFloat(), layout.height.toFloat(), layerPaint)
        } else canvas.save()
        layout.draw(canvas)
        canvas.restoreToCount(layerCount)
        canvas.restore()

        val footer = if (songAlbum.isNotEmpty()) "— $songAlbum" else "SONNET · KINETIC LYRICS"
        textPaint.typeface = tfLight
        textPaint.textSize = creditsAlbumSize
        textPaint.letterSpacing = 0.1f
        textPaint.color = withAlpha(secondaryColor, alpha)
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(footer, left + 18, h * 0.825f + creditsAlbumSize, textPaint)
        textPaint.letterSpacing = 0f
        textPaint.textAlign = Paint.Align.CENTER

        canvas.restore()
    }

    @androidx.annotation.RequiresApi(31)
    private fun setBlurOnView(radius: Float) {
        if (radius > 0f) setRenderEffect(android.graphics.RenderEffect.createBlurEffect(radius, radius, android.graphics.Shader.TileMode.CLAMP))
        else setRenderEffect(null)
    }

    private fun applyGpuBlurSafely(radiusPx: Float) {
        if (Build.VERSION.SDK_INT < 31) return
        val quantized = if (radiusPx <= 0.2f) 0f else (kotlin.math.round(radiusPx * 2f) / 2f)
        if (abs(quantized - lastAppliedBlurPx) < 0.25f && (quantized == 0f) == (lastAppliedBlurPx == 0f)) return
        lastAppliedBlurPx = quantized
        setBlurOnView(quantized)
    }

    private fun clearGpuBlurSafely() {
        if (Build.VERSION.SDK_INT < 31) return
        if (lastAppliedBlurPx != 0f) {
            lastAppliedBlurPx = 0f
            setBlurOnView(0f)
        }
    }
}
