package com.example.youtubetv

import org.json.JSONArray
import org.json.JSONObject

data class VideoItem(
    val videoId: String,
    val title: String,
    val channel: String,
    val duration: String
) {
    val thumbnailUrl: String get() = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    fun toJson(): JSONObject = JSONObject()
        .put("videoId", videoId)
        .put("title", title)
        .put("channel", channel)
        .put("duration", duration)

    companion object {
        fun fromJson(json: JSONObject): VideoItem? {
            val id = json.optString("videoId")
            return if (id.isBlank()) null else VideoItem(
                id,
                json.optString("title", "Untitled video"),
                json.optString("channel", ""),
                json.optString("duration", "")
            )
        }

        fun encode(items: List<VideoItem>): String {
            val array = JSONArray()
            items.forEach { array.put(it.toJson()) }
            return array.toString()
        }

        fun decode(raw: String?): List<VideoItem> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { fromJson(array.optJSONObject(it) ?: JSONObject()) }
            } catch (_: org.json.JSONException) {
                emptyList()
            }
        }
    }
}

data class StreamFormat(
    val url: String,
    val mimeType: String,
    val height: Int,
    val bitrate: Int,
    val qualityLabel: String
) {
    val isVideo: Boolean get() = mimeType.startsWith("video/")
    val isAudio: Boolean get() = mimeType.startsWith("audio/")
}

data class PlaybackInfo(val formats: List<StreamFormat>, val userAgent: String)
