package com.example.mymusic.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R
import com.example.mymusic.base.BaseAdapter
import com.example.mymusic.databinding.ItemFolderBinding
import com.example.mymusic.utils.MusicUtils

class FolderAdapter(
    private val onFolderClick: (MusicUtils.MusicFolder) -> Unit
) : BaseAdapter<ItemFolderBinding, MusicUtils.MusicFolder>() {

    override fun createBinding(
        inflater: LayoutInflater,
        parent: ViewGroup,
        viewType: Int
    ): ItemFolderBinding = ItemFolderBinding.inflate(inflater, parent, false)

    override fun creatVH(binding: ItemFolderBinding): RecyclerView.ViewHolder = FolderVH(binding)

    fun updateList(newList: List<MusicUtils.MusicFolder>) {
        addList(newList.toMutableList())
    }

    inner class FolderVH(
        binding: ItemFolderBinding
    ) : BaseVH<MusicUtils.MusicFolder>(binding) {
        override fun onItemClickListener(data: MusicUtils.MusicFolder) {
            onFolderClick(data)
        }

        override fun bind(data: MusicUtils.MusicFolder) {
            super.bind(data)
            binding.tvFolderName.text = data.name
            binding.tvFolderCount.text = binding.root.context.getString(
                R.string.folder_song_count,
                data.songCount
            )
        }
    }
}
