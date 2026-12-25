package com.ran.kk_music_player.ui.glass

import android.content.Context

/** 底部导航栏空闲收缩时长偏好。 */
object NavPrefs {
    private const val PREFS = "kk_nav_prefs"
    private const val KEY_IDLE_MS = "idle_collapse_ms"
    private const val KEY_STATUS_BAR_HIDDEN = "status_bar_hidden"

    /** 是否隐藏顶部系统状态栏（时间、电量、信号栏）。 */
    fun statusBarHidden(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_STATUS_BAR_HIDDEN, false)

    fun setStatusBarHidden(context: Context, hidden: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_STATUS_BAR_HIDDEN, hidden).apply()
    }

    const val DEFAULT_IDLE_SECONDS = 5
    const val MIN_IDLE_SECONDS = 1
    const val MAX_IDLE_SECONDS = 60

    /** 不自动收缩（idleSeconds 返回 0）。 */
    const val IDLE_NEVER = 0
    val IDLE_PRESETS = intArrayOf(1, 3, 5, 10, 20, 30, 60)

    fun idleSeconds(context: Context): Int {
        val ms = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_IDLE_MS, DEFAULT_IDLE_SECONDS * 1000L)
        if (ms <= 0L) return IDLE_NEVER
        return nearestPreset((ms / 1000L).toInt())
    }

    /** 返回自动收缩延迟毫秒；0 表示不自动收缩。 */
    fun idleMs(context: Context): Long {
        val seconds = idleSeconds(context)
        return if (seconds <= 0) 0L else seconds * 1000L
    }

    fun setIdleSeconds(context: Context, seconds: Int) {
        val ms = if (seconds <= 0) 0L else nearestPreset(seconds) * 1000L
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(KEY_IDLE_MS, ms).apply()
    }

    private fun nearestPreset(seconds: Int): Int {
        return IDLE_PRESETS.minByOrNull { kotlin.math.abs(it - seconds) } ?: DEFAULT_IDLE_SECONDS
    }
}
