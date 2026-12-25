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

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.core.content.ContextCompat
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.ran.kk_music_player.R
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.tanh

/**
 * MeeTube 液态玻璃滑块：6dp 圆角轨道填充强调色，静止时为白色胶囊旋钮；
 * 按住拖动时旋钮在弹簧驱动下膨胀成透明玻璃胶囊并带速度拉伸与高光描边。
 */
class GlassSlider @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.seekBarStyle
) : AppCompatSeekBar(context, attrs, defStyleAttr) {

    companion object {
        private const val RAIL_H = 6f
        private const val END_INSET = 19f
        private const val SIDE_ROOM = 29f
        private const val HEIGHT = 52f

        private const val LENS_W = 58f
        private const val LENS_H = 38f
        private const val REST_SCALE = 0.655f
        private const val JELLY_MAX = 0.14f
        private const val JELLY_SPEED = 5f

        private val DRAG = floatArrayOf(0.12f, 0.92f)
        private val PRESS = floatArrayOf(0.26f, 0.78f)
        private val SETTLE = floatArrayOf(0.36f, 0.68f)
        private val JELLY = floatArrayOf(0.30f, 0.50f)

        private fun applySpring(spring: SpringAnimation, target: Float, config: FloatArray) {
            val w = 2.0 * Math.PI / config[0]
            val force = spring.spring ?: SpringForce(target)
            force.stiffness = (w * w).toFloat()
            force.dampingRatio = config[1]
            force.finalPosition = target
            spring.spring = force
            if (!spring.isRunning) spring.start()
        }
    }

    private val dp = resources.displayMetrics.density
    private val simple = !Glass.isLiquid(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val railColor = ContextCompat.getColor(context, R.color.glass_switch_off)
    private val fillColor: Int get() = com.ran.kk_music_player.ui.theme.ThemeColor.accent(context)

    private val positionHolder = FloatValueHolder(0f)
    private val liftHolder = FloatValueHolder(0f)
    private val stretchHolder = FloatValueHolder(0f)
    private val positionSpring = newSpring(positionHolder, true)
    private val liftSpring = newSpring(liftHolder, false)
    private val jellySpring = newSpring(stretchHolder, false)
    private var placed = false
    private var target = -1f

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        setBackground(null)
        thumb = ColorDrawable(Color.TRANSPARENT)
        progressDrawable = ColorDrawable(Color.TRANSPARENT)
        val side = (SIDE_ROOM * dp).toInt()
        setPadding(side, 0, side, 0)
    }

    private fun newSpring(holder: FloatValueHolder, feedsJelly: Boolean): SpringAnimation {
        val spring = SpringAnimation(holder)
        spring.minimumVisibleChange = 0.001f
        spring.addUpdateListener { _, value, velocity ->
            if (feedsJelly && !simple) {
                applySpring(
                    jellySpring,
                    (JELLY_MAX * tanh(abs(velocity) / (JELLY_SPEED * 2.0))).toFloat(),
                    JELLY
                )
            }
            invalidate()
        }
        return spring
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(getDefaultSize(0, widthMeasureSpec), (HEIGHT * dp).toInt())
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handled = super.onTouchEvent(event)
        if (isEnabled) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> applySpring(liftSpring, 1f, PRESS)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> applySpring(liftSpring, 0f, SETTLE)
            }
        }
        return handled
    }

    override fun onDetachedFromWindow() {
        positionSpring.cancel()
        liftSpring.cancel()
        jellySpring.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val cy = height / 2f
        val railLeft = SIDE_ROOM * dp - END_INSET * dp
        val railRight = w - railLeft
        val railH = RAIL_H * dp
        val minVal = if (Build.VERSION.SDK_INT >= 26) min else 0
        val span = (max - minVal).coerceAtLeast(1)
        val fraction = ((progress - minVal).toFloat() / span).coerceIn(0f, 1f)

        if (!placed) {
            placed = true
            positionHolder.value = fraction
            target = fraction
        } else if (fraction != target) {
            target = fraction
            applySpring(positionSpring, fraction, DRAG)
        }

        val travel = w - 2 * SIDE_ROOM * dp
        val cx = SIDE_ROOM * dp + travel * positionHolder.value

        paint.style = Paint.Style.FILL
        paint.color = railColor
        rect.set(railLeft, cy - railH / 2f, railRight, cy + railH / 2f)
        canvas.drawRoundRect(rect, railH / 2f, railH / 2f, paint)
        paint.color = fillColor
        rect.set(railLeft, cy - railH / 2f, cx.coerceAtLeast(railLeft + railH / 2f), cy + railH / 2f)
        canvas.drawRoundRect(rect, railH / 2f, railH / 2f, paint)

        val lift = if (simple) 0f else liftHolder.value
        val glass = lift.coerceIn(0f, 1f)
        val stretch = if (simple) 0f else stretchHolder.value
        val s = REST_SCALE + (1f - REST_SCALE) * lift
        val kw = LENS_W * dp * s * (1f + stretch)
        val kh = LENS_H * dp * s * (1f - stretch * 0.5f)
        rect.set(cx - kw / 2f, cy - kh / 2f, cx + kw / 2f, cy + kh / 2f)
        val r = kh / 2f

        if (simple) {
            paint.color = Color.WHITE
            canvas.drawRoundRect(rect, r, r, paint)
            return
        }

        shadowPaint.style = Paint.Style.FILL
        shadowPaint.color = Color.TRANSPARENT
        shadowPaint.setShadowLayer(
            (3 + 5 * glass) * dp, 0f, (1 + 2 * glass) * dp,
            Color.argb((255 * (0.14f + 0.08f * glass)).toInt(), 0, 0, 0)
        )
        canvas.drawRoundRect(rect, r, r, shadowPaint)

        paint.color = Color.argb((255 - 215 * glass).toInt(), 255, 255, 255)
        canvas.drawRoundRect(rect, r, r, paint)
        if (glass > 0f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 0.9f * dp
            paint.color = Color.argb((235 * glass).toInt(), 255, 255, 255)
            canvas.drawRoundRect(rect, r, r, paint)
            paint.strokeWidth = 1.6f * dp
            paint.color = Color.argb((110 * glass).toInt(), 255, 255, 255)
            rect.inset(3 * dp, 3 * dp)
            canvas.drawArc(rect, 200f, 80f, false, paint)
            paint.style = Paint.Style.FILL
        }
    }
}
