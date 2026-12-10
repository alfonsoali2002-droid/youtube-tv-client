package com.example.youtubetv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.TlsVersion
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class InnerTubeClient {
    private val trustManager = createTrustManager()
    private val http = OkHttpClient.Builder()
        .connectionSpecs(
            listOf(
                ConnectionSpec.MODERN_TLS,
                ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                    .tlsVersions(TlsVersion.TLS_1_2)
                    .allEnabledCipherSuites()
                    .build()
            )
        )
        .sslSocketFactory(createTls12SocketFactory(), trustManager)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun search(query: String): List<VideoItem> = withContext(Dispatchers.IO) {
        val request = JSONObject()
            .put("context", context(InnerTubeConfig.ANDROID_VR_CLIENT_NAME, InnerTubeConfig.ANDROID_VR_CLIENT_VERSION))
            .put("query", query)
            .put("params", "EgIQAQ%3D%3D")
        parseVideos(post(InnerTubeConfig.SEARCH_URL, request, InnerTubeConfig.ANDROID_VR_USER_AGENT))
    }

    suspend fun playback(videoId: String): PlaybackInfo = withContext(Dispatchers.IO) {
        val androidResponse = playerResponse(
            videoId,
            InnerTubeConfig.ANDROID_VR_CLIENT_NAME,
            InnerTubeConfig.ANDROID_VR_CLIENT_VERSION,
            InnerTubeConfig.ANDROID_VR_USER_AGENT
        )
        val androidFormats = parseFormats(androidResponse)
        if (androidFormats.isNotEmpty()) {
            return@withContext PlaybackInfo(androidFormats, InnerTubeConfig.ANDROID_VR_USER_AGENT)
        }

        val iosResponse = playerResponse(
            videoId,
            InnerTubeConfig.IOS_CLIENT_NAME,
            InnerTubeConfig.IOS_CLIENT_VERSION,
            InnerTubeConfig.IOS_USER_AGENT
        )
        val iosFormats = parseFormats(iosResponse)
        if (iosFormats.isEmpty()) {
            val reason = iosResponse.optJSONObject("playabilityStatus")?.optString("reason").orEmpty()
            throw IOException(reason.ifBlank { "YouTube did not provide a direct stream for this video." })
        }
        PlaybackInfo(iosFormats, InnerTubeConfig.IOS_USER_AGENT)
    }

    private fun playerResponse(videoId: String, name: String, version: String, userAgent: String): JSONObject {
        val request = JSONObject()
            .put("context", context(name, version))
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
        return post(InnerTubeConfig.PLAYER_URL, request, userAgent)
    }

    private fun context(name: String, version: String) = JSONObject().put(
        "client",
        JSONObject()
            .put("clientName", name)
            .put("clientVersion", version)
            .put("hl", "en")
            .put("gl", "US")
    )

    private fun post(url: String, json: JSONObject, userAgent: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Content-Type", "application/json")
            .header("Origin", "https://www.youtube.com")
            .post(json.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("YouTube request failed (HTTP ${response.code}).")
            val body = response.body?.string() ?: throw IOException("YouTube returned an empty response.")
            return try {
                JSONObject(body)
            } catch (error: org.json.JSONException) {
                throw IOException("YouTube returned an unreadable response.", error)
            }
        }
    }

    private fun parseVideos(root: JSONObject): List<VideoItem> {
        val result = LinkedHashMap<String, VideoItem>()
        val pending = ArrayDeque<Any>()
        pending.add(root)
        while (pending.isNotEmpty() && result.size < MAX_RESULTS) {
            when (val item = pending.removeFirst()) {
                is JSONObject -> {
                    item.optJSONObject("videoRenderer")?.let { renderer ->
                        val id = renderer.optString("videoId")
                        if (id.isNotBlank() && !result.containsKey(id)) {
                            val owner = renderer.optJSONObject("ownerText")
                                ?: renderer.optJSONObject("longBylineText")
                            result[id] = VideoItem(
                                id,
                                extractText(renderer.optJSONObject("title")).ifBlank { "Untitled video" },
                                extractText(owner),
                                extractText(renderer.optJSONObject("lengthText"))
                            )
                        }
                    }
                    val keys = item.keys()
                    while (keys.hasNext()) pending.add(item.get(keys.next()))
                }
                is JSONArray -> for (index in 0 until item.length()) pending.add(item.get(index))
            }
        }
        return result.values.toList()
    }

    private fun extractText(value: JSONObject?): String {
        if (value == null) return ""
        value.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it }
        val runs = value.optJSONArray("runs") ?: return ""
        return buildString {
            for (i in 0 until runs.length()) append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
    }

    private fun parseFormats(root: JSONObject): List<StreamFormat> {
        val streaming = root.optJSONObject("streamingData") ?: return emptyList()
        val result = ArrayList<StreamFormat>()
        addFormats(streaming.optJSONArray("adaptiveFormats"), result)
        addFormats(streaming.optJSONArray("formats"), result)
        return result.distinctBy { it.url }
    }

    private fun addFormats(formats: JSONArray?, result: MutableList<StreamFormat>) {
        if (formats == null) return
        for (index in 0 until formats.length()) {
            val format = formats.optJSONObject(index) ?: continue
            val url = format.optString("url")
            val mimeType = format.optString("mimeType")
            if (!url.startsWith("https://") || mimeType.isBlank()) continue
            val height = format.optInt("height")
            result += StreamFormat(
                url,
                mimeType,
                height,
                format.optInt("bitrate"),
                format.optString("qualityLabel").ifBlank { if (height > 0) "${height}p" else "Auto" }
            )
        }
    }

    private fun createTrustManager(): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as java.security.KeyStore?)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private fun createTls12SocketFactory(): SSLSocketFactory {
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(trustManager), null)
        return Tls12SocketFactory(context.socketFactory)
    }

    private class Tls12SocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
        override fun createSocket(socket: Socket, host: String, port: Int, autoClose: Boolean): Socket =
            enableTls12(delegate.createSocket(socket, host, port, autoClose))
        override fun createSocket(host: String, port: Int): Socket = enableTls12(delegate.createSocket(host, port))
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            enableTls12(delegate.createSocket(host, port, localHost, localPort))
        override fun createSocket(host: InetAddress, port: Int): Socket = enableTls12(delegate.createSocket(host, port))
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            enableTls12(delegate.createSocket(address, port, localAddress, localPort))

        private fun enableTls12(socket: Socket): Socket {
            if (socket is SSLSocket && socket.supportedProtocols.contains("TLSv1.2")) {
                socket.enabledProtocols = arrayOf("TLSv1.2")
            }
            return socket
        }
    }

    private companion object {
        const val MAX_RESULTS = 80
    }
}
