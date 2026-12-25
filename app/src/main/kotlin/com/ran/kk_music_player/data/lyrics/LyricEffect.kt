package com.ran.kk_music_player.data.lyrics

import android.content.Context

/** 歌词页的动态歌词效果。 */
enum class LyricEffect(val id: String, val label: String) {
    /** 商籁：分镜排版的动态歌词 PV。 */
    SONNET("sonnet", "商籁"),

    /** 绘光：体积光 + 烟雾 + 逐字点亮的歌词 PV。 */
    LUMIERE("lumiere", "绘光");

    companion object {
        fun fromId(id: String?): LyricEffect = values().firstOrNull { it.id == id } ?: SONNET
    }
}

object LyricEffectPrefs {
    private const val PREFS = "kk_lyric_prefs"
    private const val KEY_EFFECT = "lyric_effect"

    fun effect(context: Context): LyricEffect =
        LyricEffect.fromId(
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_EFFECT, null)
        )

    fun setEffect(context: Context, effect: LyricEffect) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_EFFECT, effect.id).apply()
    }
}
