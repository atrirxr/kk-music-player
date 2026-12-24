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
import android.graphics.RenderNode
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout

/**
 * 被液态玻璃采样的内容层：API 31+ 将子视图录制进 RenderNode，悬浮其上的 GlassView
 * 共享同一 RenderNode 引用并在 GPU 上实时模糊/折射。GlassView 不要放进它自己的 source 内。
 */
class GlassSource @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    internal val node: RenderNode? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) RenderNode("KK glass source") else null

    var sampling: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var ground: Drawable? = null
    private var effectView: View? = null
    private var recordingCanvas: Canvas? = null

    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        if (child is HomeEffectView) effectView = child
    }

    override fun onViewRemoved(child: View) {
        if (child === effectView) effectView = null
        super.onViewRemoved(child)
    }

    fun ground(): Drawable? = ground ?: background

    internal fun hasLiveSnowEffect(): Boolean =
        effectView?.visibility == View.VISIBLE && (effectView as? HomeEffectView)?.isActivelySnowing() == true

    /** 把雪花的当前画面叠加进玻璃折射的输入层（雪花本身仍由窗口直绘，避免被普通模糊重复采样）。 */
    internal fun drawSnowInto(canvas: Canvas) {
        val e = effectView as? HomeEffectView ?: return
        if (e.visibility != View.VISIBLE) return
        val saved = canvas.save()
        canvas.translate(e.left.toFloat(), e.top.toFloat())
        e.drawForBackdrop(canvas)
        canvas.restoreToCount(saved)
    }

    fun setSeeThrough(on: Boolean) {
        if (on == (ground != null)) return
        if (on) {
            ground = background
            background = null
        } else {
            background = ground
            ground = null
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        val node = node
        if (node != null && sampling && canvas.isHardwareAccelerated() &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        ) {
            dispatchDrawIntoNode(canvas, node)
        } else {
            super.dispatchDraw(canvas)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun dispatchDrawIntoNode(canvas: Canvas, node: RenderNode) {
        // 雪花层直接画到窗口，不进入 node：既保持清晰，也让玻璃栏沿用已缓存的模糊层。
        val effect = effectView
        if (effect != null && effect.visibility == View.VISIBLE) {
            super.drawChild(canvas, effect, drawingTime)
        }
        node.setPosition(0, 0, width, height)
        val recording = node.beginRecording()
        try {
            recordingCanvas = recording
            super.dispatchDraw(recording)
        } finally {
            recordingCanvas = null
            node.endRecording()
        }
        canvas.drawRenderNode(node)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child === effectView && canvas === recordingCanvas) return true
        return super.drawChild(canvas, child, drawingTime)
    }
}
