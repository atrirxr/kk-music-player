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
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.ran.kk_music_player.R

/**
 * 空闲折叠（参考 meetube NavFold 的单片玻璃形变）：无操作达到设置的空闲时长后，
 * 底栏保持同一个玻璃外框连续收缩成右侧椭圆胶囊（内容先淡出，椭圆玻璃外框始终可见，
 * 歌曲封面随后淡入居中）。点击椭圆重新弹性展开回完整导航栏。
 */
class NavFold(
    private val bar: GlassView,
    private val content: View
) {
    private val dp: Float = bar.resources.displayMetrics.density
    private val collapsedW = Math.round(COLLAPSED_W_DP * dp)
    private val coverSize = Math.round(COVER_SIZE_DP * dp)
    private val coverRadius = Math.round(9f * dp)

    private val coverImage: ImageView
    private val touchCatcher: View

    private val baseLeftMargin: Int
    private val baseRightMargin: Int
    private var currentWidth = -1
    private var contentAlphaAtStart = 1f

    private var targetCollapsed = false
    private var slideHidden = false
    private var gestureHold = false
    private var downScrollCount = 0
    private var downScrollCounted = false
    private var travel = 0
    private val slopPx = Math.round(24f * dp)
    private val touchLoc = IntArray(2)
    private var active = false
    private var animator: ValueAnimator? = null
    private var slideAnimatingIn = false
    private var coverModel: Any? = null
    private var coverLoaded = false

    private val idleRunnable = Runnable { collapse() }

    init {
        val mlp = bar.layoutParams as ViewGroup.MarginLayoutParams
        baseLeftMargin = mlp.leftMargin
        baseRightMargin = mlp.rightMargin

        coverImage = ImageView(bar.context).apply {
            layoutParams = FrameLayout.LayoutParams(coverSize, coverSize, Gravity.CENTER)
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        bar.addView(coverImage)

        val touchHeight = Math.round(45f * dp)
        touchCatcher = View(bar.context).apply {
            // 固定高度：wrap_content 的 GlassView 内放 MATCH_PARENT 子视图会把高度撑满父容器
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                touchHeight,
                Gravity.CENTER_VERTICAL
            )
            background = ColorDrawable(Color.TRANSPARENT)
            visibility = View.GONE
            contentDescription = bar.context.getString(R.string.nav_fold_expand)
            setOnClickListener { expand() }
        }
        bar.addView(touchCatcher)
    }

    fun setCover(model: Any?) {
        if (coverLoaded && coverModel == model) return
        coverModel = model
        coverLoaded = true
        if (coverImage.visibility == View.VISIBLE) bindCover()
    }

    private fun bindCover() {
        val model = coverModel
        coverImage.imageTintList = null
        coverImage.colorFilter = null
        if (model == null) {
            Glide.with(coverImage).clear(coverImage)
            coverImage.setImageDrawable(notePlaceholder())
            coverImage.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(bar.context, R.color.glass_on_surface_secondary)
            )
        } else {
            Glide.with(coverImage)
                .load(model)
                .transform(CenterCrop(), RoundedCorners(coverRadius))
                .placeholder(notePlaceholder())
                .error(notePlaceholder())
                .into(coverImage)
        }
    }

    private fun notePlaceholder(): android.graphics.drawable.Drawable? =
        ContextCompat.getDrawable(bar.context, R.drawable.ic_music_note_24)?.mutate()

    fun onResume() {
        active = true
        resetDownScroll()
        if (slideHidden) {
            slideHidden = false
            slideAnimatingIn = false
            travel = 0
            bar.animate().cancel()
            bar.translationY = 0f
            bar.alpha = 1f
        }
        scheduleIdle()
    }

    fun onPause() {
        active = false
        bar.removeCallbacks(idleRunnable)
    }

    fun onDestroy() {
        active = false
        bar.removeCallbacks(idleRunnable)
        bar.animate().cancel()
        cancelAnimator()
    }

    /** 任意用户触摸/按键动作调用，重置空闲计时。 */
    fun poke() {
        if (!active || slideHidden) return
        bar.removeCallbacks(idleRunnable)
        val delayMs = NavPrefs.idleMs(bar.context)
        if (!targetCollapsed && delayMs > 0L) {
            bar.postDelayed(idleRunnable, delayMs)
        }
    }

    private fun scheduleIdle() {
        bar.removeCallbacks(idleRunnable)
        val delayMs = NavPrefs.idleMs(bar.context)
        if (active && !targetCollapsed && !slideHidden && delayMs > 0L) {
            bar.postDelayed(idleRunnable, delayMs)
        }
    }

    fun isCollapsed(): Boolean = targetCollapsed

    fun isSlideHidden(): Boolean = slideHidden

    fun containsRawPoint(x: Float, y: Float): Boolean {
        bar.getLocationOnScreen(touchLoc)
        val l = touchLoc[0]
        val t = touchLoc[1]
        return x >= l && x <= l + bar.width && y >= t - slopPx && y <= t + bar.height + slopPx
    }

    /** 完整展开时导航栏在屏幕上的面积（不受椭圆收缩或滑出位移影响）。 */
    fun containsFullBarPoint(x: Float, y: Float): Boolean {
        val parent = bar.parent as? View ?: return false
        parent.getLocationOnScreen(touchLoc)
        val px = x - touchLoc[0]
        val py = y - touchLoc[1]
        val left = baseLeftMargin
        val right = parent.width - baseRightMargin
        val bottom = if (bar.height > 0) bar.top + bar.height else parent.height - Math.round(12f * dp)
        val top = bottom - Math.round(61f * dp)
        return px >= left && px <= right && py >= top && py <= bottom
    }

    /** 列表向下滚动累计超过 24dp 记为一次下滑，第二次下滑才滑出底栏；向上回滚或回到顶部滑回。 */
    fun onScroll(dy: Int, atTop: Boolean) {
        if (atTop && !gestureHold) {
            travel = 0
            resetDownScroll()
            showSlide()
            return
        }
        if (dy == 0 || gestureHold) return
        travel = if (dy.sign == travel.sign || travel == 0) travel + dy else dy
        if (travel > slopPx) {
            if (!downScrollCounted) {
                downScrollCounted = true
                if (consumeDownScroll()) hideSlide()
            }
        } else if (travel < -slopPx) {
            resetDownScroll()
            showSlide()
        }
    }

    /** 一次列表滚动手势结束，下一次下滑重新计数。 */
    fun onScrollEnd() {
        downScrollCounted = false
    }

    /** 在底栏上主动下滑：同样累计两次才收起。 */
    fun onDownSwipe() {
        if (consumeDownScroll()) hideSlide()
    }

    private fun consumeDownScroll(): Boolean {
        downScrollCount++
        if (downScrollCount >= REQUIRED_DOWN_SCROLLS) {
            resetDownScroll()
            return true
        }
        return false
    }

    private fun resetDownScroll() {
        downScrollCount = 0
        downScrollCounted = false
    }

    /** 隐藏态上滑手势开始：拉回底栏并在本次手势期间锁定不被列表滚动再次隐藏。 */
    fun beginGestureShow() {
        gestureHold = true
        showSlide()
    }

    fun endGestureHold() {
        if (!gestureHold) return
        gestureHold = false
        scheduleIdle()
    }

    private val Int.sign: Int get() = if (this > 0) 1 else if (this < 0) -1 else 0

    /** 下滑收起：整条玻璃底栏沿 translationY 滑出屏幕下缘（布局位置不变，下方内容不上移）。 */
    fun hideSlide() {
        bar.removeCallbacks(idleRunnable)
        resetDownScroll()
        if (slideHidden) return
        slideHidden = true
        slideAnimatingIn = false
        travel = 0
        bar.animate().cancel()
        val margin = (bar.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
        val h = bar.height.takeIf { it > 0 } ?: Math.round(61f * dp)
        val offset = h + margin
        bar.animate().translationY(offset.toFloat()).alpha(0f)
            .setDuration(SLIDE_MS).setInterpolator(DecelerateInterpolator()).start()
    }

    /** 上滑展开：滑回屏幕内；若此前处于空闲椭圆收缩态，同时展开回完整导航栏。 */
    fun showSlide() {
        resetDownScroll()
        val wasHidden = slideHidden
        slideHidden = false
        travel = 0
        val needsSlideIn = wasHidden || bar.translationY != 0f || bar.alpha != 1f
        if (needsSlideIn && !slideAnimatingIn) {
            slideAnimatingIn = true
            bar.animate().cancel()
            bar.animate().translationY(0f).alpha(1f)
                .setDuration(SLIDE_MS).setInterpolator(DecelerateInterpolator())
                .withEndAction { slideAnimatingIn = false }.start()
        }
        if (targetCollapsed) expand() else scheduleIdle()
    }

    fun collapse() {
        if (!active || slideHidden) return
        if (targetCollapsed && animator == null) return
        targetCollapsed = true
        bar.removeCallbacks(idleRunnable)

        val parent = bar.parent as View
        val parentW = parent.width
        val fullW = (parentW - baseLeftMargin - baseRightMargin).takeIf { it > 0 } ?: bar.width
        if (fullW <= 0 || currentWidth < 0 && bar.width > 0) {
            currentWidth = if (bar.width > 0) bar.width else fullW
        }
        val fromW = (if (bar.width > 0 && animator == null) bar.width else currentWidth).coerceAtLeast(collapsedW)
        contentAlphaAtStart = content.alpha
        content.visibility = View.VISIBLE
        bar.suppressTabGlass = true
        touchCatcher.visibility = View.VISIBLE
        coverImage.visibility = View.VISIBLE
        coverImage.alpha = 0f
        bindCover()

        animateWidth(fromW, collapsedW, fullW, collapse = true)
    }

    fun expand() {
        if (slideHidden) {
            showSlide()
            return
        }
        val wasCollapsed = targetCollapsed || animator != null
        targetCollapsed = false
        resetDownScroll()
        bar.removeCallbacks(idleRunnable)
        if (!wasCollapsed) {
            scheduleIdle()
            return
        }

        val parent = bar.parent as View
        val fullW = (parent.width - baseLeftMargin - baseRightMargin).takeIf { it > 0 } ?: bar.width
        val fromW = currentWidth.takeIf { it > 0 } ?: bar.width
        contentAlphaAtStart = content.alpha
        content.visibility = View.VISIBLE
        bar.suppressTabGlass = true

        animateWidth(fromW.coerceAtMost(fullW), fullW, fullW, collapse = false)
    }

    private fun animateWidth(fromW: Int, toW: Int, fullW: Int, collapse: Boolean) {
        cancelAnimator()
        val spring = if (collapse) {
            MotionTokens.Spring(0f, 1f, 0f, 300f, 0.68f, 0.002f)
        } else {
            MotionTokens.Spring(0f, 1f, 0f, 340f, 1f, 0.002f)
        }
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = spring.durationMs.coerceAtLeast(1).toLong()
        anim.interpolator = spring
        val minOvalW = Math.round((bar.height.takeIf { it > 0 }?.toFloat() ?: collapsedW.toFloat()) * 1.15f)
        anim.addUpdateListener { a ->
            val t = a.animatedValue as Float
            val f = a.animatedFraction
            val rawW = Math.round(fromW + (toW - fromW) * t)
            val w = if (collapse) rawW.coerceIn(minOvalW, fullW) else rawW.coerceIn(minOvalW, fullW)
            currentWidth = w
            applyMorphLayout(w)
            if (collapse) {
                content.alpha = contentAlphaAtStart * (1f - clamp01(f / 0.16f))
                coverImage.alpha = clamp01((f - 0.28f) / 0.4f)
            } else {
                content.alpha = contentAlphaAtStart + (1f - contentAlphaAtStart) * clamp01((f - 0.72f) / 0.28f)
                coverImage.alpha = 1f - clamp01(f / 0.2f)
            }
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (animator !== animation) return
                animator = null
                if (collapse) {
                    currentWidth = collapsedW
                    applyMorphLayout(collapsedW)
                    content.alpha = 0f
                    content.visibility = View.INVISIBLE
                    coverImage.alpha = 1f
                } else {
                    currentWidth = -1
                    restoreFullLayout()
                    bar.suppressTabGlass = false
                    content.alpha = 1f
                    content.visibility = View.VISIBLE
                    coverImage.visibility = View.GONE
                    touchCatcher.visibility = View.GONE
                    scheduleIdle()
                }
            }
        })
        animator = anim
        anim.start()
    }

    private fun applyMorphLayout(widthPx: Int) {
        val lp = bar.layoutParams
        if (lp is ConstraintLayout.LayoutParams) {
            lp.startToStart = ConstraintLayout.LayoutParams.UNSET
            lp.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            lp.width = widthPx
            lp.leftMargin = 0
            lp.marginStart = 0
            lp.rightMargin = baseRightMargin
            lp.marginEnd = baseRightMargin
        } else {
            lp.width = widthPx
        }
        bar.layoutParams = lp
    }

    private fun restoreFullLayout() {
        val lp = bar.layoutParams
        if (lp is ConstraintLayout.LayoutParams) {
            lp.width = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT
            lp.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            lp.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            lp.leftMargin = baseLeftMargin
            lp.marginStart = baseLeftMargin
            lp.rightMargin = baseRightMargin
            lp.marginEnd = baseRightMargin
        }
        bar.layoutParams = lp
        bar.requestLayout()
    }

    private fun cancelAnimator() {
        animator?.let {
            it.removeAllListeners()
            it.cancel()
            animator = null
        }
    }

    private fun clamp01(v: Float): Float = maxOf(0f, minOf(1f, v))

    companion object {
        private const val REQUIRED_DOWN_SCROLLS = 2
        private const val SLIDE_MS = 220L
        private const val COLLAPSED_W_DP = 88f
        private const val COVER_SIZE_DP = 38f
    }
}
