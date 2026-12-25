package com.ran.kk_music_player

import com.ran.kk_music_player.data.lyrics.LyricFileDecoding
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricFileDecodingTest {
    private val krcKey = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)

    private fun encryptKrc(text: String): ByteArray {
        val input = text.toByteArray(StandardCharsets.UTF_8)
        val deflater = Deflater()
        val compressed = ByteArrayOutputStream()
        deflater.setInput(input)
        deflater.finish()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            compressed.write(buf, 0, n)
        }
        deflater.end()
        val raw = compressed.toByteArray()
        val encrypted = ByteArrayOutputStream()
        encrypted.write(byteArrayOf(0x6b, 0x72, 0x63, 0x31))
        for (i in raw.indices) {
            encrypted.write((raw[i].toInt() xor krcKey[i % krcKey.size]) and 0xFF)
        }
        return encrypted.toByteArray()
    }

    @Test
    fun decodesUtf8BomUtf16AndGbkFallback() {
        val text = "[00:01.00]该死的温柔"
        assertEquals(text, LyricFileDecoding.decodeLyricText(text.toByteArray(StandardCharsets.UTF_8)))
        assertEquals(
            text,
            LyricFileDecoding.decodeLyricText(
                byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(StandardCharsets.UTF_8)
            )
        )

        val gbk = intArrayOf(
            0x5b, 0x74, 0x69, 0x3a, 0xb9, 0xfd, 0xbb, 0xf0, 0x5d, 0x0a,
            0x5b, 0x30, 0x30, 0x3a, 0x32, 0x37, 0x2e, 0x37, 0x34, 0x5d,
            0xca, 0xc7, 0xb7, 0xf1, 0xb6, 0xd4, 0xc4, 0xe3, 0xb3, 0xd0, 0xc5, 0xb5, 0xc1, 0xcb, 0xcc, 0xab, 0xb6, 0xe0
        ).map { it.toByte() }.toByteArray()
        assertEquals("[ti:过火]\n[00:27.74]是否对你承诺了太多", LyricFileDecoding.decodeLyricText(gbk))

        val utf16Text = "[00:01.00]过火"
        val utf16 = ByteArray(2 + utf16Text.length * 2)
        utf16[0] = 0xFF.toByte()
        utf16[1] = 0xFE.toByte()
        utf16Text.forEachIndexed { i, c ->
            utf16[2 + i * 2] = (c.code and 0xFF).toByte()
            utf16[3 + i * 2] = (c.code shr 8).toByte()
        }
        assertEquals(utf16Text, LyricFileDecoding.decodeLyricText(utf16))
    }

    @Test
    fun normalizesCrCrLfCrAndLf() {
        val text = "[00:01.00]一\r\r\n[00:02.00]二\r[00:03.00]三\r\n"
        assertEquals(
            "[00:01.00]一\n\n[00:02.00]二\n[00:03.00]三\n",
            LyricFileDecoding.decodeLyricFileBytes(text.toByteArray(StandardCharsets.UTF_8))
        )
    }

    @Test
    fun decryptsKugouKrcFiles() {
        val krc = "[27749,2650]<0,201,0>是<201,250,0>否"
        assertEquals(krc, LyricFileDecoding.decodeLyricFileBytes(encryptKrc(krc)))
    }
}
