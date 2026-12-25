package com.ran.kk_music_player.ui.glass

import android.content.Context

/** 底部导航栏空闲收缩时长偏好。 */
object NavPrefs {
    private const val PREFS = "kk_nav_prefs"
    private const val KEY_IDLE_MS = "idle_collapse_ms"

    const val DEFAULT_IDLE_SECONDS = 5
    const val MIN_IDLE_SECONDS = 1
    const val MAX_IDLE_SECONDS = 60

    fun idleSeconds(context: Context): Int {
        val ms = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_IDLE_MS, DEFAULT_IDLE_SECONDS * 1000L)
        return (ms / 1000L).toInt().coerceIn(MIN_IDLE_SECONDS, MAX_IDLE_SECONDS)
    }

    fun idleMs(context: Context): Long = idleSeconds(context) * 1000L

    fun setIdleSeconds(context: Context, seconds: Int) {
        val clamped = seconds.coerceIn(MIN_IDLE_SECONDS, MAX_IDLE_SECONDS)
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(KEY_IDLE_MS, clamped * 1000L).apply()
    }
}
