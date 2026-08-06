package com.example.mymusic.fragment

import android.app.AlertDialog
import android.content.ContentValues.TAG
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.MusicDetailActivity
import com.example.mymusic.R
import com.example.mymusic.adapter.MusicAdapter
import com.example.mymusic.model.MusicItem
import com.example.mymusic.utils.Common.showToast
import com.example.mymusic.utils.MusicUtils
import com.example.mymusic.utils.YouTubeDownloader
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class YouTubeDownloadFragment : Fragment() {

    private lateinit var etServerIp: TextInputEditText
    private lateinit var etYouTubeUrl: TextInputEditText
    private lateinit var btnDownload: MaterialButton
    private lateinit var recyclerView: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var adapter: MusicAdapter
    private val downloadedMusicList = mutableListOf<MusicItem>()
    private var onMusicSelected: ((MusicItem) -> Unit)? = null
    private var onDownloadComplete: (() -> Unit)? = null
    private var onMusicDeleted: ((MusicItem) -> Unit)? = null

    private val detailLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val music = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            result.data?.getParcelableExtra(MusicDetailActivity.EXTRA_MUSIC, MusicItem::class.java)
        } else {
            @Suppress("DEPRECATION")
            result.data?.getParcelableExtra(MusicDetailActivity.EXTRA_MUSIC)
        } ?: return@registerForActivityResult

        if (result.resultCode == MusicDetailActivity.RESULT_DELETED) {
            adapter.removeItem(music)
            updateEmptyState()
            onMusicDeleted?.invoke(music)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_youtube_download, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initViews(view)
        setupRecyclerView()
        setupDownloadButton()
        loadDownloadedMusic()
    }

    private fun initViews(view: View) {
        etServerIp = view.findViewById(R.id.etServerIp)
        etYouTubeUrl = view.findViewById(R.id.etYouTubeUrl)
        btnDownload = view.findViewById(R.id.btnDownload)
        recyclerView = view.findViewById(R.id.recyclerView)
        tvEmpty = view.findViewById(R.id.tvEmpty)
        progressBar = view.findViewById(R.id.progressBar)
    }

    private fun setupRecyclerView() {
        adapter = MusicAdapter(
            musicList = downloadedMusicList,
            onItemClick = { music -> openDetail(music, autoPlay = true) },
            onMoreClick = { music, view -> showItemMenu(music, view) }
        )
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter
    }

    private fun openDetail(music: MusicItem, autoPlay: Boolean = false) {
        detailLauncher.launch(
            MusicDetailActivity.createIntent(
                requireContext(),
                music,
                downloadedMusicList,
                autoPlay = autoPlay
            )
        )
    }

    private fun showItemMenu(music: MusicItem, anchor: View) {
        PopupMenu(requireContext(), anchor).apply {
            menu.add(0, 1, 0, R.string.view_detail)
            menu.add(0, 2, 1, R.string.play)
            menu.add(0, 3, 2, R.string.delete)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> openDetail(music, autoPlay = false)
                    2 -> onMusicSelected?.invoke(music)
                    3 -> confirmDelete(music)
                }
                true
            }
            show()
        }
    }

    private fun confirmDelete(music: MusicItem) {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.delete)
            .setMessage(getString(R.string.delete_confirm, music.title))
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        MusicUtils.deleteMusic(requireContext(), music)
                    }
                    when (result) {
                        true -> {
                            adapter.removeItem(music)
                            updateEmptyState()
                            onMusicDeleted?.invoke(music)
                            requireContext().showToast("Đã xóa: ${music.title}")
                        }
                        null -> {
                            openDetail(music, autoPlay = false)
                            requireContext().showToast("Vui lòng xác nhận xóa trên màn chi tiết")
                        }
                        false -> requireContext().showToast("Xóa thất bại")
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setupDownloadButton() {
        btnDownload.setOnClickListener {
            val url = etYouTubeUrl.text?.toString()?.trim()
            if (url.isNullOrEmpty()) {
                requireContext().showToast("Vui lòng nhập link YouTube")
                return@setOnClickListener
            }

            if (url.contains("/mp3?url=")) {
                requireContext().showToast("Vui lòng dán link YouTube, không phải link API")
                return@setOnClickListener
            }

            if (!isValidYouTubeUrl(url)) {
                requireContext().showToast("Link YouTube không hợp lệ")
                return@setOnClickListener
            }

            // Optional legacy server IP (field hidden by default)
            val ip = etServerIp.text?.toString()?.trim()
            if (!ip.isNullOrEmpty()) {
                YouTubeDownloader.setServerIp(requireContext(), ip)
            }

            val cleanUrl = normalizeYouTubeUrl(url)
            downloadMusic(cleanUrl)
            Log.d(TAG, "Download YouTube: $cleanUrl")
        }
    }

    private fun isValidYouTubeUrl(url: String): Boolean {
        return url.contains("youtube.com") || url.contains("youtu.be") ||
            url.contains("music.youtube.com")
    }

    private fun downloadMusic(url: String) {
        val dialog = AlertDialog.Builder(requireContext())
            .setView(R.layout.dialog_download_progress)
            .setCancelable(false)
            .create()

        dialog.show()

        val progressBar = dialog.findViewById<ProgressBar>(R.id.progressBar)
        val tvProgress = dialog.findViewById<TextView>(R.id.tvProgress)
        val tvTitle = dialog.findViewById<TextView>(R.id.tvTitle)

        lifecycleScope.launch {
            try {
                tvTitle?.text = "Đang lấy thông tin video..."
                progressBar?.max = 100
                progressBar?.progress = 0
                tvProgress?.text = "0%"

                val videoTitle = withContext(Dispatchers.IO) {
                    YouTubeDownloader.getVideoTitle(url)
                }

                if (videoTitle != null) {
                    tvTitle?.text = "Đang tải: $videoTitle"
                } else {
                    tvTitle?.text = "Đang tải audio từ YouTube..."
                }

                val result = withContext(Dispatchers.IO) {
                    YouTubeDownloader.downloadMp3(
                        requireContext(),
                        url,
                        videoTitle
                    ) { progress ->
                        lifecycleScope.launch(Dispatchers.Main) {
                            if (progress >= 0) {
                                progressBar?.progress = progress
                                tvProgress?.text = "$progress%"
                            } else {
                                tvProgress?.text = "Đang tải..."
                            }
                        }
                    }
                }

                dialog.dismiss()

                if (result != null) {
                    requireContext().showToast("Tải thành công!")

                    val musicItem = MusicItem(
                        id = System.currentTimeMillis(),
                        title = result.title,
                        artist = result.artist,
                        duration = 0,
                        path = result.path,
                        uri = result.uri,
                        isDownloaded = true
                    )

                    downloadedMusicList.add(0, musicItem)
                    adapter.notifyItemInserted(0)
                    updateEmptyState()
                    etYouTubeUrl.text?.clear()
                    onDownloadComplete?.invoke()
                } else {
                    requireContext().showToast(getString(R.string.youtube_download_failed))
                }
            } catch (e: Exception) {
                dialog.dismiss()
                Log.e(TAG, "Error in downloadMusic", e)
                requireContext().showToast("Lỗi: ${e.message ?: "Không xác định"}")
            }
        }
    }

    private fun loadDownloadedMusic() {
        updateEmptyState()
    }

    private fun updateEmptyState() {
        if (downloadedMusicList.isEmpty()) {
            tvEmpty.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
        } else {
            tvEmpty.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
        }
    }

    fun setOnMusicSelectedListener(listener: (MusicItem) -> Unit) {
        onMusicSelected = listener
    }

    fun setOnDownloadCompleteListener(listener: () -> Unit) {
        onDownloadComplete = listener
    }

    fun setOnMusicDeletedListener(listener: (MusicItem) -> Unit) {
        onMusicDeleted = listener
    }

    private fun normalizeYouTubeUrl(url: String): String {
        return try {
            val uri = android.net.Uri.parse(url)

            when {
                uri.host?.contains("youtu.be") == true -> {
                    val videoId = uri.lastPathSegment
                    "https://youtu.be/$videoId"
                }

                uri.host?.contains("youtube.com") == true -> {
                    val videoId = uri.getQueryParameter("v")
                    if (videoId != null) {
                        "https://www.youtube.com/watch?v=$videoId"
                    } else {
                        url
                    }
                }

                else -> url
            }
        } catch (e: Exception) {
            url
        }
    }
}
