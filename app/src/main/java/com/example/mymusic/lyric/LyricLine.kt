package com.example.mymusic.lyric

/**
 * One timed lyric line. [words] is reserved for future word-level (karaoke) highlighting
 * without changing the sync pipeline.
 */
data class LyricLine(
    val startMs: Long,
    val endMs: Long = Long.MAX_VALUE,
    val text: String,
    val words: List<LyricWord> = emptyList()
)

/**
 * Word-level timing for karaoke upgrade path.
 * Enhanced LRC example: [00:12.00]<00:12.00>Hello <00:12.50>world
 */
data class LyricWord(
    val startMs: Long,
    val endMs: Long = Long.MAX_VALUE,
    val text: String
)

sealed class LyricContent {
    data class Synced(val lines: List<LyricLine>) : LyricContent()
    data class Plain(val text: String) : LyricContent()
    data object Empty : LyricContent()

    fun asEditText(): String = when (this) {
        is Synced -> lines.joinToString("\n") { line ->
            val minutes = line.startMs / 60000
            val seconds = (line.startMs % 60000) / 1000
            val millis = ((line.startMs % 1000) / 10)
            String.format("[%02d:%02d.%02d]%s", minutes, seconds, millis, line.text)
        }
        is Plain -> text
        Empty -> ""
    }
}
