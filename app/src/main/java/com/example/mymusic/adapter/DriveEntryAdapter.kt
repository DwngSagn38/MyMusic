package com.example.mymusic.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R
import com.example.mymusic.base.BaseAdapter
import com.example.mymusic.databinding.ItemDriveEntryBinding
import com.example.mymusic.utils.GoogleDriveUtils

class DriveEntryAdapter(
    private val onClick: (GoogleDriveUtils.DriveEntry) -> Unit
) : BaseAdapter<ItemDriveEntryBinding, GoogleDriveUtils.DriveEntry>() {

    override fun createBinding(
        inflater: LayoutInflater,
        parent: ViewGroup,
        viewType: Int
    ): ItemDriveEntryBinding = ItemDriveEntryBinding.inflate(inflater, parent, false)

    override fun creatVH(binding: ItemDriveEntryBinding): RecyclerView.ViewHolder =
        DriveEntryVH(binding)

    fun submit(list: List<GoogleDriveUtils.DriveEntry>) {
        addList(list.toMutableList())
    }

    inner class DriveEntryVH(
        binding: ItemDriveEntryBinding
    ) : BaseVH<GoogleDriveUtils.DriveEntry>(binding) {
        override fun onItemClickListener(data: GoogleDriveUtils.DriveEntry) {
            onClick(data)
        }

        override fun bind(data: GoogleDriveUtils.DriveEntry) {
            super.bind(data)
            binding.tvName.text = data.name
            if (data.isFolder) {
                binding.ivIcon.setImageResource(R.drawable.ic_folder)
                binding.tvMeta.text = binding.root.context.getString(R.string.drive_type_folder)
            } else {
                binding.ivIcon.setImageResource(R.drawable.logo)
                binding.tvMeta.text = formatSize(data.size)
            }
        }

        private fun formatSize(bytes: Long): String {
            if (bytes <= 0) return binding.root.context.getString(R.string.drive_type_audio)
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            return if (mb >= 1) String.format("%.1f MB", mb) else String.format("%.0f KB", kb)
        }
    }
}
