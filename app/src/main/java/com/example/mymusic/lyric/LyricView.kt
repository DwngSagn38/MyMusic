package com.example.mymusic.lyric

import android.content.Context
import android.util.AttributeSet
import android.util.DisplayMetrics
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R

/**
 * LyricView: synced lyric list with auto-scroll, highlight, fade/scale.
 *
 * Pipeline:
 * ExoPlayer.currentPosition → updateTime(ms) → LrcParser.findLineIndex → highlight + scroll
 *
 * Designed so word-level karaoke can later plug into [LyricLine.words] without
 * changing the position → index → render flow.
 */
class LyricView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val recyclerView = RecyclerView(context)
    private val emptyView = TextView(context)
    private val layoutManager = LinearLayoutManager(context)
    private val adapter = LyricAdapter { line ->
        onLineClickListener?.invoke(line)
    }

    private var lines: List<LyricLine> = emptyList()
    private var userScrolling = false
    private var resumeAutoScrollAt = 0L
    private var lastSyncedIndex = -1

    var onLineClickListener: ((LyricLine) -> Unit)? = null

    init {
        recyclerView.layoutManager = layoutManager
        recyclerView.adapter = adapter
        recyclerView.overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        recyclerView.clipToPadding = false
        recyclerView.setPadding(0, dp(120), 0, dp(120))
        recyclerView.itemAnimator = null

        emptyView.gravity = Gravity.CENTER
        emptyView.setTextColor(0xFF666666.toInt())
        emptyView.textSize = 15f
        emptyView.setPadding(dp(24), dp(24), dp(24), dp(24))
        emptyView.visibility = GONE

        addView(recyclerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(emptyView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                when (newState) {
                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        userScrolling = true
                        resumeAutoScrollAt = Long.MAX_VALUE
                    }
                    RecyclerView.SCROLL_STATE_IDLE -> {
                        if (userScrolling) {
                            resumeAutoScrollAt = System.currentTimeMillis() + AUTO_RESUME_DELAY_MS
                            userScrolling = false
                        }
                    }
                }
            }
        })
    }

    fun setContent(content: LyricContent) {
        lastSyncedIndex = -1
        when (content) {
            is LyricContent.Synced -> {
                lines = content.lines
                emptyView.visibility = GONE
                recyclerView.visibility = VISIBLE
                recyclerView.setPadding(0, dp(120), 0, dp(120))
                adapter.submitLines(lines, plainMode = false)
                recyclerView.scrollToPosition(0)
            }
            is LyricContent.Plain -> {
                val plainText = content.text.trim()
                if (plainText.isEmpty() ||
                    plainText.equals("null", ignoreCase = true) ||
                    plainText.equals("undefined", ignoreCase = true)
                ) {
                    showEmpty(context.getString(R.string.no_lyrics_hint))
                    return
                }
                lines = plainText.lineSequence()
                    .map { it.trimEnd() }
                    .filter { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                    .mapIndexed { index, text ->
                        LyricLine(startMs = index * 1000L, endMs = (index + 1) * 1000L, text = text)
                    }
                    .toList()
                if (lines.isEmpty()) {
                    showEmpty(context.getString(R.string.no_lyrics_hint))
                } else {
                    emptyView.visibility = GONE
                    recyclerView.visibility = VISIBLE
                    recyclerView.setPadding(0, dp(16), 0, dp(24))
                    adapter.submitLines(lines, plainMode = true)
                    recyclerView.scrollToPosition(0)
                }
            }
            LyricContent.Empty -> {
                lines = emptyList()
                showEmpty(context.getString(R.string.no_lyrics_hint))
            }
        }
    }

    fun showMessage(message: String) {
        lines = emptyList()
        showEmpty(message)
    }

    /**
     * Called from player progress loop with ExoPlayer currentPosition (ms).
     */
    fun updateTime(positionMs: Long, synced: Boolean = true) {
        if (!synced || lines.isEmpty()) return
        if (userScrolling) return
        if (System.currentTimeMillis() < resumeAutoScrollAt) return

        val index = LrcParser.findLineIndex(lines, positionMs)
        if (index < 0 || index == lastSyncedIndex) {
            if (index >= 0) adapter.setActiveIndex(index)
            return
        }
        lastSyncedIndex = index
        adapter.setActiveIndex(index)
        smoothScrollToCenter(index)
    }

    fun reset() {
        lastSyncedIndex = -1
        adapter.setActiveIndex(-1)
        if (lines.isNotEmpty()) {
            recyclerView.scrollToPosition(0)
        }
    }

    private fun showEmpty(message: String) {
        recyclerView.visibility = GONE
        emptyView.visibility = VISIBLE
        emptyView.text = message
        adapter.submitLines(emptyList())
    }

    private fun smoothScrollToCenter(position: Int) {
        val scroller = object : LinearSmoothScroller(context) {
            override fun getVerticalSnapPreference(): Int = SNAP_TO_START

            override fun calculateDtToFit(
                viewStart: Int,
                viewEnd: Int,
                boxStart: Int,
                boxEnd: Int,
                snapPreference: Int
            ): Int {
                val viewCenter = (viewStart + viewEnd) / 2
                val boxCenter = (boxStart + boxEnd) / 2
                return boxCenter - viewCenter
            }

            override fun calculateSpeedPerPixel(displayMetrics: DisplayMetrics): Float {
                return 80f / displayMetrics.densityDpi
            }
        }
        scroller.targetPosition = position
        layoutManager.startSmoothScroll(scroller)
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    companion object {
        private const val AUTO_RESUME_DELAY_MS = 2500L
    }
}
