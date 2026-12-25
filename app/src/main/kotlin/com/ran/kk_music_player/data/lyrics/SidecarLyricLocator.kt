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

import java.util.Locale

data class SidecarSelection(val main: String? = null, val translation: String? = null)

/** 同目录 sidecar 歌词命名匹配与格式优先级选优（兼容 `track.lrc` 与 `track.mp3.lrc`）。 */
object SidecarLyricLocator {
    private val AUDIO_EXTENSIONS = listOf(
        "mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "ape", "aiff", "dsf", "wv", "mp4", "mka"
    )
    private val LYRIC_EXTENSION = Regex("\\.(lrc|vtt|ttml|qrc|yrc|krc|fia)$", RegexOption.IGNORE_CASE)
    private val TRANSLATION_EXTENSION = Regex("\\.t\\.(lrc|vtt)$", RegexOption.IGNORE_CASE)
    private val AUDIO_EXTENSION_REGEX = Regex(
        "\\.(" + AUDIO_EXTENSIONS.joinToString("|") + ")$",
        RegexOption.IGNORE_CASE
    )

    fun isTranslationLyricFile(fileName: String): Boolean = TRANSLATION_EXTENSION.containsMatchIn(fileName)

    fun isLyricFile(fileName: String): Boolean =
        !isTranslationLyricFile(fileName) && LYRIC_EXTENSION.containsMatchIn(fileName)

    fun stripAudioExtension(path: String): String = AUDIO_EXTENSION_REGEX.replace(path, "")

    fun sidecarBasePath(filePath: String, translation: Boolean): String {
        val withoutLyricSuffix = if (translation) {
            TRANSLATION_EXTENSION.replace(filePath, "")
        } else {
            LYRIC_EXTENSION.replace(filePath, "")
        }
        return stripAudioExtension(withoutLyricSuffix)
    }

    fun selectSidecarNames(
        fileNames: List<String>,
        audioFileName: String,
        order: List<String>
    ): SidecarSelection {
        val normalizedOrder = LyricFormatOrder.normalize(order)
        val targetBase = stripAudioExtension(audioFileName)
        var main: String? = null
        var mainPriority = LyricFormatOrder.MAX_PRIORITY
        var translation: String? = null
        var translationPriority = LyricFormatOrder.MAX_PRIORITY

        for (name in fileNames.sorted()) {
            val isTranslation = isTranslationLyricFile(name)
            val isLyric = !isTranslation && isLyricFile(name)
            if (!isTranslation && !isLyric) continue
            val base = sidecarBasePath(name, isTranslation)
            if (!base.equals(targetBase, ignoreCase = true)) continue
            val priority = LyricFormatOrder.filePriority(name, normalizedOrder)
            if (isTranslation) {
                if (translation == null || priority < translationPriority) {
                    translation = name
                    translationPriority = priority
                }
            } else {
                if (main == null || priority < mainPriority) {
                    main = name
                    mainPriority = priority
                }
            }
        }
        return SidecarSelection(main, translation)
    }

    fun audioStem(audioFileName: String): String = audioFileName.substringBeforeLast('.', audioFileName)

    /** 远程目录无法列举时按格式优先级猜测 sidecar 文件名。 */
    fun fallbackCandidateNames(audioFileName: String, order: List<String>, translation: Boolean): List<String> {
        val normalizedOrder = LyricFormatOrder.normalize(order)
        val stem = audioStem(audioFileName)
        val names = LinkedHashSet<String>()
        if (translation) {
            for (format in normalizedOrder) {
                if (format != "lrc" && format != "vtt") continue
                names.add("$stem.t.$format")
                names.add("$audioFileName.t.$format")
            }
            return names.toList()
        }
        names.add("$stem.fia")
        names.add("$audioFileName.fia")
        for (format in normalizedOrder) {
            names.add("$stem.$format")
            names.add("$audioFileName.$format")
        }
        return names.toList()
    }

    fun extensionOf(fileName: String): String = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
}
