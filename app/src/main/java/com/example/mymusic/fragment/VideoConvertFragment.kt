package com.example.mymusic.fragment

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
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
import com.example.mymusic.utils.VideoToAudioConverter
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class VideoConvertFragment : Fragment() {

    private lateinit var btnPickVideo: MaterialButton
    private lateinit var btnConvert: MaterialButton
    private lateinit var tvSelectedVideo: TextView
    private lateinit var tvProgress: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvEmpty: TextView
    private lateinit var progressConvert: LinearProgressIndicator
    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: MusicAdapter

    private val convertedList = mutableListOf<MusicItem>()
    private var selectedVideoUri: Uri? = null
    private var isConverting = false

    private var onMusicSelected: ((MusicItem) -> Unit)? = null
    private var onMusicDeleted: ((MusicItem) -> Unit)? = null
    private var onConvertComplete: (() -> Unit)? = null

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

    private val pickVideoLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                requireContext().contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            selectedVideoUri = uri
            val name = VideoToAudioConverter.getDisplayName(requireContext(), uri)
            tvSelectedVideo.text = getString(R.string.selected_video, name)
            btnConvert.isEnabled = !isConverting
            tvStatus.text = ""
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            openVideoPicker()
        } else {
            requireContext().showToast("Cần quyền đọc video để chọn file")
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_video_convert, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initViews(view)
        setupRecyclerView()
        setupActions()
        updateEmptyState()
    }

    private fun initViews(view: View) {
        btnPickVideo = view.findViewById(R.id.btnPickVideo)
        btnConvert = view.findViewById(R.id.btnConvert)
        tvSelectedVideo = view.findViewById(R.id.tvSelectedVideo)
        tvProgress = view.findViewById(R.id.tvProgress)
        tvStatus = view.findViewById(R.id.tvStatus)
        tvEmpty = view.findViewById(R.id.tvEmpty)
        progressConvert = view.findViewById(R.id.progressConvert)
        recyclerView = view.findViewById(R.id.recyclerView)
    }

    private fun setupRecyclerView() {
        adapter = MusicAdapter(
            musicList = convertedList,
            onItemClick = { music -> openDetail(music, autoPlay = true) },
            onMoreClick = { music, anchor -> showItemMenu(music, anchor) }
        )
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter
    }

    private fun setupActions() {
        btnPickVideo.setOnClickListener { ensurePermissionAndPick() }
        btnConvert.setOnClickListener { startConvert() }
    }

    private fun ensurePermissionAndPick() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.READ_MEDIA_VIDEO
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                permissionLauncher.launch(Manifest.permission.READ_MEDIA_VIDEO)
                return
            }
        }
        openVideoPicker()
    }

    private fun openVideoPicker() {
        pickVideoLauncher.launch(arrayOf("video/*"))
    }

    private fun startConvert() {
        val uri = selectedVideoUri
        if (uri == null) {
            requireContext().showToast("Vui lòng chọn video trước")
            return
        }
        if (isConverting) return

        isConverting = true
        btnConvert.isEnabled = false
        btnPickVideo.isEnabled = false
        progressConvert.visibility = View.VISIBLE
        progressConvert.progress = 0
        tvProgress.visibility = View.VISIBLE
        tvProgress.text = "0%"
        tvStatus.text = getString(R.string.converting)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                VideoToAudioConverter.convert(requireContext(), uri) { progress ->
                    lifecycleScope.launch(Dispatchers.Main) {
                        progressConvert.setProgressCompat(progress, true)
                        tvProgress.text = "$progress%"
                    }
                }
            }

            isConverting = false
            btnPickVideo.isEnabled = true
            btnConvert.isEnabled = selectedVideoUri != null
            progressConvert.visibility = View.GONE
            tvProgress.visibility = View.GONE

            if (result.success && result.filePath != null) {
                tvStatus.text = result.message
                requireContext().showToast(result.message)

                val item = MusicItem(
                    id = System.currentTimeMillis(),
                    title = result.title ?: "Converted",
                    artist = "Converted",
                    duration = 0,
                    path = result.filePath,
                    uri = result.uri,
                    isDownloaded = true
                )
                convertedList.add(0, item)
                adapter.notifyItemInserted(0)
                recyclerView.scrollToPosition(0)
                updateEmptyState()
                onConvertComplete?.invoke()
            } else {
                tvStatus.text = result.message
                requireContext().showToast(result.message)
            }
        }
    }

    private fun openDetail(music: MusicItem, autoPlay: Boolean = false) {
        detailLauncher.launch(
            MusicDetailActivity.createIntent(
                requireContext(),
                music,
                convertedList,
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
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle(R.string.delete)
            .setMessage(getString(R.string.delete_confirm, music.title))
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch {
                    val deleted = withContext(Dispatchers.IO) {
                        MusicUtils.deleteMusic(requireContext(), music)
                    }
                    if (deleted == true) {
                        adapter.removeItem(music)
                        updateEmptyState()
                        onMusicDeleted?.invoke(music)
                        requireContext().showToast("Đã xóa: ${music.title}")
                    } else {
                        requireContext().showToast("Xóa thất bại")
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun updateEmptyState() {
        if (convertedList.isEmpty()) {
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

    fun setOnMusicDeletedListener(listener: (MusicItem) -> Unit) {
        onMusicDeleted = listener
    }

    fun setOnConvertCompleteListener(listener: () -> Unit) {
        onConvertComplete = listener
    }
}
