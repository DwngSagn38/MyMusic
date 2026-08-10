package com.example.mymusic

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import com.example.mymusic.base.BaseActivity
import com.example.mymusic.databinding.ActivityMusicDetailBinding
import com.example.mymusic.lyric.LyricContent
import com.example.mymusic.lyric.LyricView
import com.example.mymusic.model.MusicItem
import com.example.mymusic.service.MusicNotificationService
import com.example.mymusic.service.MusicPlayerService
import com.example.mymusic.utils.Common.showToast
import com.example.mymusic.utils.LyricUtils
import com.example.mymusic.utils.MusicOptionUtils
import com.example.mymusic.utils.MusicUtils
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Detail screen playback + synced lyrics.
 *
 * audio → ExoPlayer → currentPosition → LrcParser/LyricView
 * (auto scroll + highlight + fade/scale)
 */
class MusicDetailActivity : BaseActivity<ActivityMusicDetailBinding>(ActivityMusicDetailBinding::inflate) {

    private lateinit var music: MusicItem
    private var playlist: ArrayList<MusicItem> = arrayListOf()
    private lateinit var musicPlayerService: MusicPlayerService

    private lateinit var tvTitle: TextView
    private lateinit var tvCurrentTime: TextView
    private lateinit var tvTotalTime: TextView
    private lateinit var progressLyrics: ProgressBar
    private lateinit var seekBar: SeekBar
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnPrevious: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnRepeat: ImageButton
    private lateinit var btnOption: ImageButton
    private lateinit var btnBack: ImageButton
    private lateinit var btnFavorite: ImageButton
    private lateinit var btnFetchLyric: ImageButton
    private lateinit var lyricView: LyricView
    private lateinit var editLyricContainer: LinearLayout
    private lateinit var etLyrics: EditText
    private lateinit var btnSaveLyric: MaterialButton
    private lateinit var btnCancelEdit: MaterialButton

    private var isEditingLyrics = false
    private var lyricsSynced = false
    private var rawLyricText: String = ""
    private var pendingLyricContent: String? = null
    private var pendingLyricFormat: LyricUtils.LyricFormat? = null
    private var isUserSeeking = false
    private var pendingSystemSound: PendingSystemSound? = null

    private enum class PendingSystemSound { RINGTONE, ALARM }

    private val handler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, PROGRESS_INTERVAL_MS)
        }
    }

    private val deletePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            finishWithDeleted()
        } else {
            showToast("Không thể xóa bài hát")
        }
    }

    private val writePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val content = pendingLyricContent
        val format = pendingLyricFormat
        pendingLyricContent = null
        pendingLyricFormat = null
        if (granted && content != null && format != null) {
            performSaveLyrics(content, format)
        } else if (!granted) {
            showToast("Cần quyền ghi bộ nhớ để lưu file lyric")
        }
    }

    private val writeSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val pending = pendingSystemSound
        pendingSystemSound = null
        if (MusicOptionUtils.canWriteSettings(this) && pending != null) {
            when (pending) {
                PendingSystemSound.RINGTONE -> applyRingtone()
                PendingSystemSound.ALARM -> applyAlarm()
            }
        } else if (pending != null) {
            showToast(getString(R.string.write_settings_required))
        }
    }

    override fun initView() {
        window.statusBarColor = getColor(R.color.detail_bg)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        }

        val item = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_MUSIC, MusicItem::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_MUSIC)
        }

        if (item == null) {
            showToast("Không tìm thấy thông tin bài hát")
            finish()
            return
        }
        music = item
        applyIntentExtras(intent)

        musicPlayerService = MusicPlayerService.getInstance(this)
        bindViews()
        bindMusicInfo()
        setupActions()
        setupPlayerListener()
        loadLyrics()
        startPlaybackIfNeeded(intent.getBooleanExtra(EXTRA_AUTO_PLAY, false))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val item = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_MUSIC, MusicItem::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_MUSIC)
        } ?: return

        if (isEditingLyrics) exitEditMode()
        music = item
        applyIntentExtras(intent)
        bindMusicInfo()
        loadLyrics()
        startPlaybackIfNeeded(intent.getBooleanExtra(EXTRA_AUTO_PLAY, false))
    }

    override fun onResume() {
        super.onResume()
        handler.post(progressRunnable)
        syncPlaybackState()
        if (::tvTitle.isInitialized) {
            tvTitle.isSelected = true
        }
        if (::btnFavorite.isInitialized && ::music.isInitialized) {
            updateFavoriteIcon()
        }
    }

    private fun applyIntentExtras(intent: Intent) {
        playlist = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(EXTRA_PLAYLIST, MusicItem::class.java)
                ?: arrayListOf(music)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra(EXTRA_PLAYLIST) ?: arrayListOf(music)
        }
        if (playlist.isEmpty()) playlist = arrayListOf(music)
    }

    /** autoPlay=true: phát bài ngay; false: giữ nguyên playback (vd. mở từ notification). */
    private fun startPlaybackIfNeeded(autoPlay: Boolean) {
        if (!autoPlay) {
            // Chỉ đồng bộ UI — không pause / không restart
            syncPlaybackState()
            updateShuffleIcon()
            updateRepeatIcon()
            return
        }
        val current = musicPlayerService.getCurrentMusic()
        val isSameSong = current?.id == music.id && current.path == music.path
        when {
            isSameSong && musicPlayerService.isPlaying() -> syncPlaybackState()
            isSameSong -> {
                musicPlayerService.resume()
                MusicNotificationService.setCurrentMusic(music)
                MusicNotificationService.setPlaying(true)
                updateNotification()
                updatePlayPauseIcon(true)
                setResult(RESULT_PLAYED, Intent().putExtra(EXTRA_MUSIC, music))
            }
            else -> playMusic()
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(progressRunnable)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isEditingLyrics) {
            exitEditMode()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun bindViews() {
        tvTitle = binding.tvTitle
        tvCurrentTime = binding.tvCurrentTime
        tvTotalTime = binding.tvTotalTime
        progressLyrics = binding.progressLyrics
        seekBar = binding.seekBar
        btnPlayPause = binding.btnPlayPause
        btnPrevious = binding.btnPrevious
        btnNext = binding.btnNext
        btnShuffle = binding.btnShuffle
        btnRepeat = binding.btnRepeat
        btnOption = binding.btnOption
        btnBack = binding.btnBack
        btnFavorite = binding.btnFavorite
        btnFetchLyric = binding.btnFetchLyric
        lyricView = binding.lyricView
        editLyricContainer = binding.editLyricContainer
        etLyrics = binding.etLyrics
        btnSaveLyric = binding.btnSaveLyric
        btnCancelEdit = binding.btnCancelEdit

        lyricView.onLineClickListener = { line ->
            if (lyricsSynced) {
                ensurePlayingCurrentSong()
                musicPlayerService.seekTo(line.startMs)
                lyricView.updateTime(line.startMs, synced = true)
            }
        }
    }

    private fun bindMusicInfo() {
        tvTitle.text = music.title
        tvTitle.isSelected = true
        val duration = if (music.duration > 0) music.duration else 0L
        tvTotalTime.text = MusicUtils.formatDuration(duration)
        tvCurrentTime.text = MusicUtils.formatDuration(0)
        seekBar.progress = 0
        lyricView.reset()
        updateFavoriteIcon()
    }

    private fun setupActions() {
        btnBack.setOnClickListener {
            if (isEditingLyrics) exitEditMode() else finish()
        }
        btnOption.setOnClickListener { showOptionsMenu(it) }
        btnFavorite.setOnClickListener { toggleFavorite() }
        btnFetchLyric.setOnClickListener { fetchSyncedLyrics() }
        btnCancelEdit.setOnClickListener { exitEditMode() }
        btnSaveLyric.setOnClickListener { chooseFormatAndSave() }
        btnPlayPause.setOnClickListener { togglePlayPause() }
        btnPrevious.setOnClickListener { playPrevious() }
        btnNext.setOnClickListener { playNext() }
        btnShuffle.setOnClickListener { toggleShuffle() }
        btnRepeat.setOnClickListener { toggleRepeat() }

        updateShuffleIcon()
        updateRepeatIcon()

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val duration = getSafeDuration()
                    tvCurrentTime.text = MusicUtils.formatDuration(duration * progress / seekBar!!.max)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false
                val duration = getSafeDuration()
                if (duration > 0 && seekBar != null) {
                    val position = duration * seekBar.progress / seekBar.max
                    musicPlayerService.seekTo(position)
                    lyricView.updateTime(position, synced = lyricsSynced)
                }
            }
        })
    }

    private fun showOptionsMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.menu_music_detail_options, popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_edit_lyric -> {
                    enterEditMode()
                    true
                }
                R.id.action_delete -> {
                    confirmDelete()
                    true
                }
                R.id.action_sleep_timer -> {
                    showSleepTimerDialog()
                    true
                }
                R.id.action_set_ringtone -> {
                    requestRingtoneOrAlarm(PendingSystemSound.RINGTONE)
                    true
                }
                R.id.action_set_alarm -> {
                    requestRingtoneOrAlarm(PendingSystemSound.ALARM)
                    true
                }
                R.id.action_download -> {
                    downloadCurrentTrack()
                    true
                }
                R.id.action_detail -> {
                    showTrackDetail()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showSleepTimerDialog() {
        val options = arrayOf(
            getString(R.string.sleep_timer_off),
            "15 phút",
            "30 phút",
            "45 phút",
            "60 phút",
            "90 phút"
        )
        val minutes = intArrayOf(0, 15, 30, 45, 60, 90)
        AlertDialog.Builder(this)
            .setTitle(R.string.sleep_timer_title)
            .setItems(options) { _, which ->
                val mins = minutes[which]
                if (mins <= 0) {
                    musicPlayerService.cancelSleepTimer()
                    showToast(getString(R.string.sleep_timer_cancelled))
                } else {
                    musicPlayerService.setOnSleepTimerFinishedListener {
                        runOnUiThread {
                            updatePlayPauseIcon(false)
                            updateNotification()
                            showToast(getString(R.string.sleep_timer_done))
                        }
                    }
                    musicPlayerService.scheduleSleepTimer(mins)
                    showToast(getString(R.string.sleep_timer_set, mins))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun requestRingtoneOrAlarm(kind: PendingSystemSound) {
        if (!MusicOptionUtils.canWriteSettings(this)) {
            pendingSystemSound = kind
            writeSettingsLauncher.launch(MusicOptionUtils.writeSettingsIntent(this))
            showToast(getString(R.string.write_settings_required))
            return
        }
        when (kind) {
            PendingSystemSound.RINGTONE -> applyRingtone()
            PendingSystemSound.ALARM -> applyAlarm()
        }
    }

    private fun applyRingtone() {
        progressLyrics.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                MusicOptionUtils.setAsRingtone(this@MusicDetailActivity, music)
            }
            progressLyrics.visibility = View.GONE
            if (result.message == "NEED_WRITE_SETTINGS") {
                requestRingtoneOrAlarm(PendingSystemSound.RINGTONE)
            } else {
                showToast(result.message)
            }
        }
    }

    private fun applyAlarm() {
        progressLyrics.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                MusicOptionUtils.setAsAlarm(this@MusicDetailActivity, music)
            }
            progressLyrics.visibility = View.GONE
            if (result.message == "NEED_WRITE_SETTINGS") {
                requestRingtoneOrAlarm(PendingSystemSound.ALARM)
            } else {
                showToast(result.message)
            }
        }
    }

    private fun downloadCurrentTrack() {
        showToast(getString(R.string.downloading_track))
        progressLyrics.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                MusicOptionUtils.downloadTrack(this@MusicDetailActivity, music)
            }
            progressLyrics.visibility = View.GONE
            showToast(result.message)
        }
    }

    private fun updateFavoriteIcon() {
        lifecycleScope.launch {
            val favored = withContext(Dispatchers.IO) {
                MusicOptionUtils.isFavorite(this@MusicDetailActivity, music)
            }
            if (favored) {
                btnFavorite.setImageResource(R.drawable.ic_favorite_filled)
                btnFavorite.setColorFilter(getColor(R.color.detail_accent))
            } else {
                btnFavorite.setImageResource(R.drawable.ic_favorite_border)
                btnFavorite.setColorFilter(getColor(R.color.white))
            }
        }
    }

    private fun toggleFavorite() {
        btnFavorite.isEnabled = false
        lifecycleScope.launch {
            val currentlyFavorite = withContext(Dispatchers.IO) {
                MusicOptionUtils.isFavorite(this@MusicDetailActivity, music)
            }
            if (currentlyFavorite) {
                showToast(getString(R.string.removing_favorite))
            } else {
                showToast(getString(R.string.adding_favorite))
            }
            progressLyrics.visibility = View.VISIBLE
            val result = withContext(Dispatchers.IO) {
                MusicOptionUtils.toggleFavorite(this@MusicDetailActivity, music)
            }
            progressLyrics.visibility = View.GONE
            btnFavorite.isEnabled = true

            when {
                result.message == "NEED_DELETE_PERMISSION" && result.music != null -> {
                    val pendingIntent = MusicUtils.createDeleteRequest(
                        this@MusicDetailActivity,
                        result.music
                    )
                    if (pendingIntent != null) {
                        deletePermissionLauncher.launch(
                            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                        )
                    } else {
                        showToast("Không có quyền xóa khỏi Favorite")
                    }
                }
                result.success -> {
                    val removedCurrent =
                        currentlyFavorite && MusicOptionUtils.isInFavorite(music)
                    showToast(
                        if (currentlyFavorite) getString(R.string.favorite_removed)
                        else getString(R.string.favorite_added)
                    )
                    if (removedCurrent) {
                        stopIfPlaying()
                        setResult(RESULT_DELETED, Intent().putExtra(EXTRA_MUSIC, music))
                        finish()
                    } else {
                        updateFavoriteIcon()
                    }
                }
                else -> showToast(result.message)
            }
        }
    }

    private fun showTrackDetail() {
        AlertDialog.Builder(this)
            .setTitle(R.string.option_detail)
            .setMessage(MusicOptionUtils.buildDetailText(music))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun enterEditMode() {
        isEditingLyrics = true
        lyricView.visibility = View.GONE
        editLyricContainer.visibility = View.VISIBLE
        btnOption.visibility = View.GONE
        btnFavorite.visibility = View.GONE
        btnFetchLyric.visibility = View.GONE

        lifecycleScope.launch {
            val rawLocal = withContext(Dispatchers.IO) {
                LyricUtils.loadRawLocalLyrics(music, this@MusicDetailActivity)
            }
            etLyrics.setText(
                when {
                    !rawLocal.isNullOrBlank() -> rawLocal
                    rawLyricText.isNotBlank() -> rawLyricText
                    else -> ""
                }
            )
            etLyrics.setSelection(etLyrics.text?.length ?: 0)
            etLyrics.requestFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(etLyrics, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun exitEditMode() {
        isEditingLyrics = false
        hideKeyboard()
        editLyricContainer.visibility = View.GONE
        lyricView.visibility = View.VISIBLE
        btnOption.visibility = View.VISIBLE
        btnFavorite.visibility = View.VISIBLE
        btnFetchLyric.visibility = View.VISIBLE
    }

    private fun fetchSyncedLyrics() {
        progressLyrics.visibility = View.VISIBLE
        lyricView.showMessage(getString(R.string.fetching_synced_lyrics))
        btnFetchLyric.isEnabled = false

        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                LyricUtils.downloadSyncedLrc(this@MusicDetailActivity, music)
            }
            progressLyrics.visibility = View.GONE
            btnFetchLyric.isEnabled = true
            applyLoadedLyrics(loaded)

            if (loaded.isSynced) {
                showToast(getString(R.string.fetch_synced_success))
            } else if (loaded.content is LyricContent.Plain) {
                showToast("Đã tải lyric thường")
            } else {
                showToast(getString(R.string.fetch_synced_failed))
            }
        }
    }

    private fun chooseFormatAndSave() {
        val content = etLyrics.text?.toString().orEmpty()
        if (content.isBlank()) {
            showToast("Vui lòng dán lyric trước khi lưu")
            return
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.choose_lyric_format)
            .setItems(
                arrayOf(
                    getString(R.string.format_txt),
                    getString(R.string.format_lrc)
                )
            ) { _, which ->
                val format = if (which == 0) {
                    LyricUtils.LyricFormat.TXT
                } else {
                    LyricUtils.LyricFormat.LRC
                }
                requestWriteAndSave(content, format)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun requestWriteAndSave(content: String, format: LyricUtils.LyricFormat) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingLyricContent = content
                pendingLyricFormat = format
                writePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return
            }
        }
        performSaveLyrics(content, format)
    }

    private fun performSaveLyrics(content: String, format: LyricUtils.LyricFormat) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                LyricUtils.saveLyrics(this@MusicDetailActivity, music, content, format)
            }
            if (result.success) {
                showToast(result.message)
                exitEditMode()
                loadLyrics()
            } else {
                showToast(result.message.ifBlank { "Lưu lyric thất bại" })
            }
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(etLyrics.windowToken, 0)
    }

    private fun setupPlayerListener() {
        musicPlayerService.getPlayer().addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updatePlayPauseIcon(isPlaying)
            }

            override fun onMediaItemTransition(
                mediaItem: androidx.media3.common.MediaItem?,
                reason: Int
            ) {
                onTrackChangedFromPlayer()
            }
        })
    }

    private fun togglePlayPause() {
        val current = musicPlayerService.getCurrentMusic()
        val isSameSong = current?.id == music.id && current.path == music.path

        when {
            isSameSong && musicPlayerService.isPlaying() -> {
                musicPlayerService.pause()
                MusicNotificationService.setPlaying(false)
                updateNotification()
                updatePlayPauseIcon(false)
            }
            isSameSong && !musicPlayerService.isPlaying() -> {
                musicPlayerService.resume()
                MusicNotificationService.setPlaying(true)
                updateNotification()
                updatePlayPauseIcon(true)
            }
            else -> playMusic()
        }
    }

    private fun ensurePlayingCurrentSong() {
        val current = musicPlayerService.getCurrentMusic()
        val isSameSong = current?.id == music.id && current.path == music.path
        if (!isSameSong) {
            playMusic()
        }
    }

    private fun playMusic() {
        try {
            MusicNotificationService.setCurrentMusic(music)
            MusicNotificationService.setPlaying(true)

            val index = playlist.indexOfFirst { it.id == music.id && it.path == music.path }
                .takeIf { it >= 0 } ?: 0
            if (playlist.isNotEmpty()) {
                musicPlayerService.setPlaylist(playlist, index)
            } else {
                musicPlayerService.play(music)
            }

            updateNotification()
            updatePlayPauseIcon(true)
            setResult(RESULT_PLAYED, Intent().putExtra(EXTRA_MUSIC, music))
        } catch (e: Exception) {
            showToast("Lỗi phát nhạc: ${e.message}")
        }
    }

    private fun playNext() {
        ensurePlaylist()
        if (musicPlayerService.playNext()) {
            onTrackChangedFromPlayer()
        }
    }

    private fun playPrevious() {
        ensurePlaylist()
        if (musicPlayerService.playPrevious()) {
            onTrackChangedFromPlayer()
        }
    }

    private fun toggleShuffle() {
        ensurePlaylist()
        val enabled = musicPlayerService.toggleShuffle()
        updateShuffleIcon()
        showToast(if (enabled) getString(R.string.shuffle_on) else getString(R.string.shuffle_off))
    }

    private fun toggleRepeat() {
        val mode = musicPlayerService.toggleRepeat()
        updateRepeatIcon()
        MusicNotificationService.setRepeat(mode == Player.REPEAT_MODE_ONE)
        updateNotification()
        showToast(
            when (mode) {
                Player.REPEAT_MODE_ONE -> getString(R.string.repeat_one)
                Player.REPEAT_MODE_ALL -> getString(R.string.repeat_all)
                else -> getString(R.string.repeat_off)
            }
        )
    }

    private fun updateShuffleIcon() {
        val enabled = musicPlayerService.isShuffleEnabled()
        btnShuffle.alpha = if (enabled) 1f else 0.55f
        btnShuffle.setColorFilter(
            if (enabled) getColor(R.color.detail_accent) else getColor(R.color.white)
        )
    }

    private fun updateRepeatIcon() {
        when (musicPlayerService.getRepeatMode()) {
            Player.REPEAT_MODE_ONE -> {
                btnRepeat.setImageResource(R.drawable.ic_repeat_one)
                btnRepeat.alpha = 1f
                btnRepeat.setColorFilter(getColor(R.color.detail_accent))
            }
            Player.REPEAT_MODE_ALL -> {
                btnRepeat.setImageResource(R.drawable.ic_repeat)
                btnRepeat.alpha = 1f
                btnRepeat.setColorFilter(getColor(R.color.detail_accent))
            }
            else -> {
                btnRepeat.setImageResource(R.drawable.ic_repeat)
                btnRepeat.alpha = 0.55f
                btnRepeat.setColorFilter(getColor(R.color.white))
            }
        }
    }

    private fun onTrackChangedFromPlayer() {
        musicPlayerService.getCurrentMusic()?.let {
            if (isEditingLyrics) exitEditMode()
            music = it
            bindMusicInfo()
            loadLyrics()
            MusicNotificationService.setCurrentMusic(it)
            MusicNotificationService.setPlaying(true)
            updateNotification()
            updatePlayPauseIcon(true)
            updateShuffleIcon()
            updateRepeatIcon()
        }
    }

    private fun ensurePlaylist() {
        val current = musicPlayerService.getCurrentMusic()
        if (current == null || playlist.isEmpty()) {
            val index = playlist.indexOfFirst { it.id == music.id && it.path == music.path }
                .takeIf { it >= 0 } ?: 0
            if (playlist.isNotEmpty()) {
                musicPlayerService.setPlaylist(playlist, index)
            }
        }
    }

    private fun syncPlaybackState() {
        val current = musicPlayerService.getCurrentMusic()
        val isSameSong = current?.id == music.id && current.path == music.path
        updatePlayPauseIcon(isSameSong && musicPlayerService.isPlaying())
        updateProgress()
    }

    private fun updatePlayPauseIcon(isPlaying: Boolean) {
        btnPlayPause.setImageResource(
            if (isPlaying) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        )
    }

    private fun updateProgress() {
        if (isUserSeeking) return

        val current = musicPlayerService.getCurrentMusic()
        val isSameSong = current?.id == music.id && current.path == music.path
        if (!isSameSong) {
            seekBar.progress = 0
            tvCurrentTime.text = MusicUtils.formatDuration(0)
            val fallback = if (music.duration > 0) music.duration else 0L
            tvTotalTime.text = MusicUtils.formatDuration(fallback)
            return
        }

        val position = musicPlayerService.getCurrentPosition().coerceAtLeast(0)
        val duration = getSafeDuration()
        tvCurrentTime.text = MusicUtils.formatDuration(position)
        tvTotalTime.text = MusicUtils.formatDuration(
            if (duration > 0) duration else music.duration.coerceAtLeast(0)
        )

        if (duration > 0) {
            seekBar.progress = ((position * seekBar.max) / duration).toInt().coerceIn(0, seekBar.max)
        }

        if (!isEditingLyrics) {
            lyricView.updateTime(position, synced = lyricsSynced)
        }
    }

    private fun getSafeDuration(): Long {
        val playerDuration = musicPlayerService.getDuration()
        return when {
            playerDuration > 0 -> playerDuration
            music.duration > 0 -> music.duration
            else -> 0L
        }
    }

    private fun updateNotification() {
        val serviceIntent = Intent(this, MusicNotificationService::class.java).apply {
            action = "UPDATE_NOTIFICATION"
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun loadLyrics() {
        progressLyrics.visibility = View.VISIBLE
        lyricView.showMessage(getString(R.string.loading_lyrics))
        lyricsSynced = false
        rawLyricText = ""

        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                LyricUtils.loadLyricContent(music, this@MusicDetailActivity)
            }
            progressLyrics.visibility = View.GONE
            applyLoadedLyrics(loaded)
        }
    }

    private fun applyLoadedLyrics(loaded: LyricUtils.LoadedLyrics) {
        rawLyricText = loaded.rawText
        lyricsSynced = loaded.isSynced

        when (loaded.content) {
            LyricContent.Empty -> {
                lyricView.showMessage(LyricUtils.NOT_FOUND_MESSAGE)
            }
            else -> lyricView.setContent(loaded.content)
        }

        val current = musicPlayerService.getCurrentMusic()
        val isSameSong = current?.id == music.id && current.path == music.path
        if (isSameSong && lyricsSynced) {
            lyricView.updateTime(musicPlayerService.getCurrentPosition(), synced = true)
        }
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete)
            .setMessage(getString(R.string.delete_confirm, music.title))
            .setPositiveButton(R.string.delete) { _, _ -> deleteMusic() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deleteMusic() {
        val result = MusicUtils.deleteMusic(this, music)
        when (result) {
            true -> {
                stopIfPlaying()
                finishWithDeleted()
            }
            null -> {
                val pendingIntent = MusicUtils.createDeleteRequest(this, music)
                if (pendingIntent != null) {
                    deletePermissionLauncher.launch(
                        IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                    )
                } else {
                    showToast("Không có quyền xóa bài hát này")
                }
            }
            false -> showToast("Xóa thất bại")
        }
    }

    private fun stopIfPlaying() {
        val current = musicPlayerService.getCurrentMusic()
        if (current?.id == music.id) {
            musicPlayerService.stop()
            MusicNotificationService.setPlaying(false)
        }
    }

    private fun finishWithDeleted() {
        showToast("Đã xóa: ${music.title}")
        setResult(RESULT_DELETED, Intent().putExtra(EXTRA_MUSIC, music))
        finish()
    }

    companion object {
        const val EXTRA_MUSIC = "extra_music"
        const val EXTRA_PLAYLIST = "extra_playlist"
        const val EXTRA_AUTO_PLAY = "extra_auto_play"
        const val RESULT_DELETED = 1001
        const val RESULT_PLAYED = 1002
        private const val PROGRESS_INTERVAL_MS = 50L

        fun createIntent(
            context: Context,
            music: MusicItem,
            playlist: List<MusicItem> = emptyList(),
            autoPlay: Boolean = false
        ): Intent {
            return Intent(context, MusicDetailActivity::class.java).apply {
                putExtra(EXTRA_MUSIC, music)
                putParcelableArrayListExtra(EXTRA_PLAYLIST, ArrayList(playlist))
                putExtra(EXTRA_AUTO_PLAY, autoPlay)
            }
        }
    }
}
