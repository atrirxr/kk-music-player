package com.ran.kk_music_player

import com.ran.kk_music_player.data.lyrics.LyricFormatDetection
import com.ran.kk_music_player.data.lyrics.LyricParseFormat
import com.ran.kk_music_player.data.lyrics.LyricParserCore
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricParserCoreMigrationTest {
    @Test
    fun detectsFormatsFromContentAndFileName() {
        assertEquals(LyricParseFormat.LRC, LyricFormatDetection.detect("[00:01.00]星灯亮起\r\n[00:05.125]纸船"))
        assertEquals(
            LyricParseFormat.ENHANCED_LRC,
            LyricFormatDetection.detect("[[00:01]]星[00:01.325]灯[00:02.00]\n[00:03]纸船")
        )
        assertEquals(
            LyricParseFormat.VTT,
            LyricFormatDetection.detect("WEBVTT\n\n00:00.000 --> 00:01.500\nHello")
        )
        assertEquals(
            LyricParseFormat.TTML,
            LyricFormatDetection.detect("<tt xmlns=\"http://www.w3.org/ns/ttml\"><body/></tt>")
        )
        assertEquals(LyricParseFormat.VTT, LyricFormatDetection.resolveExplicitFileFormat("song.vtt"))
        assertEquals(LyricParseFormat.TTML, LyricFormatDetection.resolveExplicitFileFormat("song.ttml"))
        assertEquals(LyricParseFormat.QRC, LyricFormatDetection.resolveExplicitFileFormat("song.qrc"))
        assertEquals(LyricParseFormat.YRC, LyricFormatDetection.resolveExplicitFileFormat("song.yrc"))
        assertEquals(LyricParseFormat.KRC, LyricFormatDetection.resolveExplicitFileFormat("song.krc"))
        assertEquals(null, LyricFormatDetection.resolveExplicitFileFormat("song.lrc"))
        assertEquals(null, LyricFormatDetection.resolveExplicitFileFormat("song.txt"))
    }

    @Test
    fun parsesLrcWithTranslationAlignmentAndInterludes() {
        val lines = LyricParserCore.parseLrc(
            "[00:04.00]Hello world\n[00:10.00]再见",
            "[00:04.20]你好 世界\n[00:10.10]Goodbye"
        )
        assertEquals(3, lines.size)
        assertEquals("......", lines[0].text)
        assertEquals("Hello world", lines[1].text)
        assertEquals("你好 世界", lines[1].translation)
        assertEquals("再见", lines[2].text)
        assertEquals("Goodbye", lines[2].translation)
        for (i in 1 until lines[1].words.size) {
            assertTrue(lines[1].words[i].startTime >= lines[1].words[i - 1].startTime)
            assertTrue(lines[1].words[i].endTime >= lines[1].words[i].startTime)
        }

        val noInterludes = LyricParserCore.parseLrc("[00:04.00]Hello world", includeInterludes = false)
        assertEquals(1, noInterludes.size)
    }

    @Test
    fun parsesMultiTimestampLinesAndOffsetLikeExistingParser() {
        val lines = LyricParserCore.parseLrc(
            "[ti:Test Song]\n[offset:+200]\n[00:01.00][00:05.00]副歌\n[00:09.00]尾",
            includeInterludes = false
        )
        assertEquals(listOf(1.2, 5.2, 9.2), lines.map { it.startTime })
        assertEquals(listOf("副歌", "副歌", "尾"), lines.map { it.text })
    }

    @Test
    fun parsesEnhancedLrcWithPreciseWordTiming() {
        val lines = LyricParserCore.parseEnhancedLrc(
            "[ti:Song]\n[ar:Artist]\n[00:00.000]<00:00.000>你<00:00.300>好<00:00.600>!<00:00.900>",
            "[00:00.000]Hello",
            includeInterludes = false
        )
        assertEquals(1, lines.size)
        assertEquals("你好!", lines[0].text)
        assertEquals("Hello", lines[0].translation)
        assertEquals(listOf("你", "好", "!"), lines[0].words.map { it.text })
        assertEquals(0.0, lines[0].words[0].startTime, 0.0001)
        assertEquals(0.3, lines[0].words[0].endTime, 0.0001)
    }

    @Test
    fun splitsCombinedTimelineIntoMainTranslationAndRomanization() {
        val split = LyricParserCore.splitCombinedTimeline(
            "[00:01.00]君のことが好き\n[00:01.00]我喜欢你\n[00:01.00]Kimi no koto ga suki"
        )
        assertEquals("[00:01.00]君のことが好き", split.main)
        assertEquals("[00:01.00]我喜欢你", split.trans)
        assertEquals("[00:01.00]Kimi no koto ga suki", split.romanization)
    }

    @Test
    fun parsesYrcQrcVttAndKrc() {
        val yrc = LyricParserCore.parseYrc(
            "[1000,800](1000,250,0)你(1250,250,0)好", "[00:01.00]hello", includeInterludes = false
        )
        assertEquals(1, yrc.size)
        assertEquals("你好", yrc[0].text)
        assertEquals("hello", yrc[0].translation)
        assertEquals(1.0, yrc[0].startTime, 0.0001)
        assertEquals(1.8, yrc[0].endTime, 0.0001)
        assertEquals(listOf("你", "好"), yrc[0].words.map { it.text })

        val qrc = LyricParserCore.parseQrc(
            "[1000,800](1000,250)你(1250,250)好", "[00:01.00]hello", includeInterludes = false
        )
        assertEquals("你好", qrc[0].text)
        assertEquals("hello", qrc[0].translation)
        assertEquals(listOf("你", "好"), qrc[0].words.map { it.text })

        val qrcLeading = LyricParserCore.parseQrc(
            "[1000,800]你(1000,250)好(1250,250)", "[00:01.00]hello", includeInterludes = false
        )
        assertEquals("你好", qrcLeading[0].text)
        assertEquals(1.0, qrcLeading[0].words[0].startTime, 0.0001)
        assertEquals(1.25, qrcLeading[0].words[1].startTime, 0.0001)

        val vtt = LyricParserCore.parseVtt(
            "WEBVTT\n\n00:00.000 --> 00:01.500\n<c.red>Hello&nbsp;&amp; hi</c>",
            "WEBVTT\n\n00:00.000 --> 00:01.500\n你好",
            includeInterludes = false
        )
        assertEquals("Hello & hi", vtt[0].text)
        assertEquals("你好", vtt[0].translation)
        assertEquals(1.5, vtt[0].endTime, 0.0001)

        val languageJson = """{"content":[{"lyricContent":[["Hello"],["World"]],"type":1}]}"""
        val languageB64 = Base64.getEncoder().encodeToString(languageJson.toByteArray(Charsets.UTF_8))
        val krc = LyricParserCore.parseKrc(
            "[1000,1200]<0,300,0>H<300,300,0>e<600,600,0>llo\n" +
                "[3000,1000]<0,500,0>Wo<500,500,0>rld\n" +
                "[language:$languageB64]",
            includeInterludes = false
        )
        assertEquals(2, krc.size)
        assertEquals("Hello", krc[0].text)
        assertEquals("Hello", krc[0].translation)
        assertEquals(listOf("H", "e", "llo"), krc[0].words.map { it.text })
        assertEquals(1.0, krc[0].words[0].startTime, 0.0001)
        assertEquals(1.3, krc[0].words[0].endTime, 0.0001)
        assertEquals("World", krc[1].translation)
    }

    @Test
    fun parsesAwlrcContainerFromLxMusicFile() {
        fun b64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
        val awlrc = "[00:01.000]<0,500>原<500,500>文"
        val tlrc = "[00:01.000]translation"
        val rlrc = "[00:01.000]romanization"
        val body = "[00:01.000]原文\n\n[00:01.000]translation"
        val content = "$body\n[awlrc:lrc:${b64(body)},tlrc:${b64(tlrc)},rlrc:${b64(rlrc)},awlrc:${b64(awlrc)}]"

        val lines = com.ran.kk_music_player.data.lyrics.LyricParserFactory.parseLocal(
            com.ran.kk_music_player.data.lyrics.RawLocalFileLyric(content),
            includeInterludes = false
        )!!
        assertEquals(1, lines.size)
        assertEquals("原文", lines[0].text)
        assertEquals("translation", lines[0].translation)
        assertEquals("romanization", lines[0].romanization)
        assertEquals(listOf("原", "文"), lines[0].words.map { it.text })
    }

    @Test
    fun loadsFiaDocumentDirectly() {
        val fia = """
            {
              "format": "folia-lyricdata",
              "version": 1,
              "exportedAt": "2026-01-01T00:00:00.000Z",
              "song": {},
              "lyrics": {
                "isWordByWord": true,
                "lines": [
                  {"startTime": 1, "endTime": 2, "fullText": "Hi", "translation": "嗨",
                   "words": [{"text": "Hi", "startTime": 1, "endTime": 2}]}
                ]
              }
            }
        """.trimIndent()
        val lines = com.ran.kk_music_player.data.lyrics.LyricParserFactory.parseLocal(
            com.ran.kk_music_player.data.lyrics.RawLocalFileLyric(fia),
            includeInterludes = false
        )!!
        assertEquals(1, lines.size)
        assertEquals("Hi", lines[0].text)
        assertEquals("嗨", lines[0].translation)
        assertEquals(listOf("Hi"), lines[0].words.map { it.text })
    }

    @Test
    fun parsesTtmlWordTimingTranslationRomanizationAndChorus() {
        val fixture = listOf(
            "<tt xmlns=\"http://www.w3.org/ns/ttml\" xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\" xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\" xmlns:tts=\"http://www.w3.org/ns/ttml#styling\" xmlns:amll=\"http://www.example.com/ns/amll\" itunes:timing=\"Word\">",
            "<head><metadata>",
            "<ttm:agent type=\"person\" xml:id=\"v1\"><ttm:name>Alice</ttm:name></ttm:agent>",
            "<ttm:agent type=\"person\" xml:id=\"v2\"><ttm:name>Bob</ttm:name></ttm:agent>",
            "<amll:meta key=\"musicName\" value=\"Ignored Song Title\"/>",
            "</metadata></head>",
            "<body dur=\"00:08.000\">",
            "<div begin=\"00:01.000\" end=\"00:08.000\" itunes:songPart=\"Chorus\">",
            "<p begin=\"00:01.000\" end=\"00:05.000\" itunes:key=\"L1\" ttm:agent=\"v2\">",
            "<span begin=\"00:01.000\" end=\"00:01.400\">hurri</span><span begin=\"00:01.400\" end=\"00:02.000\">cane</span> ",
            "<span tts:ruby=\"container\" amll:empty-beat=\"2\"><span tts:ruby=\"base\">風</span><span tts:ruby=\"textContainer\"><span tts:ruby=\"text\" begin=\"00:02.000\" end=\"00:02.500\">かぜ</span></span></span>",
            "<span ttm:role=\"x-bg\" begin=\"00:03.000\" end=\"00:04.000\"><span begin=\"00:03.000\" end=\"00:03.500\">echo</span><span begin=\"00:03.500\" end=\"00:04.000\">es</span><span ttm:role=\"x-translation\" xml:lang=\"zh-CN\">回声</span></span>",
            "<span ttm:role=\"x-translation\" xml:lang=\"zh-CN\">飓风之风</span>",
            "<span ttm:role=\"x-roman\" xml:lang=\"en-Latn\">hurricane kaze</span>",
            "</p>",
            "</div>",
            "</body>",
            "</tt>"
        ).joinToString("")

        val lines = LyricParserCore.parseTtml(fixture, includeInterludes = false)
        assertEquals(1, lines.size)
        val line = lines[0]
        assertEquals("hurricane 風", line.text)
        assertEquals("飓风之风", line.translation)
        assertEquals("hurricane kaze", line.romanization)
        assertTrue(line.isChorus)
        assertEquals(listOf("hurricane", "風"), line.words.map { it.text })
        assertEquals(1.0, line.words[0].startTime, 0.0001)
        assertEquals(2.0, line.words[0].endTime, 0.0001)
    }

    @Test
    fun estimatesWordTimingForLineTimedTtmlAndKeepsUntimedTranslation() {
        val head = "<tt xmlns=\"http://www.w3.org/ns/ttml\" xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\" xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\" itunes:timing=\"Line\">"
        val apple = "$head<body><div><p begin=\"0:00.550\" end=\"0:04.010\" itunes:key=\"L1\">Every possible post-man be like</p></div></body></tt>"
        val appleLines = LyricParserCore.parseTtml(apple, includeInterludes = false)
        assertEquals(1, appleLines.size)
        assertEquals(
            listOf("Every", "possible", "post-man", "be", "like"),
            appleLines[0].words.map { it.text }
        )
        assertEquals(0.55, appleLines[0].words.first().startTime, 0.0001)
        assertTrue(appleLines[0].words.last().endTime <= 4.01)

        val inline = "$head<body><div><p begin=\"0:00.550\" end=\"0:04.010\">" +
            "<span>Every possible post-man be like </span><span ttm:role=\"x-translation\">每一种都这样</span></p></div></body></tt>"
        val inlineLines = LyricParserCore.parseTtml(inline, includeInterludes = false)
        assertEquals("Every possible post-man be like", inlineLines[0].text)
        assertEquals("每一种都这样", inlineLines[0].translation)
    }

    @Test
    fun keepsSpanTimingEvenWhenTtmlSaysLineTimedAndParsesUnkeyedLines() {
        val lineTimed = "<tt xmlns=\"http://www.w3.org/ns/ttml\" xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\" itunes:timing=\"Line\">" +
            "<body><div><p begin=\"00:01.000\" end=\"00:03.000\"><span begin=\"00:01.000\" end=\"00:01.500\">Hello</span> " +
            "<span begin=\"00:01.500\" end=\"00:02.500\">world</span></p></div></body></tt>"
        val timed = LyricParserCore.parseTtml(lineTimed, includeInterludes = false)
        assertEquals(listOf("Hello", "world"), timed[0].words.map { it.text })
        assertEquals(1.0, timed[0].words[0].startTime, 0.0001)
        assertEquals(1.5, timed[0].words[0].endTime, 0.0001)

        val unkeyed = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>" +
            "<p begin=\"00:00:01.000\" end=\"00:00:03.000\"><span begin=\"00:00:01.000\" end=\"00:00:02.000\">Love</span> " +
            "<span begin=\"00:00:02.000\" end=\"00:00:03.000\">Incident</span></p>" +
            "<p begin=\"4.5s\" end=\"6s\">Line timed only</p>" +
            "</div></body></tt>"
        val lines = LyricParserCore.parseTtml(unkeyed, includeInterludes = false)
        assertEquals(2, lines.size)
        assertEquals("Love Incident", lines[0].text)
        assertEquals(1.0, lines[0].startTime, 0.0001)
        assertEquals("Line timed only", lines[1].text)
        assertEquals(4.5, lines[1].startTime, 0.0001)
    }

    @Test
    fun mergesBlockSeparatedAndMixedPrecisionSameTimestampBilingualLines() {
        // 原文整块在前、译文整块在后：splitCombinedTimeline 只看相邻行，交给同时间戳合并兜底
        val blockSeparated = listOf(
            "[00:15.12]ずっと真夜中でいいのに",
            "[00:19.34]Dear Mr F",
            "[00:15.12]永远是深夜有多好",
            "[00:19.34]亲爱的 F 先生"
        ).joinToString("\n")
        val lines = LyricParserFactoryTestHelper.parseLocalNoInterlude(blockSeparated)
        assertEquals(2, lines.size)
        assertEquals("ずっと真夜中でいいのに", lines[0].text)
        assertEquals("永远是深夜有多好", lines[0].translation)
        assertEquals("Dear Mr F", lines[1].text)
        assertEquals("亲爱的 F 先生", lines[1].translation)

        // 精度写法不同（.12 vs .120）也能识别为同一时间戳
        val mixedPrecision = LyricParserFactoryTestHelper.parseLocalNoInterlude(
            "[00:15.12]原文A\n[00:15.120]译文A\n[00:20.00]原文B"
        )
        assertEquals(2, mixedPrecision.size)
        assertEquals("原文A", mixedPrecision[0].text)
        assertEquals("译文A", mixedPrecision[0].translation)
        assertEquals("原文B", mixedPrecision[1].text)
    }

    @Test
    fun mergesThreeLanguageBlocksWithoutMixingRomanizationIntoTranslation() {
        val threeBlocks = listOf(
            "[00:01.00]君のことが好き",
            "[00:05.00]次の言葉",
            "[00:01.00]我喜欢你",
            "[00:05.00]下一句话",
            "[00:01.00]Kimi no koto ga suki",
            "[00:05.00]Tsugi no kotoba"
        ).joinToString("\n")
        val lines = LyricParserFactoryTestHelper.parseLocalNoInterlude(threeBlocks)
        assertEquals(2, lines.size)
        assertEquals("君のことが好き", lines[0].text)
        assertEquals("我喜欢你", lines[0].translation)
        assertEquals("Kimi no koto ga suki", lines[0].romanization)
        assertEquals("次の言葉", lines[1].text)
        assertEquals("下一句话", lines[1].translation)
        assertEquals("Tsugi no kotoba", lines[1].romanization)
    }

    @Test
    fun appliesLrcOffsetToBothMainAndCombinedTranslation() {
        val lrc = "[offset:+2000]\n[00:01.00]Hello\n[00:01.00]你好\n[00:05.00]World\n[00:05.00]世界"
        val lines = LyricParserCore.parseLrc(lrc, includeInterludes = false)
        assertEquals(2, lines.size)
        assertEquals(3.0, lines[0].startTime, 0.0001)
        assertEquals("Hello", lines[0].text)
        assertEquals("你好", lines[0].translation)
        assertEquals(7.0, lines[1].startTime, 0.0001)
        assertEquals("世界", lines[1].translation)
    }

    private object LyricParserFactoryTestHelper {
        fun parseLocalNoInterlude(content: String) =
            com.ran.kk_music_player.data.lyrics.LyricParserFactory.parseLocal(
                com.ran.kk_music_player.data.lyrics.RawLocalFileLyric(content),
                includeInterludes = false
            )!!
    }
}
