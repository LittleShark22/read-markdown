package com.example.readmarkdown.ui

import android.graphics.Color
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.readmarkdown.R
import com.example.readmarkdown.databinding.ItemTocBinding
import com.example.readmarkdown.reader.Toc
import com.example.readmarkdown.reader.TocItem

/**
 * 目录列表。
 *
 * 缩进按「相对层级」算：以文档里最浅的标题为第 0 层，
 * 这样从 ### 开始的文档不会整列右移。层级越深字号越小一点。
 *
 * [currentIndex] 是打开目录时读到的那一节（同 TocItem 下标，-1 表示还没到第一个标题），
 * 这一行会换成品牌蓝底、白字，让「我在哪」一眼能看见。
 */
class TocAdapter(
    private val toc: Toc,
    private val currentIndex: Int,
    private val onClick: (TocItem) -> Unit
) : RecyclerView.Adapter<TocAdapter.Holder>() {

    class Holder(val binding: ItemTocBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemTocBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun getItemCount(): Int = toc.items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = toc.items[position]
        val depth = toc.depthOf(item)
        val density = holder.itemView.resources.displayMetrics.density

        val context = holder.itemView.context
        holder.binding.tocText.text = item.text.ifBlank { context.getString(R.string.toc_untitled) }
        holder.binding.tocText.setTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            when (depth) {
                0 -> 15f
                1 -> 14f
                else -> 13f
            }
        )
        // 用相对内边距：RTL 语言下缩进要跟着镜像
        holder.binding.tocText.setPaddingRelative(
            ((20 + depth * 16) * density).toInt(),
            0,
            (20 * density).toInt(),
            0
        )

        if (position == currentIndex) {
            holder.binding.tocText.setBackgroundResource(R.drawable.toc_item_current_bg)
            holder.binding.tocText.setTextColor(Color.WHITE)
        } else {
            // 复用的行要还原成普通外观：主题里的可点击波纹底 + 正常文字色
            val ripple = TypedValue()
            context.theme.resolveAttribute(
                android.R.attr.selectableItemBackground,
                ripple,
                true
            )
            holder.binding.tocText.setBackgroundResource(ripple.resourceId)
            holder.binding.tocText.setTextColor(
                ContextCompat.getColor(context, R.color.reader_text)
            )
        }

        holder.itemView.setOnClickListener { onClick(item) }
    }
}
