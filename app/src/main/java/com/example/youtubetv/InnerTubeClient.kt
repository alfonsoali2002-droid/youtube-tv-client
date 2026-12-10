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
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class InnerTubeClient {
    private val trustManager = defaultTrustManager()
    private val client = OkHttpClient.Builder()
        .connectionSpecs(
            listOf(
                ConnectionSpec.MODERN_TLS,
                ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                    .tlsVersions(TlsVersion.TLS_1_2)
                    .allEnabledCipherSuites()
                    .build(),
            )
        )
        .sslSocketFactory(tls12SocketFactory(), trustManager)
        .connectTimeout(InnerTubeConfig.CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(InnerTubeConfig.READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    suspend fun search(query: String): List<VideoItem> = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("context", context(InnerTubeConfig.ANDROID_VR_CLIENT_NAME, InnerTubeConfig.ANDROID_VR_CLIENT_VERSION))
            .put("query", query)
            .put("params", "EgIQAQ%3D%3D")
        val response = post(InnerTubeConfig.SEARCH_URL, body, InnerTubeConfig.ANDROID_VR_USER_AGENT)
        parseSearch(response)
    }

    suspend fun playback(videoId: String): PlaybackInfo = withContext(Dispatchers.IO) {
        val androidBody = playerBody(videoId, InnerTubeConfig.ANDROID_VR_CLIENT_NAME, InnerTubeConfig.ANDROID_VR_CLIENT_VERSION)
        val androidFormats = parseFormats(post(InnerTubeConfig.PLAYER_URL, androidBody, InnerTubeConfig.ANDROID_VR_USER_AGENT))
        if (androidFormats.isNotEmpty()) {
            return@withContext PlaybackInfo(androidFormats, InnerTubeConfig.ANDROID_VR_USER_AGENT)
        }

        val iosBody = playerBody(videoId, InnerTubeConfig.IOS_CLIENT_NAME, InnerTubeConfig.IOS_CLIENT_VERSION)
        val iosFormats = parseFormats(post(InnerTubeConfig.PLAYER_URL, iosBody, InnerTubeConfig.IOS_USER_AGENT))
        if (iosFormats.isEmpty()) throw IOException("YouTube returned no direct playback streams for this video.")
        PlaybackInfo(iosFormats, InnerTubeConfig.IOS_USER_AGENT)
    }

    private fun playerBody(videoId: String, clientName: String, clientVersion: String) =
        JSONObject()
            .put("context", context(clientName, clientVersion))
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)

    private fun context(clientName: String, clientVersion: String) = JSONObject()
        .put(
            "client",
            JSONObject()
                .put("clientName", clientName)
                .put("clientVersion", clientVersion)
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
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("YouTube request failed with HTTP ${response.code}.")
            val text = response.body?.string() ?: throw IOException("YouTube returned an empty response.")
            return try {
                JSONObject(text)
            } catch (error: org.json.JSONException) {
                throw IOException("YouTube returned an invalid response.", error)
            }
        }
    }

    private fun parseSearch(root: JSONObject): List<VideoItem> {
        val output = LinkedHashMap<String, VideoItem>()
        val queue = ArrayDeque<Any>()
        queue.add(root)
        while (queue.isNotEmpty() && output.size < MAX_SEARCH_RESULTS) {
            when (val node = queue.removeFirst()) {
                is JSONObject -> {
                    node.optJSONObject("videoRenderer")?.let { renderer ->
                        val id = renderer.optString("videoId")
                        if (id.isNotBlank()) {
                            val title = textFromRuns(renderer.optJSONObject("title"))
                            val owner = renderer.optJSONObject("ownerText")
                                ?: renderer.optJSONObject("longBylineText")
                            val channel = textFromRuns(owner)
                            val duration = textFromRuns(renderer.optJSONObject("lengthText"))
                            if (!output.containsKey(id)) {
                                output[id] = VideoItem(id, title.ifBlank { "Untitled video" }, channel, duration)
                            }
                        }
                    }
                    val iterator = node.keys()
                    while (iterator.hasNext()) queue.add(node.get(iterator.next()))
                }
                is JSONArray -> for (index in 0 until node.length()) queue.add(node.get(index))
            }
        }
        return output.values.toList()
    }

    private fun textFromRuns(node: JSONObject?): String {
        if (node == null) return ""
        node.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it }
        val runs = node.optJSONArray("runs") ?: return ""
        return buildString {
            for (index in 0 until runs.length()) append(runs.optJSONObject(index)?.optString("text").orEmpty())
        }
    }

    private fun parseFormats(root: JSONObject): List<StreamFormat> {
        val streaming = root.optJSONObject("streamingData") ?: return emptyList()
        val candidates = ArrayList<StreamFormat>()
        addFormats(streaming.optJSONArray("adaptiveFormats"), candidates)
        addFormats(streaming.optJSONArray("formats"), candidates)
        return candidates.distinctBy { it.url }
    }

    private fun addFormats(array: JSONArray?, into: MutableList<StreamFormat>) {
        if (array == null) return
        for (index in 0 until array.length()) {
            val format = array.optJSONObject(index) ?: continue
            val url = format.optString("url")
            val mime = format.optString("mimeType")
            if (!url.startsWith("https://") || mime.isBlank()) continue
            into += StreamFormat(
                url = url,
                mimeType = mime,
                width = format.optInt("width"),
                height = format.optInt("height"),
                bitrate = format.optInt("bitrate"),
                qualityLabel = format.optString("qualityLabel").ifBlank {
                    format.optInt("height").takeIf { it > 0 }?.let { "${it}p" } ?: mime.substringAfter('/')
                }
            )
        }
    }

    private fun defaultTrustManager(): X509TrustManager {
        val factory = javax.net.ssl.TrustManagerFactory.getInstance(
            javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()
        )
        factory.init(null as java.security.KeyStore?)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private fun tls12SocketFactory(): SSLSocketFactory {
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf<TrustManager>(trustManager), null)
        return Tls12SocketFactory(sslContext.socketFactory)
    }

    private class Tls12SocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
        override fun createSocket(socket: Socket, host: String, port: Int, autoClose: Boolean): Socket =
            enableTls12(delegate.createSocket(socket, host, port, autoClose))
        override fun createSocket(host: String, port: Int): Socket = enableTls12(delegate.createSocket(host, port))
        override fun createSocket(host: String, port: Int, localHost: java.net.InetAddress, localPort: Int): Socket =
            enableTls12(delegate.createSocket(host, port, localHost, localPort))
        override fun createSocket(host: java.net.InetAddress, port: Int): Socket =
            enableTls12(delegate.createSocket(host, port))
        override fun createSocket(
            address: java.net.InetAddress,
            port: Int,
            localAddress: java.net.InetAddress,
            localPort: Int
        ): Socket = enableTls12(delegate.createSocket(address, port, localAddress, localPort))

        private fun enableTls12(socket: Socket): Socket {
            if (socket is SSLSocket) {
                val supported = socket.supportedProtocols.toSet()
                if ("TLSv1.2" in supported) socket.enabledProtocols = arrayOf("TLSv1.2")
            }
            return socket
        }
    }

    private companion object {
        const val MAX_SEARCH_RESULTS = 100
    }
}
