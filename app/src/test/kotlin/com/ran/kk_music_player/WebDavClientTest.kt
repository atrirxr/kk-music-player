package com.ran.kk_music_player

import com.ran.kk_music_player.data.webdav.WebDavClient
import com.ran.kk_music_player.data.webdav.WebDavHttpFactory
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WebDavClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun listFilesSendsPropfindAndParsesDirectoriesAndAudio() = runBlocking {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response>
                <d:href>/dav/music/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/music/AlbumA/</d:href>
                <d:propstat><d:prop><d:displayname>AlbumA</d:displayname><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/music/%E6%AD%8C+1.mp3</d:href>
                <d:propstat><d:prop>
                  <d:displayname>歌 1.mp3</d:displayname>
                  <d:getcontentlength>5242880</d:getcontentlength>
                  <d:resourcetype/>
                </d:prop></d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(207).setBody(xml))

        val client = WebDavClient(server.url("/dav").toString(), "admin", "secret")
        val files = client.listFiles("/music/")

        assertEquals(2, files.size)
        val dir = files.first { it.isDirectory }
        assertEquals("AlbumA", dir.name)
        assertTrue(dir.href.startsWith("/dav/"))

        val song = files.first { !it.isDirectory }
        assertEquals("歌 1.mp3", song.name)
        assertTrue(song.isAudioFile())
        assertEquals("5.0 MB", song.getFormattedSize())

        // href 解码后保留字面量 '+'，directUrl 再编码时也不会把空格混淆成 '+'
        assertEquals("/dav/music/歌+1.mp3", song.href)
        assertNotNull(song.directUrl)
        assertTrue(song.directUrl!!.startsWith("http://"))
        assertTrue(song.directUrl!!.contains("/dav/music/"))
        assertFalse(song.directUrl!!.contains("admin"))
        assertFalse(song.directUrl!!.contains("secret"))

        val recorded = server.takeRequest()
        assertEquals("PROPFIND", recorded.method)
        assertEquals("/dav/music/", recorded.requestUrl?.encodedPath)
        assertEquals("1", recorded.getHeader("Depth"))
        assertEquals(Credentials.basic("admin", "secret"), recorded.getHeader("Authorization"))
    }

    @Test
    fun fullMountPathListFilesDoesNotDuplicateMountAndTestConnectionUsesPropfind() = runBlocking {
        val xml = """
            <d:multistatus xmlns:d="DAV:">
              <d:response><d:href>/dav/music/</d:href><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:response>
            </d:multistatus>
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(207).setBody(xml))
        server.enqueue(MockResponse().setResponseCode(207).setBody(xml))

        val client = WebDavClient(server.url("/dav").toString(), "u", "p")
        client.listFiles("/dav/music/")
        val code = client.testConnection()

        assertEquals(207, code)
        val first = server.takeRequest()
        assertEquals("/dav/music/", first.requestUrl?.encodedPath)
        assertEquals("PROPFIND", server.takeRequest().method)
    }

    @Test
    fun readRangeSendsOffsetRangeAndParsesTotalSize() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(206)
                .addHeader("Content-Range", "bytes 1024-2047/5000")
                .setBody(okio.Buffer().write(ByteArray(4096) { 7 }))
        )
        val client = WebDavClient(server.url("/dav").toString(), "u", "p")
        val range = client.readRange("/my/a.mp3", 1024L, 1024)

        assertNotNull(range)
        assertEquals(1024, range!!.bytes.size)
        assertEquals(5000L, range.totalSize)
        val request = server.takeRequest()
        assertEquals("bytes=1024-2047", request.getHeader("Range"))
        assertEquals("/dav/my/a.mp3", request.requestUrl?.encodedPath)
    }

    @Test
    fun authorizationHeaderOnlySentToMatchingServerHost() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200))
        server.enqueue(MockResponse().setResponseCode(200))

        val wrongHostClient = WebDavHttpFactory.create("other-server.example", "Basic abc", false)
        wrongHostClient.newCall(
            okhttp3.Request.Builder().url(server.url("/")).build()
        ).execute().close()

        val rightHostClient = WebDavHttpFactory.create("localhost", "Basic abc", false)
        val localUrl = server.url("/").toString().replace(server.hostName, "localhost")
        rightHostClient.newCall(
            okhttp3.Request.Builder().url(localUrl).build()
        ).execute().close()

        assertNull(server.takeRequest().getHeader("Authorization"))
        assertEquals("Basic abc", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun downloadAudioHeaderRespectsMaxBytesAndRangeHeader() = runBlocking {
        val bytes = ByteArray(8192) { 1 }
        server.enqueue(
            MockResponse().setResponseCode(206)
                .setBody(okio.Buffer().write(bytes))
        )
        val client = WebDavClient(server.url("/dav").toString(), "u", "p")
        val result = client.downloadAudioHeader("/dav/music/a.mp3", 1000)

        assertNotNull(result)
        assertEquals(1000, result!!.size)
        val request = server.takeRequest()
        assertEquals("bytes=0-999", request.getHeader("Range"))
        assertTrue(
            String(request.getHeader("Authorization")!!.toByteArray(), StandardCharsets.UTF_8)
                .startsWith("Basic")
        )
    }
}
