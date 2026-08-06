package com.example.mymusic.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import com.example.mymusic.MusicDetailActivity
import com.example.mymusic.R
import com.example.mymusic.lyric.LrcParser
import com.example.mymusic.lyric.LyricContent
import com.example.mymusic.lyric.LyricLine
import com.example.mymusic.model.MusicItem
import com.example.mymusic.service.MusicNotificationService
import com.example.mymusic.service.MusicPlayerService
import com.example.mymusic.utils.LyricUtils
import com.example.mymusic.utils.MusicUtils

class MusicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        MusicWidgetUpdater.updateAll(context)
    }

    override fun onEnabled(context: Context) {
        MusicWidgetUpdater.updateAll(context)
        MusicWidgetUpdater.syncTicker(context)
    }

    override fun onDisabled(context: Context) {
        MusicWidgetUpdater.stopTicker()
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_PLAY_PAUSE -> {
                val player = MusicPlayerService.getInstance(context)
                if (player.isPlaying()) player.pause() else player.resume()
                syncNotification(context, player)
                MusicWidgetUpdater.updateAll(context)
                MusicWidgetUpdater.syncTicker(context)
            }
            ACTION_NEXT -> {
                val player = MusicPlayerService.getInstance(context)
                if (player.playNext()) {
                    syncNotification(context, player)
                    MusicWidgetUpdater.updateAll(context)
                    MusicWidgetUpdater.syncTicker(context)
                }
            }
            ACTION_PREVIOUS -> {
                val player = MusicPlayerService.getInstance(context)
                if (player.playPrevious()) {
                    syncNotification(context, player)
                    MusicWidgetUpdater.updateAll(context)
                    MusicWidgetUpdater.syncTicker(context)
                }
            }
            ACTION_REFRESH -> {
                MusicWidgetUpdater.updateAll(context)
                MusicWidgetUpdater.syncTicker(context)
            }
        }
    }

    private fun syncNotification(context: Context, player: MusicPlayerService) {
        val music = player.getCurrentMusic()
        MusicNotificationService.setCurrentMusic(music)
        MusicNotificationService.setPlaying(player.isPlaying())
        val serviceIntent = Intent(context, MusicNotificationService::class.java).apply {
            action = "UPDATE_NOTIFICATION"
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.example.mymusic.widget.PLAY_PAUSE"
        const val ACTION_NEXT = "com.example.mymusic.widget.NEXT"
        const val ACTION_PREVIOUS = "com.example.mymusic.widget.PREVIOUS"
        const val ACTION_REFRESH = "com.example.mymusic.widget.REFRESH"
    }
}

object MusicWidgetUpdater {

    private const val ROTATION_TICK_MS = 90L
    private const val LYRIC_EVERY_TICKS = 8
    private const val DEGREES_PER_TICK = 1f
    private const val THUMB_SIZE_PX = 256

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tickerRunning = false
    private var tickCount = 0
    private var rotationDegrees = 0f

    private var cachedSongKey: String? = null
    private var cachedLines: List<LyricLine> = emptyList()
    private var cachedPlainLyric: String? = null
    private var cachedThumbKey: String? = null
    private var cachedThumb: Bitmap? = null
    private var defaultCircleThumb: Bitmap? = null

    private val tickRunnable = object : Runnable {
        override fun run() {
            val ctx = appContext ?: return
            val playing = MusicPlayerService.getInstance(ctx).isPlaying()
            if (!playing) {
                tickerRunning = false
                // Giữ góc xoay hiện tại khi pause
                updateRotationOnly(ctx)
                return
            }
            rotationDegrees = (rotationDegrees + DEGREES_PER_TICK) % 360f
            tickCount++
            if (tickCount % LYRIC_EVERY_TICKS == 0) {
                updateAll(ctx)
            } else {
                updateRotationOnly(ctx)
            }
            mainHandler.postDelayed(this, ROTATION_TICK_MS)
        }
    }

    @Volatile
    private var appContext: Context? = null

    fun updateAll(context: Context) {
        appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, MusicWidgetProvider::class.java)
        )
        if (ids.isEmpty()) return
        ids.forEach { id ->
            manager.updateAppWidget(id, buildViews(context))
        }
    }

    fun syncTicker(context: Context) {
        appContext = context.applicationContext
        val playing = MusicPlayerService.getInstance(context).isPlaying()
        if (playing) startTicker() else stopTicker()
    }

    fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        mainHandler.removeCallbacks(tickRunnable)
        mainHandler.post(tickRunnable)
    }

    fun stopTicker() {
        tickerRunning = false
        mainHandler.removeCallbacks(tickRunnable)
    }

    private fun updateRotationOnly(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, MusicWidgetProvider::class.java)
        )
        if (ids.isEmpty()) return
        val views = RemoteViews(context.packageName, R.layout.widget_music)
        views.setFloat(R.id.widgetThumbnail, "setRotation", rotationDegrees)
        manager.partiallyUpdateAppWidget(ids, views)
    }

    private fun buildViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_music)
        val player = MusicPlayerService.getInstance(context)
        val music = player.getCurrentMusic()
        val playing = player.isPlaying()

        bindClickActions(context, views, music)
        views.setFloat(R.id.widgetThumbnail, "setRotation", rotationDegrees)

        if (music == null) {
            views.setTextViewText(R.id.widgetSongName, context.getString(R.string.widget_no_song))
            views.setTextViewText(R.id.widgetLyric, context.getString(R.string.widget_lyric_placeholder))
            views.setImageViewBitmap(R.id.widgetThumbnail, getDefaultCircleThumb(context))
            views.setImageViewResource(R.id.widgetBtnPlayPause, android.R.drawable.ic_media_play)
            tintControlIcons(views)
            return views
        }

        views.setTextViewText(R.id.widgetSongName, music.title)
        views.setImageViewResource(
            R.id.widgetBtnPlayPause,
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        tintControlIcons(views)

        val thumbKey = "${music.id}|${music.path}"
        if (thumbKey != cachedThumbKey) {
            cachedThumbKey = thumbKey
            rotationDegrees = 0f
            val raw = runCatching {
                MusicUtils.loadThumbnail(context, music, sizePx = THUMB_SIZE_PX)
            }.getOrNull()
            cachedThumb = raw?.let { toCircleBitmap(it, THUMB_SIZE_PX) }
                ?: getDefaultCircleThumb(context)
        }
        views.setImageViewBitmap(
            R.id.widgetThumbnail,
            cachedThumb ?: getDefaultCircleThumb(context)
        )

        views.setTextViewText(
            R.id.widgetLyric,
            resolveLyricLine(context, music, player.getCurrentPosition())
        )
        return views
    }

    private fun getDefaultCircleThumb(context: Context): Bitmap {
        defaultCircleThumb?.let { return it }
        val raw = BitmapFactory.decodeResource(context.resources, R.drawable.logo)
            ?: Bitmap.createBitmap(THUMB_SIZE_PX, THUMB_SIZE_PX, Bitmap.Config.ARGB_8888)
        return toCircleBitmap(raw, THUMB_SIZE_PX).also { defaultCircleThumb = it }
    }

    private fun toCircleBitmap(source: Bitmap, size: Int): Bitmap {
        val scaled = if (source.width == size && source.height == size) {
            source
        } else {
            Bitmap.createScaledBitmap(source, size, size, true)
        }
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = size / 2f
        canvas.drawCircle(radius, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(
            scaled,
            Rect(0, 0, scaled.width, scaled.height),
            Rect(0, 0, size, size),
            paint
        )
        if (scaled !== source && scaled !== output) {
            // scaled may be a new bitmap; recycle only if we created it and it's unused elsewhere
        }
        return output
    }

    private fun tintControlIcons(views: RemoteViews) {
        val white = android.graphics.Color.WHITE
        views.setInt(R.id.widgetBtnPrev, "setColorFilter", white)
        views.setInt(R.id.widgetBtnPlayPause, "setColorFilter", white)
        views.setInt(R.id.widgetBtnNext, "setColorFilter", white)
    }

    private fun resolveLyricLine(context: Context, music: MusicItem, positionMs: Long): String {
        ensureLyricCache(context, music)
        if (cachedLines.isNotEmpty()) {
            val index = LrcParser.findLineIndex(cachedLines, positionMs)
            if (index >= 0) return cachedLines[index].text
            return cachedLines.firstOrNull()?.text
                ?: context.getString(R.string.widget_no_lyric)
        }
        return cachedPlainLyric?.lineSequence()?.firstOrNull { it.isNotBlank() }
            ?: context.getString(R.string.widget_no_lyric)
    }

    private fun ensureLyricCache(context: Context, music: MusicItem) {
        val key = "${music.id}|${music.path}"
        if (key == cachedSongKey) return
        cachedSongKey = key
        cachedLines = emptyList()
        cachedPlainLyric = null

        val loadedRaw = runCatching {
            LyricUtils.loadRawLocalLyrics(music, context)
        }.getOrNull()
        if (loadedRaw.isNullOrBlank()) return

        when (val content = LrcParser.parse(loadedRaw)) {
            is LyricContent.Synced -> cachedLines = content.lines
            is LyricContent.Plain -> cachedPlainLyric = content.text
            LyricContent.Empty -> Unit
        }
    }

    private fun bindClickActions(context: Context, views: RemoteViews, music: MusicItem?) {
        views.setOnClickPendingIntent(
            R.id.widgetBtnPlayPause,
            broadcastPending(context, MusicWidgetProvider.ACTION_PLAY_PAUSE, 1)
        )
        views.setOnClickPendingIntent(
            R.id.widgetBtnNext,
            broadcastPending(context, MusicWidgetProvider.ACTION_NEXT, 2)
        )
        views.setOnClickPendingIntent(
            R.id.widgetBtnPrev,
            broadcastPending(context, MusicWidgetProvider.ACTION_PREVIOUS, 3)
        )

        val openIntent = if (music != null) {
            MusicDetailActivity.createIntent(
                context,
                music,
                MusicPlayerService.getInstance(context).getPlaylist().ifEmpty { listOf(music) },
                autoPlay = false
            ).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        } else {
            Intent(context, com.example.mymusic.MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }
        val openPending = PendingIntent.getActivity(
            context,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widgetLeft, openPending)
        views.setOnClickPendingIntent(R.id.widgetLyric, openPending)
    }

    private fun broadcastPending(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MusicWidgetProvider::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
