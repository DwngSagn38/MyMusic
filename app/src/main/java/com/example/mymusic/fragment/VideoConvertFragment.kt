package com.example.mymusic.fragment

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.mymusic.MusicDetailActivity
import com.example.mymusic.R
import com.example.mymusic.adapter.MusicAdapter
import com.example.mymusic.base.BaseFragment
import com.example.mymusic.databinding.FragmentVideoConvertBinding
import com.example.mymusic.model.MusicItem
import com.example.mymusic.utils.Common.showToast
import com.example.mymusic.utils.MusicUtils
import com.example.mymusic.utils.VideoToAudioConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class VideoConvertFragment : BaseFragment<FragmentVideoConvertBinding>() {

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
            binding.tvSelectedVideo.text = getString(R.string.selected_video, name)
            binding.btnConvert.isEnabled = !isConverting
            binding.tvStatus.text = ""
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

    override fun setViewBinding(
        inflater: LayoutInflater,
        container: ViewGroup?
    ): FragmentVideoConvertBinding =
        FragmentVideoConvertBinding.inflate(inflater, container, false)

    override fun initView() {
        adapter = MusicAdapter(
            musicList = convertedList,
            onItemClick = { music -> openDetail(music, autoPlay = true) },
            onMoreClick = { music, anchor -> showItemMenu(music, anchor) }
        )
        binding.recyclerView.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerView.adapter = adapter
    }

    override fun viewListener() {
        binding.btnPickVideo.setOnClickListener { ensurePermissionAndPick() }
        binding.btnConvert.setOnClickListener { startConvert() }
    }

    override fun dataObservable() {
        updateEmptyState()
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
        binding.btnConvert.isEnabled = false
        binding.btnPickVideo.isEnabled = false
        binding.progressConvert.visibility = View.VISIBLE
        binding.progressConvert.progress = 0
        binding.tvProgress.visibility = View.VISIBLE
        binding.tvProgress.text = "0%"
        binding.tvStatus.text = getString(R.string.converting)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                VideoToAudioConverter.convert(requireContext(), uri) { progress ->
                    lifecycleScope.launch(Dispatchers.Main) {
                        binding.progressConvert.setProgressCompat(progress, true)
                        binding.tvProgress.text = "$progress%"
                    }
                }
            }

            isConverting = false
            binding.btnPickVideo.isEnabled = true
            binding.btnConvert.isEnabled = selectedVideoUri != null
            binding.progressConvert.visibility = View.GONE
            binding.tvProgress.visibility = View.GONE

            if (result.success && result.filePath != null) {
                binding.tvStatus.text = result.message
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
                binding.recyclerView.scrollToPosition(0)
                updateEmptyState()
                onConvertComplete?.invoke()
            } else {
                binding.tvStatus.text = result.message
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
            binding.tvEmpty.visibility = View.VISIBLE
            binding.recyclerView.visibility = View.GONE
        } else {
            binding.tvEmpty.visibility = View.GONE
            binding.recyclerView.visibility = View.VISIBLE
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
