package com.example.youtubetv

import android.content.Context

class VideoStore(context: Context) {
    private val preferences = context.getSharedPreferences("video_store", Context.MODE_PRIVATE)

    fun history(): List<VideoItem> = VideoItem.decode(preferences.getString(KEY_HISTORY, null))
    fun favorites(): List<VideoItem> = VideoItem.decode(preferences.getString(KEY_FAVORITES, null))

    fun addToHistory(video: VideoItem) {
        val updated = (listOf(video) + history().filterNot { it.videoId == video.videoId }).take(MAX_ITEMS)
        preferences.edit().putString(KEY_HISTORY, VideoItem.encode(updated)).apply()
    }

    fun toggleFavorite(video: VideoItem): Boolean {
        val items = favorites().toMutableList()
        val removing = items.any { it.videoId == video.videoId }
        if (removing) items.removeAll { it.videoId == video.videoId } else items.add(0, video)
        preferences.edit().putString(KEY_FAVORITES, VideoItem.encode(items.take(MAX_ITEMS))).apply()
        return !removing
    }

    private companion object {
        const val KEY_HISTORY = "history"
        const val KEY_FAVORITES = "favorites"
        const val MAX_ITEMS = 100
    }
}
