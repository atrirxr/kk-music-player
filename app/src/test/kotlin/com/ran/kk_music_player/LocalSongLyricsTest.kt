package com.ran.kk_music_player

import com.ran.kk_music_player.data.lyrics.ActiveLyricsSource
import com.ran.kk_music_player.data.lyrics.EmbeddedLrcNormalization
import com.ran.kk_music_player.data.lyrics.EmbeddedLyricTag
import com.ran.kk_music_player.data.lyrics.LocalSongLyricRecord
import com.ran.kk_music_player.data.lyrics.LocalSongLyrics
import com.ran.kk_music_player.data.lyrics.LyricParserCore
import com.ran.kk_music_player.data.lyrics.LyricParserFactory
import com.ran.kk_music_player.data.lyrics.RawEmbeddedLyric
import com.ran.kk_music_player.data.lyrics.RawLocalFileLyric
import com.ran.kk_music_player.ui.sonnet.SonnetLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSongLyricsTest {
    private val matched = listOf(SonnetLine(0.0, 1.0, "Online"))

    @Test
    fun selectsSourceByExplicitChoiceAndAutomaticPriority() {
        val song = LocalSongLyricRecord(
            matchedLyrics = matched,
            localLyricsContent = "[00:00.00]Local",
            localLyricsFormat = null,
            embeddedLyricsContent = "[00:00.00]Embedded"
        )
        assertEquals(ActiveLyricsSource.ONLINE, LocalSongLyrics.selectSource(song, "online"))
        val online = LocalSongLyrics.resolve(song, "online", includeInterludes = false)
        assertEquals(ActiveLyricsSource.ONLINE, online.second)
        assertEquals("Online", online.first!![0].text)

        assertEquals(
            ActiveLyricsSource.LOCAL,
            LocalSongLyrics.selectSource(song.copy(matchedLyrics = null), "online")
        )
        assertEquals(
            ActiveLyricsSource.LOCAL,
            LocalSongLyrics.selectSource(song.copy(lyricsSource = "local"), "online")
        )
        assertEquals(
            ActiveLyricsSource.EMBEDDED,
            LocalSongLyrics.selectSource(
                song.copy(lyricsSource = "embedded", localLyricsContent = null, embeddedLyricsContent = null,
                    embeddedTags = listOf(EmbeddedLyricTag("[00:00.00]Tag")))
                , "online"
            )
        )
    }

    @Test
    fun markedPureMusicHidesAutomaticLyricsUnlessExplicitLocalOrEmbedded() {
        val marked = LocalSongLyricRecord(
            markedPureMusic = true,
            matchedIsPureMusic = true,
            matchedLyrics = null,
            localLyricsContent = "[00:00.00]Local",
            embeddedLyricsContent = "[00:00.00]Embedded"
        )
        assertEquals(ActiveLyricsSource.ONLINE, LocalSongLyrics.selectSource(marked, "local"))
        val resolved = LocalSongLyrics.resolve(marked, "local", includeInterludes = false)
        assertNull(resolved.first)
        assertEquals(ActiveLyricsSource.ONLINE, resolved.second)

        val explicitEmbedded = marked.copy(lyricsSource = "embedded")
        assertEquals(ActiveLyricsSource.EMBEDDED, LocalSongLyrics.selectSource(explicitEmbedded, "local"))
    }

    @Test
    fun parsesLocalFileWithTranslationAndCombinedTimeline() {
        val lines = LyricParserFactory.parseLocal(
            RawLocalFileLyric(
                lrcContent = "[00:01.00]君のことが好き\n[00:01.00]我喜欢你\n[00:01.00]Kimi no koto ga suki",
                tLrcContent = "[00:01.00]独立译文"
            ),
            includeInterludes = false
        )!!
        assertEquals(1, lines.size)
        assertEquals("君のことが好き", lines[0].text)
        assertEquals("独立译文", lines[0].translation)
        assertEquals("Kimi no koto ga suki", lines[0].romanization)

        val combinedOnly = LyricParserFactory.parseLocal(
            RawLocalFileLyric(
                lrcContent = "[00:01.00]君のことが好き\n[00:01.00]我喜欢你\n[00:01.00]Kimi no koto ga suki"
            ),
            includeInterludes = false
        )!!
        assertEquals("我喜欢你", combinedOnly[0].translation)
        assertEquals("Kimi no koto ga suki", combinedOnly[0].romanization)

        val withSeparateRomanization = LyricParserFactory.parseLocal(
            RawLocalFileLyric(
                lrcContent = "[00:01.00]君のことが好き\n[00:01.00]我喜欢你\n[00:01.00]Kimi no koto ga suki",
                rLrcContent = "[00:01.00]kimi no koto ga SUKI"
            ),
            includeInterludes = false
        )!!
        assertEquals("kimi no koto ga SUKI", withSeparateRomanization[0].romanization)
    }

    @Test
    fun parsesEmbeddedCombinedBodyWithSeparatePlainTranslationPreferringTimedBody() {
        val body = listOf(
            "[00:03.49]「一瞬のクオリア」",
            "[00:03.49]一瞬的感质",
            "[00:15.47]",
            "[00:18.25]埋もれた鉄くずから",
            "[00:18.25]在积埋的金属废墟中"
        ).joinToString("\n")
        val plainTranslation = listOf("一瞬的感质", "在积埋的金属废墟中").joinToString("\n")

        val normalized = EmbeddedLrcNormalization.normalizeEmbeddedLrcText(body, plainTranslation)
        assertEquals(
            listOf("[00:03.49]「一瞬のクオリア」", "[00:15.47]", "[00:18.25]埋もれた鉄くずから").joinToString("\n"),
            normalized.mainText
        )
        assertEquals(
            listOf("[00:03.49]一瞬的感质", "[00:18.25]在积埋的金属废墟中").joinToString("\n"),
            normalized.translationText
        )

        val lines = LyricParserFactory.parseEmbedded(
            RawEmbeddedLyric(textContent = body, translationContent = plainTranslation),
            includeInterludes = false
        )!!
        assertEquals(2, lines.size)
        assertEquals("「一瞬のクオリア」", lines[0].text)
        assertEquals("一瞬的感质", lines[0].translation)
        assertEquals("埋もれた鉄くずから", lines[1].text)
        assertEquals("在积埋的金属废墟中", lines[1].translation)
    }

    @Test
    fun embeddedUsltTagsPreferCompleteTimedTranslation() {
        val body = "[00:01.00]原文一\n[00:01.00]正文译文一\n[00:05.00]原文二"
        val independent = "[00:01.00]独立译文一\n[00:05.00]独立译文二"
        val cases = listOf(
            RawEmbeddedLyric(textContent = body, translationContent = independent),
            RawEmbeddedLyric(usltTags = listOf(EmbeddedLyricTag(body), EmbeddedLyricTag(independent, language = "zho"))),
            RawEmbeddedLyric(usltTags = listOf(EmbeddedLyricTag(body), EmbeddedLyricTag(independent)))
        )
        for (source in cases) {
            val lines = LyricParserFactory.parseEmbedded(source, includeInterludes = false)!!
            assertEquals(2, lines.size)
            assertEquals("原文一", lines[0].text)
            assertEquals("独立译文一", lines[0].translation)
            assertEquals(5.0, lines[0].endTime, 0.0001)
            assertEquals("原文二", lines[1].text)
            assertEquals("独立译文二", lines[1].translation)
        }
    }

    @Test
    fun embeddedUsltTagsUseBodyTranslationWhenOtherTagIsUntimed() {
        val result = LyricParserFactory.parseEmbedded(
            RawEmbeddedLyric(
                usltTags = listOf(
                    EmbeddedLyricTag("纯文本译文", language = "zho"),
                    EmbeddedLyricTag("[00:01.00]原文\n[00:01.00]正文译文", language = "jpn")
                )
            ),
            includeInterludes = false
        )!!
        assertEquals(1, result.size)
        assertEquals("原文", result[0].text)
        assertEquals("正文译文", result[0].translation)
    }

    @Test
    fun embeddedAwlrcContainerUsesAuthoritativeTracks() {
        fun b64(text: String) = java.util.Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
        val awlrc = "[00:01.000]<0,500>原<500,500>文"
        val tlrc = "[00:01.000]translation"
        val rlrc = "[00:01.000]romanization"
        val fallbackBody = "[00:01.000]原文\n\n[00:01.000]translation"
        val container = "[awlrc:lrc:${b64(fallbackBody)},tlrc:${b64(tlrc)},rlrc:${b64(rlrc)},awlrc:${b64(awlrc)}]"
        val lines = LyricParserFactory.parseEmbedded(
            RawEmbeddedLyric(textContent = "$fallbackBody\n$container"),
            includeInterludes = false
        )!!
        assertEquals(1, lines.size)
        assertEquals("原文", lines[0].text)
        assertEquals("translation", lines[0].translation)
        assertEquals("romanization", lines[0].romanization)
        assertEquals(listOf("原", "文"), lines[0].words.map { it.text })
    }

    @Test
    fun embeddedContainerTranslationFallsBackToSeparateTrack() {
        fun b64(text: String) = java.util.Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
        val awlrc = "[00:01.000]<0,500>原<500,500>文"
        val fallbackBody = "[00:01.000]原文"
        val container = "[awlrc:lrc:${b64(fallbackBody)},awlrc:${b64(awlrc)}]"
        val lines = LyricParserFactory.parseEmbedded(
            RawEmbeddedLyric(
                usltTags = listOf(
                    EmbeddedLyricTag("$fallbackBody\n$container", language = "jpn"),
                    EmbeddedLyricTag("[00:01.000]独立译文", language = "zho")
                )
            ),
            includeInterludes = false
        )!!
        assertEquals(1, lines.size)
        assertEquals("原文", lines[0].text)
        assertEquals("独立译文", lines[0].translation)
        assertEquals(listOf("原", "文"), lines[0].words.map { it.text })
    }

    @Test
    fun ignoresPlainTextAsTimedEmbeddedLyricsButExposesMainTextForFallback() {
        val lines = LyricParserFactory.parseEmbedded(
            RawEmbeddedLyric(textContent = "单纯无时间轴的歌词\n第二行"),
            includeInterludes = false
        )
        assertTrue(lines.isNullOrEmpty())
        assertEquals(
            "单纯无时间轴的歌词\n第二行",
            EmbeddedLrcNormalization.normalizeEmbeddedLrcText("单纯无时间轴的歌词\n第二行").mainText
        )
    }

    @Test
    fun splitCombinedTimelineMatchesFoliaSemantics() {
        val split = LyricParserCore.splitCombinedTimeline(
            "[[00:01]]\n[00:01]星灯\n[[00:01.00]]星光\n[00:01.00]xing deng\n[[00:05.37]]纸船"
        )
        val lines = LyricParserCore.parseByFormat(
            com.ran.kk_music_player.data.lyrics.LyricParseFormat.LRC,
            split.main, split.trans, split.romanization, includeInterludes = false
        )
        assertEquals(2, lines.size)
        assertEquals("星灯", lines[0].text)
        assertEquals("星光", lines[0].translation)
        assertEquals("xing deng", lines[0].romanization)
        assertEquals("纸船", lines[1].text)
    }
}
