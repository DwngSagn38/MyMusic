package com.example.mymusic.fragment

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.mymusic.MusicDetailActivity
import com.example.mymusic.R
import com.example.mymusic.adapter.MusicAdapter
import com.example.mymusic.base.BaseFragment
import com.example.mymusic.databinding.FragmentAudiusSearchBinding
import com.example.mymusic.model.MusicItem
import com.example.mymusic.utils.AudiusUtils
import com.example.mymusic.utils.Common.showToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AudiusSearchFragment : BaseFragment<FragmentAudiusSearchBinding>() {

    private lateinit var adapter: MusicAdapter

    private var searchJob: Job? = null
    private var currentPlaylist: List<MusicItem> = emptyList()
    private var showingTrending = true

    override fun setViewBinding(
        inflater: LayoutInflater,
        container: ViewGroup?
    ): FragmentAudiusSearchBinding =
        FragmentAudiusSearchBinding.inflate(inflater, container, false)

    override fun initView() {
        adapter = MusicAdapter(
            musicList = mutableListOf(),
            onItemClick = { openDetail(it) },
            onMoreClick = { music, _ ->
                requireContext().showToast("${music.title} — ${music.artist}")
            }
        )
        binding.recyclerView.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerView.adapter = adapter
        binding.swipeRefresh.setColorSchemeResources(R.color.primary, R.color.main)
    }

    override fun viewListener() {
        binding.btnSearch.setOnClickListener { runSearch() }
        binding.etQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearch()
                true
            } else {
                false
            }
        }
        binding.swipeRefresh.setOnRefreshListener {
            if (showingTrending) loadTrending() else runSearch(fromRefresh = true)
        }
    }

    override fun dataObservable() {
        loadTrending()
    }

    private fun runSearch(fromRefresh: Boolean = false) {
        val query = binding.etQuery.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) {
            if (!fromRefresh) {
                requireContext().showToast(getString(R.string.audius_query_required))
            }
            loadTrending()
            return
        }
        hideKeyboard()
        showingTrending = false
        binding.tvSection.text = getString(R.string.audius_results_for, query)
        fetchList(showProgress = !binding.swipeRefresh.isRefreshing) {
            AudiusUtils.searchTracks(query)
        }
    }

    private fun loadTrending() {
        showingTrending = true
        binding.tvSection.text = getString(R.string.audius_trending)
        fetchList(showProgress = !binding.swipeRefresh.isRefreshing) {
            AudiusUtils.trendingTracks()
        }
    }

    private fun fetchList(
        showProgress: Boolean,
        block: () -> Result<List<AudiusUtils.AudiusTrack>>
    ) {
        searchJob?.cancel()
        if (showProgress) binding.progressBar.visibility = View.VISIBLE
        binding.tvEmpty.visibility = View.GONE

        searchJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { block() }
            binding.progressBar.visibility = View.GONE
            binding.swipeRefresh.isRefreshing = false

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
        binding.tvEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        binding.recyclerView.visibility = if (empty) View.GONE else View.VISIBLE
        binding.tvEmpty.text = if (showingTrending) {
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
}
