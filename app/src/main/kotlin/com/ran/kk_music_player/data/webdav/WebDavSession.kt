package com.ran.kk_music_player.data.webdav

import android.content.Context
import java.net.URI
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 保存当前已登录 WebDAV 服务器的会话配置，供 WebDavClient、ExoPlayer 流媒体和封面下载共享认证。
 * 仅持有无 Context 的纯 Java/OkHttp 对象，不会泄漏 Activity。
 */
object WebDavSession {

    @Volatile
    private var activeClient: WebDavClient? = null

    @Volatile
    private var playbackClient: OkHttpClient = WebDavHttpFactory.create(null, null, false)

    @Volatile
    private var initializedFromPrefs = false

    fun onLoggedIn(url: String, username: String, password: String, trustSelfSigned: Boolean): WebDavClient {
        val client = WebDavClient(url, username, password, trustSelfSigned)
        activeClient = client
        initializedFromPrefs = true
        val serverHost = URI(client.baseUrl).host.orEmpty()
        playbackClient = WebDavHttpFactory.create(
            serverHost,
            client.getAuthHeaders()["Authorization"],
            trustSelfSigned
        )
        CloudQueueCache.clear()
        com.ran.kk_music_player.data.lyrics.LyricsRepository.clearMemoryCache()
        return client
    }

    fun clear() {
        activeClient = null
        initializedFromPrefs = true
        playbackClient = WebDavHttpFactory.create(null, null, false)
        CloudQueueCache.clear()
        com.ran.kk_music_player.data.lyrics.LyricsRepository.clearMemoryCache()
    }

    fun restoreFromPrefsIfNeeded(context: Context): WebDavClient? {
        if (!initializedFromPrefs) {
            synchronized(this) {
                if (!initializedFromPrefs) {
                    initializedFromPrefs = true
                    val saved = CredentialStore(context.applicationContext).load()
                    if (saved.url.isNotEmpty()) {
                        return onLoggedIn(
                            saved.url, saved.username, saved.password, saved.trustSelfSigned
                        )
                    }
                }
            }
        }
        return activeClient
    }

    fun currentClient(context: Context): WebDavClient? {
        return activeClient ?: restoreFromPrefsIfNeeded(context)
    }

    fun playbackCallFactory(context: Context): Call.Factory {
        restoreFromPrefsIfNeeded(context)
        return Call.Factory { request: Request ->
            playbackClient.newCall(request)
        }
    }
}
