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

import com.ran.kk_music_player.ui.sonnet.LyricWord
import com.ran.kk_music_player.ui.sonnet.SonnetLine

/** Folia 导出的 `.fia` 歌词文档（带版本号的 LyricData JSON 信封）。 */
object FoliaLyricDocument {
    const val FORMAT = "folia-lyricdata"
    const val VERSION = 1

    fun looksLike(text: String): Boolean {
        val trimmed = text.removePrefix("\uFEFF").trimStart()
        return trimmed.startsWith("{") && trimmed.contains("\"$FORMAT\"")
    }

    fun parse(text: String): List<SonnetLine>? {
        if (!looksLike(text)) return null
        val root = runCatching { MiniJson.parse(text.removePrefix("\uFEFF")) }
            .getOrNull()?.asJsonMap() ?: return null
        if (root["format"] != FORMAT) return null
        val version = root["version"].asFiniteNumber()?.toInt() ?: return null
        if (version != VERSION) return null
        val lyrics = root["lyrics"].asJsonMap() ?: return null
        val rawLines = lyrics["lines"].asJsonList() ?: return null
        if (rawLines.any { !isValidLine(it) }) return null
        val lines = rawLines.mapNotNull { sanitizeLine(it.asJsonMap() ?: return@mapNotNull null) }
            .sortedBy { it.startTime }
        return lines
    }

    private fun isValidWord(value: Any?): Boolean {
        val map = value.asJsonMap() ?: return false
        return map["text"] is String &&
            map["startTime"].asFiniteNumber() != null &&
            map["endTime"].asFiniteNumber() != null
    }

    private fun isValidLine(value: Any?): Boolean {
        val map = value.asJsonMap() ?: return false
        val words = map["words"].asJsonList() ?: return false
        return map["fullText"] is String &&
            map["startTime"].asFiniteNumber() != null &&
            map["endTime"].asFiniteNumber() != null &&
            words.all { isValidWord(it) }
    }

    private fun sanitizeLine(map: Map<String, Any?>): SonnetLine? {
        val text = map["fullText"] as? String ?: return null
        val start = map["startTime"].asFiniteNumber() ?: return null
        val rawEnd = map["endTime"].asFiniteNumber() ?: return null
        val words = map["words"].asJsonList().orEmpty().mapNotNull { item ->
            val word = item.asJsonMap() ?: return@mapNotNull null
            val wordText = word["text"] as? String ?: return@mapNotNull null
            val wordStart = word["startTime"].asFiniteNumber() ?: return@mapNotNull null
            val wordEnd = word["endTime"].asFiniteNumber() ?: return@mapNotNull null
            LyricWord(wordText, wordStart, wordEnd)
        }
        return SonnetLine(
            startTime = start,
            endTime = maxOf(rawEnd, start),
            text = text,
            words = words,
            isChorus = map["isChorus"] as? Boolean ?: false,
            translation = map["translation"] as? String,
            romanization = map["romanization"] as? String
        )
    }
}
