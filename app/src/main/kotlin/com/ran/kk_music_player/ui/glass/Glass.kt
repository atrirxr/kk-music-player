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
import android.os.PowerManager

/** Liquid glass 全局开关与省电模式降级判断（与 meetube 的 Glass 一致）。 */
object Glass {
    private const val PREFS = "kk_glass_prefs"
    private const val KEY_LIQUID = "liquid_glass"

    /** 用户在设置中的偏好（不受省电模式影响，用于 Switch 显示）。 */
    fun isLiquidEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LIQUID, true)

    /** 当前实际是否启用完整液态玻璃（省电模式下自动降级为普通毛玻璃）。 */
    fun isLiquid(context: Context): Boolean {
        if (!isLiquidEnabled(context)) return false
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isPowerSaveMode != true
    }

    fun setLiquidEnabled(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LIQUID, on).apply()
    }
}
