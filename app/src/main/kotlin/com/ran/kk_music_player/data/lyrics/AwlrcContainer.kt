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

/** 洛雪音乐（LX Music）LRC 末尾的 `[awlrc:...]` 容器：权威原文/翻译/罗马音/逐字轨。 */
data class AwlrcContainerTracks(
    val lrc: String? = null,
    val tlrc: String? = null,
    val rlrc: String? = null,
    val awlrc: String? = null
)

object AwlrcContainer {
    private val CONTAINER_REGEX = Regex("\\[awlrc:(.+)]")
    private val CJK_SCRIPT = Regex("[\\u3400-\\u9fff\\uf900-\\ufaff\\u3040-\\u30ff\\uac00-\\ud7af]")
    private val LATIN_LETTER = Regex("[A-Za-z]")

    private fun isHanTransliteration(track: String): Boolean {
        val cjk = CJK_SCRIPT.findAll(track).count()
        val latin = LATIN_LETTER.findAll(track).count()
        return cjk > latin
    }

    fun extract(content: String?): AwlrcContainerTracks? {
        val match = CONTAINER_REGEX.find(content.orEmpty()) ?: return null
        var lrc: String? = null
        var tlrc: String? = null
        var rlrc: String? = null
        var awlrc: String? = null
        var decodedAny = false

        for (segment in match.groupValues[1].split(',')) {
            val separatorIndex = segment.indexOf(':')
            if (separatorIndex <= 0) continue
            val key = segment.substring(0, separatorIndex)
            if (key != "lrc" && key != "tlrc" && key != "rlrc" && key != "awlrc") continue
            val decoded = runCatching { Base64Codec.decodeUtf8(segment.substring(separatorIndex + 1)) }.getOrNull()
            if (decoded.isNullOrBlank()) continue
            when (key) {
                "lrc" -> lrc = decoded
                "tlrc" -> tlrc = decoded
                "rlrc" -> rlrc = decoded
                "awlrc" -> awlrc = decoded
            }
            decodedAny = true
        }
        if (rlrc != null && isHanTransliteration(rlrc)) rlrc = null
        return if (decodedAny) AwlrcContainerTracks(lrc, tlrc, rlrc, awlrc) else null
    }
}
