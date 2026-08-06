package com.example.mymusic.fragment

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.mymusic.MusicDetailActivity
import com.example.mymusic.R
import com.example.mymusic.adapter.FolderAdapter
import com.example.mymusic.adapter.MusicAdapter
import com.example.mymusic.model.MusicItem
import com.example.mymusic.utils.Common
import com.example.mymusic.utils.Common.showToast
import com.example.mymusic.utils.MusicUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LocalMusicFragment : Fragment() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var rvFolders: RecyclerView
    private lateinit var folderSection: View
    private lateinit var folderHeader: View
    private lateinit var tvCurrentFolder: TextView
    private lateinit var btnFolderBack: ImageButton
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var tvEmpty: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var chipGroupSort: ChipGroup
    private lateinit var chipSortName: Chip
    private lateinit var chipSortDate: Chip
    private lateinit var chipSortSize: Chip
    private lateinit var selectionBar: LinearLayout
    private lateinit var tvSelectionCount: TextView
    private lateinit var btnSelectionClose: ImageButton
    private lateinit var btnSelectAll: MaterialButton
    private lateinit var btnCreateFolder: MaterialButton
    private lateinit var btnDeleteSelected: MaterialButton
    private lateinit var adapter: MusicAdapter
    private lateinit var folderAdapter: FolderAdapter

    private var allMusic: List<MusicItem> = emptyList()
    private var folders: List<MusicUtils.MusicFolder> = emptyList()
    private var currentFolder: MusicUtils.MusicFolder? = null
    private var currentSort: MusicUtils.MusicSort = MusicUtils.MusicSort.NAME
    private var sortAscending: Boolean = true
    private var isLoadingMusic = false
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

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_local_music, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
        initViews(view)
        setupRecyclerView()
        setupSortChips()
        setupSwipeRefresh()
        setupSelectionBar()
        loadMusic(showCenterLoading = true)
    }

    private fun initViews(view: View) {
        recyclerView = view.findViewById(R.id.recyclerView)
        rvFolders = view.findViewById(R.id.rvFolders)
        folderSection = view.findViewById(R.id.folderSection)
        folderHeader = view.findViewById(R.id.folderHeader)
        tvCurrentFolder = view.findViewById(R.id.tvCurrentFolder)
        btnFolderBack = view.findViewById(R.id.btnFolderBack)
        swipeRefresh = view.findViewById(R.id.swipeRefresh)
        tvEmpty = view.findViewById(R.id.tvEmpty)
        progressBar = view.findViewById(R.id.progressBar)
        chipGroupSort = view.findViewById(R.id.chipGroupSort)
        chipSortName = view.findViewById(R.id.chipSortName)
        chipSortDate = view.findViewById(R.id.chipSortDate)
        chipSortSize = view.findViewById(R.id.chipSortSize)
        selectionBar = view.findViewById(R.id.selectionBar)
        tvSelectionCount = view.findViewById(R.id.tvSelectionCount)
        btnSelectionClose = view.findViewById(R.id.btnSelectionClose)
        btnSelectAll = view.findViewById(R.id.btnSelectAll)
        btnCreateFolder = view.findViewById(R.id.btnCreateFolder)
        btnDeleteSelected = view.findViewById(R.id.btnDeleteSelected)
    }

    private fun setupRecyclerView() {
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
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter

        folderAdapter = FolderAdapter { folder ->
            if (adapter.isSelectionMode()) return@FolderAdapter
            openFolder(folder)
        }
        rvFolders.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        rvFolders.adapter = folderAdapter

        btnFolderBack.setOnClickListener { openRootLibrary() }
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

    private fun setupSelectionBar() {
        btnSelectionClose.setOnClickListener {
            adapter.exitSelectionMode()
            updateSelectionUi(0)
        }
        btnSelectAll.setOnClickListener {
            adapter.toggleSelectAll()
        }
        btnCreateFolder.setOnClickListener {
            showCreateFolderDialog()
        }
        btnDeleteSelected.setOnClickListener {
            confirmDeleteSelected()
        }
    }

    private fun updateSelectionUi(count: Int) {
        val inSelection = adapter.isSelectionMode()
        selectionBar.visibility = if (inSelection) View.VISIBLE else View.GONE
        backCallback.isEnabled = inSelection || currentFolder != null
        swipeRefresh.isEnabled = !inSelection
        tvSelectionCount.text = getString(R.string.selection_count, count)
        btnDeleteSelected.isEnabled = count > 0
        btnCreateFolder.isEnabled = count > 0
        btnSelectAll.text = if (count == adapter.itemCount && count > 0) {
            getString(R.string.selection_cancel)
        } else {
            getString(R.string.select_all)
        }
    }

    private fun setupSwipeRefresh() {
        swipeRefresh.setColorSchemeResources(R.color.primary, R.color.main)
        swipeRefresh.setOnRefreshListener {
            loadMusic(showCenterLoading = false)
        }
    }

    private fun setupSortChips() {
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
            chipSortName.isChecked = currentSort == MusicUtils.MusicSort.NAME
            chipSortDate.isChecked = currentSort == MusicUtils.MusicSort.DATE
            chipSortSize.isChecked = currentSort == MusicUtils.MusicSort.SIZE
            applySortAndShow()
        }

        chipSortName.setOnClickListener { selectSort(MusicUtils.MusicSort.NAME) }
        chipSortDate.setOnClickListener { selectSort(MusicUtils.MusicSort.DATE) }
        chipSortSize.setOnClickListener { selectSort(MusicUtils.MusicSort.SIZE) }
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
            progressBar.visibility = View.VISIBLE
            val batch = withContext(Dispatchers.IO) {
                MusicUtils.deleteMusicBatch(requireContext(), selected)
            }
            progressBar.visibility = View.GONE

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
            progressBar.visibility = View.VISIBLE
            val result = withContext(Dispatchers.IO) {
                MusicUtils.moveMusicToFolder(requireContext(), selected, folderName)
            }
            progressBar.visibility = View.GONE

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
            tvEmpty.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
        } else {
            tvEmpty.visibility = View.GONE
            recyclerView.visibility = if (noSongs) View.GONE else View.VISIBLE
        }
    }

    private fun loadMusic(showCenterLoading: Boolean = true, showSyncToast: Boolean = true) {
        if (!checkPermissions()) {
            requestPermissions()
            swipeRefresh.isRefreshing = false
            return
        }
        if (isLoadingMusic) return
        isLoadingMusic = true

        if (showCenterLoading && !swipeRefresh.isRefreshing) {
            progressBar.visibility = View.VISIBLE
            tvEmpty.visibility = View.GONE
        }

        lifecycleScope.launch {
            val previousCount = allMusic.size
            allMusic = withContext(Dispatchers.IO) {
                MusicUtils.getAllMusicFromDevice(requireContext())
            }
            applySortAndShow()
            progressBar.visibility = View.GONE
            swipeRefresh.isRefreshing = false
            isLoadingMusic = false

            if (!showCenterLoading && showSyncToast) {
                val added = allMusic.size - previousCount
                val message = when {
                    added > 0 -> getString(R.string.music_sync_added, added)
                    else -> getString(R.string.music_sync_done)
                }
                requireContext().showToast(message)
            }
        }
    }

    private fun applySortAndShow() {
        folders = MusicUtils.getMusicFolders(requireContext(), allMusic)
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

        folderSection.visibility =
            if (currentFolder == null && folders.isNotEmpty()) View.VISIBLE else View.GONE
        folderHeader.visibility = if (currentFolder != null) View.VISIBLE else View.GONE
        tvCurrentFolder.text = currentFolder?.name.orEmpty()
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

    private fun checkPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                requireContext(),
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
        if (::swipeRefresh.isInitialized) {
            swipeRefresh.isRefreshing = true
        }
        loadMusic(showCenterLoading = false)
    }

    fun getMusicList(): List<MusicItem> {
        return allMusic
    }

    companion object {
        private const val REQUEST_PERMISSION_CODE = 1001
    }
}
