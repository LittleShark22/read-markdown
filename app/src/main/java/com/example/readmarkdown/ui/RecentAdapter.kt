package com.example.readmarkdown.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.readmarkdown.R
import com.example.readmarkdown.data.RecentFile
import com.example.readmarkdown.databinding.ItemRecentBinding

/**
 * 侧边栏「最近打开」的列表适配器。
 *
 * @param onItemClick 点条目 → 打开文件
 * @param onDetails   点右侧详情按钮 → 看文件详情
 */
class RecentAdapter(
    private val onItemClick: (RecentFile) -> Unit,
    private val onDetails: (RecentFile) -> Unit
) : RecyclerView.Adapter<RecentAdapter.Holder>() {

    private val items = mutableListOf<RecentFile>()

    fun submit(list: List<RecentFile>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val inflater = LayoutInflater.from(parent.context)
        return Holder(ItemRecentBinding.inflate(inflater, parent, false), onItemClick, onDetails)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    class Holder(
        private val binding: ItemRecentBinding,
        private val onItemClick: (RecentFile) -> Unit,
        private val onDetails: (RecentFile) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(file: RecentFile) {
            val context = binding.root.context
            binding.itemName.text = file.name

            // 只显示到上一层文件夹，超过宽度时中间省略（首尾都留着，方便区分同名文件）
            val parent = Formats.parentDir(file.path)
            binding.itemPath.text = parent
                ?: Formats.sourceLabel(file.uri)?.let { context.getString(it) }
                ?: context.getString(R.string.details_path_unknown_short)
            binding.itemTime.text = Formats.relativeTime(file.openedAt)

            binding.root.setOnClickListener { onItemClick(file) }
            binding.itemDetails.setOnClickListener { onDetails(file) }
            binding.itemDetails.visibility = View.VISIBLE
        }
    }
}
