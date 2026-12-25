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

import com.ran.kk_music_player.ui.sonnet.SonnetLine

data class EmbeddedLyricTag(
    val text: String,
    val language: String? = null,
    val descriptor: String? = null
)

data class RawLocalFileLyric(
    val lrcContent: String,
    val tLrcContent: String? = null,
    val rLrcContent: String? = null,
    val formatHint: LyricParseFormat? = null
)

data class RawEmbeddedLyric(
    val usltTags: List<EmbeddedLyricTag>? = null,
    val textContent: String? = null,
    val translationContent: String? = null
)

data class EmbeddedLrcNormalizationResult(
    val mainText: String,
    val translationText: String,
    val romanizationText: String = ""
)

object EmbeddedLrcNormalization {
    private val TRANSLATION_TIMESTAMP =
        Regex("(?:\\[\\d+(?::\\d+){0,2}[.:]\\d+\\]|<\\d{2}:\\d{2}[.:]\\d{2,3}>)")

    private fun isTranslationUsltTag(tag: EmbeddedLyricTag): Boolean {
        val language = tag.language?.lowercase()
        val descriptor = tag.descriptor?.lowercase().orEmpty()
        return language == "chi" || language == "zho" ||
            descriptor.contains("translation") || descriptor.contains("trans")
    }

    fun normalizeEmbeddedLrcText(textContent: String?, translationContent: String? = null): EmbeddedLrcNormalizationResult {
        if (textContent.isNullOrEmpty()) return EmbeddedLrcNormalizationResult("", "")
        val split = LyricParserCore.splitCombinedTimeline(textContent)
        val hasTranslationTimestamp = TRANSLATION_TIMESTAMP.containsMatchIn(translationContent.orEmpty())
        val translation = if (hasTranslationTimestamp) {
            translationContent.orEmpty()
        } else {
            split.trans.ifEmpty { translationContent.orEmpty() }
        }
        return EmbeddedLrcNormalizationResult(split.main, translation, split.romanization)
    }

    fun normalizeEmbeddedUsltTags(tags: List<EmbeddedLyricTag>?): EmbeddedLrcNormalizationResult {
        if (tags.isNullOrEmpty()) return EmbeddedLrcNormalizationResult("", "")
        if (tags.size == 1) return normalizeEmbeddedLrcText(tags[0].text)
        val translationTag = tags.firstOrNull { isTranslationUsltTag(it) }
        if (translationTag != null) {
            val mainTag = tags.firstOrNull { it !== translationTag }
            return normalizeEmbeddedLrcText(mainTag?.text, translationTag.text)
        }
        return normalizeEmbeddedLrcText(tags[0].text, tags[1].text)
    }

    fun mainTextOf(song: LocalSongLyricRecord): String? {
        if (song.embeddedTags?.isNotEmpty() == true) return normalizeEmbeddedUsltTags(song.embeddedTags).mainText
        if (song.embeddedLyricsContent != null) {
            return normalizeEmbeddedLrcText(song.embeddedLyricsContent, song.embeddedTranslationLyricsContent).mainText
        }
        return null
    }
}

object LyricParserFactory {
    fun parseLocal(source: RawLocalFileLyric, includeInterludes: Boolean = true): List<SonnetLine>? {
        if (source.lrcContent.isEmpty()) return null
        FoliaLyricDocument.parse(source.lrcContent)?.let { return it }

        val container = AwlrcContainer.extract(source.lrcContent)
        if (container?.awlrc != null || container?.lrc != null) {
            val translation = source.tLrcContent.orEmpty().ifEmpty { container.tlrc.orEmpty() }
            val romanization = source.rLrcContent.orEmpty().ifEmpty { container.rlrc.orEmpty() }
            return if (container.awlrc != null) {
                LyricParserCore.parseAwlrc(container.awlrc, translation, romanization, includeInterludes)
            } else {
                LyricParserCore.parseLrc(container.lrc.orEmpty(), translation, romanization, includeInterludes)
            }
        }

        var mainLrc = source.lrcContent
        var transLrc = source.tLrcContent.orEmpty()
        var romanizationLrc = source.rLrcContent.orEmpty()
        var format = source.formatHint ?: LyricFormatDetection.detect(mainLrc)
        if (format != LyricParseFormat.TTML) {
            val split = LyricParserCore.splitCombinedTimeline(mainLrc)
            mainLrc = split.main
            if (transLrc.isEmpty()) transLrc = split.trans
            if (romanizationLrc.isEmpty()) romanizationLrc = split.romanization
            format = source.formatHint ?: LyricFormatDetection.detect(mainLrc)
        }
        return LyricParserCore.parseByFormat(format, mainLrc, transLrc, romanizationLrc, includeInterludes)
    }

    fun parseEmbedded(source: RawEmbeddedLyric, includeInterludes: Boolean = true): List<SonnetLine>? {
        val normalized = when {
            !source.usltTags.isNullOrEmpty() -> EmbeddedLrcNormalization.normalizeEmbeddedUsltTags(source.usltTags)
            source.textContent != null -> EmbeddedLrcNormalization.normalizeEmbeddedLrcText(
                source.textContent, source.translationContent
            )
            else -> return null
        }
        var mainLrc = normalized.mainText
        if (mainLrc.isEmpty()) return null
        var transLrc = normalized.translationText
        var romanizationLrc = normalized.romanizationText

        val container = AwlrcContainer.extract(mainLrc)
        if (container?.awlrc != null || container?.lrc != null) {
            val translation = transLrc.ifEmpty { container.tlrc.orEmpty() }
            val romanization = container.rlrc ?: romanizationLrc
            return if (container.awlrc != null) {
                LyricParserCore.parseAwlrc(container.awlrc, translation, romanization, includeInterludes)
            } else {
                LyricParserCore.parseLrc(container.lrc.orEmpty(), translation, romanization, includeInterludes)
            }
        }
        val format = LyricFormatDetection.detect(mainLrc)
        return LyricParserCore.parseByFormat(format, mainLrc, transLrc, romanizationLrc, includeInterludes)
    }
}

enum class ActiveLyricsSource { ONLINE, LOCAL, EMBEDDED }

data class LocalSongLyricRecord(
    val matchedLyrics: List<SonnetLine>? = null,
    val matchedIsPureMusic: Boolean = false,
    val localLyricsContent: String? = null,
    val localTranslationLyricsContent: String? = null,
    val localRomanizationLyricsContent: String? = null,
    val localLyricsFormat: LyricParseFormat? = null,
    val embeddedLyricsContent: String? = null,
    val embeddedTranslationLyricsContent: String? = null,
    val embeddedTags: List<EmbeddedLyricTag>? = null,
    val lyricsSource: String? = null,
    val markedPureMusic: Boolean = false
)

/** 本地歌曲歌词来源选择（显式选择 / 自动优先级）与解析。 */
object LocalSongLyrics {
    fun selectSource(song: LocalSongLyricRecord, priority: String = "online"): ActiveLyricsSource? {
        val hasEmbedded = !song.embeddedLyricsContent.isNullOrEmpty() || !song.embeddedTags.isNullOrEmpty()
        if (song.lyricsSource != null) {
            return when (song.lyricsSource) {
                "online" -> if (song.matchedLyrics != null || song.matchedIsPureMusic) ActiveLyricsSource.ONLINE else null
                "local" -> if (!song.localLyricsContent.isNullOrEmpty()) ActiveLyricsSource.LOCAL else null
                "embedded" -> if (hasEmbedded) ActiveLyricsSource.EMBEDDED else null
                else -> null
            }
        }
        if (song.markedPureMusic) return ActiveLyricsSource.ONLINE
        if (priority == "online" && song.matchedLyrics != null) return ActiveLyricsSource.ONLINE
        if (!song.localLyricsContent.isNullOrEmpty()) return ActiveLyricsSource.LOCAL
        if (hasEmbedded) return ActiveLyricsSource.EMBEDDED
        if (song.matchedLyrics != null) return ActiveLyricsSource.ONLINE
        return null
    }

    fun resolve(
        song: LocalSongLyricRecord,
        priority: String = "online",
        includeInterludes: Boolean = true
    ): Pair<List<SonnetLine>?, ActiveLyricsSource?> {
        val source = selectSource(song, priority) ?: return null to null
        return when (source) {
            ActiveLyricsSource.ONLINE -> song.matchedLyrics to ActiveLyricsSource.ONLINE
            ActiveLyricsSource.LOCAL -> LyricParserFactory.parseLocal(
                RawLocalFileLyric(
                    lrcContent = song.localLyricsContent.orEmpty(),
                    tLrcContent = song.localTranslationLyricsContent,
                    rLrcContent = song.localRomanizationLyricsContent,
                    formatHint = song.localLyricsFormat
                ),
                includeInterludes
            ) to ActiveLyricsSource.LOCAL
            ActiveLyricsSource.EMBEDDED -> LyricParserFactory.parseEmbedded(
                RawEmbeddedLyric(
                    usltTags = song.embeddedTags,
                    textContent = song.embeddedLyricsContent,
                    translationContent = song.embeddedTranslationLyricsContent
                ),
                includeInterludes
            ) to ActiveLyricsSource.EMBEDDED
        }
    }
}
