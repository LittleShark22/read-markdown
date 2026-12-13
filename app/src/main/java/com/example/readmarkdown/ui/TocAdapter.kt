package com.example.readmarkdown.ui

import android.util.TypedValue
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.readmarkdown.databinding.ItemTocBinding
import com.example.readmarkdown.reader.Toc
import com.example.readmarkdown.reader.TocItem

/**
 * 目录列表。
 *
 * 缩进按「相对层级」算：以文档里最浅的标题为第 0 层，
 * 这样从 ### 开始的文档不会整列右移。层级越深字号越小一点。
 */
class TocAdapter(
    private val toc: Toc,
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

        holder.binding.tocText.text = item.text.ifBlank { "（无标题）" }
        holder.binding.tocText.setTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            when (depth) {
                0 -> 15f
                1 -> 14f
                else -> 13f
            }
        )
        holder.binding.tocText.setPadding(
            ((20 + depth * 16) * density).toInt(),
            0,
            (20 * density).toInt(),
            0
        )

        holder.itemView.setOnClickListener { onClick(item) }
    }
}
