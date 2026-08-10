package com.example.mymusic.service

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.mymusic.model.MusicItem
import com.example.mymusic.utils.GoogleDriveUtils
import com.example.mymusic.widget.MusicWidgetUpdater

class MusicPlayerService private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val exoPlayer: ExoPlayer = buildPlayer(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var originalPlaylist: List<MusicItem> = emptyList()
    private var playOrder: MutableList<Int> = mutableListOf()
    private var orderPosition: Int = -1
    private var shuffleEnabled: Boolean = false
    private var onPlaylistChanged: ((MusicItem) -> Unit)? = null
    private var onTrackEndedNoNext: (() -> Unit)? = null
    private var onSleepTimerFinished: (() -> Unit)? = null
    private var sleepEndAtMs: Long = 0L

    private val sleepTimerRunnable = Runnable {
        pause()
        MusicNotificationService.setPlaying(false)
        sleepEndAtMs = 0L
        onSleepTimerFinished?.invoke()
        notifyWidget()
    }

    init {
        exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
        exoPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    handleTrackEnded()
                }
                if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                    notifyWidget()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                notifyWidget()
            }
        })
    }

    private fun buildPlayer(context: Context): ExoPlayer {
        // API key Android-restricted cần package + SHA-1 khi stream Drive.
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("MyMusic-Android")
            .setDefaultRequestProperties(GoogleDriveUtils.androidApiKeyHeaders(context))
            .setAllowCrossProtocolRedirects(true)
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }

    fun setPlaylist(playlist: List<MusicItem>, startIndex: Int = 0) {
        originalPlaylist = playlist
        rebuildPlayOrder(preferIndex = startIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0)))
        if (playlist.isNotEmpty() && orderPosition in playOrder.indices) {
            playAtOrderPosition(orderPosition)
        }
    }

    fun setOnPlaylistChangedListener(listener: (MusicItem) -> Unit) {
        onPlaylistChanged = listener
    }

    fun setOnTrackEndedNoNextListener(listener: (() -> Unit)?) {
        onTrackEndedNoNext = listener
    }

    fun setOnSleepTimerFinishedListener(listener: (() -> Unit)?) {
        onSleepTimerFinished = listener
    }

    fun scheduleSleepTimer(minutes: Int) {
        cancelSleepTimer()
        if (minutes <= 0) return
        val delay = minutes * 60_000L
        sleepEndAtMs = System.currentTimeMillis() + delay
        mainHandler.postDelayed(sleepTimerRunnable, delay)
    }

    fun cancelSleepTimer() {
        mainHandler.removeCallbacks(sleepTimerRunnable)
        sleepEndAtMs = 0L
    }

    fun hasSleepTimer(): Boolean = sleepEndAtMs > System.currentTimeMillis()

    fun play(musicItem: MusicItem) {
        val index = originalPlaylist.indexOfFirst { it.id == musicItem.id && it.path == musicItem.path }
        when {
            index >= 0 -> {
                var pos = playOrder.indexOf(index)
                if (pos < 0) {
                    rebuildPlayOrder(preferIndex = index)
                    pos = 0
                }
                orderPosition = pos
            }
            originalPlaylist.isEmpty() -> {
                originalPlaylist = listOf(musicItem)
                rebuildPlayOrder(preferIndex = 0)
            }
        }
        playMedia(musicItem)
        onPlaylistChanged?.invoke(musicItem)
    }

    fun playNext(fromUser: Boolean = true): Boolean {
        if (originalPlaylist.isEmpty() || playOrder.isEmpty() || orderPosition < 0) return false

        if (!fromUser && exoPlayer.repeatMode == Player.REPEAT_MODE_ONE) {
            seekTo(0)
            exoPlayer.play()
            getCurrentMusic()?.let { onPlaylistChanged?.invoke(it) }
            return true
        }

        val nextPos = orderPosition + 1
        if (nextPos >= playOrder.size) {
            return when {
                shuffleEnabled || exoPlayer.repeatMode == Player.REPEAT_MODE_ALL -> {
                    advanceAfterPlaylistEnd()
                }
                fromUser -> {
                    orderPosition = 0
                    playAtOrderPosition(0)
                    true
                }
                else -> false
            }
        }

        orderPosition = nextPos
        playAtOrderPosition(orderPosition)
        return true
    }

    private fun advanceAfterPlaylistEnd(): Boolean {
        return when {
            shuffleEnabled -> {
                val current = playOrder.getOrNull(orderPosition)
                val indices = originalPlaylist.indices.toMutableList()
                indices.shuffle()
                if (current != null && indices.size > 1) {
                    indices.remove(current)
                }
                playOrder = indices
                orderPosition = 0
                playAtOrderPosition(0)
                true
            }
            exoPlayer.repeatMode == Player.REPEAT_MODE_ALL -> {
                orderPosition = 0
                playAtOrderPosition(0)
                true
            }
            else -> false
        }
    }

    fun playPrevious(): Boolean {
        if (originalPlaylist.isEmpty() || playOrder.isEmpty() || orderPosition < 0) return false

        // If > 3s into song, restart current
        if (exoPlayer.currentPosition > 3000) {
            seekTo(0)
            return true
        }

        val prevPos = if (orderPosition <= 0) playOrder.lastIndex else orderPosition - 1
        orderPosition = prevPos
        playAtOrderPosition(orderPosition)
        return true
    }

    fun toggleShuffle(): Boolean {
        val current = getCurrentMusic()
        shuffleEnabled = !shuffleEnabled
        val prefer = current?.let { cur ->
            originalPlaylist.indexOfFirst { it.id == cur.id && it.path == cur.path }
        }?.takeIf { it >= 0 } ?: 0
        rebuildPlayOrder(preferIndex = prefer)
        return shuffleEnabled
    }

    fun isShuffleEnabled(): Boolean = shuffleEnabled

    fun toggleRepeat(): Int {
        val newMode = when (exoPlayer.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_OFF
            else -> Player.REPEAT_MODE_OFF
        }
        exoPlayer.repeatMode = newMode
        return newMode
    }

    fun getRepeatMode(): Int = exoPlayer.repeatMode

    fun getCurrentMusic(): MusicItem? {
        if (orderPosition !in playOrder.indices) return null
        val index = playOrder[orderPosition]
        return originalPlaylist.getOrNull(index)
    }

    fun getPlaylist(): List<MusicItem> = originalPlaylist

    fun pause() {
        exoPlayer.pause()
        notifyWidget()
    }

    fun resume() {
        exoPlayer.play()
        notifyWidget()
    }

    fun stop() {
        exoPlayer.stop()
        notifyWidget()
    }

    fun isPlaying(): Boolean = exoPlayer.isPlaying

    fun getCurrentPosition(): Long = exoPlayer.currentPosition

    fun getDuration(): Long = exoPlayer.duration

    fun seekTo(position: Long) {
        exoPlayer.seekTo(position)
    }

    fun release() {
        cancelSleepTimer()
        exoPlayer.release()
        INSTANCE = null
    }

    fun getPlayer(): ExoPlayer = exoPlayer

    private fun handleTrackEnded() {
        if (!playNext(fromUser = false)) {
            onTrackEndedNoNext?.invoke()
        }
    }

    private fun rebuildPlayOrder(preferIndex: Int) {
        if (originalPlaylist.isEmpty()) {
            playOrder.clear()
            orderPosition = -1
            return
        }
        val indices = originalPlaylist.indices.toMutableList()
        if (shuffleEnabled) {
            indices.shuffle()
            val preferred = preferIndex.coerceIn(0, indices.lastIndex)
            indices.remove(preferred)
            indices.add(0, preferred)
            playOrder = indices
            orderPosition = 0
        } else {
            playOrder = indices
            orderPosition = preferIndex.coerceIn(0, playOrder.lastIndex)
        }
    }

    private fun playAtOrderPosition(position: Int) {
        if (position !in playOrder.indices) return
        val musicIndex = playOrder[position]
        val music = originalPlaylist.getOrNull(musicIndex) ?: return
        playMedia(music)
        onPlaylistChanged?.invoke(music)
    }

    private fun playMedia(musicItem: MusicItem) {
        val uri = musicItem.uri ?: Uri.parse(musicItem.path)
        exoPlayer.setMediaItem(MediaItem.fromUri(uri))
        exoPlayer.prepare()
        exoPlayer.play()
        notifyWidget()
    }

    private fun notifyWidget() {
        MusicWidgetUpdater.updateAll(appContext)
        MusicWidgetUpdater.syncTicker(appContext)
    }

    companion object {
        @Volatile
        private var INSTANCE: MusicPlayerService? = null

        fun getInstance(context: Context): MusicPlayerService {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: MusicPlayerService(context.applicationContext).also {
                    INSTANCE = it
                }
            }
        }
    }
}
