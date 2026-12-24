package com.ran.kk_music_player

import com.ran.kk_music_player.data.webdav.WebDavPathUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavPathUtilsTest {
    @Test
    fun isSamePathMatchesCurrentDirectoryHrefUnderMountPath() {
        assertTrue(WebDavPathUtils.isSamePath("/music/", "/dav/music/", "/dav"))
        assertFalse(WebDavPathUtils.isSamePath("/music/", "/dav/music/album/", "/dav"))
    }

    @Test
    fun isSamePathIgnoresTrailingSlashDifference() {
        assertTrue(WebDavPathUtils.isSamePath("/music", "/dav/music/", "/dav"))
        assertTrue(WebDavPathUtils.isSamePath("/music/", "/dav/music", "/dav"))
    }

    @Test
    fun percentDecodePreservesLiteralPlusSigns() {
        assertEquals("a+b 1.mp3", WebDavPathUtils.percentDecode("a+b%201.mp3"))
        assertEquals("歌曲.flac", WebDavPathUtils.percentDecode("%E6%AD%8C%E6%9B%B2.flac"))
    }

    @Test
    fun relativizePathRequiresMountSegmentBoundary() {
        assertEquals("/music/a.mp3", WebDavPathUtils.relativizePath("/dav/music/a.mp3", "/dav"))
        assertEquals("/dav2/a.mp3", WebDavPathUtils.relativizePath("/dav2/a.mp3", "/dav"))
    }

    @Test
    fun normalizeServerUrlAddsSchemeAndStripsTrailingSlashes() {
        assertEquals("http://192.168.1.100:5244/dav", WebDavPathUtils.normalizeServerUrl("192.168.1.100:5244/dav///"))
        assertEquals("https://example.com/dav", WebDavPathUtils.normalizeServerUrl(" https://example.com/dav/ "))
    }
}
