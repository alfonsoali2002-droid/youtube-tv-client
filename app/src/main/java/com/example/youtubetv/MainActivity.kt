package com.example.youtubetv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.content.Context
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
    private lateinit var searchInput: EditText
    private lateinit var sectionTitle: TextView
    private lateinit var emptyMessage: TextView
    private lateinit var adapter: VideoAdapter
    private var showingFavorites = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        searchInput = findViewById(R.id.searchInput)
        sectionTitle = findViewById(R.id.sectionTitle)
        emptyMessage = findViewById(R.id.emptyMessage)
        adapter = VideoAdapter(::openVideo, ::toggleFavorite)

        findViewById<RecyclerView>(R.id.videoGrid).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 5)
            adapter = this@MainActivity.adapter
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && event.action == KeyEvent.ACTION_DOWN) {
                    searchInput.requestFocus()
                    searchInput.setSelection(searchInput.text.length)
                    true
                } else {
                    false
                }
            }
        }

        findViewById<Button>(R.id.searchButton).setOnClickListener { search() }
        findViewById<Button>(R.id.favoritesButton).setOnClickListener {
            showingFavorites = !showingFavorites
            showHomeItems()
        }
        searchInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            ) {
                search()
                true
            } else {
                false
            }
        }
        showHomeItems()
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized && searchInput.text.isNullOrBlank()) showHomeItems()
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_SEARCH) {
            searchInput.requestFocus()
            showKeyboard()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP && currentFocus !== searchInput) {
            searchInput.requestFocus()
            showKeyboard()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun search() {
        val query = searchInput.text.toString().trim()
        if (query.isEmpty()) {
            Toast.makeText(this, "Enter a search term.", Toast.LENGTH_SHORT).show()
            searchInput.requestFocus()
            return
        }
        hideKeyboard()
        sectionTitle.text = "Search results: $query"
        emptyMessage.visibility = android.view.View.GONE
        activityScope.launch {
            try {
                val results = api.search(query)
                adapter.submitList(results)
                emptyMessage.visibility = if (results.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
                emptyMessage.text = if (results.isEmpty()) "No videos found." else getString(R.string.empty_home)
                findViewById<RecyclerView>(R.id.videoGrid).post {
                    findViewById<RecyclerView>(R.id.videoGrid).getChildAt(0)?.requestFocus()
                }
            } catch (error: Exception) {
                Toast.makeText(this@MainActivity, error.message ?: "Search failed.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showHomeItems() {
        val videos = if (showingFavorites) store.favorites() else {
            (store.history() + store.favorites()).distinctBy { it.videoId }
        }
        sectionTitle.text = if (showingFavorites) "Favorites" else getString(R.string.home_title)
        emptyMessage.text = if (showingFavorites) "Long-press a video card to add it to favorites." else getString(R.string.empty_home)
        emptyMessage.visibility = if (videos.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        adapter.submitList(videos)
    }

    private fun openVideo(video: VideoItem) {
        store.addToHistory(video)
        startActivity(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.EXTRA_VIDEO, video.toJson().toString()))
    }

    private fun toggleFavorite(video: VideoItem) {
        val added = store.toggleFavorite(video)
        Toast.makeText(this, if (added) "Added to favorites" else "Removed from favorites", Toast.LENGTH_SHORT).show()
        if (showingFavorites) showHomeItems()
    }

    private fun showKeyboard() {
        searchInput.post {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }
}
