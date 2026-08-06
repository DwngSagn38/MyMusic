package com.example.mymusic.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R
import com.example.mymusic.utils.MusicUtils

class FolderAdapter(
    private val folders: MutableList<MusicUtils.MusicFolder> = mutableListOf(),
    private val onFolderClick: (MusicUtils.MusicFolder) -> Unit
) : RecyclerView.Adapter<FolderAdapter.FolderVH>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderVH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_folder, parent, false)
        return FolderVH(view)
    }

    override fun onBindViewHolder(holder: FolderVH, position: Int) {
        holder.bind(folders[position])
    }

    override fun getItemCount(): Int = folders.size

    fun updateList(newList: List<MusicUtils.MusicFolder>) {
        folders.clear()
        folders.addAll(newList)
        notifyDataSetChanged()
    }

    inner class FolderVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvFolderName: TextView = itemView.findViewById(R.id.tvFolderName)
        private val tvFolderCount: TextView = itemView.findViewById(R.id.tvFolderCount)

        fun bind(folder: MusicUtils.MusicFolder) {
            tvFolderName.text = folder.name
            tvFolderCount.text = itemView.context.getString(
                R.string.folder_song_count,
                folder.songCount
            )
            itemView.setOnClickListener { onFolderClick(folder) }
        }
    }
}
