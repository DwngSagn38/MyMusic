package com.example.mymusic.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R
import com.example.mymusic.model.MusicItem
import com.example.mymusic.utils.MusicUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class MusicAdapter(
    private val musicList: MutableList<MusicItem>,
    private val onItemClick: (MusicItem) -> Unit,
    private val onMoreClick: (MusicItem, View) -> Unit,
    private val onItemLongClick: ((MusicItem) -> Unit)? = null,
    private val onSelectionChanged: ((selectedCount: Int) -> Unit)? = null
) : RecyclerView.Adapter<MusicAdapter.MusicViewHolder>() {

    private val adapterScope = CoroutineScope(Dispatchers.Main + Job())
    private val selectedKeys = linkedSetOf<String>()
    private var selectionMode = false

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MusicViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_music, parent, false)
        return MusicViewHolder(view)
    }

    override fun onBindViewHolder(holder: MusicViewHolder, position: Int) {
        holder.bind(musicList[position])
    }

    override fun onViewRecycled(holder: MusicViewHolder) {
        super.onViewRecycled(holder)
        holder.clearThumbnailLoad()
    }

    override fun getItemCount() = musicList.size

    fun updateList(newList: List<MusicItem>) {
        musicList.clear()
        musicList.addAll(newList)
        val validKeys = newList.map { keyOf(it) }.toSet()
        selectedKeys.retainAll(validKeys)
        notifyDataSetChanged()
        onSelectionChanged?.invoke(selectedKeys.size)
    }

    fun getMusicList(): List<MusicItem> = musicList.toList()

    fun getSelectedItems(): List<MusicItem> =
        musicList.filter { selectedKeys.contains(keyOf(it)) }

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
        if (selectedKeys.size == musicList.size) {
            selectedKeys.clear()
        } else {
            selectedKeys.clear()
            musicList.forEach { selectedKeys.add(keyOf(it)) }
        }
        notifyDataSetChanged()
        onSelectionChanged?.invoke(selectedKeys.size)
    }

    fun removeItem(music: MusicItem) {
        val index = musicList.indexOfFirst { it.id == music.id && it.path == music.path }
        if (index >= 0) {
            selectedKeys.remove(keyOf(music))
            musicList.removeAt(index)
            notifyItemRemoved(index)
            onSelectionChanged?.invoke(selectedKeys.size)
        }
    }

    fun removeItems(items: List<MusicItem>) {
        items.forEach { selectedKeys.remove(keyOf(it)) }
        musicList.removeAll { item ->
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

    inner class MusicViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cbSelect: CheckBox = itemView.findViewById(R.id.cbSelect)
        private val ivMusicIcon: ImageView = itemView.findViewById(R.id.ivMusicIcon)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvTitle)
        private val tvArtist: TextView = itemView.findViewById(R.id.tvArtist)
        private val tvDuration: TextView = itemView.findViewById(R.id.tvDuration)
        private val btnMore: ImageButton = itemView.findViewById(R.id.btnMore)
        private var thumbnailJob: Job? = null
        private var boundKey: String = ""

        fun bind(music: MusicItem) {
            boundKey = "${music.id}_${music.path}"
            tvTitle.text = music.title
            tvArtist.text = music.artist
            tvDuration.text = formatDuration(music.duration)
            ivMusicIcon.setImageResource(R.drawable.logo)
            ivMusicIcon.clipToOutline = true

            cbSelect.visibility = if (selectionMode) View.VISIBLE else View.GONE
            btnMore.visibility = if (selectionMode) View.GONE else View.VISIBLE
            cbSelect.setOnCheckedChangeListener(null)
            cbSelect.isChecked = selectedKeys.contains(keyOf(music))
            cbSelect.setOnClickListener {
                if (!selectionMode) return@setOnClickListener
                toggleSelection(music)
                cbSelect.isChecked = selectedKeys.contains(keyOf(music))
            }

            clearThumbnailLoad()
            val key = boundKey
            thumbnailJob = adapterScope.launch {
                val bitmap = withContext(Dispatchers.IO) {
                    MusicUtils.loadThumbnail(itemView.context, music)
                }
                if (boundKey == key && bitmap != null) {
                    ivMusicIcon.setImageBitmap(bitmap)
                }
            }

            itemView.setOnClickListener {
                if (selectionMode) {
                    toggleSelection(music)
                    cbSelect.isChecked = selectedKeys.contains(keyOf(music))
                } else {
                    onItemClick(music)
                }
            }

            itemView.setOnLongClickListener {
                onItemLongClick?.invoke(music)
                true
            }

            btnMore.setOnClickListener {
                onMoreClick(music, it)
            }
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
