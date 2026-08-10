package com.example.mymusic.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R
import com.example.mymusic.base.BaseAdapter
import com.example.mymusic.databinding.ItemDriveRecentBinding
import com.example.mymusic.utils.GoogleDriveUtils

class DriveRecentAdapter(
    private val onOpen: (GoogleDriveUtils.RecentLink) -> Unit,
    private val onRemove: (GoogleDriveUtils.RecentLink) -> Unit
) : BaseAdapter<ItemDriveRecentBinding, GoogleDriveUtils.RecentLink>() {

    override fun createBinding(
        inflater: LayoutInflater,
        parent: ViewGroup,
        viewType: Int
    ): ItemDriveRecentBinding = ItemDriveRecentBinding.inflate(inflater, parent, false)

    override fun creatVH(binding: ItemDriveRecentBinding): RecyclerView.ViewHolder =
        RecentVH(binding)

    fun submit(list: List<GoogleDriveUtils.RecentLink>) {
        addList(list.toMutableList())
    }

    inner class RecentVH(
        binding: ItemDriveRecentBinding
    ) : BaseVH<GoogleDriveUtils.RecentLink>(binding) {
        override fun onItemClickListener(data: GoogleDriveUtils.RecentLink) {
            onOpen(data)
        }

        override fun bind(data: GoogleDriveUtils.RecentLink) {
            super.bind(data)
            binding.tvTitle.text = data.title.ifBlank {
                GoogleDriveUtils.displayTitleForLink(data.link)
            }
            binding.tvLink.text = data.link
            val isFolder = GoogleDriveUtils.parseDriveLink(data.link) is
                GoogleDriveUtils.ParsedDriveLink.Folder
            binding.ivIcon.setImageResource(
                if (isFolder) R.drawable.ic_folder else R.drawable.logo
            )
            binding.btnRemove.setOnClickListener { onRemove(data) }
        }
    }
}
