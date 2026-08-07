package com.example.mymusic.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.getSystemService
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.mymusic.MusicDetailActivity
import com.example.mymusic.R
import com.example.mymusic.adapter.MusicAdapter
import com.example.mymusic.model.MusicItem
import com.example.mymusic.utils.AudiusUtils
import com.example.mymusic.utils.Common.showToast
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AudiusSearchFragment : Fragment() {

    private lateinit var etQuery: TextInputEditText
    private lateinit var btnSearch: MaterialButton
    private lateinit var tvSection: TextView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var recyclerView: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var adapter: MusicAdapter

    private var searchJob: Job? = null
    private var currentPlaylist: List<MusicItem> = emptyList()
    private var showingTrending = true

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_audius_search, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initViews(view)
        setupList()
        setupActions()
        loadTrending()
    }

    private fun initViews(view: View) {
        etQuery = view.findViewById(R.id.etQuery)
        btnSearch = view.findViewById(R.id.btnSearch)
        tvSection = view.findViewById(R.id.tvSection)
        swipeRefresh = view.findViewById(R.id.swipeRefresh)
        recyclerView = view.findViewById(R.id.recyclerView)
        tvEmpty = view.findViewById(R.id.tvEmpty)
        progressBar = view.findViewById(R.id.progressBar)
    }

    private fun setupList() {
        adapter = MusicAdapter(
            musicList = mutableListOf(),
            onItemClick = { openDetail(it) },
            onMoreClick = { music, _ ->
                requireContext().showToast("${music.title} — ${music.artist}")
            }
        )
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter
    }

    private fun setupActions() {
        btnSearch.setOnClickListener { runSearch() }
        etQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearch()
                true
            } else {
                false
            }
        }
        swipeRefresh.setColorSchemeResources(R.color.primary, R.color.main)
        swipeRefresh.setOnRefreshListener {
            if (showingTrending) loadTrending() else runSearch(fromRefresh = true)
        }
    }

    private fun runSearch(fromRefresh: Boolean = false) {
        val query = etQuery.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) {
            if (!fromRefresh) {
                requireContext().showToast(getString(R.string.audius_query_required))
            }
            loadTrending()
            return
        }
        hideKeyboard()
        showingTrending = false
        tvSection.text = getString(R.string.audius_results_for, query)
        fetchList(showProgress = !swipeRefresh.isRefreshing) {
            AudiusUtils.searchTracks(query)
        }
    }

    private fun loadTrending() {
        showingTrending = true
        tvSection.text = getString(R.string.audius_trending)
        fetchList(showProgress = !swipeRefresh.isRefreshing) {
            AudiusUtils.trendingTracks()
        }
    }

    private fun fetchList(
        showProgress: Boolean,
        block: () -> Result<List<AudiusUtils.AudiusTrack>>
    ) {
        searchJob?.cancel()
        if (showProgress) progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE

        searchJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { block() }
            progressBar.visibility = View.GONE
            swipeRefresh.isRefreshing = false

            result.onSuccess { tracks ->
                val music = tracks
                    .filter { it.isAvailable }
                    .map { AudiusUtils.toMusicItem(it) }
                currentPlaylist = music
                adapter.updateList(music)
                updateEmpty(music.isEmpty())
            }.onFailure { e ->
                requireContext().showToast(e.message ?: getString(R.string.audius_load_failed))
                updateEmpty(adapter.itemCount == 0)
            }
        }
    }

    private fun updateEmpty(empty: Boolean) {
        tvEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        recyclerView.visibility = if (empty) View.GONE else View.VISIBLE
        tvEmpty.text = if (showingTrending) {
            getString(R.string.audius_empty)
        } else {
            getString(R.string.audius_no_results)
        }
    }

    private fun openDetail(music: MusicItem) {
        startActivity(
            MusicDetailActivity.createIntent(
                requireContext(),
                music,
                currentPlaylist.ifEmpty { listOf(music) },
                autoPlay = true
            )
        )
    }

    private fun hideKeyboard() {
        val imm = requireContext().getSystemService<InputMethodManager>() ?: return
        imm.hideSoftInputFromWindow(etQuery.windowToken, 0)
    }
}
