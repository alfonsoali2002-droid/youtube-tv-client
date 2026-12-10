package com.example.youtubetv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

class VideoAdapter(
    private val onClick: (VideoItem) -> Unit,
    private val onLongClick: (VideoItem) -> Unit
) : RecyclerView.Adapter<VideoAdapter.VideoViewHolder>() {
    private val items = ArrayList<VideoItem>()
    private val imageClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    private val imageCache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun submitList(videos: List<VideoItem>) {
        items.clear()
        items.addAll(videos)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_video, parent, false)
        return VideoViewHolder(view)
    }

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) {
        val video = items[position]
        holder.title.text = video.title
        holder.subtitle.text = listOf(video.channel, video.duration)
            .filter { it.isNotBlank() }
            .joinToString("  •  ")
        holder.thumbnail.tag = video.videoId
        holder.thumbnail.setImageDrawable(null)
        imageCache.get(video.videoId)?.let(holder.thumbnail::setImageBitmap)
            ?: loadThumbnail(video, holder.thumbnail)

        holder.itemView.setOnClickListener { onClick(video) }
        holder.itemView.setOnLongClickListener {
            onLongClick(video)
            true
        }
        holder.itemView.onFocusChangeListener = View.OnFocusChangeListener { view, hasFocus ->
            view.animate().scaleX(if (hasFocus) 1.05f else 1f)
                .scaleY(if (hasFocus) 1.05f else 1f)
                .setDuration(100)
                .start()
        }
    }

    override fun getItemCount(): Int = items.size

    private fun loadThumbnail(video: VideoItem, target: ImageView) {
        val request = Request.Builder().url(video.thumbnailUrl).build()
        imageClient.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, error: IOException) = Unit

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                response.use {
                    if (!it.isSuccessful) return
                    val bytes = it.body?.bytes() ?: return
                    val options = BitmapFactory.Options().apply { inSampleSize = 2 }
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return
                    imageCache.put(video.videoId, bitmap)
                    target.post {
                        if (target.tag == video.videoId) target.setImageBitmap(bitmap)
                    }
                }
            }
        })
    }

    class VideoViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val thumbnail: ImageView = view.findViewById(R.id.thumbnail)
        val title: TextView = view.findViewById(R.id.videoTitle)
        val subtitle: TextView = view.findViewById(R.id.videoSubtitle)
    }
}
