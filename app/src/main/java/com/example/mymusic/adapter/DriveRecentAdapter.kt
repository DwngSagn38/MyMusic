package com.example.mymusic.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R
import com.example.mymusic.utils.GoogleDriveUtils

class DriveRecentAdapter(
    private val onOpen: (GoogleDriveUtils.RecentLink) -> Unit,
    private val onRemove: (GoogleDriveUtils.RecentLink) -> Unit
) : RecyclerView.Adapter<DriveRecentAdapter.VH>() {

    private val items = mutableListOf<GoogleDriveUtils.RecentLink>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_drive_recent, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    fun submit(list: List<GoogleDriveUtils.RecentLink>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivIcon)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvTitle)
        private val tvLink: TextView = itemView.findViewById(R.id.tvLink)
        private val btnRemove: ImageButton = itemView.findViewById(R.id.btnRemove)

        fun bind(item: GoogleDriveUtils.RecentLink) {
            tvTitle.text = item.title.ifBlank {
                GoogleDriveUtils.displayTitleForLink(item.link)
            }
            tvLink.text = item.link
            val isFolder = GoogleDriveUtils.parseDriveLink(item.link) is
                GoogleDriveUtils.ParsedDriveLink.Folder
            ivIcon.setImageResource(
                if (isFolder) R.drawable.ic_folder else R.drawable.logo
            )
            itemView.setOnClickListener { onOpen(item) }
            btnRemove.setOnClickListener { onRemove(item) }
        }
    }
}
