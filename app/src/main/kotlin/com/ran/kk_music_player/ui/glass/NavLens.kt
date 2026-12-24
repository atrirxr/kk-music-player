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

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import androidx.annotation.RequiresApi
import java.util.function.Consumer
import kotlin.math.exp
import kotlin.math.min

/**
 * iOS 26 风格液态玻璃标签切换透镜（meetube NavLens 默认参数移植）：
 * 选中胶囊先膨胀成更高的透明透镜，再按阻尼弹簧滑向目标标签，速度越快拉伸越明显，
 * 落定时带轻微回弹后缩回原选中胶囊。仅 Android 13+ 且开启液态玻璃时播放。
 */
class NavLens @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val GLIDE_DELAY_MS = 16L
        private const val GROW_MS = 90f
        private const val SETTLE_MS = 140f
        private const val GLIDE_STIFFNESS = 1000f
        private const val GLIDE_DAMPING = 0.82f
        private const val GROW_W_DP = 12f
        private const val GROW_H_DP = 6f
        private const val STRETCH = 0.26f
        private const val JIGGLE_MS = 700L

        @JvmStatic
        fun supported(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && Glass.isLiquid(context)

        @JvmStatic
        fun centreInBar(tab: View, bar: View): Float {
            var x = tab.width / 2f
            var view: View = tab
            while (view !== bar && view.parent is View) {
                val parent = view.parent as View
                x += view.left - parent.scrollX
                view = parent
            }
            return x
        }

        /** 标签切换时玻璃栏的轻微弹性晃动。 */
        @JvmStatic
        fun jiggle(bar: View, direction: Int) {
            (bar.getTag(com.ran.kk_music_player.R.id.glass_jiggle_anim) as? ValueAnimator)?.cancel()
            bar.animate().cancel()
            val density = bar.resources.displayMetrics.density
            val lean = 6f * density * direction
            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = JIGGLE_MS
                interpolator = LinearInterpolator()
                addUpdateListener { a ->
                    val t = a.animatedValue as Float
                    val wobble = (exp(-4.2 * t) * kotlin.math.sin(2 * Math.PI * 2.25 * t)).toFloat()
                    bar.scaleX = 1f + 0.028f * wobble
                    bar.scaleY = 1f - 0.04f * wobble
                    bar.translationX = lean * (exp(-3.5 * t) * kotlin.math.sin(2 * Math.PI * 1.4 * t)).toFloat()
                }
            }
            bar.setTag(com.ran.kk_music_player.R.id.glass_jiggle_anim, anim)
            anim.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    bar.scaleX = 1f
                    bar.scaleY = 1f
                    bar.translationX = 0f
                }
            })
            anim.start()
        }
    }

    private val density = resources.displayMetrics.density
    private val barClip = Path()
    private val lensClip = Path()
    private var node: RenderNode? = null
    private var rim: Drawable? = null
    private var bar: GlassView? = null
    private var animator: ValueAnimator? = null
    private var liquidRod: LiquidRod? = null
    private val rodBox = RectF()

    private var effectW = 0
    private var effectH = 0
    private var effectRefractionDp = -1

    private val targetMagnify = 1.12f
    private val refractionDp = 16
    private val lensTint = 0x0FFFFFFF
    private val barFrostAlpha = 255

    private var magnify = 1f
    private var cx = 0f
    private var cy = 0f

    fun play(bar: GlassView, from: View, to: View, onSettled: Runnable) {
        play(bar, centreInBar(from, bar), to, onSettled)
    }

    fun play(bar: GlassView, fromX: Float, to: View, onSettled: Runnable) {
        if (!supported(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            onSettled.run()
            return
        }
        stop()
        this.bar = bar
        liquidRod = if (bar.rodEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LiquidRod(LiquidRod.TAB, light = false, dp = density)
        } else null
        val toX = centreInBar(to, bar)
        cy = bar.height / 2f
        val w = fit(to)
        val h = layoutParams.height
        val restInset = if (liquidRod != null) 2f * GlassView.TAB_INSET_DP * density else 4f * density
        val restX = (to.width - restInset) / w
        val restY = to.height.toFloat() / h

        barClip.reset()
        barClip.addRoundRect(0f, 0f, bar.width.toFloat(), bar.height.toFloat(), bar.currentRadius(), bar.currentRadius(), Path.Direction.CW)

        val glide = MotionTokens.Spring(0f, 1f, 0f, GLIDE_STIFFNESS, GLIDE_DAMPING, 0.004f)
        val glideMs = glide.durationMs.coerceAtLeast(1L)
        var peakSpeed = 1e-3f
        for (i in 1..39) peakSpeed = maxOf(peakSpeed, speed(glide, i / 40f))
        val reach = min(1f, kotlin.math.abs(toX - fromX) / maxOf(1, to.width))
        val settleAt = GLIDE_DELAY_MS + (glideMs * 0.7f).toLong()
        val total = settleAt + SETTLE_MS.toLong()

        visibility = VISIBLE
        var settled = false
        val anim = ValueAnimator.ofFloat(0f, total.toFloat())
        anim.duration = total
        anim.interpolator = LinearInterpolator()
        anim.addUpdateListener { a ->
            val ms = a.animatedValue as Float
            val grow = MotionTokens.EMPHASIZED_DECELERATE.getInterpolation(clamp(ms / GROW_MS))
            val travel = clamp((ms - GLIDE_DELAY_MS) / glideMs)
            val settle = MotionTokens.STANDARD.getInterpolation(clamp((ms - settleAt) / SETTLE_MS))
            val presence = grow * (1f - settle)
            val spd = if (travel <= 0f || travel >= 1f) 0f else (min(1f, speed(glide, travel) / peakSpeed) * reach)
            magnify = lerp(1f, targetMagnify, presence)
            if (settle > 0f && !settled) {
                settled = true
                onSettled.run()
            }
            cx = fromX + (toX - fromX) * glide.getInterpolation(travel)
            scaleX = lerp(restX, 1f, presence) * (1f + STRETCH * spd)
            scaleY = lerp(restY, 1f, presence) * (1f - STRETCH / 3f * spd)
            alpha = clamp(presence * 1.6f)
            place(bar, w, h)
            invalidate()
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                visibility = GONE
                this@NavLens.animator = null
                this@NavLens.bar?.frostAlpha = 255
                if (!settled) onSettled.run()
            }
        })
        animator = anim
        anim.start()
    }

    fun finish() {
        animator?.let {
            it.removeAllListeners()
            it.cancel()
            animator = null
        }
        bar?.frostAlpha = 255
        visibility = GONE
    }

    private fun stop() {
        animate().cancel()
        animator?.let {
            it.removeAllListeners()
            it.cancel()
        }
        animator = null
        bar?.frostAlpha = 255
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    private fun fit(tab: View): Int {
        val baseH = (tab.height + GROW_H_DP * density).toInt()
        val baseW = (tab.width + GROW_W_DP * density).toInt()
        val h = baseH
        val w = baseW
        val lp: ViewGroup.LayoutParams = layoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w
            lp.height = h
            layoutParams = lp
        }
        if (width != w || height != h) {
            measure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
            )
            layout(left, top, left + w, top + h)
        }
        return w
    }

    private fun place(bar: View, w: Int, h: Int) {
        val px = bar.pivotX
        val py = bar.pivotY
        translationX = bar.left + bar.translationX + px + (cx - px) * bar.scaleX - left - w / 2f
        translationY = bar.top + bar.translationY + py + (cy - py) * bar.scaleY - top - h / 2f
    }

    private fun speed(spring: MotionTokens.Spring, u: Float): Float {
        val du = 0.01f
        return kotlin.math.abs(
            spring.getInterpolation(min(1f, u + du)) - spring.getInterpolation(maxOf(0f, u - du))
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val r = min(w, h) / 2f
        lensClip.reset()
        lensClip.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, Path.Direction.CW)
        rim = GlassView.rim(r, density).apply { bounds = android.graphics.Rect(0, 0, w, h) }
    }

    override fun onDraw(canvas: Canvas) {
        val b = bar
        if (b == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !canvas.isHardwareAccelerated()) return
        val w = width
        val h = height
        val rod = liquidRod
        if (rod != null) {
            rodBox.set(0f, 0f, w.toFloat(), h.toFloat())
            rod.draw(canvas, rodBox, 0f, Consumer { behind ->
                toBar(behind, w, h, 1f)
                b.drawPage(behind)
                b.drawRodAgain(behind)
            })
            val savedIcons = canvas.save()
            canvas.clipPath(lensClip)
            toBar(canvas, w, h, magnify)
            b.drawTabsOnly(canvas)
            canvas.restoreToCount(savedIcons)
            return
        }
        val n = node ?: RenderNode("KK nav lens").also { node = it }
        n.setPosition(0, 0, w, h)
        if (w != effectW || h != effectH || refractionDp != effectRefractionDp) {
            effectW = w
            effectH = h
            effectRefractionDp = refractionDp
            n.setRenderEffect(refractionEffect(w, h))
        }
        val recording = n.beginRecording()
        try {
            toBar(recording, w, h, magnify)
            b.drawPage(recording)
            recording.clipPath(barClip)
            b.frostAlpha = barFrostAlpha
            b.draw(recording)
            b.frostAlpha = 255
        } finally {
            n.endRecording()
        }
        val saved = canvas.save()
        canvas.clipPath(lensClip)
        canvas.drawRenderNode(n)
        canvas.drawColor(lensTint)
        canvas.restoreToCount(saved)
        rim?.draw(canvas)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun toBar(canvas: Canvas, w: Int, h: Int, zoom: Float) {
        val b = bar ?: return
        canvas.translate(w / 2f, h / 2f)
        canvas.scale(zoom * b.scaleX / scaleX, zoom * b.scaleY / scaleY)
        canvas.translate(-cx, -cy)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun refractionEffect(w: Int, h: Int): RenderEffect {
        val lens = RuntimeShader(GlassView.REFRACTION_AGSL)
        lens.setFloatUniform("size", w.toFloat(), h.toFloat())
        lens.setFloatUniform("radius", min(w, h) / 2f)
        val bend = min(refractionDp * density, 0.6f * min(w, h) / 2f)
        lens.setFloatUniform("refractionHeight", bend)
        lens.setFloatUniform("refractionAmount", -bend)
        lens.setFloatUniform("depthEffect", 1f)
        lens.setFloatUniform("chromaticAberration", 1f)
        return RenderEffect.createRuntimeShaderEffect(lens, "content")
    }

    private fun clamp(v: Float): Float = maxOf(0f, min(1f, v))
    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
