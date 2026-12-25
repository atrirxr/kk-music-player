package com.ran.kk_music_player

import com.ran.kk_music_player.data.lyrics.LyricFormatOrder
import com.ran.kk_music_player.data.lyrics.SidecarLyricLocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricFormatOrderAndSidecarTest {
    @Test
    fun normalizesStoredOrderAndAlwaysPutsFiaFirst() {
        assertEquals(
            listOf("lrc", "vtt", "ttml", "qrc", "yrc", "krc"),
            LyricFormatOrder.parse(null)
        )
        assertEquals(
            listOf("lrc", "vtt", "ttml", "qrc", "yrc", "krc"),
            LyricFormatOrder.parse("ttml")
        )
        assertEquals(
            listOf("ttml", "qrc", "lrc", "vtt", "yrc", "krc"),
            LyricFormatOrder.normalize(listOf("ttml", "fia", "ttml", "srt", "qrc"))
        )

        val order = LyricFormatOrder.normalize(listOf("ttml", "lrc"))
        assertTrue(LyricFormatOrder.filePriority("Track.TTML", order) < LyricFormatOrder.filePriority("Track.lrc", order))
        assertTrue(LyricFormatOrder.filePriority("Track.fia", order) < LyricFormatOrder.filePriority("Track.ttml", order))
        assertEquals(
            LyricFormatOrder.filePriority("Track.lrc", order),
            LyricFormatOrder.filePriority("Track.t.lrc", order)
        )
        assertEquals(LyricFormatOrder.MAX_PRIORITY, LyricFormatOrder.filePriority("Track.txt", order))
        assertTrue(LyricFormatOrder.isSame(listOf("lrc", "ttml"), listOf("lrc", "ttml")))
        assertTrue(!LyricFormatOrder.isSame(listOf("lrc", "ttml"), listOf("ttml", "lrc")))
    }

    @Test
    fun supportsBothTrackLrcAndTrackMp3LrcNaming() {
        val order = LyricFormatOrder.DEFAULT
        val withStem = SidecarLyricLocator.selectSidecarNames(
            listOf("track.lrc", "track.t.lrc", "cover.jpg"),
            "track.mp3",
            order
        )
        assertEquals("track.lrc", withStem.main)
        assertEquals("track.t.lrc", withStem.translation)

        val withFullName = SidecarLyricLocator.selectSidecarNames(
            listOf("track.mp3.lrc", "track.mp3.t.vtt"),
            "track.mp3",
            order
        )
        assertEquals("track.mp3.lrc", withFullName.main)
        assertEquals("track.mp3.t.vtt", withFullName.translation)

        val noAudioExtAudio = SidecarLyricLocator.selectSidecarNames(
            listOf("track.lrc"),
            "track",
            order
        )
        assertEquals("track.lrc", noAudioExtAudio.main)
    }

    @Test
    fun picksWinnerByConfiguredFormatOrder() {
        val names = listOf("Song.lrc", "Song.ttml", "Song.t.lrc", "Song.t.vtt", "Song.mp3.fia")
        val lrcFirst = SidecarLyricLocator.selectSidecarNames(names, "Song.mp3", LyricFormatOrder.DEFAULT)
        assertEquals("Song.mp3.fia", lrcFirst.main)
        assertEquals("Song.t.lrc", lrcFirst.translation)

        val noFia = names.filter { !it.endsWith(".fia") }
        val defaultWinner = SidecarLyricLocator.selectSidecarNames(noFia, "Song.mp3", LyricFormatOrder.DEFAULT)
        assertEquals("Song.lrc", defaultWinner.main)
        val ttmlFirst = SidecarLyricLocator.selectSidecarNames(
            noFia, "Song.mp3", LyricFormatOrder.normalize(listOf("ttml", "lrc"))
        )
        assertEquals("Song.ttml", ttmlFirst.main)
        assertEquals("Song.t.lrc", ttmlFirst.translation)
        val vttFirst = SidecarLyricLocator.selectSidecarNames(
            noFia, "Song.mp3", LyricFormatOrder.normalize(listOf("vtt", "lrc"))
        )
        assertEquals("Song.t.vtt", vttFirst.translation)
    }

    @Test
    fun buildsFallbackNamesInPriorityOrder() {
        val names = SidecarLyricLocator.fallbackCandidateNames(
            "track.mp3", LyricFormatOrder.normalize(listOf("ttml", "lrc")), translation = false
        )
        assertEquals("track.fia", names.first())
        assertTrue(names.indexOf("track.ttml") < names.indexOf("track.lrc"))
        assertTrue(names.contains("track.mp3.ttml"))

        val translationNames = SidecarLyricLocator.fallbackCandidateNames(
            "track.mp3", LyricFormatOrder.normalize(listOf("lrc", "vtt")), translation = true
        )
        assertEquals(listOf("track.t.lrc", "track.mp3.t.lrc", "track.t.vtt", "track.mp3.t.vtt"), translationNames)
    }
}
