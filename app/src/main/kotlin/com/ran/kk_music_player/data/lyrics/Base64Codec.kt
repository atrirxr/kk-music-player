package com.ran.kk_music_player.data.lyrics

import java.io.ByteArrayOutputStream

/** 纯 Kotlin Base64 解码，用于 `.awlrc` 容器与 KRC language 标签。 */
internal object Base64Codec {
    private val TABLE = IntArray(128) { -1 }.apply {
        for (c in 'A'..'Z') this[c.code] = c - 'A'
        for (c in 'a'..'z') this[c.code] = c - 'a' + 26
        for (c in '0'..'9') this[c.code] = c - '0' + 52
        this['+'.code] = 62
        this['/'.code] = 63
        this['-'.code] = 62
        this['_'.code] = 63
    }

    fun decode(value: String): ByteArray {
        val out = ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (ch in value) {
            if (ch.isWhitespace() || ch == '=') continue
            val code = ch.code
            if (code >= TABLE.size) continue
            val v = TABLE[code]
            if (v < 0) continue
            buffer = (buffer shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buffer shr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    fun decodeUtf8(value: String): String = String(decode(value), Charsets.UTF_8)
}
