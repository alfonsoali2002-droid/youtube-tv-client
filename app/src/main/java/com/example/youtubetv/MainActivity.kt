package com.example.youtubetv

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val api by lazy { InnerTubeClient() }
    private val store by lazy { VideoStore(this) }
    private lateinit var queryInput: EditText
    private lateinit var title: TextView
    private lateinit var empty: TextView
    private lateinit var grid: RecyclerView
    private lateinit var adapter: VideoAdapter
    private var favoritesOnly = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        queryInput = findViewById(R.id.searchInput)
        title = findViewById(R.id.sectionTitle)
        empty = findViewById(R.id.emptyMessage)
        grid = findViewById(R.id.videoGrid)
        adapter = VideoAdapter(::openVideo, ::toggleFavorite)
        grid.layoutManager = GridLayoutManager(this, 5)
        grid.adapter = adapter
        findViewById<Button>(R.id.searchButton).setOnClickListener { search() }
        findViewById<Button>(R.id.favoritesButton).setOnClickListener {
            favoritesOnly = !favoritesOnly
            showHome()
        }
        queryInput.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                search()
                true
            } else false
        }
        grid.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP && event.action == KeyEvent.ACTION_DOWN) {
                queryInput.requestFocus()
                queryInput.setSelection(queryInput.text.length)
                true
            } else false
        }
        showHome()
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized && queryInput.text.isNullOrBlank()) showHome()
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_SEARCH) {
            queryInput.requestFocus()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.showSoftInput(queryInput, InputMethodManager.SHOW_IMPLICIT)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun search() {
        val query = queryInput.text.toString().trim()
        if (query.isBlank()) {
            Toast.makeText(this, "Enter a search term.", Toast.LENGTH_SHORT).show()
            queryInput.requestFocus()
            return
        }
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(queryInput.windowToken, 0)
        favoritesOnly = false
        title.text = "Searching: $query"
        empty.visibility = View.GONE
        activityScope.launch {
            try {
                val results = api.search(query)
                adapter.submit(results)
                title.text = "Results for \"$query\""
                empty.text = "No videos found."
                empty.visibility = if (results.isEmpty()) View.VISIBLE else View.GONE
                grid.post { grid.getChildAt(0)?.requestFocus() }
            } catch (error: Exception) {
                title.text = "Search failed"
                empty.text = error.message ?: "Check the network and try again."
                empty.visibility = View.VISIBLE
            }
        }
    }

    private fun showHome() {
        val videos = if (favoritesOnly) store.favorites()
        else (store.history() + store.favorites()).distinctBy { it.videoId }
        title.text = if (favoritesOnly) "Favorites" else getString(R.string.home_title)
        empty.text = if (favoritesOnly) "Long-press a video card to add it to favorites."
        else getString(R.string.empty_home)
        empty.visibility = if (videos.isEmpty()) View.VISIBLE else View.GONE
        adapter.submit(videos)
    }

    private fun openVideo(video: VideoItem) {
        store.addToHistory(video)
        startActivity(
            Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_VIDEO, video.toJson().toString())
        )
    }

    private fun toggleFavorite(video: VideoItem) {
        val added = store.toggleFavorite(video)
        Toast.makeText(this, if (added) "Added to favorites" else "Removed from favorites", Toast.LENGTH_SHORT).show()
        if (favoritesOnly) showHome()
    }
}
