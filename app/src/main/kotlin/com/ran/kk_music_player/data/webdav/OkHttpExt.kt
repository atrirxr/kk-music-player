package com.ran.kk_music_player.data.webdav

import android.annotation.SuppressLint
import java.io.IOException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

private const val USER_AGENT = "AndroidMusicPlayer/2.2"

suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isCancelled) return
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isCancelled) {
                response.close()
                return
            }
            continuation.resume(response)
        }
    })
}

object WebDavHttpFactory {

    // 仅在用户显式勾选“信任自签名证书”时安装自定义 TrustManager，且只对该服务器 host 放宽。
    @SuppressLint("CustomX509TrustManager")
    fun create(serverHost: String?, authHeader: String?, trustSelfSigned: Boolean): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor(Interceptor { chain ->
                val original = chain.request()
                val url = original.url
                val rb = original.newBuilder().header("User-Agent", USER_AGENT)
                // 只对当前 WebDAV 服务器 host 注入凭证；跨域重定向时 OkHttp 也会自动剥离 Authorization
                if (authHeader != null && serverHost != null &&
                    url.host.equals(serverHost, ignoreCase = true)
                ) {
                    rb.header("Authorization", authHeader)
                }
                chain.proceed(rb.build())
            })

        if (trustSelfSigned && serverHost != null) {
            val trustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
            }
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf(trustManager), SecureRandom())
            }
            val defaultVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
            val hostOnlyVerifier = HostnameVerifier { hostname, session ->
                hostname.equals(serverHost, ignoreCase = true) || defaultVerifier.verify(hostname, session)
            }
            builder.sslSocketFactory(sslContext.socketFactory, trustManager)
            builder.hostnameVerifier(hostOnlyVerifier)
        }

        return builder.build()
    }
}
