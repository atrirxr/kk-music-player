package com.ran.kk_music_player.data.webdav

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

data class CloudFile(
    var name: String = "",
    var href: String = "",
    var size: Long = 0L,
    var isDirectory: Boolean = false,
    var modifiedDate: String? = null,
    var directUrl: String? = null,
    var artist: String = "",
    var album: String = "",
    var titleTag: String = ""
) {
    fun isAudioFile(): Boolean {
        if (isDirectory) return false
        val lower = name.lowercase(Locale.ROOT)
        return AUDIO_EXTENSIONS.any { lower.endsWith(it) }
    }

    fun displayArtist(): String {
        artist.trim().takeIf { it.isNotEmpty() }?.let { return it }
        val base = name.substringBeforeLast('.', name)
        val dash = base.lastIndexOf(" - ")
        return if (dash > 0 && dash + 3 < base.length) base.substring(dash + 3).trim() else ""
    }

    fun displayTitle(): String {
        val raw = titleTag.trim().ifEmpty { name.substringBeforeLast('.', name) }
        val suffixArtist = displayArtist()
        if (suffixArtist.isNotEmpty() && raw.endsWith(" - $suffixArtist", ignoreCase = true)) {
            val stripped = raw.dropLast(suffixArtist.length + 3).trim()
            if (stripped.isNotEmpty()) return stripped
        }
        return raw
    }

    fun getFormattedSize(): String = when {
        size < 1024 -> "$size B"
        size < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", size / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", size / (1024.0 * 1024.0))
    }

    companion object {
        private val AUDIO_EXTENSIONS = arrayOf(
            ".mp3", ".wav", ".flac", ".ogg", ".aac", ".wma", ".m4a", ".opus"
        )
    }
}

class WebDavClient(
    serverUrl: String,
    username: String = "",
    password: String = "",
    private val trustSelfSigned: Boolean = false,
    customHttpClient: OkHttpClient? = null
) {
    val baseUrl: String = WebDavPathUtils.normalizeServerUrl(serverUrl)
    private val authHeader: String = Credentials.basic(username, password, Charsets.UTF_8)
    private val serverHost: String = URI(baseUrl).host.orEmpty()
    private val mountPath: String = URI(baseUrl).path?.ifEmpty { "/" } ?: "/"
    private val httpClient: OkHttpClient = customHttpClient
        ?: WebDavHttpFactory.create(serverHost, authHeader, trustSelfSigned)

    companion object {
        private val CONTENT_RANGE_REGEX = Regex("""bytes\s+(\d+)-(\d+)(?:/(\d+|\*))?""", RegexOption.IGNORE_CASE)
        private val PROPFIND_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private val PROPFIND_BODY = (
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                "<d:propfind xmlns:d=\"DAV:\">\n" +
                "  <d:prop>\n" +
                "    <d:displayname/>\n" +
                "    <d:getcontenttype/>\n" +
                "    <d:getcontentlength/>\n" +
                "    <d:resourcetype/>\n" +
                "    <d:getlastmodified/>\n" +
                "  </d:prop>\n" +
                "</d:propfind>"
            ).toRequestBody(PROPFIND_MEDIA_TYPE)
    }

    /** 测试连接：直接验证 WebDAV PROPFIND，避免把普通网页的 HTTP 200 误判为连接成功。 */
    suspend fun testConnection(): Int {
        val rootUrl = "$baseUrl/"
        val propfind = Request.Builder()
            .url(rootUrl)
            .header("Depth", "0")
            .method("PROPFIND", PROPFIND_BODY)
            .build()
        return httpClient.newCall(propfind).awaitResponse().use { it.code }
    }

    suspend fun listFiles(path: String): List<CloudFile> = withContext(Dispatchers.IO) {
        val fullPath = resolveFullPath(path)
        val request = Request.Builder()
            .url(buildUrlForFullPath(fullPath))
            .header("Depth", "1")
            .method("PROPFIND", PROPFIND_BODY)
            .build()

        httpClient.newCall(request).awaitResponse().use { response ->
            if (response.code != 207) {
                throw IOException("WebDAV 返回 HTTP ${response.code}")
            }
            val xml = response.body?.string() ?: throw IOException("服务器返回空响应")
            parsePropfindResponse(xml, fullPath)
        }
    }

    fun relativizePath(href: String): String {
        return WebDavPathUtils.relativizePath(href, mountPath)
    }

    fun isSamePath(path: String, href: String): Boolean {
        return WebDavPathUtils.isSamePath(path, href, mountPath)
    }

    /** 将服务器路径（含或不含挂载点前缀，已解码）转换为可直接播放的 URL。 */
    fun getDirectUrl(filePath: String): String {
        if (filePath.startsWith("http://") || filePath.startsWith("https://")) {
            return filePath.toHttpUrlOrNull()?.toString() ?: filePath
        }
        return buildUrlForFullPath(resolveFullPath(filePath))
    }

    fun getAuthHeaders(): Map<String, String> = mapOf("Authorization" to authHeader)

    data class ByteRange(val bytes: ByteArray, val totalSize: Long?)

    /** 按需读取指定字节区间；服务器忽略 Range 时不会把整文件读入内存，非零偏移直接放弃。 */
    suspend fun readRange(filePath: String, start: Long, length: Int): ByteRange? =
        withContext(Dispatchers.IO) {
            if (start < 0L || length <= 0) return@withContext null
            val maxLength = length.coerceAtMost(32 * 1024 * 1024)
            val endInclusive = start + maxLength - 1L
            val url = if (filePath.startsWith("http://") || filePath.startsWith("https://")) {
                filePath.toHttpUrlOrNull()?.toString() ?: filePath
            } else {
                buildUrlForFullPath(resolveFullPath(filePath))
            }
            val request = Request.Builder()
                .url(url)
                .header("Range", "bytes=$start-$endInclusive")
                .get()
                .build()

            httpClient.newCall(request).awaitResponse().use { response ->
                if (response.code != 206 && response.code != 200) return@withContext null
                val contentRange = response.header("Content-Range")
                if (response.code == 200 && start > 0L) return@withContext null
                if (contentRange != null) {
                    val match = CONTENT_RANGE_REGEX.find(contentRange.trim())
                    if (match != null) {
                        val rangeStart = match.groupValues[1].toLongOrNull()
                        if (response.code == 206 && rangeStart != start) return@withContext null
                    }
                }
                val totalSize = contentRange?.substringAfterLast('/', "")
                    ?.trim()?.toLongOrNull()?.takeIf { it >= 0L }
                val body = response.body ?: return@withContext null
                val bytes = body.byteStream().use { input ->
                    val out = ByteArrayOutputStream(minOf(maxLength, 64 * 1024))
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (total < maxLength) {
                        val read = input.read(buf, 0, minOf(buf.size, maxLength - total))
                        if (read <= 0) {
                            if (read < 0) break
                            continue
                        }
                        out.write(buf, 0, read)
                        total += read
                    }
                    out.toByteArray()
                }
                ByteRange(bytes, totalSize)
            }
        }

    /** 下载音频文件头部用于提取封面与元数据。 */
    suspend fun downloadAudioHeader(filePath: String, maxBytes: Int): ByteArray? =
        readRange(filePath, 0L, maxBytes)?.bytes

    /** 下载小文件原始字节（如加密 KRC 或 .fia 歌词）。 */
    suspend fun downloadBytes(filePath: String, maxBytes: Int = 2 * 1024 * 1024): ByteArray? =
        withContext(Dispatchers.IO) {
            val url = if (filePath.startsWith("http://") || filePath.startsWith("https://")) {
                filePath.toHttpUrlOrNull()?.toString() ?: filePath
            } else {
                buildUrlForFullPath(resolveFullPath(filePath))
            }
            val request = Request.Builder().url(url).get().build()
            httpClient.newCall(request).awaitResponse().use { response ->
                if (response.code != 200) return@withContext null
                val body = response.body ?: return@withContext null
                body.byteStream().use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (total < maxBytes) {
                        val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                        if (read < 0) break
                        out.write(buf, 0, read)
                        total += read
                    }
                    out.toByteArray()
                }
            }
        }

    /** 下载小文本文件（如歌词 .lrc），支持 UTF-8 / UTF-16 BOM 与 GB18030 回退解码。 */
    suspend fun downloadText(filePath: String, maxBytes: Int = 512 * 1024): String? {
        val bytes = downloadBytes(filePath, maxBytes) ?: return null
        return decodeTextBytes(bytes)
    }

    private fun decodeTextBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        fun decodeWith(name: String, offset: Int): String? = runCatching {
            String(bytes, offset, bytes.size - offset, java.nio.charset.Charset.forName(name))
        }.getOrNull()

        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return decodeWith("UTF-8", 3) ?: ""
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return decodeWith("UTF-16LE", 2) ?: ""
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return decodeWith("UTF-16BE", 2) ?: ""
        }
        val utf8 = decodeWith("UTF-8", 0) ?: ""
        if (utf8.contains('�')) {
            return decodeWith("GB18030", 0) ?: utf8
        }
        return utf8
    }

    private fun joinMountPath(path: String): String {
        val cleanMount = mountPath.trimEnd('/')
        val cleanRelative = if (path.startsWith("/")) path else "/$path"
        if (cleanMount.isEmpty() || cleanMount == "/") return cleanRelative
        if (cleanRelative == cleanMount || cleanRelative.startsWith("$cleanMount/")) return cleanRelative
        return cleanMount + cleanRelative
    }

    private fun resolveFullPath(path: String): String = joinMountPath(path)

    private fun buildUrlForFullPath(decodedFullPath: String): String {
        val baseUri = URI(baseUrl)
        val path = if (decodedFullPath.startsWith("/")) decodedFullPath else "/$decodedFullPath"
        val uri = URI(baseUri.scheme, null, baseUri.host, baseUri.port, path, null, null)
        return uri.toASCIIString()
    }

    private fun parsePropfindResponse(xml: String, parentFullPath: String): List<CloudFile> {
        val files = mutableListOf<CloudFile>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(StringReader(xml))

        var current: CloudFile? = null
        var currentTag = ""
        var inProp = false
        var eventType = parser.eventType

        while (eventType != XmlPullParser.END_DOCUMENT) {
            val tag = parser.name.orEmpty()
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    currentTag = tag
                    when {
                        tag.equals("response", ignoreCase = true) -> {
                            current = CloudFile()
                            inProp = false
                        }
                        tag.equals("prop", ignoreCase = true) -> inProp = true
                        tag.equals("collection", ignoreCase = true) -> current?.isDirectory = true
                    }
                }

                XmlPullParser.TEXT -> {
                    val item = current
                    val text = parser.text?.trim().orEmpty()
                    if (item != null && text.isNotEmpty()) {
                        if (currentTag.equals("href", ignoreCase = true) && !inProp) {
                            val rawHref = text
                            val rawPath = if (rawHref.startsWith("http://") || rawHref.startsWith("https://")) {
                                runCatching { URI(rawHref).rawPath }.getOrNull() ?: rawHref
                            } else {
                                rawHref.substringBefore('?')
                            }
                            item.href = WebDavPathUtils.percentDecode(rawPath)
                        } else if (inProp) {
                            when {
                                currentTag.equals("displayname", ignoreCase = true) -> item.name = text
                                currentTag.equals("getcontentlength", ignoreCase = true) ->
                                    item.size = text.toLongOrNull() ?: 0L
                                currentTag.equals("getlastmodified", ignoreCase = true) ->
                                    item.modifiedDate = text
                            }
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    when {
                        tag.equals("response", ignoreCase = true) -> {
                            val item = current
                            if (item != null && item.href.isNotEmpty()) {
                                if (item.name.isEmpty()) {
                                    item.name = item.href.trimEnd('/').substringAfterLast('/')
                                        .ifEmpty { item.href }
                                }
                                val isSelf = WebDavPathUtils.isSamePath(parentFullPath, item.href, "/")
                                if (!isSelf) {
                                    item.directUrl = getDirectUrl(item.href)
                                    files.add(item)
                                }
                            }
                            current = null
                            inProp = false
                        }
                        tag.equals("prop", ignoreCase = true) -> inProp = false
                    }
                    currentTag = ""
                }
            }
            eventType = parser.next()
        }
        return files
    }
}
