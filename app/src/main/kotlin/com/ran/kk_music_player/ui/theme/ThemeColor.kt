package com.ran.kk_music_player.ui.theme

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.graphics.drawable.DrawableCompat
import com.google.android.material.textfield.TextInputLayout
import com.ran.kk_music_player.R
import com.ran.kk_music_player.ui.glass.GlassSlider

/**
 * 全局主题强调色：替换默认红色（#FF453A）在图标 tint、开关轨道、滑块填充、
 * 分段按钮背景、输入框描边与进度指示器等位置的用色。
 */
object ThemeColor {
    private const val PREFS = "kk_theme_color_prefs"
    private const val KEY_ACCENT = "accent_color"

    const val DEFAULT_ACCENT = 0xFFFF453A.toInt()

    /** 16 种主流快捷色盘颜色（含默认红）。 */
    val PRESET_COLORS = intArrayOf(
        0xFFFF453A.toInt(), 0xFFFF7A45.toInt(), 0xFFFF9F0A.toInt(), 0xFFFFD60A.toInt(),
        0xFF32D74B.toInt(), 0xFFA3E635.toInt(), 0xFF00C7BE.toInt(), 0xFF0A84FF.toInt(),
        0xFF5AC8FA.toInt(), 0xFF5E5CE6.toInt(), 0xFFBF5AF2.toInt(), 0xFFFF375F.toInt(),
        0xFFFF55A3.toInt(), 0xFF64D2FF.toInt(), 0xFFA2845E.toInt(), 0xFFFFFFFF.toInt()
    )

    fun accent(context: Context): Int =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_ACCENT, DEFAULT_ACCENT) or 0xFF000000.toInt()

    fun setAccent(context: Context, color: Int) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_ACCENT, color or 0xFF000000.toInt()).apply()
    }

    /** 每个 View 缓存一份“未改色前的原始色表模板”，保证从任意颜色再切到任意颜色都准确。 */
    private class Templates {
        var icon: ColorStateList? = null
        var text: Int? = null
        var bg: ColorStateList? = null
        var thumb: ColorStateList? = null
        var track: ColorStateList? = null
        var progress: ColorStateList? = null
        var stroke: Boolean = false
        var hint: ColorStateList? = null
    }

    private val STATE_ROWS: List<IntArray> = listOf(
        intArrayOf(android.R.attr.state_checked, android.R.attr.state_enabled),
        intArrayOf(android.R.attr.state_selected, android.R.attr.state_enabled),
        intArrayOf(android.R.attr.state_pressed, android.R.attr.state_enabled),
        intArrayOf(android.R.attr.state_focused, android.R.attr.state_enabled),
        intArrayOf(android.R.attr.state_checked),
        intArrayOf(-android.R.attr.state_checked, -android.R.attr.state_selected, android.R.attr.state_enabled),
        intArrayOf(android.R.attr.state_enabled),
        intArrayOf(-android.R.attr.state_enabled),
        intArrayOf()
    )

    private fun matchesBase(color: Int): Boolean =
        (color and 0x00FFFFFF) == (DEFAULT_ACCENT and 0x00FFFFFF)

    private fun remap(template: ColorStateList, target: Int): ColorStateList {
        val states = arrayOfNulls<IntArray>(STATE_ROWS.size)
        val colors = IntArray(STATE_ROWS.size)
        STATE_ROWS.forEachIndexed { i, st ->
            states[i] = st
            val c = template.getColorForState(st, template.defaultColor)
            colors[i] = if (matchesBase(c)) (Color.alpha(c) shl 24) or (target and 0x00FFFFFF) else c
        }
        return ColorStateList(states, colors)
    }

    private fun hasAccent(list: ColorStateList?): Boolean {
        if (list == null) return false
        if (matchesBase(list.defaultColor)) return true
        val probes = intArrayOf(
            android.R.attr.state_checked,
            android.R.attr.state_selected,
            android.R.attr.state_pressed,
            android.R.attr.state_enabled,
            -android.R.attr.state_checked,
            -android.R.attr.state_enabled
        )
        for (p in probes) {
            if (matchesBase(list.getColorForState(intArrayOf(p), list.defaultColor))) return true
        }
        return false
    }

    fun applyToViewTree(root: View) {
        applyToView(root)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                applyToViewTree(root.getChildAt(i))
            }
        }
    }

    private fun applyToView(view: View) {
        val target = accent(view.context)
        val templates = (view.getTag(R.id.tag_theme_accent) as? Templates) ?: Templates().also {
            view.setTag(R.id.tag_theme_accent, it)
        }

        // 1. 图标 tint：同时写 ImageView 属性与底层 Drawable，避免 AppCompat 内部 tint 缓存覆盖。
        if (view is ImageView) {
            if (templates.icon == null) {
                val cur = view.imageTintList
                if (hasAccent(cur)) templates.icon = cur
            }
            val template = templates.icon
            if (template != null) {
                val csl = remap(template, target)
                ImageViewCompat.setImageTintList(view, csl)
                view.drawable?.let { d ->
                    DrawableCompat.setTintList(d, csl)
                    d.invalidateSelf()
                }
            }
        }

        // 2. 纯色强调文字（如云音乐「断开连接」）。
        if (view is TextView && view !is CompoundButton && view.id != R.id.textTitle) {
            if (templates.text == null && matchesBase(view.currentTextColor)) {
                templates.text = view.currentTextColor
            }
            if (templates.text != null) view.setTextColor(target)
        }

        // 3. 按钮背景染色（如云音乐「连接」按钮 backgroundTint）。
        val isSegment = view.id == R.id.segEffectSonnet || view.id == R.id.segEffectLumiere
        if (!isSegment) {
            if (templates.bg == null) {
                val cur = view.backgroundTintList
                if (hasAccent(cur)) templates.bg = cur
            }
            val template = templates.bg
            if (template != null) {
                view.backgroundTintMode = PorterDuff.Mode.SRC_IN
                view.backgroundTintList = remap(template, target)
            }
        }

        // 4. 开关轨道与勾选框按钮。
        if (view is SwitchCompat) {
            if (templates.track == null && hasAccent(view.trackTintList)) {
                templates.track = view.trackTintList
            }
            val template = templates.track
            if (template != null) {
                val csl = remap(template, target)
                view.trackTintList = csl
                view.refreshDrawableState()
                view.jumpDrawablesToCurrentState()
                view.invalidate()
            }
        } else if (view is CompoundButton) {
            if (templates.thumb == null && hasAccent(view.buttonTintList)) {
                templates.thumb = view.buttonTintList
            }
            val template = templates.thumb
            if (template != null) {
                val csl = remap(template, target)
                view.buttonTintList = csl
                view.buttonDrawable?.let { d ->
                    DrawableCompat.setTintList(d, csl)
                    d.invalidateSelf()
                }
            }
        }

        // 5. 加载进度圈。
        if (view is ProgressBar && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            if (templates.progress == null && hasAccent(view.indeterminateTintList)) {
                templates.progress = view.indeterminateTintList
            }
            val template = templates.progress
            if (template != null) view.indeterminateTintList = remap(template, target)
        }

        // 6. 输入框描边与聚焦提示色。
        if (view is TextInputLayout) {
            if (!templates.stroke && matchesBase(view.boxStrokeColor)) templates.stroke = true
            if (templates.stroke) view.boxStrokeColor = target

            if (templates.hint == null && hasAccent(view.hintTextColor)) {
                templates.hint = view.hintTextColor
            }
            val template = templates.hint
            if (template != null) view.hintTextColor = remap(template, target)
        }

        // 7. 歌词动效分段按钮：SRC_IN 只染选中的实心块，透明未选态不受影响。
        if (isSegment) {
            view.backgroundTintMode = PorterDuff.Mode.SRC_IN
            view.backgroundTintList = ColorStateList.valueOf(target)
        }

        // 8. 玻璃滑块轨道填充色（fillColor 动态读取 ThemeColor）。
        if (view is GlassSlider) view.invalidate()

        view.invalidate()
    }
}
