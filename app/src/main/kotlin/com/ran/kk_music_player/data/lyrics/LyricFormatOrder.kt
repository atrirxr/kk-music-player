/*
 * Portions adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/utils/lyrics/ and src/services/localMusicService.ts (TypeScript).
 * Copyright (c) chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin for kk player's local/embedded song lyric parsing.
 */

package com.ran.kk_music_player.data.lyrics

import android.content.Context

/** 同名歌词文件的格式优先级，以及用户偏好持久化。`.fia` 始终最优先。 */
object LyricFormatOrder {
    val DEFAULT: List<String> = listOf("lrc", "vtt", "ttml", "qrc", "yrc", "krc")
    private val SUPPORTED = DEFAULT.toSet()
    const val MAX_PRIORITY = Int.MAX_VALUE

    fun normalize(value: List<String>?): List<String> {
        val order = ArrayList<String>()
        value?.forEach { raw ->
            val format = raw.trim().lowercase()
            if (format in SUPPORTED && format !in order) order.add(format)
        }
        DEFAULT.forEach { if (it !in order) order.add(it) }
        return order
    }

    fun parse(value: String?): List<String> {
        if (value.isNullOrBlank()) return normalize(null)
        val parts = value.split(',').map { it.trim() }
        // 单值视为损坏/旧格式（合法顺序始终含多种格式），回退默认顺序。
        return normalize(if (parts.size < 2) emptyList() else parts)
    }

    fun encode(order: List<String>): String = normalize(order).joinToString(",")

    fun isSame(left: List<String>, right: List<String>): Boolean = left == right

    /** 数值越小越优先；`.t.lrc` / `.t.vtt` 与其基础格式同级。 */
    fun filePriority(fileName: String, order: List<String>): Int {
        val extension = fileName.substringAfterLast('.', "").lowercase()
        if (extension == "fia") return -1
        if (extension !in SUPPORTED) return MAX_PRIORITY
        val index = order.indexOf(extension)
        return if (index < 0) MAX_PRIORITY else index
    }
}

object LyricPrefs {
    private const val PREFS = "kk_lyric_prefs"
    private const val KEY_FORMAT_ORDER = "local_lyric_format_order"
    private const val KEY_CAPTION_FALLBACK_ORIGINAL = "caption_fallback_original"

    fun formatOrder(context: Context): List<String> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_FORMAT_ORDER, null)
        return LyricFormatOrder.parse(raw)
    }

    fun setFormatOrder(context: Context, order: List<String>) {
        val normalized = LyricFormatOrder.normalize(order)
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_FORMAT_ORDER, LyricFormatOrder.encode(normalized)).apply()
        LyricsRepository.clearMemoryCache()
    }

    /** 小歌词在当前行没有译文时是否回退显示该行原文。 */
    fun captionFallbackOriginal(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_CAPTION_FALLBACK_ORIGINAL, true)

    fun setCaptionFallbackOriginal(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_CAPTION_FALLBACK_ORIGINAL, enabled).apply()
    }
}
