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

/** 歌词格式枚举与内容/文件名格式嗅探。 */
enum class LyricParseFormat {
    LRC, ENHANCED_LRC, VTT, TTML, YRC, QRC, KRC, AWLRC;

    val id: String
        get() = when (this) {
            LRC -> "lrc"
            ENHANCED_LRC -> "enhanced-lrc"
            VTT -> "vtt"
            TTML -> "ttml"
            YRC -> "yrc"
            QRC -> "qrc"
            KRC -> "krc"
            AWLRC -> "awlrc"
        }
}

object LyricFormatDetection {
    private val VTT_TIMING_LINE = Regex(
        "(?:^|\\n)\\s*(?:\\d{2}:)?\\d{2}:\\d{2}\\.\\d{3}\\s*-->\\s*(?:\\d{2}:)?\\d{2}:\\d{2}\\.\\d{3}",
        RegexOption.MULTILINE
    )
    private val ENHANCED_LRC_ANGLE = Regex("<\\d{2}:\\d{2}[.:]\\d{2,3}>")
    private val ENHANCED_LRC_INLINE_BRACKET = Regex(
        "(?:^|\\n)\\s*\\[\\d{2}:\\d{2}[.:]\\d{2,3}][^\\[\\]\\n]+(?:\\[\\d{2}:\\d{2}[.:]\\d{2,3}][^\\[\\]\\n]*)+",
        RegexOption.MULTILINE
    )
    private val TTML_ROOT = Regex("<tt(?:\\s|>)", RegexOption.IGNORE_CASE)

    fun detect(content: String?): LyricParseFormat {
        val normalized = content?.removePrefix("\uFEFF")?.trim().orEmpty()
        if (normalized.isEmpty()) return LyricParseFormat.LRC

        if (TTML_ROOT.containsMatchIn(normalized) && (
                normalized.contains("http://www.w3.org/ns/ttml") ||
                    normalized.contains("itunes:timing=") ||
                    normalized.contains("ttm:agent=") ||
                    normalized.contains("ttm:role=")
                )
        ) {
            return LyricParseFormat.TTML
        }
        if (normalized.startsWith("WEBVTT") || VTT_TIMING_LINE.containsMatchIn(normalized)) {
            return LyricParseFormat.VTT
        }
        if (ENHANCED_LRC_ANGLE.containsMatchIn(normalized) ||
            ENHANCED_LRC_INLINE_BRACKET.containsMatchIn(LyricParserCore.normalizeLrcLineHeads(normalized))
        ) {
            return LyricParseFormat.ENHANCED_LRC
        }
        return LyricParseFormat.LRC
    }

    fun resolveExplicitFileFormat(fileName: String?): LyricParseFormat? {
        return when (LyricFileDecoding.lowercaseExtension(fileName.orEmpty())) {
            "vtt" -> LyricParseFormat.VTT
            "ttml" -> LyricParseFormat.TTML
            "qrc" -> LyricParseFormat.QRC
            "yrc" -> LyricParseFormat.YRC
            "krc" -> LyricParseFormat.KRC
            else -> null
        }
    }

    fun fromId(id: String?): LyricParseFormat = when (id?.lowercase()) {
        "enhanced-lrc" -> LyricParseFormat.ENHANCED_LRC
        "vtt" -> LyricParseFormat.VTT
        "ttml" -> LyricParseFormat.TTML
        "yrc" -> LyricParseFormat.YRC
        "qrc" -> LyricParseFormat.QRC
        "krc" -> LyricParseFormat.KRC
        "awlrc" -> LyricParseFormat.AWLRC
        else -> LyricParseFormat.LRC
    }
}
