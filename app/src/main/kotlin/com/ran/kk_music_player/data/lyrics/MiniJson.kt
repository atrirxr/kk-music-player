package com.ran.kk_music_player.data.lyrics

/** 供 `.fia` 文档与 KRC `[language:...]` 使用的极简 JSON 解析器，无平台依赖。 */
internal object MiniJson {
    fun parse(text: String): Any? = Parser(text).parse()

    private class Parser(private val text: String) {
        private var pos = 0

        fun parse(): Any? {
            skipWs()
            if (pos >= text.length) return null
            return readValue()
        }

        private fun readValue(): Any? {
            skipWs()
            if (pos >= text.length) return null
            return when (text[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> if (text.startsWith("true", pos)) { pos += 4; true } else null
                'f' -> if (text.startsWith("false", pos)) { pos += 5; false } else null
                'n' -> if (text.startsWith("null", pos)) { pos += 4; null } else null
                else -> readNumber()
            }
        }

        private fun readObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // {
            skipWs()
            if (pos < text.length && text[pos] == '}') { pos++; return map }
            while (pos < text.length) {
                skipWs()
                if (pos >= text.length || text[pos] != '"') return map
                val key = readString() ?: return map
                skipWs()
                if (pos >= text.length || text[pos] != ':') return map
                pos++
                map[key] = readValue()
                skipWs()
                if (pos >= text.length) return map
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> return map
                }
            }
            return map
        }

        private fun readArray(): List<Any?> {
            val list = ArrayList<Any?>()
            pos++ // [
            skipWs()
            if (pos < text.length && text[pos] == ']') { pos++; return list }
            while (pos < text.length) {
                list.add(readValue())
                skipWs()
                if (pos >= text.length) return list
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> return list
                }
            }
            return list
        }

        private fun readString(): String? {
            if (pos >= text.length || text[pos] != '"') return null
            pos++
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= text.length) return sb.toString()
                        when (val esc = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 <= text.length) {
                                    val hex = text.substring(pos, pos + 4)
                                    pos += 4
                                    val code = hex.toIntOrNull(16)
                                    if (code != null) sb.append(code.toChar())
                                }
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun readNumber(): Any? {
            val start = pos
            if (pos < text.length && (text[pos] == '-' || text[pos] == '+')) pos++
            while (pos < text.length && (text[pos].isDigit() || text[pos] == '.' || text[pos] == 'e' || text[pos] == 'E' || text[pos] == '-' || text[pos] == '+')) {
                pos++
            }
            if (pos == start) return null
            return text.substring(start, pos).toDoubleOrNull()
        }

        private fun skipWs() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }
    }
}

@Suppress("UNCHECKED_CAST")
internal fun Any?.asJsonMap(): Map<String, Any?>? = this as? Map<String, Any?>

@Suppress("UNCHECKED_CAST")
internal fun Any?.asJsonList(): List<Any?>? = this as? List<Any?>

internal fun Any?.asFiniteNumber(): Double? {
    val value = (this as? Number)?.toDouble() ?: return null
    return if (value.isFinite()) value else null
}
