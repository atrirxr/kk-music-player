package com.ran.kk_music_player

import com.ran.kk_music_player.ui.sonnet.LrcParser
import com.ran.kk_music_player.ui.sonnet.SonnetMath
import com.ran.kk_music_player.ui.sonnet.SonnetProgramCompiler
import com.ran.kk_music_player.ui.sonnet.SonnetSceneBuilder
import com.ran.kk_music_player.ui.sonnet.SonnetTextMeasurer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SonnetEngineTest {

    @Test
    fun lrcParser_handlesMultiTagsOffsetAndInlineWordTiming() {
        val lrc = """
            [ti:Test Song]
            [ar:Someone]
            [offset:+200]
            [00:10.00][00:20.50]第一句歌词
            [00:15.00]<00:15.00>Hello <00:15.40>world
        """.trimIndent()
        val lines = LrcParser.parseLrc(lrc, durationSec = 60.0)
        assertEquals(3, lines.size)
        assertEquals(10.2, lines[0].startTime, 0.001)
        assertEquals("第一句歌词", lines[0].text)
        assertEquals(15.2, lines[1].startTime, 0.001)
        assertEquals("Hello world", lines[1].text)
        assertTrue(lines[1].words.size >= 2)
        assertEquals(20.7, lines[2].startTime, 0.001)
        // First line ends snapped to next start (gap 4.8s <= readingCap)
        assertEquals(15.2, lines[0].endTime, 0.001)
    }

    @Test
    fun programCompiler_isDeterministicAndAvoidsConsecutiveDuplicateShots() {
        val lrc = buildString {
            for (i in 0 until 40) {
                val sec = i * 4
                append(String.format("[%02d:%02d.00] 第%d句 测试歌词 时间线", sec / 60, sec % 60, i + 1)).append('\n')
            }
        }
        val lines = LrcParser.parseLrc(lrc, 200.0)
        val p1 = SonnetProgramCompiler.compile(lines, "seed-a")
        val p2 = SonnetProgramCompiler.compile(lines, "seed-a")
        assertEquals(p1.paragraphs.size, p2.paragraphs.size)
        for (para in p1.paragraphs) {
            assertTrue(para.shots.isNotEmpty())
            assertTrue(para.lines.size <= 6)
            for (i in 1 until para.shots.size) {
                assertNotEquals(para.shots[i - 1].kind, para.shots[i].kind)
            }
        }
        val p3 = SonnetProgramCompiler.compile(lines, "seed-b")
        val kinds1 = p1.paragraphs.flatMap { p -> p.shots.map { it.kind } }
        val kinds3 = p3.paragraphs.flatMap { p -> p.shots.map { it.kind } }
        assertTrue(kinds1 != kinds3)
    }

    @Test
    fun layouts_keepAllNonDecorationSegmentsWithinSafeBounds() {
        val measurer = SonnetTextMeasurer { text, fontSizePx, _ ->
            var sum = 0f
            for (c in text) sum += if (c.code > 0x2E80) fontSizePx * 0.95f else fontSizePx * 0.56f
            sum
        }
        val w = 1080f
        val h = 1280f
        val samples = listOf(
            "简短歌词",
            "a short english lyric line with several words inside",
            "长长的中文歌词句子带着一些标点符号！它应该被妥善排版？没错",
            "夜空下我们奔跑直到世界的尽头 星光落在肩上"
        )
        for (kind in SonnetMath.ShotKind.values()) {
            val segsList = samples.map { text ->
                val line = com.ran.kk_music_player.ui.sonnet.SonnetLine(10.0, 14.0, text)
                com.ran.kk_music_player.ui.sonnet.buildSonnetSemanticSegments(line)
            }
            val placements = com.ran.kk_music_player.ui.sonnet.resolvePlacements(segsList, kind, w, h, 64f, measurer)
            assertTrue(placements.isNotEmpty())
            for (p in placements) {
                assertTrue(p.fontScale > 0f)
                assertTrue(!p.x.isNaN() && !p.y.isNaN())
                if (p.role.name == "DECORATION") continue
                assertTrue("$kind x overflow: ${p.x} w=${p.measuredWidth}", kotlin.math.abs(p.x) + p.measuredWidth / 2 <= w * 0.5f + 1f)
                assertTrue("$kind y overflow: ${p.y} h=${p.measuredHeight}", kotlin.math.abs(p.y) + p.measuredHeight / 2 <= h * 0.5f + 1f)
            }
        }
    }

    @Test
    fun sceneBuilder_andMotionCurves_produceSeekStableFiniteFrames() {
        val lines = LrcParser.parseLrc(
            (0 until 8).joinToString("\n") { String.format("[%02d:00.00] 测试第%d句歌词", it * 5, it + 1) },
            60.0
        )
        val program = SonnetProgramCompiler.compile(lines, "test")
        val measurer = SonnetTextMeasurer { text, fontSizePx, _ -> text.length * fontSizePx * 0.7f }
        val scenes = SonnetSceneBuilder.build(program, 1080, 1300, measurer)
        assertEquals(program.paragraphs.size, scenes.size)
        val lastEnd = program.paragraphs.last().endTime
        assertEquals(null, program.activeLineTextAt(lastEnd + 0.05))

        assertEquals(0.0, SonnetMath.easeExpoOut(0.0), 1e-9)
        assertEquals(1.0, SonnetMath.easeExpoOut(1.0), 1e-6)
        assertTrue(SonnetMath.easeExpoOut(0.1) > SonnetMath.easeExpoOut(0.02))
        val pop = SonnetMath.resolveCuePop(doubleArrayOf(1.0, 2.0), 2.01)
        assertTrue(pop.zoom > 1.0)
    }

    @Test
    fun sceneBuilder_survivesManyHashSeedsAndSeeks() {
        val lines = (0 until 14).map {
            com.ran.kk_music_player.ui.sonnet.SonnetLine(it * 3.7, it * 3.7 + 3.2, if (it % 2 == 0) "夜空に輝く星を見つめて We're running free! 第$it 句" else "短い詩")
        }
        val measurer = SonnetTextMeasurer { text, fontSizePx, _ -> text.length * fontSizePx * 0.72f }
        for (s in 0 until 300) {
            val program = SonnetProgramCompiler.compile(lines, "seed-$s")
            val scenes = SonnetSceneBuilder.build(program, 1080, 1250, measurer)
            for (p in scenes) {
                for (shot in p.shots) {
                    assertTrue(shot.cueTimes.all { it.isFinite() })
                    for (seg in shot.segments) {
                        for (g in seg.glyphs) {
                            assertTrue(g.baseX.isFinite() && g.baseY.isFinite())
                            assertTrue(g.fontSize.isFinite() && g.fontSize > 0f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun lrcParser_separatesOriginalForStageAndTranslationForCaption() {
        val lrc = "[00:00.214]And you alright\n[00:00.214]你还好吗\n[00:03.413]Can you hear me"
        val lines = LrcParser.parseLrc(lrc, durationSec = 120.0)
        assertEquals(2, lines.size)
        assertEquals("And you alright", lines[0].text)
        assertEquals("你还好吗", lines[0].translation)
        assertEquals(null, lines[1].translation)
        assertTrue(lines[0].endTime >= 3.4)

        val program = SonnetProgramCompiler.compile(lines, "bilingual-test")
        assertEquals("And you alright", program.activeLineTextAt(0.5))
        assertEquals("你还好吗", program.activeTranslationAt(0.5))
        assertEquals("Can you hear me", program.activeLineTextAt(4.0))
        assertEquals(null, program.activeTranslationAt(4.0))
    }

    @Test
    fun captionFallbackShowsOriginalOnlyWhenEnabledAndLineIsActive() {
        val lines = listOf(
            com.ran.kk_music_player.ui.sonnet.SonnetLine(0.5, 2.5, "大袈裟に泣いて", translation = "不必低声轻泣"),
            com.ran.kk_music_player.ui.sonnet.SonnetLine(3.0, 5.0, "Dear Mr「F」"),
            com.ran.kk_music_player.ui.sonnet.SonnetLine(6.0, 8.0, "......")
        )
        val program = SonnetProgramCompiler.compile(lines, "caption-fallback")
        assertEquals("不必低声轻泣", program.activeTranslationAt(1.0, fallbackOriginal = true))
        assertEquals(null, program.activeTranslationAt(4.0))
        assertEquals("Dear Mr「F」", program.activeTranslationAt(4.0, fallbackOriginal = true))
        assertEquals(null, program.activeTranslationAt(6.5, fallbackOriginal = true))
        assertEquals(null, program.activeTranslationAt(2.8, fallbackOriginal = true))
    }
}
