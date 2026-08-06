package com.example.mymusic.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R
import com.example.mymusic.utils.GoogleDriveUtils

class DriveEntryAdapter(
    private val entries: MutableList<GoogleDriveUtils.DriveEntry> = mutableListOf(),
    private val onClick: (GoogleDriveUtils.DriveEntry) -> Unit
) : RecyclerView.Adapter<DriveEntryAdapter.VH>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_drive_entry, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(entries[position])
    }

    override fun getItemCount(): Int = entries.size

    fun submit(list: List<GoogleDriveUtils.DriveEntry>) {
        entries.clear()
        entries.addAll(list)
        notifyDataSetChanged()
    }

    inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivIcon)
        private val tvName: TextView = itemView.findViewById(R.id.tvName)
        private val tvMeta: TextView = itemView.findViewById(R.id.tvMeta)

        fun bind(entry: GoogleDriveUtils.DriveEntry) {
            tvName.text = entry.name
            if (entry.isFolder) {
                ivIcon.setImageResource(R.drawable.ic_folder)
                tvMeta.text = itemView.context.getString(R.string.drive_type_folder)
            } else {
                ivIcon.setImageResource(R.drawable.logo)
                tvMeta.text = formatSize(entry.size)
            }
            itemView.setOnClickListener { onClick(entry) }
        }

        private fun formatSize(bytes: Long): String {
            if (bytes <= 0) return itemView.context.getString(R.string.drive_type_audio)
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            return if (mb >= 1) String.format("%.1f MB", mb) else String.format("%.0f KB", kb)
        }
    }
}
