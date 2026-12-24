package com.ran.kk_music_player.playback

import android.content.Context
import androidx.media3.common.Player

object PlaybackPrefs {
    private const val PREFS_NAME = "playback_prefs"
    private const val KEY_SHUFFLE = "shuffle_enabled"
    private const val KEY_REPEAT = "repeat_mode"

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
