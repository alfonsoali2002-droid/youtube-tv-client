package com.example.youtubetv

import android.content.Context

class VideoStore(context: Context) {
    private val preferences = context.getSharedPreferences("video_store", Context.MODE_PRIVATE)

    fun history(): List<VideoItem> = VideoItem.arrayFromJson(preferences.getString(KEY_HISTORY, null))

    fun favorites(): List<VideoItem> = VideoItem.arrayFromJson(preferences.getString(KEY_FAVORITES, null))

    fun addToHistory(video: VideoItem) {
        val updated = (listOf(video) + history().filterNot { it.videoId == video.videoId }).take(MAX_ITEMS)
        preferences.edit().putString(KEY_HISTORY, VideoItem.arrayToJson(updated)).apply()
    }

    fun toggleFavorite(video: VideoItem): Boolean {
        val items = favorites().toMutableList()
        val wasFavorite = items.any { it.videoId == video.videoId }
        if (wasFavorite) {
            items.removeAll { it.videoId == video.videoId }
        } else {
            items.add(0, video)
        }
        preferences.edit()
            .putString(KEY_FAVORITES, VideoItem.arrayToJson(items.take(MAX_ITEMS)))
            .apply()
        return !wasFavorite
    }

    private companion object {
        const val KEY_HISTORY = "history"
        const val KEY_FAVORITES = "favorites"
        const val MAX_ITEMS = 100
    }
}
