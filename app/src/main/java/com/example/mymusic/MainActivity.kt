package com.example.mymusic

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import android.content.Intent
import android.util.Log
import androidx.media3.common.Player
import com.example.mymusic.fragment.AudiusSearchFragment
import com.example.mymusic.fragment.DriveBrowserFragment
import com.example.mymusic.fragment.LocalMusicFragment
import com.example.mymusic.fragment.VideoConvertFragment
import com.example.mymusic.fragment.YouTubeDownloadFragment
import com.example.mymusic.model.MusicItem
import com.example.mymusic.service.MusicNotificationService
import com.example.mymusic.service.MusicPlayerService
import com.example.mymusic.utils.Common.showToast
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator

class MainActivity : AppCompatActivity() {

    private lateinit var tabLayout: TabLayout
    private lateinit var viewPager: ViewPager2
    private lateinit var fabPlayPause: FloatingActionButton
    private var currentMusic: MusicItem? = null
    private var isPlaying = false
    private lateinit var musicPlayerService: MusicPlayerService
    private var notificationService: MusicNotificationService? = null
    private var currentPlaylist: List<MusicItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        musicPlayerService = MusicPlayerService.getInstance(this)
        initViews()
        setupViewPager()
        setupFab()
        setupNotificationService()
        setupPlayerListeners()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Không release player / stop notification ở đây —
        // mở detail từ notification có thể recreate MainActivity và làm dừng nhạc.
    }

    private fun initViews() {
        tabLayout = findViewById(R.id.tabLayout)
        viewPager = findViewById(R.id.viewPager)
        fabPlayPause = findViewById(R.id.fabPlayPause)
    }

    private fun setupViewPager() {
        val adapter = MusicPagerAdapter(this)
        viewPager.adapter = adapter

        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            tab.text = when (position) {
                0 -> getString(R.string.local_music)
                1 -> getString(R.string.youtube_download)
                2 -> getString(R.string.audius_tab)
                3 -> getString(R.string.drive_tab)
                4 -> getString(R.string.convert_video)
                else -> ""
            }
        }.attach()

        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                setupFragmentListeners(adapter)
            }
        })

        viewPager.post {
            setupFragmentListeners(adapter)
        }
    }

    private fun setupFragmentListeners(adapter: MusicPagerAdapter) {
        val localFragment = adapter.getFragment(0) as? LocalMusicFragment
        localFragment?.setOnMusicSelectedListener { music ->
            playMusic(music)
        }
        localFragment?.setOnMusicDeletedListener { music ->
            handleMusicDeleted(music)
        }

        val youtubeFragment = adapter.getFragment(1) as? YouTubeDownloadFragment
        youtubeFragment?.setOnMusicSelectedListener { music ->
            playMusic(music)
        }
        youtubeFragment?.setOnMusicDeletedListener { music ->
            handleMusicDeleted(music)
        }
        youtubeFragment?.setOnDownloadCompleteListener {
            localFragment?.refreshMusicList()
        }

        val convertFragment = adapter.getFragment(4) as? VideoConvertFragment
        convertFragment?.setOnMusicSelectedListener { music ->
            playMusic(music)
        }
        convertFragment?.setOnMusicDeletedListener { music ->
            handleMusicDeleted(music)
        }
        convertFragment?.setOnConvertCompleteListener {
            localFragment?.refreshMusicList()
        }
    }

    private fun handleMusicDeleted(music: MusicItem) {
        currentPlaylist = currentPlaylist.filter { it.id != music.id || it.path != music.path }
        if (currentMusic?.id == music.id && currentMusic?.path == music.path) {
            musicPlayerService.stop()
            currentMusic = null
            isPlaying = false
            updateFabIcon()
        }
    }

    private fun setupFab() {
        fabPlayPause.setOnClickListener {
            if (isPlaying) {
                pauseMusic()
            } else {
                resumeMusic()
            }
        }
    }

    private fun playMusic(music: MusicItem) {
        try {
            currentMusic = music
            // Cập nhật notification trước khi phát
            MusicNotificationService.setCurrentMusic(music)
            MusicNotificationService.setPlaying(true)
            
            // Nếu chưa có playlist hoặc bài hát không có trong playlist, tạo playlist mới
            if (currentPlaylist.isEmpty() || !currentPlaylist.contains(music)) {
                // Lấy tất cả nhạc từ fragment hiện tại
                val allMusic = getAllMusicFromFragments()
                if (allMusic.isNotEmpty()) {
                    val index = allMusic.indexOf(music).takeIf { it >= 0 } ?: 0
                    currentPlaylist = allMusic
                    musicPlayerService.setPlaylist(allMusic, index)
                } else {
                    musicPlayerService.play(music)
                }
            } else {
                val index = currentPlaylist.indexOf(music)
                musicPlayerService.setPlaylist(currentPlaylist, index)
            }
            isPlaying = true
            updateFabIcon()
            updateNotification()
            showToast("Đang phát: ${music.title}")
        } catch (e: Exception) {
            showToast("Lỗi phát nhạc: ${e.message}")
            e.printStackTrace()
        }
    }

    private fun getAllMusicFromFragments(): List<MusicItem> {
        val adapter = viewPager.adapter as? MusicPagerAdapter
        val localFragment = adapter?.getFragment(0) as? LocalMusicFragment
        return localFragment?.getMusicList() ?: emptyList()
    }

    private fun pauseMusic() {
        try {
            musicPlayerService.pause()
            isPlaying = false
            updateFabIcon()
            updateNotification()
        } catch (e: Exception) {
            showToast("Lỗi: ${e.message}")
        }
    }

    private fun resumeMusic() {
        if (currentMusic != null) {
            try {
                musicPlayerService.resume()
                isPlaying = true
                updateFabIcon()
                updateNotification()
            } catch (e: Exception) {
                showToast("Lỗi: ${e.message}")
            }
        }
    }

    private fun playNext() {
        if (musicPlayerService.playNext()) {
            currentMusic = musicPlayerService.getCurrentMusic()
            isPlaying = true
            updateFabIcon()
            updateNotification()
        }
    }

    private fun playPrevious() {
        if (musicPlayerService.playPrevious()) {
            currentMusic = musicPlayerService.getCurrentMusic()
            isPlaying = true
            updateFabIcon()
            updateNotification()
        }
    }

    private fun toggleRepeat() {
        val repeatMode = musicPlayerService.toggleRepeat()
        val isRepeat = repeatMode == Player.REPEAT_MODE_ONE
        MusicNotificationService.setRepeat(isRepeat)
        updateNotification()
        showToast(
            when (repeatMode) {
                Player.REPEAT_MODE_ONE -> "Lặp lại 1 bài"
                Player.REPEAT_MODE_ALL -> "Lặp lại tất cả"
                else -> "Không lặp lại"
            }
        )
    }

    private fun setupNotificationService() {
        Log.d("MainActivity", "Setting up notification service")
        
        // Start service
        val serviceIntent = Intent(this, MusicNotificationService::class.java)
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
                Log.d("MainActivity", "Foreground service started")
            } else {
                startService(serviceIntent)
                Log.d("MainActivity", "Service started")
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Error starting service", e)
        }

        // Notification tự điều khiển player; listener chỉ sync UI trên Main
        MusicNotificationService.setOnPlayPauseListener {
            isPlaying = musicPlayerService.isPlaying()
            currentMusic = musicPlayerService.getCurrentMusic() ?: currentMusic
            updateFabIcon()
        }
        MusicNotificationService.setOnNextListener {
            currentMusic = musicPlayerService.getCurrentMusic()
            isPlaying = musicPlayerService.isPlaying()
            updateFabIcon()
        }
        MusicNotificationService.setOnPreviousListener {
            currentMusic = musicPlayerService.getCurrentMusic()
            isPlaying = musicPlayerService.isPlaying()
            updateFabIcon()
        }
        MusicNotificationService.setOnRepeatListener {
            // repeat đã xử lý trong notification service
        }

        // Setup playlist changed listener
        musicPlayerService.setOnPlaylistChangedListener { music ->
            currentMusic = music
            isPlaying = true
            updateFabIcon()
            updateNotification()
        }
        musicPlayerService.setOnTrackEndedNoNextListener {
            isPlaying = false
            updateFabIcon()
            updateNotification()
        }
    }

    private fun setupPlayerListeners() {
        val player = musicPlayerService.getPlayer()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isPlaying = player.isPlaying
                updateFabIcon()
                updateNotification()
            }
        })
    }

    private fun updateNotification() {
        if (currentMusic != null) {
            Log.d("MainActivity", "Updating notification for: ${currentMusic?.title}, isPlaying: $isPlaying")
            // Cập nhật thông tin trước
            MusicNotificationService.setCurrentMusic(currentMusic)
            MusicNotificationService.setPlaying(isPlaying)
            val repeatMode = musicPlayerService.getRepeatMode()
            MusicNotificationService.setRepeat(repeatMode == Player.REPEAT_MODE_ONE)
            
            // Đảm bảo service đang chạy và update notification
            val serviceIntent = Intent(this, MusicNotificationService::class.java)
            serviceIntent.action = "UPDATE_NOTIFICATION"
            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                Log.d("MainActivity", "Notification service started")
            } catch (e: Exception) {
                Log.e("MainActivity", "Error updating notification", e)
            }
        } else {
            Log.w("MainActivity", "Cannot update notification: currentMusic is null")
        }
    }

    private fun updateFabIcon() {
        fabPlayPause.setImageResource(
            if (isPlaying) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        )
    }

    private class MusicPagerAdapter(fragmentActivity: FragmentActivity) :
        FragmentStateAdapter(fragmentActivity) {

        private val fragments = mutableMapOf<Int, Fragment>()

        override fun getItemCount(): Int = 5

        override fun createFragment(position: Int): Fragment {
            val fragment = when (position) {
                0 -> LocalMusicFragment()
                1 -> YouTubeDownloadFragment()
                2 -> AudiusSearchFragment()
                3 -> DriveBrowserFragment()
                4 -> VideoConvertFragment()
                else -> LocalMusicFragment()
            }
            fragments[position] = fragment
            return fragment
        }

        fun getFragment(position: Int): Fragment? {
            return fragments[position]
        }
    }
}
