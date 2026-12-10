package com.example.youtubetv

import org.json.JSONArray
import org.json.JSONObject

data class VideoItem(
    val videoId: String,
    val title: String,
    val channel: String,
    val duration: String,
    val thumbnailUrl: String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
) {
    fun toJson(): JSONObject = JSONObject()
        .put("videoId", videoId)
        .put("title", title)
        .put("channel", channel)
        .put("duration", duration)

    companion object {
        fun fromJson(json: JSONObject): VideoItem? {
            val id = json.optString("videoId")
            if (id.isBlank()) return null
            return VideoItem(
                videoId = id,
                title = json.optString("title", "Untitled video"),
                channel = json.optString("channel", ""),
                duration = json.optString("duration", "")
            )
        }

        fun arrayToJson(items: List<VideoItem>): String {
            val array = JSONArray()
            items.forEach { array.put(it.toJson()) }
            return array.toString()
        }

        fun arrayFromJson(raw: String?): List<VideoItem> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val array = JSONArray(raw)
                buildList(array.length()) {
                    for (index in 0 until array.length()) {
                        array.optJSONObject(index)?.let { VideoItem.fromJson(it) }?.let(::add)
                    }
                }
            } catch (_: org.json.JSONException) {
                emptyList()
            }
        }
    }
}

data class StreamFormat(
    val url: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val bitrate: Int,
    val qualityLabel: String
) {
    val isVideo: Boolean get() = mimeType.startsWith("video/")
    val isAudio: Boolean get() = mimeType.startsWith("audio/")
}

data class PlaybackInfo(val formats: List<StreamFormat>, val userAgent: String)
