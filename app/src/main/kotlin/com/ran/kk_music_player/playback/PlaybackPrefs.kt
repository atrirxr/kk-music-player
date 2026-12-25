package com.ran.kk_music_player.playback

import android.content.Context
import androidx.media3.common.Player

object PlaybackPrefs {
    private const val PREFS_NAME = "playback_prefs"
    private const val KEY_SHUFFLE = "shuffle_enabled"
    private const val KEY_REPEAT = "repeat_mode"
    private const val KEY_NOTIFICATION_BAR = "notification_bar_enabled"
    private const val KEY_SHUFFLE_BUTTONS_VISIBLE = "shuffle_buttons_visible"

    /** 是否在播放页显示顺序 / 随机两个圆形按钮；默认开启。 */
    fun loadShuffleButtonsVisible(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHUFFLE_BUTTONS_VISIBLE, true)
    }

    fun setShuffleButtonsVisible(context: Context, visible: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHUFFLE_BUTTONS_VISIBLE, visible).apply()
    }

    /** 是否显示系统通知栏播放卡片；默认开启，保持原有行为。 */
    fun loadNotificationBarEnabled(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_NOTIFICATION_BAR, true)
    }

    fun setNotificationBarEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_NOTIFICATION_BAR, enabled).apply()
    }

    fun loadShuffle(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHUFFLE, false)
    }

    fun saveShuffle(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHUFFLE, enabled).apply()
    }

    fun loadRepeatMode(context: Context): Int {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_REPEAT, Player.REPEAT_MODE_ALL)
    }

    fun saveRepeatMode(context: Context, mode: Int) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_REPEAT, mode).apply()
    }
}
