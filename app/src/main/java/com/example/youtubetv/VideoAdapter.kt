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
) : RecyclerView.Adapter<VideoAdapter.Holder>() {
    private val videos = ArrayList<VideoItem>()
    private val client = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()
    private val cache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun submit(items: List<VideoItem>) {
        videos.clear()
        videos.addAll(items)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_video, parent, false))

    override fun getItemCount(): Int = videos.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val video = videos[position]
        holder.title.text = video.title
        holder.subtitle.text = listOf(video.channel, video.duration)
            .filter { it.isNotBlank() }
            .joinToString("  •  ")
        holder.thumbnail.tag = video.videoId
        holder.thumbnail.setImageDrawable(null)
        cache.get(video.videoId)?.let(holder.thumbnail::setImageBitmap) ?: loadImage(video, holder.thumbnail)
        holder.itemView.setOnClickListener { onClick(video) }
        holder.itemView.setOnLongClickListener {
            onLongClick(video)
            true
        }
        holder.itemView.onFocusChangeListener = View.OnFocusChangeListener { view, focused ->
            view.animate().scaleX(if (focused) 1.04f else 1f)
                .scaleY(if (focused) 1.04f else 1f)
                .setDuration(100)
                .start()
        }
    }

    private fun loadImage(video: VideoItem, target: ImageView) {
        client.newCall(Request.Builder().url(video.thumbnailUrl).build()).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, error: IOException) = Unit

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                response.use {
                    if (!it.isSuccessful) return
                    val bytes = it.body?.bytes() ?: return
                    val bitmap = BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = 2 }
                    ) ?: return
                    cache.put(video.videoId, bitmap)
                    target.post {
                        if (target.tag == video.videoId) target.setImageBitmap(bitmap)
                    }
                }
            }
        })
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val thumbnail: ImageView = view.findViewById(R.id.thumbnail)
        val title: TextView = view.findViewById(R.id.videoTitle)
        val subtitle: TextView = view.findViewById(R.id.videoSubtitle)
    }
}
