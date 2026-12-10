package com.example.youtubetv

import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackParameters
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.MergingMediaSource
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.ui.PlayerView
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource
import com.google.android.exoplayer2.upstream.DefaultDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class PlayerActivity : AppCompatActivity() {
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val api by lazy { InnerTubeClient() }
    private lateinit var playerView: PlayerView
    private lateinit var video: VideoItem
    private var playbackInfo: PlaybackInfo? = null
    private var player: ExoPlayer? = null
    private var active = false
    private var selectedVideo: StreamFormat? = null
    private var selectedAudio: StreamFormat? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        playerView = findViewById(R.id.playerView)
        video = VideoItem.fromJson(
            org.json.JSONObject(intent.getStringExtra(EXTRA_VIDEO) ?: "")
        ) ?: run {
            Toast.makeText(this, "The selected video is invalid.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        activityScope.launch {
            try {
                playbackInfo = api.playback(video.videoId)
                if (active) initializePlayer()
            } catch (error: Exception) {
                Toast.makeText(this@PlayerActivity, error.message ?: "Playback could not start.", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        active = true
        if (playbackInfo != null) initializePlayer()
    }

    override fun onStop() {
        active = false
        playerView.player = null
        player?.release()
        player = null
        super.onStop()
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val currentPlayer = player
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER && currentPlayer != null) {
            if (currentPlayer.isPlaying) currentPlayer.pause() else currentPlayer.play()
            return true
        }
        if (currentPlayer != null && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            currentPlayer.seekTo((currentPlayer.currentPosition - SEEK_INTERVAL_MS).coerceAtLeast(0))
            return true
        }
        if (currentPlayer != null && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            currentPlayer.seekTo(currentPlayer.currentPosition + SEEK_INTERVAL_MS)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            showPlaybackOptions()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun initializePlayer() {
        val info = playbackInfo ?: return
        if (player != null) return
        val videos = info.formats.filter { it.isVideo }
        val audio = info.formats.filter { it.isAudio && it.mimeType.contains("mp4a", ignoreCase = true) }
        selectedVideo = chooseDefaultVideo(videos)
        selectedAudio = audio.maxByOrNull { it.bitrate }
        if (selectedVideo == null) {
            Toast.makeText(this, "No supported video stream was returned.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        player = ExoPlayer.Builder(this).build().also { exoPlayer ->
            playerView.player = exoPlayer
            playerView.keepScreenOn = true
            exoPlayer.setMediaSource(createMediaSource(selectedVideo!!, selectedAudio))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }
    }

    private fun createMediaSource(videoFormat: StreamFormat, audioFormat: StreamFormat?): MediaSource {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(playbackInfo?.userAgent ?: InnerTubeConfig.ANDROID_VR_USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        val sourceFactory = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(this, httpFactory))
        val videoSource = sourceFactory.createMediaSource(MediaItem.fromUri(videoFormat.url))
        return if (audioFormat != null) {
            val audioSource = sourceFactory.createMediaSource(MediaItem.fromUri(audioFormat.url))
            MergingMediaSource(videoSource, audioSource)
        } else {
            videoSource
        }
    }

    private fun chooseDefaultVideo(formats: List<StreamFormat>): StreamFormat? {
        if (formats.isEmpty()) return null
        val avc = formats.filter { it.mimeType.contains("avc1", ignoreCase = true) }
        val candidates = (avc.ifEmpty { formats }).filter { it.height in 1..1080 }
        return (candidates.ifEmpty { avc.ifEmpty { formats } })
            .maxWithOrNull(compareBy<StreamFormat> { it.height }.thenBy { it.bitrate })
    }

    private fun showPlaybackOptions() {
        val info = playbackInfo ?: return
        val videoFormats = info.formats.filter { it.isVideo }
            .distinctBy { "${it.height}:${it.mimeType.substringAfter("codecs=", "")}" }
            .sortedWith(compareByDescending<StreamFormat> { it.height }.thenBy { it.mimeType })
        val options = arrayOf("Video quality / codec", "Playback speed")
        AlertDialog.Builder(this)
            .setTitle(video.title)
            .setItems(options) { _, selected ->
                if (selected == 0) showQualityOptions(videoFormats) else showSpeedOptions()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showQualityOptions(formats: List<StreamFormat>) {
        if (formats.isEmpty()) return
        val labels = formats.map {
            val codec = when {
                it.mimeType.contains("avc1", true) -> "H.264"
                it.mimeType.contains("vp9", true) -> "VP9"
                it.mimeType.contains("av01", true) -> "AV1"
                else -> it.mimeType.substringBefore(';').substringAfter('/')
            }
            "${it.qualityLabel} · $codec"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Video quality / codec")
            .setItems(labels) { _, index ->
                selectedVideo = formats[index]
                restartWithSelectedFormat()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSpeedOptions() {
        val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val labels = speeds.map { "${it}x" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Playback speed")
            .setItems(labels) { _, index ->
                player?.setPlaybackParameters(PlaybackParameters(speeds[index]))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun restartWithSelectedFormat() {
        val exoPlayer = player ?: return
        val format = selectedVideo ?: return
        val position = exoPlayer.currentPosition
        val wasPlaying = exoPlayer.playWhenReady
        exoPlayer.setMediaSource(createMediaSource(format, selectedAudio))
        exoPlayer.prepare()
        exoPlayer.seekTo(position)
        exoPlayer.playWhenReady = wasPlaying
    }

    companion object {
        const val EXTRA_VIDEO = "video"
        private const val SEEK_INTERVAL_MS = 10_000L
    }
}
