/*
 * Adapted from meetube / MeeTube (https://github.com/yashoncode/meetube).
 * Copyright (C) 2026-present yashoncode.
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/meetube-GPL-3.0.txt.
 *
 * Kotlin/Android port and modifications for kk player's liquid-glass navigation,
 * controls, idle folding, scroll hiding and snow background.
 */

package com.ran.kk_music_player.ui.glass

import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import java.util.Random
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** 纯计算部分，便于 JVM 单测覆盖密度/尺寸缩放与雪花分层曲线。 */
object SnowFieldMath {
    const val SPRITE_DP = 10f
    const val BASE_COUNT = 40

    fun particleCount(widthDp: Float, heightDp: Float): Int {
        if (widthDp <= 0f || heightDp <= 0f) return 0
        val screens = widthDp * heightDp / (400f * 850f)
        return (BASE_COUNT * screens.coerceIn(0.6f, 2f)).roundToInt()
    }

    /** 三层景深：远景柔和霜点 (d<0.4)，中景六角星，近景枝晶 (d>=0.75)。 */
    fun radiusPx(d: Float, dp: Float): Float = (
        if (d < 0.4f) 1.6f + 6f * d
        else if (d < 0.75f) 3.5f + 5.7f * (d - 0.4f)
        else 6f + 16f * (d - 0.75f)
        ) * dp

    fun fallSpeedPx(d: Float, dp: Float): Float = (18f + 38f * d) * dp

    fun alpha(d: Float): Int {
        val factor = when {
            d < 0.4f -> 0.3f + 0.9f * d
            d < 0.75f -> 0.62f + 0.4f * (d - 0.4f)
            else -> 0.82f + 0.5f * (d - 0.75f)
        }
        return (255f * factor).toInt().coerceIn(0, 255)
    }

    /** 每根主枝上的侧枝（沿主枝位置比例、侧枝长度比例）。 */
    fun twigs(branched: Boolean): Array<FloatArray> =
        if (branched) arrayOf(floatArrayOf(0.4f, 0.3f), floatArrayOf(0.68f, 0.2f))
        else arrayOf(floatArrayOf(0.62f, 0.2f))
}

/**
 * meetube HomeEffect 的雪花背景迁移：作为 [GlassSource] 的第一个子视图，
 * 由 GlassSource 直接画到窗口并排除在玻璃模糊采样之外（玻璃栏不会每帧重新模糊雪）。
 * 最多 30fps，每帧零对象分配，省电模式或系统动画关闭时停止。
 */
class HomeEffectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val dp: Float = resources.displayMetrics.density
    private val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private val random = Random()
    private val tick = Runnable { invalidate() }

    private var dot: Bitmap? = null
    private var star: Bitmap? = null
    private var crystal: Bitmap? = null

    private var home = false
    private var effect = OFF
    private var lastTime = 0L
    private var paused = false
    private var clock = 0f
    private var count = 0
    private var xs = FloatArray(0)
    private var ys = FloatArray(0)
    private var depths = FloatArray(0)
    private var phases = FloatArray(0)

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == KEY_SNOW) setHome(home)
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
        if (Build.VERSION.SDK_INT >= 35) {
            setRequestedFrameRate(REQUESTED_FRAME_RATE_CATEGORY_LOW)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        prefs(context).registerOnSharedPreferenceChangeListener(prefListener)
        setHome(home)
    }

    override fun onDetachedFromWindow() {
        prefs(context).unregisterOnSharedPreferenceChangeListener(prefListener)
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    fun setHome(shown: Boolean) {
        home = shown
        val next = if (shown && isEnabled(context) && animationsEnabled(context)) SNOW else OFF
        if (next == SNOW) ensureSprites()
        if (next != effect) {
            effect = next
            seed()
        } else if (effect == SNOW && count == 0) {
            seed()
        }
        lastTime = 0L
        invalidate()
    }

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        removeCallbacks(tick)
        lastTime = 0L
        if (!paused) invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        seed()
    }

    private fun seed() {
        val w = width
        val h = height
        count = 0
        if (effect != SNOW || w == 0 || h == 0) return
        val n = SnowFieldMath.particleCount(w / dp, h / dp)
        if (xs.size < n) {
            xs = FloatArray(n)
            ys = FloatArray(n)
            depths = FloatArray(n)
            phases = FloatArray(n)
        }
        for (i in 0 until n) spawn(i, random.nextFloat() * h)
        count = n
    }

    private fun spawn(i: Int, y: Float) {
        xs[i] = random.nextFloat() * width
        ys[i] = y
        depths[i] = random.nextFloat()
        phases[i] = random.nextFloat() * 6.2832f
    }

    override fun onDraw(canvas: Canvas) {
        if (effect != SNOW || dot == null || star == null || crystal == null) {
            removeCallbacks(tick)
            return
        }
        if (count > 0) drawField(canvas, advance = true)
    }

    fun isActivelySnowing(): Boolean = effect == SNOW && count > 0 && !paused

    /** 画进玻璃折射采样画布：只按当前粒子位置重绘，不推进时间也不重排下一帧定时器。 */
    fun drawForBackdrop(canvas: Canvas) {
        if (effect != SNOW || dot == null || star == null || crystal == null || count == 0) return
        drawField(canvas, advance = false)
    }

    private fun drawField(canvas: Canvas, advance: Boolean) {
        val now = SystemClock.uptimeMillis()
        val dt = if (!advance || lastTime == 0L || paused) 0f else min(now - lastTime, 70L) / 1000f
        if (advance) {
            lastTime = now
            clock += dt
        }
        val h = height
        val dotBmp = dot ?: return
        val starBmp = star ?: return
        val crystalBmp = crystal ?: return

        for (i in 0 until count) {
            val d = depths[i]
            val phase = phases[i]
            val r = SnowFieldMath.radiusPx(d, dp)
            ys[i] += SnowFieldMath.fallSpeedPx(d, dp) * dt
            if (ys[i] - r * 1.5f > h) spawn(i, -r * 1.5f)
            val x = xs[i] + sin(phase + clock * (0.6f + 0.5f * d)) * (5f + 10f * d) * dp
            val sprite = if (d < 0.4f) dotBmp else if (d < 0.75f) starBmp else crystalBmp
            val half = sprite.width / 2f
            val spin = (if (phase > 3.14f) 1f else -1f) * (8f + 26f * d)
            matrix.setTranslate(-half, -half)
            matrix.postScale(r / SnowFieldMath.SPRITE_DP / dp, r / SnowFieldMath.SPRITE_DP / dp)
            matrix.postRotate(phase * 57.3f + clock * spin)
            matrix.postTranslate(x, ys[i])
            spritePaint.alpha = SnowFieldMath.alpha(d)
            canvas.drawBitmap(sprite, matrix, spritePaint)
        }
        if (advance) {
            removeCallbacks(tick)
            if (!paused) postOnAnimationDelayed(tick, GAP_MS)
        }
    }

    private fun ensureSprites() {
        if (crystal != null) return
        val ref = SnowFieldMath.SPRITE_DP * dp
        val size = ceil(ref * 2.9f).toInt()
        val body = 0xFFFFFFFF.toInt()
        val core = 0xFFFFFFFF.toInt()
        dot = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bmp ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = RadialGradient(
                size / 2f, size / 2f, ref,
                intArrayOf(withAlpha(core, 235), withAlpha(body, 120), 0),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
            Canvas(bmp).drawCircle(size / 2f, size / 2f, ref, paint)
        }
        star = crystal(size, ref, branched = false, body = body, core = core)
        crystal = crystal(size, ref, branched = true, body = body, core = core)
    }

    private fun crystal(size: Int, ref: Float, branched: Boolean, body: Int, core: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val arms = crystalPath(Path(), size / 2f, size / 2f, ref, branched)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        paint.strokeWidth = 0.26f * ref
        paint.color = withAlpha(body, 110)
        paint.maskFilter = BlurMaskFilter(0.22f * ref, BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(arms, paint)
        paint.maskFilter = null
        paint.strokeWidth = 0.13f * ref
        paint.color = withAlpha(body, 150)
        canvas.drawPath(arms, paint)
        paint.strokeWidth = 0.05f * ref
        paint.color = core
        canvas.drawPath(arms, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(size / 2f, size / 2f, 0.1f * ref, paint)
        return bitmap
    }

    private fun crystalPath(path: Path, cx: Float, cy: Float, r: Float, branched: Boolean): Path {
        val twigs = SnowFieldMath.twigs(branched)
        for (k in 0 until 6) {
            val a = Math.PI / 3.0 * k
            val ux = cos(a).toFloat()
            val uy = sin(a).toFloat()
            path.moveTo(cx, cy)
            path.lineTo(cx + ux * r, cy + uy * r)
            for (twig in twigs) {
                val bx = cx + ux * r * twig[0]
                val by = cy + uy * r * twig[0]
                for (side in -1..1 step 2) {
                    val t = a + side * Math.PI / 3.0
                    path.moveTo(bx, by)
                    path.lineTo(
                        bx + (cos(t) * r * twig[1]).toFloat(),
                        by + (sin(t) * r * twig[1]).toFloat()
                    )
                }
            }
        }
        return path
    }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    companion object {
        const val OFF = 0
        const val SNOW = 1
        private const val GAP_MS = 30L
        private const val PREFS = "kk_glass_prefs"
        private const val KEY_SNOW = "snow_background"

        fun isEnabled(context: Context): Boolean =
            prefs(context).getBoolean(KEY_SNOW, true)

        fun setEnabled(context: Context, enabled: Boolean) {
            prefs(context).edit().putBoolean(KEY_SNOW, enabled).apply()
        }

        fun animationsEnabled(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= 26) {
                if (!ValueAnimator.areAnimatorsEnabled()) return false
            } else {
                val scale = try {
                    android.provider.Settings.Global.getFloat(
                        context.contentResolver,
                        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                        1f
                    )
                } catch (_: Exception) {
                    1f
                }
                if (scale == 0f) return false
            }
            val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            return pm?.isPowerSaveMode != true
        }

        private fun prefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}
