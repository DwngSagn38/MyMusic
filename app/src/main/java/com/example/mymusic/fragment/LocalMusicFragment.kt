package com.example.mymusic.fragment

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.PopupMenu
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.mymusic.MusicDetailActivity
import com.example.mymusic.R
import com.example.mymusic.adapter.FolderAdapter
import com.example.mymusic.adapter.MusicAdapter
import com.example.mymusic.base.BaseFragment
import com.example.mymusic.databinding.FragmentLocalMusicBinding
import com.example.mymusic.model.MusicItem
import com.example.mymusic.utils.Common
import com.example.mymusic.utils.Common.showToast
import com.example.mymusic.utils.MusicUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LocalMusicFragment : BaseFragment<FragmentLocalMusicBinding>() {

    private lateinit var adapter: MusicAdapter
    private lateinit var folderAdapter: FolderAdapter

    private var allMusic: List<MusicItem> = emptyList()
    private var folders: List<MusicUtils.MusicFolder> = emptyList()
    private var currentFolder: MusicUtils.MusicFolder? = null
    private var currentSort: MusicUtils.MusicSort = MusicUtils.MusicSort.NAME
    private var sortAscending: Boolean = true
    private var isLoadingMusic = false
    private var pendingRefresh = false
    private var pendingDeleteItems: List<MusicItem> = emptyList()

    private var onMusicSelected: ((MusicItem) -> Unit)? = null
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

        when (result.resultCode) {
            MusicDetailActivity.RESULT_DELETED -> {
                allMusic = allMusic.filterNot { it.id == music.id && it.path == music.path }
                applySortAndShow()
                onMusicDeleted?.invoke(music)
            }
        }
    }

    private val batchDeletePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val deleted = pendingDeleteItems
            pendingDeleteItems = emptyList()
            allMusic = allMusic.filterNot { item ->
                deleted.any { it.id == item.id && it.path == item.path }
            }
            deleted.forEach { onMusicDeleted?.invoke(it) }
            applySortAndShow()
            adapter.exitSelectionMode()
            updateSelectionUi(0)
            requireContext().showToast(getString(R.string.music_sync_done))
        } else {
            pendingDeleteItems = emptyList()
            requireContext().showToast("Không thể xóa các bài đã chọn")
        }
    }

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                adapter.isSelectionMode() -> {
                    adapter.exitSelectionMode()
                    updateSelectionUi(0)
                }
                currentFolder != null -> openRootLibrary()
            }
        }
    }

    override fun setViewBinding(
        inflater: LayoutInflater,
        container: ViewGroup?
    ): FragmentLocalMusicBinding =
        FragmentLocalMusicBinding.inflate(inflater, container, false)

    override fun initView() {
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        adapter = MusicAdapter(
            musicList = mutableListOf(),
            onItemClick = { music -> openDetail(music, autoPlay = true) },
            onMoreClick = { music, anchor -> showItemMenu(music, anchor) },
            onItemLongClick = { music ->
                adapter.enterSelectionMode(music)
                updateSelectionUi(adapter.getSelectedCount())
            },
            onSelectionChanged = { count ->
                updateSelectionUi(count)
            }
        )
        binding.recyclerView.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerView.adapter = adapter

        folderAdapter = FolderAdapter { folder ->
            if (adapter.isSelectionMode()) return@FolderAdapter
            openFolder(folder)
        }
        binding.rvFolders.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvFolders.adapter = folderAdapter

        binding.swipeRefresh.setColorSchemeResources(R.color.primary, R.color.main)
        binding.chipSortName.isChecked = currentSort == MusicUtils.MusicSort.NAME
        binding.chipSortDate.isChecked = currentSort == MusicUtils.MusicSort.DATE
        binding.chipSortSize.isChecked = currentSort == MusicUtils.MusicSort.SIZE
    }

    override fun viewListener() {
        binding.btnFolderBack.setOnClickListener { openRootLibrary() }

        binding.btnSelectionClose.setOnClickListener {
            adapter.exitSelectionMode()
            updateSelectionUi(0)
        }
        binding.btnSelectAll.setOnClickListener {
            adapter.toggleSelectAll()
        }
        binding.btnCreateFolder.setOnClickListener {
            showCreateFolderDialog()
        }
        binding.btnDeleteSelected.setOnClickListener {
            confirmDeleteSelected()
        }

        binding.swipeRefresh.setOnRefreshListener {
            loadMusic(showCenterLoading = false)
        }

        fun selectSort(sort: MusicUtils.MusicSort) {
            if (currentSort == sort) {
                sortAscending = !sortAscending
            } else {
                currentSort = sort
                sortAscending = when (sort) {
                    MusicUtils.MusicSort.NAME -> true
                    MusicUtils.MusicSort.DATE,
                    MusicUtils.MusicSort.SIZE -> false
                }
            }
            binding.chipSortName.isChecked = currentSort == MusicUtils.MusicSort.NAME
            binding.chipSortDate.isChecked = currentSort == MusicUtils.MusicSort.DATE
            binding.chipSortSize.isChecked = currentSort == MusicUtils.MusicSort.SIZE
            applySortAndShow()
        }

        binding.chipSortName.setOnClickListener { selectSort(MusicUtils.MusicSort.NAME) }
        binding.chipSortDate.setOnClickListener { selectSort(MusicUtils.MusicSort.DATE) }
        binding.chipSortSize.setOnClickListener { selectSort(MusicUtils.MusicSort.SIZE) }
    }

    override fun dataObservable() {
        loadMusic(showCenterLoading = true)
    }

    private fun openFolder(folder: MusicUtils.MusicFolder) {
        currentFolder = folder
        if (adapter.isSelectionMode()) {
            adapter.exitSelectionMode()
        }
        applySortAndShow()
    }

    private fun openRootLibrary() {
        currentFolder = null
        if (adapter.isSelectionMode()) {
            adapter.exitSelectionMode()
        }
        applySortAndShow()
    }

    private fun updateSelectionUi(count: Int) {
        val inSelection = adapter.isSelectionMode()
        binding.selectionBar.visibility = if (inSelection) View.VISIBLE else View.GONE
        backCallback.isEnabled = inSelection || currentFolder != null
        binding.swipeRefresh.isEnabled = !inSelection
        binding.tvSelectionCount.text = getString(R.string.selection_count, count)
        binding.btnDeleteSelected.isEnabled = count > 0
        binding.btnCreateFolder.isEnabled = count > 0
        binding.btnSelectAll.text = if (count == adapter.itemCount && count > 0) {
            getString(R.string.selection_cancel)
        } else {
            getString(R.string.select_all)
        }
    }

    private fun openDetail(music: MusicItem, autoPlay: Boolean = false) {
        detailLauncher.launch(
            MusicDetailActivity.createIntent(
                requireContext(),
                music,
                playlistForPlayback(),
                autoPlay = autoPlay
            )
        )
    }

    private fun playlistForPlayback(): List<MusicItem> {
        val folder = currentFolder
        return if (folder != null) {
            MusicUtils.sortMusic(
                MusicUtils.songsInFolder(allMusic, folder.name),
                currentSort,
                sortAscending
            )
        } else {
            MusicUtils.sortMusic(allMusic, currentSort, sortAscending)
        }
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
            .setPositiveButton(R.string.delete) { _, _ -> deleteMusic(music) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDeleteSelected() {
        val selected = adapter.getSelectedItems()
        if (selected.isEmpty()) {
            requireContext().showToast(getString(R.string.no_item_selected))
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.delete)
            .setMessage(getString(R.string.delete_selected_confirm, selected.size))
            .setPositiveButton(R.string.delete) { _, _ -> deleteSelected(selected) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deleteMusic(music: MusicItem) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                MusicUtils.deleteMusic(requireContext(), music)
            }
            when (result) {
                true -> {
                    allMusic = allMusic.filterNot { it.id == music.id && it.path == music.path }
                    applySortAndShow()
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

    private fun deleteSelected(selected: List<MusicItem>) {
        lifecycleScope.launch {
            binding.progressBar.visibility = View.VISIBLE
            val batch = withContext(Dispatchers.IO) {
                MusicUtils.deleteMusicBatch(requireContext(), selected)
            }
            binding.progressBar.visibility = View.GONE

            if (batch.deleted.isNotEmpty()) {
                allMusic = allMusic.filterNot { item ->
                    batch.deleted.any { it.id == item.id && it.path == item.path }
                }
                batch.deleted.forEach { onMusicDeleted?.invoke(it) }
                applySortAndShow()
            }

            if (batch.needPermission.isNotEmpty()) {
                pendingDeleteItems = batch.needPermission
                val intent = MusicUtils.createDeleteRequest(requireContext(), batch.needPermission)
                if (intent != null) {
                    batchDeletePermissionLauncher.launch(
                        IntentSenderRequest.Builder(intent.intentSender).build()
                    )
                } else {
                    requireContext().showToast("Không thể xin quyền xóa")
                }
            } else {
                adapter.exitSelectionMode()
                updateSelectionUi(0)
                when {
                    batch.failed.isEmpty() ->
                        requireContext().showToast("Đã xóa ${batch.deleted.size} bài")
                    batch.deleted.isEmpty() ->
                        requireContext().showToast("Xóa thất bại")
                    else ->
                        requireContext().showToast(
                            "Đã xóa ${batch.deleted.size}, lỗi ${batch.failed.size}"
                        )
                }
            }
        }
    }

    private fun showCreateFolderDialog() {
        val selected = adapter.getSelectedItems()
        if (selected.isEmpty()) {
            requireContext().showToast(getString(R.string.no_item_selected))
            return
        }

        val input = EditText(requireContext()).apply {
            hint = getString(R.string.create_folder_hint)
            setSingleLine()
            setPadding(48, 32, 48, 32)
        }

        AlertDialog.Builder(requireContext())
            .setTitle(R.string.create_folder_title)
            .setView(input)
            .setPositiveButton(R.string.create_folder_confirm) { _, _ ->
                val name = input.text?.toString().orEmpty()
                if (name.isBlank()) {
                    requireContext().showToast(getString(R.string.folder_name_required))
                } else {
                    moveSelectedToFolder(selected, name)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun moveSelectedToFolder(selected: List<MusicItem>, folderName: String) {
        lifecycleScope.launch {
            binding.progressBar.visibility = View.VISIBLE
            val result = withContext(Dispatchers.IO) {
                MusicUtils.moveMusicToFolder(requireContext(), selected, folderName)
            }
            binding.progressBar.visibility = View.GONE

            adapter.exitSelectionMode()
            updateSelectionUi(0)
            // Về root để thấy thư mục vừa tạo
            currentFolder = null
            loadMusic(showCenterLoading = false, showSyncToast = false)

            val message = when {
                result.failed == 0 ->
                    getString(R.string.folder_move_success, result.moved, result.folderPath)
                else ->
                    getString(R.string.folder_move_partial, result.moved, result.failed)
            }
            requireContext().showToast(message)
        }
    }

    private fun updateEmptyState() {
        val noSongs = adapter.itemCount == 0
        val noFoldersVisible = currentFolder == null && folders.isEmpty()
        if (noSongs && (currentFolder != null || noFoldersVisible)) {
            binding.tvEmpty.visibility = View.VISIBLE
            binding.recyclerView.visibility = View.GONE
        } else {
            binding.tvEmpty.visibility = View.GONE
            binding.recyclerView.visibility = if (noSongs) View.GONE else View.VISIBLE
        }
    }

    private fun loadMusic(showCenterLoading: Boolean = true, showSyncToast: Boolean = true) {
        if (!isAdded) {
            pendingRefresh = true
            return
        }
        val ctx = context ?: run {
            pendingRefresh = true
            return
        }
        if (!checkPermissions(ctx)) {
            requestPermissions()
            if (::binding.isInitialized) {
                binding.swipeRefresh.isRefreshing = false
            }
            return
        }
        if (isLoadingMusic) return
        isLoadingMusic = true
        pendingRefresh = false

        if (showCenterLoading && ::binding.isInitialized && !binding.swipeRefresh.isRefreshing) {
            binding.progressBar.visibility = View.VISIBLE
            binding.tvEmpty.visibility = View.GONE
        }

        lifecycleScope.launch {
            val previousCount = allMusic.size
            allMusic = withContext(Dispatchers.IO) {
                MusicUtils.getAllMusicFromDevice(ctx)
            }
            if (!isAdded || !::binding.isInitialized) {
                isLoadingMusic = false
                pendingRefresh = true
                return@launch
            }
            applySortAndShow()
            binding.progressBar.visibility = View.GONE
            binding.swipeRefresh.isRefreshing = false
            isLoadingMusic = false

            if (!showCenterLoading && showSyncToast) {
                val added = allMusic.size - previousCount
                val message = when {
                    added > 0 -> getString(R.string.music_sync_added, added)
                    else -> getString(R.string.music_sync_done)
                }
                ctx.showToast(message)
            }
        }
    }

    private fun applySortAndShow() {
        val ctx = context ?: return
        folders = MusicUtils.getMusicFolders(ctx, allMusic)
        folderAdapter.updateList(folders)

        val inFolder = currentFolder
        // If current folder was deleted/empty-removed from list, stay but refresh counts
        if (inFolder != null) {
            currentFolder = folders.find { it.name == inFolder.name } ?: inFolder
        }

        val source = if (currentFolder != null) {
            MusicUtils.songsInFolder(allMusic, currentFolder!!.name)
        } else {
            // Root: songs chưa nằm trong thư mục con MyMusic
            MusicUtils.songsOutsideFolders(allMusic)
        }
        val sorted = MusicUtils.sortMusic(source, currentSort, sortAscending)

        binding.folderSection.visibility =
            if (currentFolder == null && folders.isNotEmpty()) View.VISIBLE else View.GONE
        binding.folderHeader.visibility = if (currentFolder != null) View.VISIBLE else View.GONE
        binding.tvCurrentFolder.text = currentFolder?.name.orEmpty()
        backCallback.isEnabled = adapter.isSelectionMode() || currentFolder != null

        if (sorted.isEmpty()) {
            adapter.updateList(emptyList())
        } else {
            adapter.updateList(sorted)
        }
        updateEmptyState()
        if (adapter.isSelectionMode()) {
            updateSelectionUi(adapter.getSelectedCount())
        } else {
            updateSelectionUi(0)
        }
    }

    private fun checkPermissions(ctx: android.content.Context = requireContext()): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                ctx,
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                ctx,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(
                arrayOf(Manifest.permission.READ_MEDIA_AUDIO),
                REQUEST_PERMISSION_CODE
            )
        } else {
            requestPermissions(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
                REQUEST_PERMISSION_CODE
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSION_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                loadMusic(showCenterLoading = true)
            } else {
                Common.showPermissonsAlert(requireContext())
            }
        }
    }

    fun setOnMusicSelectedListener(listener: (MusicItem) -> Unit) {
        onMusicSelected = listener
    }

    fun setOnMusicDeletedListener(listener: (MusicItem) -> Unit) {
        onMusicDeleted = listener
    }

    fun refreshMusicList() {
        if (!isAdded || !::binding.isInitialized) {
            pendingRefresh = true
            return
        }
        binding.swipeRefresh.isRefreshing = true
        loadMusic(showCenterLoading = false)
    }

    override fun onResume() {
        super.onResume()
        if (pendingRefresh) {
            refreshMusicList()
        }
    }

    fun getMusicList(): List<MusicItem> {
        return allMusic
    }

    companion object {
        private const val REQUEST_PERMISSION_CODE = 1001
    }
}
