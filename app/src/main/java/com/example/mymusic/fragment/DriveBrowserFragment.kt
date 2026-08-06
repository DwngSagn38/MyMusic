package com.example.mymusic.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.mymusic.MusicDetailActivity
import com.example.mymusic.R
import com.example.mymusic.adapter.DriveEntryAdapter
import com.example.mymusic.adapter.DriveRecentAdapter
import com.example.mymusic.model.MusicItem
import com.example.mymusic.utils.Common
import com.example.mymusic.utils.Common.showToast
import com.example.mymusic.utils.GoogleDriveUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DriveBrowserFragment : Fragment() {

    private lateinit var etApiKey: TextInputEditText
    private lateinit var etDriveLink: TextInputEditText
    private lateinit var btnOpenDrive: MaterialButton
    private lateinit var recentSection: LinearLayout
    private lateinit var rvRecent: RecyclerView
    private lateinit var pathBar: LinearLayout
    private lateinit var btnDriveBack: ImageButton
    private lateinit var tvPath: TextView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var recyclerView: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var adapter: DriveEntryAdapter
    private lateinit var recentAdapter: DriveRecentAdapter

    private data class NavFrame(val folderId: String, val name: String)

    private val navStack = ArrayDeque<NavFrame>()
    private var currentEntries: List<GoogleDriveUtils.DriveEntry> = emptyList()
    private var currentAudioPlaylist: List<MusicItem> = emptyList()
    private var pendingRecentLink: String? = null

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            navigateUp()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? = inflater.inflate(R.layout.fragment_drive_browser, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
        initViews(view)
        setupList()
        setupRecentList()
        setupActions()
        restoreSaved()
        refreshRecentUi()
    }

    private fun initViews(view: View) {
        etApiKey = view.findViewById(R.id.etApiKey)
        etDriveLink = view.findViewById(R.id.etDriveLink)
        btnOpenDrive = view.findViewById(R.id.btnOpenDrive)
        recentSection = view.findViewById(R.id.recentSection)
        rvRecent = view.findViewById(R.id.rvRecent)
        pathBar = view.findViewById(R.id.pathBar)
        btnDriveBack = view.findViewById(R.id.btnDriveBack)
        tvPath = view.findViewById(R.id.tvPath)
        swipeRefresh = view.findViewById(R.id.swipeRefresh)
        recyclerView = view.findViewById(R.id.recyclerView)
        tvEmpty = view.findViewById(R.id.tvEmpty)
        progressBar = view.findViewById(R.id.progressBar)
    }

    private fun setupList() {
        adapter = DriveEntryAdapter { entry ->
            if (entry.isFolder) {
                openFolder(entry.id, entry.name)
            } else if (entry.isAudio) {
                openAudio(entry)
            } else {
                requireContext().showToast(getString(R.string.drive_not_audio))
            }
        }
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter
    }

    private fun setupRecentList() {
        recentAdapter = DriveRecentAdapter(
            onOpen = { item ->
                etDriveLink.setText(item.link)
                openFromInput()
            },
            onRemove = { item ->
                GoogleDriveUtils.removeRecentLink(requireContext(), item.link)
                refreshRecentUi()
            }
        )
        rvRecent.layoutManager = LinearLayoutManager(requireContext())
        rvRecent.adapter = recentAdapter
    }

    private fun setupActions() {
        btnOpenDrive.setOnClickListener { openFromInput() }
        btnDriveBack.setOnClickListener { navigateUp() }
        swipeRefresh.setColorSchemeResources(R.color.primary, R.color.main)
        swipeRefresh.setOnRefreshListener {
            val top = navStack.lastOrNull()
            if (top != null) {
                loadFolder(top.folderId, push = false)
            } else {
                swipeRefresh.isRefreshing = false
            }
        }
    }

    private fun restoreSaved() {
        val savedKey = GoogleDriveUtils.getApiKey(requireContext())
        etApiKey.setText(savedKey.ifBlank { Common.APIKey })
        val recent = GoogleDriveUtils.getRecentLinks(requireContext())
        val savedLink = GoogleDriveUtils.getLastLink(requireContext())
            .ifBlank { recent.firstOrNull()?.link.orEmpty() }
        etDriveLink.setText(
            savedLink.ifBlank {
                "https://drive.google.com/drive/folders/1W7NrRZVZw2FAXPAjPSaztxHOwbj-iFBH?usp=drive_link"
            }
        )
        // Migrate last link into recent if list is empty
        if (recent.isEmpty() && savedLink.isNotBlank()) {
            GoogleDriveUtils.addRecentLink(requireContext(), savedLink)
        }
    }

    private fun refreshRecentUi() {
        val recent = GoogleDriveUtils.getRecentLinks(requireContext())
        recentAdapter.submit(recent)
        recentSection.visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun resolveApiKey(): String {
        val typed = etApiKey.text?.toString()?.trim().orEmpty()
        return typed.ifBlank { Common.APIKey.trim() }
    }

    private fun openFromInput() {
        val apiKey = resolveApiKey()
        if (apiKey.isEmpty()) {
            requireContext().showToast(getString(R.string.drive_api_key_required))
            return
        }
        GoogleDriveUtils.setApiKey(requireContext(), apiKey)

        val link = etDriveLink.text?.toString()?.trim().orEmpty()
        if (link.isEmpty()) {
            requireContext().showToast(getString(R.string.drive_link_required))
            return
        }
        if (GoogleDriveUtils.parseDriveLink(link) == null) {
            requireContext().showToast(getString(R.string.drive_link_invalid))
            return
        }

        GoogleDriveUtils.addRecentLink(requireContext(), link)
        pendingRecentLink = link
        refreshRecentUi()

        when (val parsed = GoogleDriveUtils.parseDriveLink(link)) {
            is GoogleDriveUtils.ParsedDriveLink.Folder -> {
                navStack.clear()
                openFolder(parsed.id, getString(R.string.drive_root))
            }
            is GoogleDriveUtils.ParsedDriveLink.File -> openSingleFile(parsed.id, apiKey)
            null -> requireContext().showToast(getString(R.string.drive_link_invalid))
        }
    }

    private fun openFolder(folderId: String, name: String) {
        loadFolder(folderId, push = true, folderName = name)
    }

    private fun loadFolder(folderId: String, push: Boolean, folderName: String? = null) {
        val apiKey = resolveApiKey()
        if (apiKey.isEmpty()) {
            requireContext().showToast(getString(R.string.drive_api_key_required))
            swipeRefresh.isRefreshing = false
            return
        }
        GoogleDriveUtils.setApiKey(requireContext(), apiKey)

        progressBar.visibility = if (swipeRefresh.isRefreshing) View.GONE else View.VISIBLE
        tvEmpty.visibility = View.GONE

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                GoogleDriveUtils.listFolder(requireContext(), folderId, apiKey)
            }
            progressBar.visibility = View.GONE
            swipeRefresh.isRefreshing = false

            result.onSuccess { entries ->
                if (push) {
                    val name = folderName ?: "Folder"
                    if (navStack.lastOrNull()?.folderId != folderId) {
                        navStack.addLast(NavFrame(folderId, name))
                    }
                    val linkToLabel = pendingRecentLink
                    pendingRecentLink = null
                    if (linkToLabel != null) {
                        refreshFolderRecentTitle(linkToLabel, folderId, apiKey, name)
                    }
                }
                currentEntries = entries
                currentAudioPlaylist = entries
                    .filter { it.isAudio }
                    .map { GoogleDriveUtils.toMusicItem(it, apiKey) }
                adapter.submit(entries)
                updatePathUi()
                updateEmptyState()
            }.onFailure { e ->
                requireContext().showToast(e.message ?: getString(R.string.drive_load_failed))
                updateEmptyState()
            }
        }
    }

    private fun refreshFolderRecentTitle(
        link: String,
        folderId: String,
        apiKey: String,
        fallbackName: String
    ) {
        lifecycleScope.launch {
            val meta = withContext(Dispatchers.IO) {
                GoogleDriveUtils.getFileMeta(requireContext(), folderId, apiKey)
            }
            val title = meta.getOrNull()?.name?.takeIf { it.isNotBlank() } ?: fallbackName
            if (title.isNotBlank() && title != getString(R.string.drive_root)) {
                GoogleDriveUtils.updateRecentTitle(requireContext(), link, title)
                if (navStack.firstOrNull()?.folderId == folderId) {
                    navStack[0] = NavFrame(folderId, title)
                    updatePathUi()
                }
                refreshRecentUi()
            }
        }
    }

    private fun openSingleFile(fileId: String, apiKey: String) {
        progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                GoogleDriveUtils.getFileMeta(requireContext(), fileId, apiKey)
            }
            progressBar.visibility = View.GONE
            result.onSuccess { entry ->
                pendingRecentLink?.let { link ->
                    GoogleDriveUtils.updateRecentTitle(requireContext(), link, entry.name)
                    refreshRecentUi()
                    pendingRecentLink = null
                }
                if (entry.isFolder) {
                    navStack.clear()
                    openFolder(entry.id, entry.name)
                } else if (entry.isAudio) {
                    val music = GoogleDriveUtils.toMusicItem(entry, apiKey)
                    currentAudioPlaylist = listOf(music)
                    openDetail(music)
                } else {
                    requireContext().showToast(getString(R.string.drive_not_audio))
                }
            }.onFailure { e ->
                requireContext().showToast(e.message ?: getString(R.string.drive_load_failed))
            }
        }
    }

    private fun openAudio(entry: GoogleDriveUtils.DriveEntry) {
        val apiKey = resolveApiKey()
        val music = GoogleDriveUtils.toMusicItem(entry, apiKey)
        if (currentAudioPlaylist.none { it.id == music.id }) {
            currentAudioPlaylist = currentAudioPlaylist + music
        }
        openDetail(music)
    }

    private fun openDetail(music: MusicItem) {
        startActivity(
            MusicDetailActivity.createIntent(
                requireContext(),
                music,
                currentAudioPlaylist.ifEmpty { listOf(music) },
                autoPlay = true
            )
        )
    }

    private fun navigateUp() {
        if (navStack.size <= 1) {
            navStack.clear()
            currentEntries = emptyList()
            currentAudioPlaylist = emptyList()
            adapter.submit(emptyList())
            updatePathUi()
            updateEmptyState()
            return
        }
        navStack.removeLast()
        val parent = navStack.last()
        loadFolder(parent.folderId, push = false)
    }

    private fun updatePathUi() {
        val hasNav = navStack.isNotEmpty()
        pathBar.visibility = if (hasNav) View.VISIBLE else View.GONE
        backCallback.isEnabled = hasNav
        tvPath.text = navStack.joinToString(" / ") { it.name }
    }

    private fun updateEmptyState() {
        val empty = adapter.itemCount == 0
        tvEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        recyclerView.visibility = if (empty) View.GONE else View.VISIBLE
        if (empty && navStack.isEmpty()) {
            tvEmpty.text = getString(R.string.drive_empty)
        } else if (empty) {
            tvEmpty.text = getString(R.string.drive_folder_empty)
        }
    }
}
