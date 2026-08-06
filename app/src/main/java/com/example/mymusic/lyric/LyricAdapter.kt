package com.example.mymusic.lyric

import android.animation.ValueAnimator
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R

class LyricAdapter(
    private val onLineClick: (LyricLine) -> Unit
) : RecyclerView.Adapter<LyricAdapter.LyricViewHolder>() {

    private val lines = mutableListOf<LyricLine>()
    private var activeIndex = -1
    private var plainMode: Boolean = false

    fun submitLines(newLines: List<LyricLine>, plainMode: Boolean = false) {
        lines.clear()
        lines.addAll(newLines)
        activeIndex = -1
        this.plainMode = plainMode
        notifyDataSetChanged()
    }

    fun setActiveIndex(index: Int) {
        if (plainMode) return
        if (index == activeIndex) return
        val old = activeIndex
        activeIndex = index
        if (old in lines.indices) notifyItemChanged(old, PAYLOAD_ACTIVE)
        if (index in lines.indices) notifyItemChanged(index, PAYLOAD_ACTIVE)
    }

    fun getActiveIndex(): Int = activeIndex

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LyricViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_lyric_line, parent, false)
        return LyricViewHolder(view)
    }

    override fun onBindViewHolder(holder: LyricViewHolder, position: Int) {
        holder.bind(lines[position], !plainMode && position == activeIndex)
    }

    override fun onBindViewHolder(holder: LyricViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_ACTIVE)) {
            holder.applyActiveState(!plainMode && position == activeIndex, animate = true)
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun getItemCount(): Int = lines.size

    inner class LyricViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvLyricLine: TextView = itemView.findViewById(R.id.tvLyricLine)
        private var scaleAnimator: ValueAnimator? = null

        fun bind(line: LyricLine, active: Boolean) {
            tvLyricLine.text = line.text
            applyActiveState(active, animate = false)
            itemView.setOnClickListener {
                if (!plainMode) onLineClick(line)
            }
        }

        fun applyActiveState(active: Boolean, animate: Boolean) {
            val context = itemView.context
            if (plainMode) {
                scaleAnimator?.cancel()
                tvLyricLine.setTextColor(ContextCompat.getColor(context, R.color.detail_lyric_text))
                tvLyricLine.textSize = 16f
                tvLyricLine.typeface = Typeface.DEFAULT
                tvLyricLine.alpha = 1f
                tvLyricLine.scaleX = 1f
                tvLyricLine.scaleY = 1f
                tvLyricLine.gravity = android.view.Gravity.START
                return
            }

            tvLyricLine.gravity = android.view.Gravity.CENTER
            if (active) {
                tvLyricLine.setTextColor(ContextCompat.getColor(context, R.color.detail_accent))
                tvLyricLine.textSize = 20f
                tvLyricLine.typeface = Typeface.DEFAULT_BOLD
                tvLyricLine.alpha = 1f
                animateScale(1f, if (animate) 1.06f else 1.04f, animate)
            } else {
                tvLyricLine.setTextColor(ContextCompat.getColor(context, R.color.detail_lyric_text))
                tvLyricLine.textSize = 16f
                tvLyricLine.typeface = Typeface.DEFAULT
                tvLyricLine.alpha = 0.45f
                animateScale(tvLyricLine.scaleX, 1f, animate)
            }
        }

        private fun animateScale(from: Float, to: Float, animate: Boolean) {
            scaleAnimator?.cancel()
            if (!animate) {
                tvLyricLine.scaleX = to
                tvLyricLine.scaleY = to
                return
            }
            scaleAnimator = ValueAnimator.ofFloat(from, to).apply {
                duration = 220L
                addUpdateListener { anim ->
                    val value = anim.animatedValue as Float
                    tvLyricLine.scaleX = value
                    tvLyricLine.scaleY = value
                }
                start()
            }
        }
    }

    companion object {
        private const val PAYLOAD_ACTIVE = "payload_active"
    }
}
