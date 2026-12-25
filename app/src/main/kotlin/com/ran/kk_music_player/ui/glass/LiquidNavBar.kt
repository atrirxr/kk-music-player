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

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import com.google.android.material.bottomnavigation.BottomNavigationView

/**
 * meetube NavStyle.LIQUID 样式落地：透明 tint、LiquidRod 实心折射玻璃、满圆角胶囊，
 * 选中标签的玻璃由 GlassView 用 LiquidRod(TAB) 绘制，主界面与歌词页底栏保持完全一致的尺寸与位置。
 */
object LiquidNavBar {
    private const val LIQUID_NAV_DP = 45f
    private const val LIQUID_PAD_DP = 8f
    private const val ICON_DP = 24f
    private const val LIQUID_TINT = 0x00000000

    fun applyMainBar(bar: GlassView, nav: BottomNavigationView) {
        applyBarBase(bar)
        val dp = bar.resources.displayMetrics.density
        val rowPx = Math.round(LIQUID_NAV_DP * dp)
        nav.labelVisibilityMode = BottomNavigationView.LABEL_VISIBILITY_UNLABELED
        nav.itemIconSize = Math.round(ICON_DP * dp)
        nav.minimumHeight = rowPx
        nav.getChildAt(0)?.minimumHeight = rowPx
        nav.itemBackground = ColorDrawable(Color.TRANSPARENT)
        nav.itemIconTintList = ColorStateList.valueOf(Color.WHITE)
        setHeight(nav, rowPx)
    }

    fun applyPlayerBar(bar: GlassView, row: View) {
        applyBarBase(bar)
        // 只加边缘白色折射高光，不加自发光内光晕（列表页不开启）。
        bar.setBarHighlightBoost(1f)
        setHeight(row, Math.round(LIQUID_NAV_DP * bar.resources.displayMetrics.density))
    }

    private fun applyBarBase(bar: GlassView) {
        val dp = bar.resources.displayMetrics.density
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            bar.setTint(LIQUID_TINT)
            bar.setBlur(0.5f)
        } else {
            bar.setTint(0x33000000)
            bar.setBlur(8f)
        }
        bar.setShape(999f * dp, true)
        bar.setRim(true)
        bar.setClipChildren(false)
        bar.setRod(true)
        val pad = Math.round(LIQUID_PAD_DP * dp)
        bar.setPadding(0, pad, 0, pad)
    }

    private fun setHeight(view: View, px: Int) {
        val lp = view.layoutParams
        if (lp.height != px) {
            lp.height = px
            view.layoutParams = lp
        }
    }
}
