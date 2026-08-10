package com.example.mymusic.lyric

import android.animation.ValueAnimator
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.mymusic.R
import com.example.mymusic.base.BaseAdapter
import com.example.mymusic.databinding.ItemLyricLineBinding

class LyricAdapter(
    private val onLineClick: (LyricLine) -> Unit
) : BaseAdapter<ItemLyricLineBinding, LyricLine>() {

    private var activeIndex = -1
    private var plainMode: Boolean = false

    fun submitLines(newLines: List<LyricLine>, plainMode: Boolean = false) {
        this.plainMode = plainMode
        activeIndex = -1
        addList(newLines.toMutableList())
    }

    fun setActiveIndex(index: Int) {
        if (plainMode) return
        if (index == activeIndex) return
        val old = activeIndex
        activeIndex = index
        if (old in listData.indices) notifyItemChanged(old, PAYLOAD_ACTIVE)
        if (index in listData.indices) notifyItemChanged(index, PAYLOAD_ACTIVE)
    }

    fun getActiveIndex(): Int = activeIndex

    override fun createBinding(
        inflater: LayoutInflater,
        parent: ViewGroup,
        viewType: Int
    ): ItemLyricLineBinding = ItemLyricLineBinding.inflate(inflater, parent, false)

    override fun creatVH(binding: ItemLyricLineBinding): RecyclerView.ViewHolder =
        LyricViewHolder(binding)

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_ACTIVE) && holder is LyricViewHolder) {
            holder.applyActiveState(!plainMode && position == activeIndex, animate = true)
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    inner class LyricViewHolder(
        binding: ItemLyricLineBinding
    ) : BaseVH<LyricLine>(binding) {
        private var scaleAnimator: ValueAnimator? = null

        override fun onItemClickListener(data: LyricLine) {
            if (!plainMode) onLineClick(data)
        }

        override fun bind(data: LyricLine) {
            super.bind(data)
            binding.tvLyricLine.text = data.text
            applyActiveState(!plainMode && bindingAdapterPosition == activeIndex, animate = false)
        }

        fun applyActiveState(active: Boolean, animate: Boolean) {
            val context = binding.root.context
            val tv = binding.tvLyricLine
            if (plainMode) {
                scaleAnimator?.cancel()
                tv.setTextColor(ContextCompat.getColor(context, R.color.detail_lyric_text))
                tv.textSize = 16f
                tv.typeface = Typeface.DEFAULT
                tv.alpha = 1f
                tv.scaleX = 1f
                tv.scaleY = 1f
                tv.gravity = android.view.Gravity.START
                return
            }

            tv.gravity = android.view.Gravity.CENTER
            if (active) {
                tv.setTextColor(ContextCompat.getColor(context, R.color.detail_accent))
                tv.textSize = 20f
                tv.typeface = Typeface.DEFAULT_BOLD
                tv.alpha = 1f
                animateScale(1f, if (animate) 1.06f else 1.04f, animate)
            } else {
                tv.setTextColor(ContextCompat.getColor(context, R.color.detail_lyric_text))
                tv.textSize = 16f
                tv.typeface = Typeface.DEFAULT
                tv.alpha = 0.45f
                animateScale(tv.scaleX, 1f, animate)
            }
        }

        private fun animateScale(from: Float, to: Float, animate: Boolean) {
            val tv = binding.tvLyricLine
            scaleAnimator?.cancel()
            if (!animate) {
                tv.scaleX = to
                tv.scaleY = to
                return
            }
            scaleAnimator = ValueAnimator.ofFloat(from, to).apply {
                duration = 220L
                addUpdateListener { anim ->
                    val value = anim.animatedValue as Float
                    tv.scaleX = value
                    tv.scaleY = value
                }
                start()
            }
        }
    }

    companion object {
        private const val PAYLOAD_ACTIVE = "payload_active"
    }
}
