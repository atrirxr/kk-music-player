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
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Material 3 / meetube 运动曲线与弹簧插值器。 */
object MotionTokens {
    val EMPHASIZED_DECELERATE: Interpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    val STANDARD: Interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)

    class Spring(
        from: Float,
        to: Float,
        velocity: Float,
        stiffness: Float,
        dampingRatio: Float,
        precision: Float
    ) : Interpolator {
        val durationMs: Long
        private val fromValue: Float = from
        private val toValue: Float = to
        private val x0: Double = (from - to).toDouble()
        private val v0: Double = velocity.toDouble()
        private val omega: Double = sqrt(stiffness.toDouble())
        private val zeta: Double = dampingRatio.toDouble()

        init {
            var settled = 0L
            if (kotlin.math.abs(to - from) > 1e-6f) {
                for (ms in 1..2000) {
                    if (kotlin.math.abs(offset(ms / 1000.0)) > precision) settled = ms.toLong()
                }
            }
            durationMs = settled
        }

        private fun offset(t: Double): Double {
            if (zeta < 1.0) {
                val damped = omega * sqrt(1.0 - zeta * zeta)
                return exp(-zeta * omega * t) * (x0 * cos(damped * t) +
                    (v0 + zeta * omega * x0) / damped * sin(damped * t))
            }
            return (x0 + (v0 + omega * x0) * t) * exp(-omega * t)
        }

        override fun getInterpolation(input: Float): Float {
            if (input >= 1f || durationMs == 0L) return 1f
            val value = toValue + offset(input * durationMs / 1000.0)
            return ((value - fromValue) / (toValue - fromValue)).toFloat()
        }
    }

    private var frostAnimator: ValueAnimator? = null

    /** 页面从毛玻璃中淡入（Android 12+ 模糊从 14dp 收清到 0）。 */
    @JvmStatic
    fun frostIn(view: View) {
        view.animate().cancel()
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(320)
            .setInterpolator(EMPHASIZED_DECELERATE).withLayer().start()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !Glass.isLiquid(view.context)) return
        frostAnimator?.cancel()
        val radius = 14f * view.resources.displayMetrics.density
        val anim = ValueAnimator.ofFloat(radius, 0f).apply {
            duration = 320L
            interpolator = EMPHASIZED_DECELERATE
            addUpdateListener { a ->
                val r = a.animatedValue as Float
                view.setRenderEffect(
                    if (r < 0.5f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
                )
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    view.setRenderEffect(null)
                }
            })
        }
        frostAnimator = anim
        anim.start()
    }
}
