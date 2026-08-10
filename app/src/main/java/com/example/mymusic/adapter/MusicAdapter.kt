package com.example.mymusic.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R
import com.example.mymusic.base.BaseAdapter
import com.example.mymusic.databinding.ItemMusicBinding
import com.example.mymusic.model.MusicItem
import com.example.mymusic.utils.MusicUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class MusicAdapter(
    musicList: MutableList<MusicItem> = mutableListOf(),
    private val onItemClick: (MusicItem) -> Unit,
    private val onMoreClick: (MusicItem, View) -> Unit,
    private val onItemLongClick: ((MusicItem) -> Unit)? = null,
    private val onSelectionChanged: ((selectedCount: Int) -> Unit)? = null
) : BaseAdapter<ItemMusicBinding, MusicItem>() {

    private val adapterScope = CoroutineScope(Dispatchers.Main + Job())
    private val selectedKeys = linkedSetOf<String>()
    private var selectionMode = false

    init {
        if (musicList.isNotEmpty()) {
            listData.addAll(musicList)
        }
    }

    override fun createBinding(
        inflater: LayoutInflater,
        parent: ViewGroup,
        viewType: Int
    ): ItemMusicBinding = ItemMusicBinding.inflate(inflater, parent, false)

    override fun creatVH(binding: ItemMusicBinding): RecyclerView.ViewHolder =
        MusicViewHolder(binding)

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        (holder as? MusicViewHolder)?.clearThumbnailLoad()
    }

    fun updateList(newList: List<MusicItem>) {
        listData.clear()
        listData.addAll(newList)
        val validKeys = newList.map { keyOf(it) }.toSet()
        selectedKeys.retainAll(validKeys)
        notifyDataSetChanged()
        onSelectionChanged?.invoke(selectedKeys.size)
    }

    fun getMusicList(): List<MusicItem> = listData.toList()

    fun getSelectedItems(): List<MusicItem> =
        listData.filter { selectedKeys.contains(keyOf(it)) }

    fun isSelectionMode(): Boolean = selectionMode

    fun getSelectedCount(): Int = selectedKeys.size

    fun enterSelectionMode(initial: MusicItem? = null) {
        if (!selectionMode) {
            selectionMode = true
            selectedKeys.clear()
        }
        initial?.let { selectedKeys.add(keyOf(it)) }
        notifyDataSetChanged()
        onSelectionChanged?.invoke(selectedKeys.size)
    }

    fun exitSelectionMode() {
        if (!selectionMode && selectedKeys.isEmpty()) return
        selectionMode = false
        selectedKeys.clear()
        notifyDataSetChanged()
        onSelectionChanged?.invoke(0)
    }

    fun toggleSelectAll() {
        if (!selectionMode) return
        if (selectedKeys.size == listData.size) {
            selectedKeys.clear()
        } else {
            selectedKeys.clear()
            listData.forEach { selectedKeys.add(keyOf(it)) }
        }
        notifyDataSetChanged()
        onSelectionChanged?.invoke(selectedKeys.size)
    }

    fun removeItem(music: MusicItem) {
        val index = listData.indexOfFirst { it.id == music.id && it.path == music.path }
        if (index >= 0) {
            selectedKeys.remove(keyOf(music))
            listData.removeAt(index)
            notifyItemRemoved(index)
            onSelectionChanged?.invoke(selectedKeys.size)
        }
    }

    fun removeItems(items: List<MusicItem>) {
        items.forEach { selectedKeys.remove(keyOf(it)) }
        listData.removeAll { item ->
            items.any { it.id == item.id && it.path == item.path }
        }
        notifyDataSetChanged()
        onSelectionChanged?.invoke(selectedKeys.size)
    }

    private fun keyOf(music: MusicItem): String = "${music.id}|${music.path}"

    private fun toggleSelection(music: MusicItem) {
        val key = keyOf(music)
        if (selectedKeys.contains(key)) selectedKeys.remove(key) else selectedKeys.add(key)
        onSelectionChanged?.invoke(selectedKeys.size)
    }

    inner class MusicViewHolder(
        binding: ItemMusicBinding
    ) : BaseVH<MusicItem>(binding) {
        private var thumbnailJob: Job? = null
        private var boundKey: String = ""

        override fun onItemClickListener(data: MusicItem) {
            if (selectionMode) {
                toggleSelection(data)
                notifyItemChanged(bindingAdapterPosition)
            } else {
                onItemClick(data)
            }
        }

        override fun bind(data: MusicItem) {
            super.bind(data)
            boundKey = "${data.id}_${data.path}"
            binding.tvTitle.text = data.title
            binding.tvArtist.text = data.artist
            binding.tvDuration.text = formatDuration(data.duration)
            binding.ivMusicIcon.setImageResource(R.drawable.logo)
            binding.ivMusicIcon.clipToOutline = true

            binding.cbSelect.visibility = if (selectionMode) View.VISIBLE else View.GONE
            binding.btnMore.visibility = if (selectionMode) View.GONE else View.VISIBLE
            binding.cbSelect.setOnCheckedChangeListener(null)
            binding.cbSelect.isChecked = selectedKeys.contains(keyOf(data))
            binding.cbSelect.setOnClickListener {
                if (!selectionMode) return@setOnClickListener
                toggleSelection(data)
                binding.cbSelect.isChecked = selectedKeys.contains(keyOf(data))
            }

            clearThumbnailLoad()
            val key = boundKey
            thumbnailJob = adapterScope.launch {
                val bitmap = withContext(Dispatchers.IO) {
                    MusicUtils.loadThumbnail(binding.root.context, data)
                }
                if (boundKey == key && bitmap != null) {
                    binding.ivMusicIcon.setImageBitmap(bitmap)
                }
            }

            binding.root.setOnLongClickListener {
                onItemLongClick?.invoke(data)
                true
            }
            binding.btnMore.setOnClickListener { onMoreClick(data, it) }
        }

        fun clearThumbnailLoad() {
            thumbnailJob?.cancel()
            thumbnailJob = null
        }

        private fun formatDuration(duration: Long): String {
            val minutes = TimeUnit.MILLISECONDS.toMinutes(duration)
            val seconds = TimeUnit.MILLISECONDS.toSeconds(duration) % 60
            return String.format("%02d:%02d", minutes, seconds)
        }
    }
}
