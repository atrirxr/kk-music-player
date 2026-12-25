/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/ (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android Canvas + AGSL for kk player; 核心精简版绘光歌词 PV 的入口 View。
 * 与 SonnetLyricsView 同一套接口：setScene / updatePlayback / onActiveLineChanged / captionFallbackOriginal。
 */

package com.ran.kk_music_player.ui.lumiere

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 绘光歌词 PV：光场（体积光 × 烟雾）、浮尘、歌词窗口与前景散景。
 * 每帧只由播放时间决定（不做逐帧积分），所以暂停、拖进度、重建得到的画面一致。
 */
class LumiereLyricsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onActiveLineChanged: ((String?) -> Unit)? = null
    var captionFallbackOriginal: Boolean = false

    /** 顶部被标题栏遮住的高度（逻辑像素）：文字区从这里往下算；变化后需要重建场景。 */
    var topMaskHeightPx: Float = 0f

    /** 歌词坐标系在全幅 View 内的顶偏移（状态栏底边）；View 本身全幅透明，光场不受此裁剪。 */
    var stageTopPx: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** 歌词舞台在全幅 View 内的底边（底部控制区上方）；文字/字号仍按该舞台高度布局。 */
    var stageBottomPx: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private fun resolvedStageTop(): Float = stageTopPx.coerceIn(0f, height.toFloat())

    /** 歌词舞台底边（相对 View 顶部的像素坐标）。 */
    fun lyricStageBottom(): Float {
        val top = resolvedStageTop()
        return if (stageBottomPx > top + 1f) stageBottomPx.coerceAtMost(height.toFloat()) else height.toFloat()
    }

    fun lyricStageHeight(): Float = (lyricStageBottom() - resolvedStageTop()).coerceAtLeast(1f)

    private var scene: LumiereScene? = null
    private var accentColor: Int = DEFAULT_ACCENT
    private var lastCaption: String? = null

    private var anchorPositionSec = 0.0
    private var anchorElapsedMs = SystemClock.elapsedRealtime()
    private var isPlaying = false
    private var frameLoopRunning = false

    private val lightField = LumiereLightField()
    private val spritePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val flashPaint = Paint()

    private val dotBitmap by lazy { radialBitmap(48, floatArrayOf(0f, 0.35f, 1f), floatArrayOf(1f, 0.55f, 0f)) }
    private val haloBitmap by lazy { radialBitmap(64, floatArrayOf(0f, 0.4f, 1f), floatArrayOf(1f, 0.32f, 0f)) }
    private val spotBitmap by lazy { radialBitmap(64, floatArrayOf(0f, 0.5f, 1f), floatArrayOf(1f, 0.4f, 0f)) }
    private val bokehBitmap by lazy { radialBitmap(64, floatArrayOf(0f, 0.72f, 1f), floatArrayOf(0.85f, 0.7f, 0f)) }
    private val starBitmap by lazy { buildStarBitmap() }

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) {
                frameLoopRunning = false
                return
            }
            invalidate()
            if (isPlaying && windowVisibility == VISIBLE) postOnAnimation(this) else frameLoopRunning = false
        }
    }

    fun setScene(scene: LumiereScene?, title: String, artist: String, album: String?, accent: Int? = null) {
        this.scene = scene
        if (accent != null) accentColor = accent
        lastCaption = null
        invalidate()
    }

    fun setAccentColor(color: Int) {
        if (accentColor == color) return
        accentColor = color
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

    private fun startLoop() {
        if (!frameLoopRunning) {
            frameLoopRunning = true
            postOnAnimation(frameRunnable)
        }
    }

    private fun currentTimeSec(): Double =
        if (isPlaying) anchorPositionSec + (SystemClock.elapsedRealtime() - anchorElapsedMs) / 1000.0 else anchorPositionSec

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(frameRunnable)
        frameLoopRunning = false
        lightField.release()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && isPlaying) startLoop()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val palette = resolvePalette(accentColor)
        // 无独立背景：不铺任何底色/压暗层，底层直接透出播放页共享的 bgAlbumArt + bgScrim。
        // 光场以 SCREEN 混合叠加上去，零光强区域对背景零改动。
        val stageTop = resolvedStageTop()
        val stageH = lyricStageHeight()

        val scene = this.scene ?: return
        val time = currentTimeSec()
        val program = scene.program
        if (program.shots.isEmpty()) return

        val caption = program.activeTranslationAt(time, captionFallbackOriginal)
        if (caption != lastCaption) {
            lastCaption = caption
            onActiveLineChanged?.invoke(caption)
        }

        // 段落转场包络：熄灯 / 闪白 / 拉焦（整首歌是一个场景单元，转场作用在整体亮度与缩放上）。
        val paragraphIndex = program.paragraphIndexAt(time)
        val envelope = resolveEnvelope(program, paragraphIndex, time)
        val enter = LumiereLight.smooth(time / 0.8)
        val intensity = enter * envelope.intensity

        val shots = program.shots
        val index = program.shotIndexAt(time)
        val sinceShot = time - shots[index].startTime
        val handoff = if (index > 0) LumiereLight.smooth(sinceShot / LumiereSceneBuilder.HANDOFF) else 1.0
        val glareK = if (index > 0) LumiereTiming.easeInOutCubic(sinceShot / LumiereSceneBuilder.GLARE_MOVE) else 1.0

        val currentRig = scene.rigs.getOrNull(index) ?: scene.lead.light(scene.aspect)
        var beams = LumiereLight.resolveBeams(
            currentRig, time, scene.aspect,
            intensity = intensity * handoff, bass = 0.0, color = palette.light, local = sinceShot
        )
        var rig = currentRig
        if (handoff < 1.0 && index > 0) {
            val previousRig = scene.rigs.getOrNull(index - 1) ?: currentRig
            val previous = LumiereLight.resolveBeams(
                previousRig, time, scene.aspect,
                intensity = intensity * (1.0 - handoff), bass = 0.0, color = palette.light,
                local = time - shots[index - 1].startTime
            )
            beams = (beams + previous).sortedByDescending { it.intensity }.take(LumiereLight.MAX_BEAMS)
        }
        if ((handoff < 1.0 || glareK < 1.0) && index > 0) {
            val previousRig = scene.rigs.getOrNull(index - 1) ?: currentRig
            rig = LumiereLight.blendRig(previousRig, currentRig, handoff, glareK)
        }

        // 运镜：缓慢推近 + 平移，再叠持续的手持感浮动。
        val camera = resolveCamera(scene, time, envelope.scale)

        // 切到歌词舞台坐标系（顶 = stageTop，高 = stageH），文字、浮尘、运镜均在其中；
        // 光场矩形则按当前可见裁剪范围外扩绘制，超出舞台的部分仍用同一公式连续求值，不产生任何硬边。
        canvas.save()
        canvas.translate(0f, stageTop)
        canvas.save()
        canvas.translate(camera.x, camera.y)
        canvas.rotate(Math.toDegrees(camera.rotation).toFloat())
        canvas.scale(camera.scale, camera.scale)
        canvas.translate(-camera.pivotX, -camera.pivotY)

        val clip = Rect()
        canvas.getClipBounds(clip)
        val lightDest = RectF(
            clip.left - 16f, clip.top - 16f,
            clip.right + 16f, clip.bottom + 16f
        )
        lightField.draw(
            canvas, w, stageH, lightDest,
            LightFieldFrame(
                beams = beams,
                rig = rig,
                time = time,
                fogScale = 1.0,
                color = palette.light,
                glareScale = intensity,
                octaves = 5,
                textRegion = scene.lead.region
            )
        )

        drawMotes(canvas, scene.motes, scene.lead.motes, time, beams, scene, palette.light.toColorInt(), intensity, dotBitmap)
        scene.window.draw(
            canvas = canvas,
            time = time,
            beams = beams,
            litColor = palette.lit,
            unlitColor = palette.unlit,
            unlitAlpha = UNLIT_OPACITY,
            intensity = LumiereLight.smooth(time / 0.6) * envelope.intensity,
            halo = haloBitmap,
            star = starBitmap,
            spot = spotBitmap
        )
        scene.lead.front?.let { spec ->
            drawMotes(canvas, scene.frontMotes, spec, time, beams, scene, palette.light.toColorInt(), envelope.intensity, bokehBitmap)
        }
        canvas.restore()
        canvas.restore()

        if (envelope.flash > 0.002) {
            flashPaint.color = Color.argb((LumiereLight.clamp01(envelope.flash) * 255.0 + 0.5).toInt(), 255, 255, 255)
            canvas.drawRect(0f, 0f, w, h, flashPaint)
        }
    }

    private fun drawMotes(
        canvas: Canvas,
        motes: List<Mote>,
        spec: MotesSpec,
        time: Double,
        beams: List<ResolvedBeam>,
        scene: LumiereScene,
        color: Int,
        intensity: Double,
        bitmap: Bitmap
    ) {
        if (intensity <= 0.003) return
        val height = scene.height.toFloat()
        spritePaint.colorFilter = android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN)
        val source = Rect(0, 0, bitmap.width, bitmap.height)
        val target = RectF()
        for (mote in motes) {
            val (x, y, alpha) = LumiereMotes.state(mote, spec, time, beams, scene.aspect)
            val a = min(1.0, alpha * intensity)
            if (a <= 0.004) continue
            val size = (mote.size * height).toFloat()
            val cx = (x * height).toFloat()
            val cy = (y * height).toFloat()
            target.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
            spritePaint.alpha = (a * 255.0 + 0.5).toInt()
            canvas.drawBitmap(bitmap, source, target, spritePaint)
        }
    }

    private data class Palette(val light: Rgb, val lit: Rgb, val unlit: Rgb)

    /**
     * 光色与字色。themeMix（「主题色占比」）为 0 时是香槟金光（里面掺 18% 强调色）；
     * 越高越跟随主题：光色 → 强调色，点亮的字 → 主色，未唱的字 → 次色。
     */
    private fun resolvePalette(accent: Int): Palette {
        val accentRgb = Rgb(
            Color.red(accent) / 255.0,
            Color.green(accent) / 255.0,
            Color.blue(accent) / 255.0
        )
        fun glowOf(rgb: Rgb, fallback: Rgb): Rgb = if (rgb.peak < 0.04) fallback else rgb.scale(1.0 / rgb.peak)
        var light = CHAMPAGNE.mix(accentRgb, 0.18).mix(glowOf(accentRgb, CHAMPAGNE), THEME_COLOR_MIX)
        light = light.scale(1.0 / max(light.peak, 1e-3))
        val warmLit = light.mix(WHITE_RGB, 0.2)
        val primary = glowOf(WHITE_RGB, warmLit)
        return Palette(
            light = light,
            lit = warmLit.mix(primary.mix(WHITE_RGB, 0.2), THEME_COLOR_MIX),
            unlit = light.mix(UNLIT_COOL, 0.55).mix(WHITE_RGB.mix(UNLIT_COOL, 0.35), THEME_COLOR_MIX)
        )
    }

    private fun resolveEnvelope(program: LumiereProgram, paragraphIndex: Int, time: Double): LumiereTransitions.Envelope {
        val previous = program.paragraphs.getOrNull(paragraphIndex - 1)?.transitionOut
        if (previous != null && time > previous.endTime) {
            return LumiereTransitions.envelope(previous, time)
        }
        val current = program.paragraphs.getOrNull(paragraphIndex)?.transitionOut
        if (current != null && time >= current.startTime) {
            return LumiereTransitions.envelope(current, time)
        }
        return LumiereTransitions.Envelope(1.0, 0.0, 1.0)
    }

    private data class CameraFrame(val x: Float, val y: Float, val pivotX: Float, val pivotY: Float, val scale: Float, val rotation: Double)

    /** 运镜：每个段落推一次、下一段拉回来（段落边界处速度为 0），再叠持续的手持感浮动。 */
    private fun resolveCamera(scene: LumiereScene, time: Double, extraScale: Double): CameraFrame {
        val camera = scene.lead.camera
        val sections = scene.program.paragraphs
        var progress: Double
        if (sections.isEmpty()) {
            progress = eased(time, 0.0, max(scene.program.duration, 1.0))
        } else {
            var index = 0
            for (i in sections.indices) if (sections[i].startTime <= time) index = i
            val section = sections[index]
            val value = eased(time, section.startTime, section.endTime)
            progress = if (index % 2 == 0) value else 1.0 - value
        }
        val width = scene.width.toFloat()
        val height = scene.height.toFloat()
        val floatX = (sin(time * 0.21 + 0.4) * 0.6 + sin(time * 0.53 + 1.9) * 0.4) * 0.006
        val floatY = (cos(time * 0.17 + 1.1) * 0.6 + sin(time * 0.47 + 0.3) * 0.4) * 0.006
        return CameraFrame(
            x = width / 2f + ((camera.driftX * progress + floatX) * width).toFloat(),
            y = height / 2f + ((camera.driftY * progress + floatY) * height).toFloat(),
            pivotX = width / 2f,
            pivotY = height / 2f,
            scale = ((1.0 + camera.push * progress) * (1.0 + 0.008 * sin(time * 0.31 + 0.7)) * extraScale).toFloat(),
            rotation = 0.004 * sin(time * 0.13 + 2.1)
        )
    }

    private fun eased(time: Double, start: Double, end: Double): Double {
        val linear = LumiereLight.clamp01((time - start) / max(end - start, 0.001))
        return (1.0 - cos(linear * Math.PI)) / 2.0
    }

    // -----------------------------------------------------------------------------------------
    // 程序化贴图（light/sprites.ts）

    private fun radialBitmap(size: Int, positions: FloatArray, alphas: FloatArray): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val colors = IntArray(alphas.size) { Color.argb((alphas[it] * 255).toInt(), 255, 255, 255) }
        paint.shader = RadialGradient(
            size / 2f, size / 2f, size / 2f,
            colors, positions, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        return bitmap
    }

    /** 四芒星：横向与纵向两道细芒 + 中心亮点。 */
    private fun buildStarBitmap(): Bitmap {
        val size = 96
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val center = size / 2f
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center, center, size * 0.22f,
                intArrayOf(Color.argb(255, 255, 255, 255), Color.argb(90, 255, 255, 255), Color.argb(0, 255, 255, 255)),
                floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(center, center, size * 0.22f, core)
        // 两道细芒：各画一条两端渐隐的细长椭圆。
        paint.shader = RadialGradient(
            center, center, center,
            intArrayOf(Color.argb(255, 255, 255, 255), Color.argb(120, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
        )
        canvas.save()
        canvas.translate(center, center)
        canvas.scale(1f, 0.045f)
        canvas.translate(-center, -center)
        canvas.drawCircle(center, center, center, paint)
        canvas.restore()
        canvas.save()
        canvas.translate(center, center)
        canvas.scale(0.045f, 1f)
        canvas.translate(-center, -center)
        canvas.drawCircle(center, center, center, paint)
        canvas.restore()
        return bitmap
    }

    companion object {
        private const val DEFAULT_ACCENT = 0xFF7CF6D2.toInt()

        /** 未唱字的不透明度（DEFAULT_LUMIERE_SCENE_TUNING.unlitOpacity）。 */
        private const val UNLIT_OPACITY = 0.22

        /** 主题色占比（DEFAULT_LUMIERE_SCENE_TUNING.themeColorMix）。 */
        private const val THEME_COLOR_MIX = 0.3

        /** 绘光的字体：中等字重。 */
        val TYPEFACE: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
}
