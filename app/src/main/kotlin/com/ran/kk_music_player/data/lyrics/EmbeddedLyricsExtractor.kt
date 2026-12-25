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

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.ran.kk_music_player.data.webdav.WebDavClient
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.coroutines.runBlocking

object EmbeddedLyricsExtractor {
    private const val INITIAL_BYTES = 512 * 1024
    private const val STREAM_FALLBACK_BYTES = 4 * 1024 * 1024
    private const val MAX_ID3_TAG_BYTES = 16 * 1024 * 1024
    private const val MAX_FLAC_METADATA_BYTES = 16 * 1024 * 1024
    private const val MAX_MP4_MOOV_BYTES = 8 * 1024 * 1024
    private const val MAX_LYRIC_VALUE_BYTES = 2 * 1024 * 1024

    private val VORBIS_LYRIC_KEYS = setOf("LYRICS", "UNSYNCEDLYRICS")
    private val TXXX_LYRIC_KEYS = setOf("lyrics", "unsyncedlyrics", "unsynced lyrics")
    private val HAS_TIMELINE = Regex("\\[\\d{1,2}:\\d{2}(?:\\.\\d{1,3})?]")
    private val HAS_ENHANCED_ANGLE = Regex("<\\d{2}:\\d{2}[.:]\\d{2,3}>")
    private val HAS_ENHANCED_INLINE = Regex(
        "(?:^|\\n)\\s*\\[\\d{2}:\\d{2}[.:]\\d{2,3}][^\\[\\]\\n]+(?:\\[\\d{2}:\\d{2}[.:]\\d{2,3}][^\\[\\]\\n]*)+",
        RegexOption.MULTILINE
    )

    fun extract(context: Context, uri: Uri): String? =
        selectMainText(extractTags(context, uri))

    fun extractTags(context: Context, uri: Uri): List<EmbeddedLyricTag> {
        val viaChannel = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                    val channel = input.channel
                    val size = runCatching { channel.size() }.getOrDefault(-1L)
                    if (size <= 0L) emptyList() else runBlocking {
                        extractTagsFromReader({ offset, length ->
                            readChannelAt(channel, offset, length)
                        }, size)
                    }
                }
            }
        }.getOrNull()
        if (!viaChannel.isNullOrEmpty()) return viaChannel

        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(32 * 1024)
                var total = 0
                while (total < STREAM_FALLBACK_BYTES) {
                    val n = input.read(buf, 0, minOf(buf.size, STREAM_FALLBACK_BYTES - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            }
        }.getOrNull() ?: return emptyList()
        if (bytes.isEmpty()) return emptyList()
        return findId3LyricTags(bytes).ifEmpty { null }
            ?: findFlacLyricTags(bytes).ifEmpty { null }
            ?: findVorbisLyrics(bytes)?.let { listOf(EmbeddedLyricTag(it, descriptor = "LYRICS")) }
            ?: findMp4Lyrics(bytes)?.let { listOf(EmbeddedLyricTag(it, descriptor = "©lyr")) }
            ?: emptyList()
    }

    suspend fun extractFromWebDav(client: WebDavClient, filePath: String): String? =
        selectMainText(extractTagsFromWebDav(client, filePath))

    suspend fun extractTagsFromWebDav(client: WebDavClient, filePath: String): List<EmbeddedLyricTag> =
        extractTagsFromReader({ offset, length ->
            client.readRange(filePath, offset, length)?.bytes
        }, null)

    internal suspend fun extractFromReader(
        reader: suspend (offset: Long, length: Int) -> ByteArray?,
        totalSize: Long? = null
    ): String? = selectMainText(extractTagsFromReader(reader, totalSize))

    internal suspend fun extractTagsFromReader(
        reader: suspend (offset: Long, length: Int) -> ByteArray?,
        totalSize: Long? = null
    ): List<EmbeddedLyricTag> {
        val initial = reader(0L, INITIAL_BYTES)?.takeIf { it.isNotEmpty() } ?: return emptyList()

        if (isId3(initial)) {
            val version = initial[3].toInt() and 0xFF
            val flags = initial[5].toInt() and 0xFF
            val tagSize = syncsafe(initial, 6).toLong()
            val footer = if (version == 4 && flags and 0x10 != 0) 10L else 0L
            val needed = (10L + tagSize + footer).coerceIn(10L, MAX_ID3_TAG_BYTES.toLong()).toInt()
            val tagBytes = if (initial.size < needed) reader(0L, needed) ?: return emptyList() else initial
            return findId3LyricTags(tagBytes)
        }

        if (isFlac(initial)) {
            var data = initial
            var pos = 4L
            while (pos + 4 <= MAX_FLAC_METADATA_BYTES) {
                if (pos + 4 > data.size) {
                    val fetchEnd = minOf(MAX_FLAC_METADATA_BYTES.toLong(), pos + 256 * 1024).toInt()
                    data = reader(0L, fetchEnd) ?: return emptyList()
                    if (pos + 4 > data.size) return emptyList()
                }
                val p = pos.toInt()
                val header = data[p].toInt() and 0xFF
                val blockType = header and 0x7F
                val last = header and 0x80 != 0
                val blockLen = ((data[p + 1].toInt() and 0xFF) shl 16) or
                    ((data[p + 2].toInt() and 0xFF) shl 8) or (data[p + 3].toInt() and 0xFF)
                val blockEnd = pos + 4L + blockLen
                if (blockEnd > MAX_FLAC_METADATA_BYTES) return emptyList()
                if (blockType == 4) {
                    val blockData = if (blockEnd > data.size) {
                        reader(0L, blockEnd.toInt()) ?: return emptyList()
                    } else data
                    if (blockEnd > blockData.size) return emptyList()
                    return findFlacVorbisCommentTags(blockData, p + 4, blockEnd.toInt())
                }
                if (last) break
                pos = blockEnd
            }
            return emptyList()
        }

        if (looksLikeMp4(initial)) {
            val moov = locateMp4Box(reader, totalSize, "moov")
            if (moov != null && moov.second in 8L..MAX_MP4_MOOV_BYTES.toLong()) {
                val moovBytes = reader(moov.first, moov.second.toInt())
                if (moovBytes != null) {
                    findMp4Lyrics(moovBytes)?.let {
                        return listOf(EmbeddedLyricTag(it, descriptor = "©lyr"))
                    }
                }
            }
        }

        findVorbisLyrics(initial)?.let { return listOf(EmbeddedLyricTag(it, descriptor = "LYRICS")) }
        findMp4Lyrics(initial)?.let { return listOf(EmbeddedLyricTag(it, descriptor = "©lyr")) }
        return emptyList()
    }

    private fun selectMainText(tags: List<EmbeddedLyricTag>): String? {
        if (tags.isEmpty()) return null
        data class Candidate(val text: String, val isTranslation: Boolean, val hasTimeline: Boolean)

        val candidates = ArrayList<Candidate>()
        for (tag in tags) {
            val normalized = tag.text.replace("\r\n", "\n").replace("\r", "\n").trim()
            if (normalized.isEmpty()) continue
            if (candidates.any { it.text == normalized }) continue
            val language = tag.language?.lowercase(Locale.ROOT)
            val descriptor = tag.descriptor?.lowercase(Locale.ROOT).orEmpty()
            val isTranslation = language == "chi" || language == "zho" ||
                descriptor.contains("translation") || descriptor.contains("trans") || descriptor.contains("译")
            candidates.add(Candidate(normalized, isTranslation, HAS_TIMELINE.containsMatchIn(normalized)))
        }
        if (candidates.isEmpty()) return null
        fun hasEnhancedWordTimeline(text: String): Boolean =
            HAS_ENHANCED_ANGLE.containsMatchIn(text) || HAS_ENHANCED_INLINE.containsMatchIn(text)
        fun chooseBest(list: List<Candidate>): Candidate? =
            list.firstOrNull { hasEnhancedWordTimeline(it.text) } ?: list.firstOrNull()

        val withTimeline = candidates.filter { it.hasTimeline }
        val source = if (withTimeline.isNotEmpty()) withTimeline else candidates
        val originals = source.filter { !it.isTranslation }
        val translationCandidates = source.filter { it.isTranslation }
        val bestOriginal = chooseBest(originals) ?: chooseBest(source)
        val bestTranslation = chooseBest(translationCandidates.filter { it.text != bestOriginal?.text })
        return bestOriginal?.text ?: bestTranslation?.text
    }

    private fun readChannelAt(channel: java.nio.channels.FileChannel, offset: Long, length: Int): ByteArray? {
        if (offset < 0L || length <= 0) return null
        return runCatching {
            val out = ByteArray(length)
            val buf = ByteBuffer.wrap(out)
            var pos = offset
            while (buf.hasRemaining()) {
                val n = channel.read(buf, pos)
                if (n < 0) break
                if (n == 0) {
                    Thread.yield()
                    continue
                }
                pos += n
            }
            when {
                buf.position() == 0 -> null
                buf.position() == length -> out
                else -> out.copyOf(buf.position())
            }
        }.getOrNull()
    }

    private fun isId3(data: ByteArray) = data.size >= 10 &&
        data[0] == 'I'.code.toByte() && data[1] == 'D'.code.toByte() && data[2] == '3'.code.toByte()

    private fun isFlac(data: ByteArray) = data.size >= 4 &&
        data[0] == 'f'.code.toByte() && data[1] == 'L'.code.toByte() &&
        data[2] == 'a'.code.toByte() && data[3] == 'C'.code.toByte()

    private fun looksLikeMp4(data: ByteArray): Boolean {
        if (data.size < 12) return false
        val type = String(data, 4, 4, StandardCharsets.US_ASCII)
        return type == "ftyp" || type == "moov" || type == "free" || type == "mdat"
    }

    private suspend fun locateMp4Box(
        reader: suspend (offset: Long, length: Int) -> ByteArray?,
        totalSize: Long?,
        wantedType: String
    ): Pair<Long, Long>? {
        var pos = 0L
        val upperBound = totalSize?.takeIf { it > 0 } ?: (512L * 1024 * 1024)
        repeat(128) {
            if (pos + 8 > upperBound) return null
            val header = reader(pos, 16) ?: return null
            if (header.size < 8) return null
            var size = be32(header, 0).toLong() and 0xFFFFFFFFL
            val type = String(header, 4, 4, StandardCharsets.US_ASCII)
            var headerSize = 8L
            if (size == 1L) {
                if (header.size < 16) return null
                size = be64(header, 8)
                headerSize = 16L
            } else if (size == 0L) {
                size = upperBound - pos
            }
            if (size < headerSize) return null
            if (type == wantedType) return pos to size
            pos += size
        }
        return null
    }

    private fun syncsafe(data: ByteArray, off: Int): Int =
        ((data[off].toInt() and 0x7F) shl 21) or ((data[off + 1].toInt() and 0x7F) shl 14) or
            ((data[off + 2].toInt() and 0x7F) shl 7) or (data[off + 3].toInt() and 0x7F)

    private fun be32(data: ByteArray, off: Int): Int =
        ((data[off].toInt() and 0xFF) shl 24) or ((data[off + 1].toInt() and 0xFF) shl 16) or
            ((data[off + 2].toInt() and 0xFF) shl 8) or (data[off + 3].toInt() and 0xFF)

    private fun be64(data: ByteArray, off: Int): Long {
        var value = 0L
        for (i in 0 until 8) value = (value shl 8) or (data[off + i].toLong() and 0xFF)
        return value
    }

    private fun le32(data: ByteArray, off: Int): Int =
        (data[off].toInt() and 0xFF) or ((data[off + 1].toInt() and 0xFF) shl 8) or
            ((data[off + 2].toInt() and 0xFF) shl 16) or ((data[off + 3].toInt() and 0xFF) shl 24)

    private fun isLyricKey(key: String): Boolean {
        val lower = key.lowercase(Locale.ROOT)
        return TXXX_LYRIC_KEYS.contains(lower) || lower.contains("lyric") || lower.contains("translation")
    }

    internal fun findId3Lyrics(data: ByteArray): String? = selectMainText(findId3LyricTags(data))

    internal fun findId3LyricTags(data: ByteArray): List<EmbeddedLyricTag> {
        if (!isId3(data)) return emptyList()
        val version = data[3].toInt() and 0xFF
        if (version !in 2..4) return emptyList()
        val flags = data[5].toInt() and 0xFF
        val tagSize = syncsafe(data, 6)
        var pos = 10
        val end = minOf(data.size.toLong(), 10L + tagSize).toInt()
        val tags = ArrayList<EmbeddedLyricTag>()

        if (flags and 0x40 != 0 && version >= 3 && pos + 4 <= end) {
            val extSize = if (version >= 4) syncsafe(data, pos) else be32(data, pos)
            val advance = if (version >= 4) extSize else extSize + 4
            if (advance < 4) return emptyList()
            pos += advance
        }
        if (pos > end) return emptyList()

        while (pos < end) {
            if (version == 2) {
                if (pos + 6 > end || data[pos].toInt() == 0) break
                val id = String(data, pos, 3, StandardCharsets.US_ASCII)
                val size = ((data[pos + 3].toInt() and 0xFF) shl 16) or
                    ((data[pos + 4].toInt() and 0xFF) shl 8) or (data[pos + 5].toInt() and 0xFF)
                val bodyStart = pos + 6
                val bodyEndLong = bodyStart.toLong() + size
                if (size <= 0 || bodyEndLong > end) break
                when (id) {
                    "ULT" -> parseUsltTag(data, bodyStart, bodyEndLong.toInt(), removeUnsync = false)?.let { tags.add(it) }
                    "TXX" -> {
                        val found = decodeTxxxFrame(data, bodyStart, bodyEndLong.toInt(), false, false)
                        val key = found.first
                        if (!key.isNullOrBlank() && isLyricKey(key)) {
                            found.second?.takeIf { it.isNotBlank() }?.let {
                                tags.add(EmbeddedLyricTag(it, language = null, descriptor = key))
                            }
                        }
                    }
                }
                pos = bodyEndLong.toInt()
            } else {
                if (pos + 10 > end || data[pos].toInt() == 0) break
                val id = String(data, pos, 4, StandardCharsets.US_ASCII)
                if (id.any { it !in 'A'..'Z' && it !in '0'..'9' }) break
                val size = if (version == 4) syncsafe(data, pos + 4) else be32(data, pos + 4)
                val bodyStart = pos + 10
                val bodyEndLong = bodyStart.toLong() + size
                if (size <= 0 || bodyEndLong > end) break

                val formatFlags = data[pos + 9].toInt() and 0xFF
                val compressedOrEncrypted = if (version == 4) formatFlags and 0x0C != 0 else formatFlags and 0xC0 != 0
                val groupingBytes = when {
                    version == 4 && formatFlags and 0x40 != 0 -> 1
                    version == 3 && formatFlags and 0x20 != 0 -> 1
                    else -> 0
                }
                val dataLengthBytes = if (version == 4 && formatFlags and 0x01 != 0) 4 else 0
                val payloadStart = bodyStart + groupingBytes + dataLengthBytes
                val payloadEnd = bodyEndLong.toInt()
                val removeUnsync = (version == 4 && formatFlags and 0x02 != 0) || flags and 0x80 != 0

                if (!compressedOrEncrypted && payloadStart < payloadEnd) {
                    when (id) {
                        "USLT" -> parseUsltTag(data, payloadStart, payloadEnd, removeUnsync)?.let { tags.add(it) }
                        "TXXX" -> {
                            val found = decodeTxxxFrame(data, payloadStart, payloadEnd, false, removeUnsync)
                            val key = found.first
                            if (!key.isNullOrBlank() && isLyricKey(key)) {
                                found.second?.takeIf { it.isNotBlank() }?.let {
                                    tags.add(EmbeddedLyricTag(it, language = null, descriptor = key))
                                }
                            }
                        }
                    }
                }
                pos = bodyEndLong.toInt()
            }
        }
        return tags
    }

    private fun parseUsltTag(
        data: ByteArray,
        start: Int,
        end: Int,
        removeUnsync: Boolean
    ): EmbeddedLyricTag? {
        if (start + 4 >= end) return null
        val body = if (removeUnsync) deunsync(data, start, end) else data.copyOfRange(start, end)
        if (body.size < 4) return null
        val enc = body[0].toInt() and 0xFF
        val language = String(body, 1, 3, StandardCharsets.ISO_8859_1)
            .trim { it == '\u0000' || it.isWhitespace() }
        val littleEndianHint = bomLittleEndian(body, 4, body.size)
        val terminatorSize = if (enc == 1 || enc == 2) 2 else 1
        var cursor = 4
        if (terminatorSize == 2) {
            while (cursor + 1 < body.size) {
                if (body[cursor].toInt() == 0 && body[cursor + 1].toInt() == 0) {
                    cursor += 2
                    break
                }
                cursor += 2
            }
        } else {
            while (cursor < body.size && body[cursor].toInt() != 0) cursor++
            cursor++
        }
        if (cursor >= body.size) return null
        val descriptor = decodeTextWithEncoding(enc, body, 4, maxOf(4, cursor - terminatorSize), littleEndianHint)
            .orEmpty().trim { it == '\u0000' || it.isWhitespace() }
        val text = decodeTextWithEncoding(enc, body, cursor, body.size, littleEndianHint) ?: return null
        if (text.isBlank()) return null
        return EmbeddedLyricTag(text, language = language.ifEmpty { null }, descriptor = descriptor.ifEmpty { null })
    }

    private fun decodeTxxxFrame(
        data: ByteArray,
        start: Int,
        end: Int,
        tagUnsync: Boolean,
        removeUnsync: Boolean
    ): Pair<String?, String?> {
        if (start + 1 >= end) return null to null
        val body = if (removeUnsync || tagUnsync) deunsync(data, start, end) else data.copyOfRange(start, end)
        if (body.isEmpty()) return null to null
        val enc = body[0].toInt() and 0xFF
        val littleEndianHint = bomLittleEndian(body, 1, body.size)
        var cursor = 1
        if (enc == 1 || enc == 2) {
            while (cursor + 1 < body.size) {
                if (body[cursor].toInt() == 0 && body[cursor + 1].toInt() == 0) {
                    cursor += 2
                    break
                }
                cursor += 2
            }
        } else {
            while (cursor < body.size && body[cursor].toInt() != 0) cursor++
            cursor++
        }
        if (cursor >= body.size) return null to null
        val desc = decodeTextWithEncoding(enc, body, 1, cursor - (if (enc == 1 || enc == 2) 2 else 1), littleEndianHint)
            .orEmpty().trim()
        val value = decodeTextWithEncoding(enc, body, cursor, body.size, littleEndianHint)
        return desc to value
    }

    private fun deunsync(data: ByteArray, start: Int, end: Int): ByteArray {
        val out = ByteArrayOutputStream(end - start)
        var i = start
        while (i < end) {
            val b = data[i].toInt() and 0xFF
            out.write(b)
            i++
            if (b == 0xFF && i < end && data[i].toInt() == 0) i++
        }
        return out.toByteArray()
    }

    private fun bomLittleEndian(data: ByteArray, start: Int, end: Int): Boolean? {
        if (start + 1 >= end) return null
        val b0 = data[start].toInt() and 0xFF
        val b1 = data[start + 1].toInt() and 0xFF
        return when {
            b0 == 0xFF && b1 == 0xFE -> true
            b0 == 0xFE && b1 == 0xFF -> false
            else -> null
        }
    }

    private fun decodeTextWithEncoding(
        enc: Int,
        data: ByteArray,
        start: Int,
        end: Int,
        littleEndianHint: Boolean? = null
    ): String? {
        if (start >= end || end - start > MAX_LYRIC_VALUE_BYTES) return null
        return runCatching {
            val text = when (enc) {
                0 -> String(data, start, end - start, StandardCharsets.ISO_8859_1)
                1 -> {
                    var cursor = start
                    var little = littleEndianHint ?: false
                    while (cursor + 1 < end) {
                        val b0 = data[cursor].toInt() and 0xFF
                        val b1 = data[cursor + 1].toInt() and 0xFF
                        when {
                            b0 == 0xFF && b1 == 0xFE -> { little = true; cursor += 2 }
                            b0 == 0xFE && b1 == 0xFF -> { little = false; cursor += 2 }
                            else -> break
                        }
                    }
                    String(data, cursor, end - cursor, if (little) Charsets.UTF_16LE else Charsets.UTF_16BE)
                }
                2 -> String(data, start, end - start, Charsets.UTF_16BE)
                else -> decodeUtf8Strict(data, start, end - start) ?: return null
            }
            cleanLyricText(text)
        }.getOrNull()
    }

    private fun decodeUtf8Strict(data: ByteArray, offset: Int, length: Int): String? = runCatching {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(data, offset, length)).toString()
    }.getOrNull()

    private fun cleanLyricText(text: String): String =
        text.trim { it == '\u0000' || it == '\uFEFF' || it.isWhitespace() }

    internal fun findFlacLyrics(data: ByteArray): String? = selectMainText(findFlacLyricTags(data))

    internal fun findFlacLyricTags(data: ByteArray): List<EmbeddedLyricTag> {
        if (!isFlac(data)) {
            return findVorbisLyrics(data)?.let { listOf(EmbeddedLyricTag(it, descriptor = "LYRICS")) } ?: emptyList()
        }
        var pos = 4
        while (pos + 4 <= data.size) {
            val header = data[pos].toInt() and 0xFF
            val type = header and 0x7F
            val len = ((data[pos + 1].toInt() and 0xFF) shl 16) or
                ((data[pos + 2].toInt() and 0xFF) shl 8) or (data[pos + 3].toInt() and 0xFF)
            val end = pos + 4 + len
            if (end > data.size) return emptyList()
            if (type == 4) return findFlacVorbisCommentTags(data, pos + 4, end)
            if (header and 0x80 != 0) break
            pos = end
        }
        return emptyList()
    }

    private fun isVorbisLyricKey(key: String): Boolean {
        val upper = key.uppercase(Locale.ROOT)
        if (upper in VORBIS_LYRIC_KEYS) return true
        return upper.contains("LYRIC") && (
            upper.contains("TRANS") || upper.contains("ROMAN") || upper.contains("TRANSLAT") || upper.contains("译")
            )
    }

    private fun findFlacVorbisCommentTags(data: ByteArray, start: Int, end: Int): List<EmbeddedLyricTag> {
        val tags = ArrayList<EmbeddedLyricTag>()
        var pos = start
        if (pos + 4 > end) return tags
        val vendorLen = le32(data, pos)
        if (vendorLen < 0 || vendorLen > end - pos - 4) return tags
        pos += 4 + vendorLen
        if (pos + 4 > end) return tags
        val count = le32(data, pos)
        if (count < 0 || count > 1_000_000) return tags
        pos += 4

        repeat(count) {
            if (pos + 4 > end) return tags
            val len = le32(data, pos)
            pos += 4
            if (len < 0 || len > end - pos) return tags
            val itemEnd = pos + len
            var eq = pos
            while (eq < itemEnd && data[eq].toInt() != '='.code) eq++
            if (eq > pos && eq < itemEnd) {
                val key = String(data, pos, eq - pos, StandardCharsets.US_ASCII).uppercase(Locale.ROOT)
                if (isVorbisLyricKey(key)) {
                    val valueStart = eq + 1
                    if (valueStart < itemEnd && itemEnd - valueStart <= MAX_LYRIC_VALUE_BYTES) {
                        val text = decodeUtf8Strict(data, valueStart, itemEnd - valueStart)?.let(::cleanLyricText)
                        if (!text.isNullOrBlank()) {
                            tags.add(EmbeddedLyricTag(text, language = null, descriptor = key))
                        }
                    }
                }
            }
            pos = itemEnd
        }
        return tags
    }

    private fun findVorbisLyrics(data: ByteArray): String? {
        for (key in listOf("lyrics=", "unsyncedlyrics=")) {
            val keyBytes = key.toByteArray(StandardCharsets.US_ASCII)
            var i = 4
            while (i <= data.size - keyBytes.size - 1) {
                var match = true
                for (k in keyBytes.indices) {
                    val b = data[i + k].toInt() and 0xFF
                    val kb = keyBytes[k].toInt() and 0xFF
                    if (b != kb && (b or 0x20) != kb) {
                        match = false
                        break
                    }
                }
                if (match) {
                    val lenField = le32(data, i - 4)
                    val valueStart = i + keyBytes.size
                    val valueLen = lenField - keyBytes.size
                    if (valueLen > 0 && valueLen <= MAX_LYRIC_VALUE_BYTES && valueStart + valueLen <= data.size) {
                        val text = decodeUtf8Strict(data, valueStart, valueLen)?.let(::cleanLyricText)
                        if (!text.isNullOrBlank()) return text
                    }
                }
                i++
            }
        }
        return null
    }

    private class Box(val type: String, val start: Int, val contentStart: Int, val end: Int)

    private fun readBox(data: ByteArray, pos: Int, limit: Int): Box? {
        if (pos < 0 || pos + 8 > limit || limit > data.size) return null
        var size = be32(data, pos).toLong() and 0xFFFFFFFFL
        val type = String(data, pos + 4, 4, StandardCharsets.ISO_8859_1)
        var headerSize = 8
        if (size == 1L) {
            if (pos + 16 > limit) return null
            size = be64(data, pos + 8)
            headerSize = 16
        } else if (size == 0L) {
            size = (limit - pos).toLong()
        }
        if (size < headerSize || size > Int.MAX_VALUE) return null
        val endLong = pos.toLong() + size
        if (endLong > limit) return null
        return Box(type, pos, pos + headerSize, endLong.toInt())
    }

    internal fun findMp4Lyrics(data: ByteArray): String? =
        findMp4LyricsInRange(data, 0, data.size, 0)

    private fun findMp4LyricsInRange(data: ByteArray, start: Int, end: Int, depth: Int): String? {
        if (depth > 8) return null
        var pos = start
        while (pos + 8 <= end) {
            val box = readBox(data, pos, end) ?: break
            when (box.type) {
                "moov", "udta", "ilst" -> {
                    findMp4LyricsInRange(data, box.contentStart, box.end, depth + 1)?.let { return it }
                }
                "meta" -> {
                    if (box.contentStart + 4 <= box.end) {
                        findMp4LyricsInRange(data, box.contentStart + 4, box.end, depth + 1)?.let { return it }
                    }
                }
                "©lyr" -> {
                    var childPos = box.contentStart
                    while (childPos + 8 <= box.end) {
                        val child = readBox(data, childPos, box.end) ?: break
                        if (child.type == "data") {
                            val valueStart = child.contentStart + 8
                            val valueLen = child.end - valueStart
                            if (valueStart < child.end && valueLen in 1..MAX_LYRIC_VALUE_BYTES) {
                                val text = decodeMp4Text(data, valueStart, child.end)
                                if (!text.isNullOrBlank()) return text
                            }
                        }
                        childPos = child.end
                    }
                }
            }
            pos = box.end
        }
        return null
    }

    private fun decodeMp4Text(data: ByteArray, start: Int, end: Int): String? {
        val bom = bomLittleEndian(data, start, end)
        return if (bom != null) {
            decodeTextWithEncoding(1, data, start, end, bom)
        } else {
            decodeUtf8Strict(data, start, end - start)?.let(::cleanLyricText)
        }
    }
}
