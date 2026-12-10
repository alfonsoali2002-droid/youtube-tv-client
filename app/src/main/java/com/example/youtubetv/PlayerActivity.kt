package com.example.youtubetv

import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackParameters
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.MergingMediaSource
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.ui.PlayerView
import com.google.android.exoplayer2.upstream.DefaultDataSource
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource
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
    private var activityStarted = false
    private var selectedVideo: StreamFormat? = null
    private var selectedAudio: StreamFormat? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        playerView = findViewById(R.id.playerView)
        val rawVideo = intent.getStringExtra(EXTRA_VIDEO)
        video = try {
            if (rawVideo.isNullOrBlank()) null else VideoItem.fromJson(org.json.JSONObject(rawVideo))
        } catch (_: org.json.JSONException) {
            null
        } ?: run {
            Toast.makeText(this, "Invalid video.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        activityScope.launch {
            try {
                playbackInfo = api.playback(video.videoId)
                if (activityStarted) startPlayer()
            } catch (error: Exception) {
                Toast.makeText(this@PlayerActivity, error.message ?: "Could not load this video.", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        activityStarted = true
        if (playbackInfo != null) startPlayer()
    }

    override fun onStop() {
        activityStarted = false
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
        val current = player
        if (current != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER -> {
                    if (current.isPlaying) current.pause() else current.play()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    current.seekTo((current.currentPosition - SEEK_MS).coerceAtLeast(0L))
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    current.seekTo(current.currentPosition + SEEK_MS)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    showPlaybackMenu()
                    return true
                }
            }
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            Toast.makeText(this, "Loading playback options…", Toast.LENGTH_SHORT).show()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun startPlayer() {
        if (player != null) return
        val info = playbackInfo ?: return
        val videoFormats = info.formats.filter { it.isVideo }
        val audioFormats = info.formats.filter {
            it.isAudio && it.mimeType.contains("mp4a", ignoreCase = true)
        }
        selectedVideo = chooseVideo(videoFormats)
        selectedAudio = if (selectedVideo?.mimeType?.contains("mp4a", true) == true) {
            null
        } else {
            audioFormats.maxByOrNull { it.bitrate }
        }
        val videoFormat = selectedVideo
        if (videoFormat == null) {
            Toast.makeText(this, "YouTube did not return a playable video stream.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        player = ExoPlayer.Builder(this).build().also { exoPlayer ->
            playerView.player = exoPlayer
            playerView.keepScreenOn = true
            exoPlayer.addListener(object : Player.Listener {
                override fun onPlayerError(error: com.google.android.exoplayer2.PlaybackException) {
                    Toast.makeText(
                        this@PlayerActivity,
                        "Playback failed: ${error.errorCodeName}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            })
            exoPlayer.setMediaSource(createSource(videoFormat, selectedAudio, info.userAgent))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }
    }

    private fun createSource(video: StreamFormat, audio: StreamFormat?, userAgent: String): MediaSource {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setAllowCrossProtocolRedirects(true)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)
        val sourceFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
        val videoSource = sourceFactory.createMediaSource(MediaItem.fromUri(video.url))
        if (audio == null) return videoSource
        val audioSource = sourceFactory.createMediaSource(MediaItem.fromUri(audio.url))
        return MergingMediaSource(videoSource, audioSource)
    }

    private fun chooseVideo(formats: List<StreamFormat>): StreamFormat? {
        val avc = formats.filter { it.mimeType.contains("avc1", ignoreCase = true) }
        val candidates = (avc.ifEmpty { formats }).filter { it.height in 1..1080 }
        return (candidates.ifEmpty { avc.ifEmpty { formats } })
            .maxWithOrNull(compareBy<StreamFormat> { it.height }.thenBy { it.bitrate })
    }

    private fun showPlaybackMenu() {
        val formats = playbackInfo?.formats.orEmpty()
        val videoFormats = formats.filter { it.isVideo }
            .distinctBy { "${it.height}:${it.mimeType}" }
            .sortedWith(compareByDescending<StreamFormat> { it.height }.thenBy { it.mimeType })
        AlertDialog.Builder(this)
            .setTitle(video.title)
            .setItems(arrayOf("Video quality / codec", "Playback speed")) { _, option ->
                if (option == 0) showQualityOptions(videoFormats) else showSpeedOptions()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showQualityOptions(formats: List<StreamFormat>) {
        if (formats.isEmpty()) {
            Toast.makeText(this, "No alternate qualities are available.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = formats.map { "${it.qualityLabel} · ${codecLabel(it.mimeType)}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Quality and codec")
            .setItems(labels) { _, selected ->
                selectedVideo = formats[selected]
                selectedAudio = if (selectedVideo?.mimeType?.contains("mp4a", true) == true) {
                    null
                } else {
                    playbackInfo?.formats.orEmpty()
                        .filter { it.isAudio && it.mimeType.contains("mp4a", true) }
                        .maxByOrNull { it.bitrate }
                }
                restartPlayback()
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

    private fun restartPlayback() {
        val current = player ?: return
        val video = selectedVideo ?: return
        val agent = playbackInfo?.userAgent ?: InnerTubeConfig.ANDROID_VR_USER_AGENT
        val position = current.currentPosition
        val play = current.playWhenReady
        current.setMediaSource(createSource(video, selectedAudio, agent))
        current.prepare()
        current.seekTo(position)
        current.playWhenReady = play
    }

    private fun codecLabel(mime: String): String = when {
        mime.contains("avc1", true) -> "H.264"
        mime.contains("vp9", true) -> "VP9"
        mime.contains("av01", true) -> "AV1"
        else -> mime.substringBefore(';').substringAfter('/')
    }

    companion object {
        const val EXTRA_VIDEO = "video"
        private const val SEEK_MS = 10_000L
    }
}
