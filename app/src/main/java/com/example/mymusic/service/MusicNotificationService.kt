package com.example.mymusic.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat as MediaNotificationCompat
import com.example.mymusic.MusicDetailActivity
import com.example.mymusic.R
import com.example.mymusic.model.MusicItem

class MusicNotificationService : Service() {

    companion object {
        private const val CHANNEL_ID = "music_player_channel"
        private const val NOTIFICATION_ID = 1
        
        const val ACTION_PLAY_PAUSE = "com.example.mymusic.PLAY_PAUSE"
        const val ACTION_NEXT = "com.example.mymusic.NEXT"
        const val ACTION_PREVIOUS = "com.example.mymusic.PREVIOUS"
        const val ACTION_REPEAT = "com.example.mymusic.REPEAT"
        const val ACTION_STOP = "com.example.mymusic.STOP"
        
        private var currentMusic: MusicItem? = null
        private var isPlaying = false
        private var isRepeat = false
        private var onPlayPauseClick: (() -> Unit)? = null
        private var onNextClick: (() -> Unit)? = null
        private var onPreviousClick: (() -> Unit)? = null
        private var onRepeatClick: (() -> Unit)? = null
        
        fun setCurrentMusic(music: MusicItem?) {
            currentMusic = music
        }
        
        fun setPlaying(playing: Boolean) {
            isPlaying = playing
        }
        
        fun setRepeat(repeat: Boolean) {
            isRepeat = repeat
        }
        
        fun setOnPlayPauseListener(listener: () -> Unit) {
            onPlayPauseClick = listener
        }
        
        fun setOnNextListener(listener: () -> Unit) {
            onNextClick = listener
        }
        
        fun setOnPreviousListener(listener: () -> Unit) {
            onPreviousClick = listener
        }
        
        fun setOnRepeatListener(listener: () -> Unit) {
            onRepeatClick = listener
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.d("MusicNotificationService", "Service onCreate called")
        createNotificationChannel()
        // Không start foreground ở đây vì chưa có music
        // Sẽ start trong onStartCommand
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d("MusicNotificationService", "onStartCommand called with action: ${intent?.action}")
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> {
                Log.d("MusicNotificationService", "ACTION_PLAY_PAUSE")
                handlePlayPause()
                onPlayPauseClick?.invoke()
                val notification = buildNotification()
                startForeground(NOTIFICATION_ID, notification)
            }
            ACTION_NEXT -> {
                Log.d("MusicNotificationService", "ACTION_NEXT")
                handleNext()
                onNextClick?.invoke()
                val notification = buildNotification()
                startForeground(NOTIFICATION_ID, notification)
            }
            ACTION_PREVIOUS -> {
                Log.d("MusicNotificationService", "ACTION_PREVIOUS")
                handlePrevious()
                onPreviousClick?.invoke()
                val notification = buildNotification()
                startForeground(NOTIFICATION_ID, notification)
            }
            ACTION_REPEAT -> {
                Log.d("MusicNotificationService", "ACTION_REPEAT")
                handleRepeat()
                onRepeatClick?.invoke()
                val notification = buildNotification()
                startForeground(NOTIFICATION_ID, notification)
            }
            ACTION_STOP -> {
                Log.d("MusicNotificationService", "ACTION_STOP")
                stopForeground(true)
                stopSelf()
            }
            "UPDATE_NOTIFICATION" -> {
                // Update và đảm bảo service đang chạy foreground
                Log.d("MusicNotificationService", "UPDATE_NOTIFICATION - currentMusic: ${currentMusic?.title}, isPlaying: $isPlaying")
                val notification = buildNotification()
                startForeground(NOTIFICATION_ID, notification)
                Log.d("MusicNotificationService", "Notification updated and started foreground")
            }
            null, "" -> {
                // Start foreground service với notification đầu tiên (khi start service lần đầu)
                Log.d("MusicNotificationService", "Starting service without action - must start foreground within 5 seconds")
                // Phải start foreground ngay, ngay cả khi chưa có music
                val notification = if (currentMusic != null) {
                    buildNotification()
                } else {
                    createEmptyNotification()
                }
                startForeground(NOTIFICATION_ID, notification)
                Log.d("MusicNotificationService", "Service started foreground with notification")
            }
            else -> {
                Log.d("MusicNotificationService", "Unknown action: ${intent?.action}")
                val notification = buildNotification()
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handlePlayPause() {
        val player = MusicPlayerService.getInstance(this)
        if (player.isPlaying()) {
            player.pause()
            isPlaying = false
        } else {
            player.resume()
            isPlaying = true
        }
        currentMusic = player.getCurrentMusic() ?: currentMusic
    }

    private fun handleNext() {
        val player = MusicPlayerService.getInstance(this)
        if (player.playNext()) {
            currentMusic = player.getCurrentMusic()
            isPlaying = true
        }
    }

    private fun handlePrevious() {
        val player = MusicPlayerService.getInstance(this)
        if (player.playPrevious()) {
            currentMusic = player.getCurrentMusic()
            isPlaying = true
        }
    }

    private fun handleRepeat() {
        val player = MusicPlayerService.getInstance(this)
        val mode = player.toggleRepeat()
        isRepeat = mode == androidx.media3.common.Player.REPEAT_MODE_ONE
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Music Player",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Music player controls"
                setShowBadge(false)
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    fun updateNotification(context: Context) {
        val notification = buildNotification()
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(): Notification {
        val music = currentMusic
        if (music == null) {
            Log.w("MusicNotificationService", "buildNotification: currentMusic is null, creating empty notification")
            return createEmptyNotification()
        }
        Log.d("MusicNotificationService", "buildNotification: Building notification for ${music.title}, isPlaying: $isPlaying")
        
        // Click notification → mở detail, giữ nguyên trạng thái phát (không recreate Main)
        val playlist = MusicPlayerService.getInstance(this).getPlaylist()
            .ifEmpty { listOf(music) }
        val contentIntent = MusicDetailActivity.createIntent(
            context = this,
            music = music,
            playlist = playlist,
            autoPlay = false
        ).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            music.path.hashCode(),
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Play/Pause action
        val playPauseIntent = Intent(this, MusicNotificationService::class.java).apply {
            action = ACTION_PLAY_PAUSE
        }
        val playPausePendingIntent = PendingIntent.getService(
            this, 0, playPauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val playPauseIcon = if (isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val playPauseAction = NotificationCompat.Action(
            playPauseIcon,
            if (isPlaying) "Pause" else "Play",
            playPausePendingIntent
        )

        // Previous action
        val previousIntent = Intent(this, MusicNotificationService::class.java).apply {
            action = ACTION_PREVIOUS
        }
        val previousPendingIntent = PendingIntent.getService(
            this, 1, previousIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val previousAction = NotificationCompat.Action(
            android.R.drawable.ic_media_previous,
            "Previous",
            previousPendingIntent
        )

        // Next action
        val nextIntent = Intent(this, MusicNotificationService::class.java).apply {
            action = ACTION_NEXT
        }
        val nextPendingIntent = PendingIntent.getService(
            this, 2, nextIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nextAction = NotificationCompat.Action(
            android.R.drawable.ic_media_next,
            "Next",
            nextPendingIntent
        )

        // Repeat action
        val repeatIntent = Intent(this, MusicNotificationService::class.java).apply {
            action = ACTION_REPEAT
        }
        val repeatPendingIntent = PendingIntent.getService(
            this, 3, repeatIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val repeatIcon = if (isRepeat) {
            R.drawable.ic_repeat_on
        } else {
            R.drawable.ic_repeat_off
        }
        val repeatAction = NotificationCompat.Action(
            repeatIcon,
            if (isRepeat) "Repeat On" else "Repeat Off",
            repeatPendingIntent
        )

        // Build notification
        Log.d("MusicNotificationService", "Building notification for: ${music.title}, isPlaying: $isPlaying")
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(music.title)
            .setContentText(music.artist)
            .setContentIntent(contentPendingIntent)
            .setStyle(
                MediaNotificationCompat.MediaStyle()
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .addAction(previousAction)
            .addAction(playPauseAction)
            .addAction(nextAction)
            .addAction(repeatAction)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    private fun createEmptyNotification(): Notification {
        Log.d("MusicNotificationService", "Creating empty notification")
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("MyMusic")
            .setContentText("No music playing")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(false)
            .build()
    }
}

