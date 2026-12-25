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

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.Inflater

/** 歌词文件字节解码：BOM、严格 UTF-8、GB18030 回退、Kugou KRC 解密与换行归一。 */
object LyricFileDecoding {
    private val KRC_MAGIC = byteArrayOf(0x6b, 0x72, 0x63, 0x31) // "krc1"
    private val KRC_KEY = intArrayOf(
        64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105
    )
    private val LINE_ENDINGS = Regex("\\r\\n?")

    fun isEncryptedKrc(bytes: ByteArray): Boolean =
        bytes.size >= KRC_MAGIC.size && KRC_MAGIC.indices.all { bytes[it] == KRC_MAGIC[it] }

    fun decodeLyricText(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
        }
        decodeStrictUtf8(bytes)?.let { return it }
        return runCatching { String(bytes, Charset.forName("GB18030")) }
            .getOrElse { String(bytes, StandardCharsets.UTF_8) }
    }

    fun decodeLyricFileBytes(bytes: ByteArray): String {
        val text = if (isEncryptedKrc(bytes)) {
            decryptKrc(bytes)
        } else {
            decodeLyricText(bytes)
        }
        return normalizeLineEndings(text)
    }

    private fun decryptKrc(bytes: ByteArray): String {
        if (bytes.size <= 4) return ""
        val data = ByteArray(bytes.size - 4)
        for (i in data.indices) {
            val source = bytes[i + 4].toInt() and 0xFF
            data[i] = (source xor KRC_KEY[i % KRC_KEY.size]).toByte()
        }
        val inflated = inflateZlib(data)
        return String(inflated, StandardCharsets.UTF_8)
    }

    private fun inflateZlib(data: ByteArray): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        val inflater = Inflater()
        val out = ByteArrayOutputStream(maxOf(data.size * 2, 1024))
        val buf = ByteArray(16 * 1024)
        try {
            inflater.setInput(data)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) {
                    out.write(buf, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                } else {
                    break
                }
            }
        } catch (_: Exception) {
            return out.toByteArray()
        } finally {
            inflater.end()
        }
        return out.toByteArray()
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String? = runCatching {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()

    fun normalizeLineEndings(text: String): String = LINE_ENDINGS.replace(text, "\n")

    internal fun lowercaseExtension(fileName: String): String =
        fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
}
