package com.ran.kk_music_player

import com.ran.kk_music_player.data.lyrics.EmbeddedLyricsExtractor
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedLyricsExtractorTest {

    @Test
    fun id3UsltWithDoubleBomAndLargeCoverReadsOnlyTagRanges() = runBlocking {
        val lyric = "[00:00.000] 作词 : G.E.M.邓紫棋\n[00:03.970]分开以后每个夜晚"
        val descriptor = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00)
        val textUtf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + lyric.toByteArray(Charsets.UTF_16LE)
        val usltBody = byteArrayOf(1, 'c'.code.toByte(), 'h'.code.toByte(), 'i'.code.toByte()) + descriptor + textUtf16

        val bigCover = id3Frame("APIC", ByteArray(700 * 1024) { 0x11 })
        val tag = id3TagV23(bigCover + id3Frame("USLT", usltBody))
        val audioTail = ByteArray(2 * 1024 * 1024) { 0x55 }
        val file = tag + audioTail

        var maxEndRequested = 0L
        val result = EmbeddedLyricsExtractor.extractFromReader({ offset, length ->
            val end = minOf(offset + length, file.size.toLong()).toInt()
            maxEndRequested = maxOf(maxEndRequested, end.toLong())
            if (offset >= file.size || offset >= end) null else file.copyOfRange(offset.toInt(), end)
        }, file.size.toLong())

        assertEquals(lyric, result)
        assertTrue("should not read audio after ID3 tag", maxEndRequested <= tag.size)
    }

    @Test
    fun id3TxxxLyricsFallbackAndUnsyncAreSupported() {
        val lyric = "单纯无时间轴的歌词\n第二行"
        val body = byteArrayOf(3) + "lyrics".toByteArray(StandardCharsets.UTF_8) +
            byteArrayOf(0) + lyric.toByteArray(StandardCharsets.UTF_8)
        val tag = id3TagV23(id3Frame("TXXX", body))
        assertEquals(lyric, EmbeddedLyricsExtractor.findId3Lyrics(tag))
    }

    @Test
    fun flacVorbisCommentMatchesMixedCaseAndSkipsPictureBlock() = runBlocking {
        val lyric = "[00:00.071]作曲 : milet\n[00:00.214]And you alright\n[00:00.214]你还好吗"
        val vendor = "test".toByteArray(StandardCharsets.UTF_8)
        val entry = "LyRiCs=$lyric".toByteArray(StandardCharsets.UTF_8)
        val comment = le32(vendor.size) + vendor + le32(1) + le32(entry.size) + entry

        val streamInfo = flacBlock(0, ByteArray(34), last = false)
        val commentBlock = flacBlock(4, comment, last = false)
        val pictureBlock = flacBlock(6, ByteArray(700 * 1024), last = true)
        val flac = "fLaC".toByteArray(StandardCharsets.US_ASCII) + streamInfo + commentBlock + pictureBlock

        val direct = EmbeddedLyricsExtractor.findFlacLyrics(flac)
        assertEquals(lyric, direct)

        val ranged = EmbeddedLyricsExtractor.extractFromReader({ offset, length ->
            val end = minOf(offset + length, flac.size.toLong()).toInt()
            if (offset >= flac.size || offset >= end) null else flac.copyOfRange(offset.toInt(), end)
        }, flac.size.toLong())
        assertEquals(lyric, ranged)
    }

    @Test
    fun mp4LyricsInMoovAfterLargeMdatAreExtractedByRange() = runBlocking {
        val lyric = "MP4 embedded lyrics 测试"
        val dataPayload = byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0) + lyric.toByteArray(StandardCharsets.UTF_8)
        val lyrBox = mp4Box("©lyr", mp4Box("data", dataPayload))
        val ilst = mp4Box("ilst", lyrBox)
        val meta = mp4Box("meta", byteArrayOf(0, 0, 0, 0) + ilst)
        val udta = mp4Box("udta", meta)
        val moov = mp4Box("moov", udta)
        val ftyp = mp4Box("ftyp", "M4A ".toByteArray(StandardCharsets.US_ASCII) + byteArrayOf(0, 0, 0, 0))
        val mdatBodySize = 600 * 1024
        val mdat = be32(8 + mdatBodySize) + "mdat".toByteArray(StandardCharsets.US_ASCII) + ByteArray(mdatBodySize)
        val file = ftyp + mdat + moov

        var tailRangeBytes = 0
        val result = EmbeddedLyricsExtractor.extractFromReader({ offset, length ->
            val end = minOf(offset + length, file.size.toLong()).toInt()
            if (offset >= file.size || offset >= end) null else file.copyOfRange(offset.toInt(), end).also {
                if (offset > 0L) tailRangeBytes += it.size
            }
        }, file.size.toLong())

        assertEquals(lyric, result)
        assertTrue("should only read small headers plus moov after mdat", tailRangeBytes < moov.size + 256)
    }

    @Test
    fun cloudQueueMetadataCleansTitleAndFallbackArtist() {
        val file = com.ran.kk_music_player.data.webdav.CloudFile(
            name = "A.I.N.Y. 爱你 - G.E.M.邓紫棋.mp3",
            artist = "G.E.M.邓紫棋",
            titleTag = "A.I.N.Y. 爱你 (G.E.M.重生版) - G.E.M.邓紫棋"
        )
        assertEquals("A.I.N.Y. 爱你 (G.E.M.重生版)", file.displayTitle())
        assertEquals("G.E.M.邓紫棋", file.displayArtist())

        val noTag = com.ran.kk_music_player.data.webdav.CloudFile(name = "Anytime Anywhere - milet.flac")
        assertEquals("milet", noTag.displayArtist())
        assertEquals("Anytime Anywhere", noTag.displayTitle())
        assertNotNull(noTag)
    }

    private fun id3Frame(id: String, body: ByteArray): ByteArray =
        id.toByteArray(StandardCharsets.US_ASCII) + be32(body.size) + byteArrayOf(0, 0) + body

    private fun id3TagV23(body: ByteArray): ByteArray {
        val header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0,
            ((body.size shr 21) and 0x7F).toByte(),
            ((body.size shr 14) and 0x7F).toByte(),
            ((body.size shr 7) and 0x7F).toByte(),
            (body.size and 0x7F).toByte()
        )
        return header + body
    }

    private fun flacBlock(type: Int, payload: ByteArray, last: Boolean): ByteArray {
        val h = byteArrayOf(
            ((if (last) 0x80 else 0) or type).toByte(),
            ((payload.size shr 16) and 0xFF).toByte(),
            ((payload.size shr 8) and 0xFF).toByte(),
            (payload.size and 0xFF).toByte()
        )
        return h + payload
    }

    private fun mp4Box(type: String, vararg children: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val content = children.fold(ByteArray(0)) { acc, b -> acc + b }
        out.write(be32(8 + content.size))
        out.write(type.toByteArray(StandardCharsets.ISO_8859_1))
        out.write(content)
        return out.toByteArray()
    }

    private fun be32(v: Int) = byteArrayOf(
        ((v ushr 24) and 0xFF).toByte(), ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(), (v and 0xFF).toByte()
    )

    private fun le32(v: Int) = byteArrayOf(
        (v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(), ((v ushr 24) and 0xFF).toByte()
    )
}
