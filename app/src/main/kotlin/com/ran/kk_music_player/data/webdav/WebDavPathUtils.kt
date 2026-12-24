package com.ran.kk_music_player.data.webdav

object WebDavPathUtils {

    @JvmStatic
    fun isSamePath(path: String?, href: String?, mountPath: String?): Boolean {
        return normalizePath(path) == normalizePath(relativizePath(href, mountPath))
    }

    @JvmStatic
    fun relativizePath(href: String?, mountPath: String?): String {
        if (href.isNullOrEmpty()) return "/"
        val cleanMount = mountPath?.trimEnd('/').orEmpty()
        var relative = if (cleanMount.isNotEmpty() && cleanMount != "/" &&
            (href == cleanMount || href.startsWith("$cleanMount/"))
        ) {
            href.substring(cleanMount.length).ifEmpty { "/" }
        } else {
            href
        }
        if (!relative.startsWith("/")) relative = "/$relative"
        return relative
    }

    fun normalizeServerUrl(raw: String): String {
        var url = raw.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://$url"
        }
        while (url.endsWith("/")) {
            url = url.dropLast(1)
        }
        return url
    }

    fun percentDecode(value: String): String {
        if ('%' !in value) return value
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '%' && i + 2 < value.length) {
                val bytes = ArrayList<Byte>()
                while (i < value.length && value[i] == '%' && i + 2 < value.length) {
                    val hi = Character.digit(value[i + 1], 16)
                    val lo = Character.digit(value[i + 2], 16)
                    if (hi < 0 || lo < 0) break
                    bytes.add(((hi shl 4) + lo).toByte())
                    i += 3
                }
                if (bytes.isNotEmpty()) {
                    sb.append(String(bytes.toByteArray(), Charsets.UTF_8))
                    continue
                }
            }
            sb.append(value[i])
            i++
        }
        return sb.toString()
    }

    private fun normalizePath(path: String?): String {
        if (path.isNullOrEmpty()) return "/"
        var p = if (path.startsWith("/")) path else "/$path"
        while (p.length > 1 && p.endsWith("/")) {
            p = p.dropLast(1)
        }
        return p
    }
}
