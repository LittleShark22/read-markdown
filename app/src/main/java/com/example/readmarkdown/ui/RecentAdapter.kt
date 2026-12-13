package com.example.readmarkdown.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.DiffUtil
import com.example.readmarkdown.R
import com.example.readmarkdown.data.RecentFile
import com.example.readmarkdown.databinding.ItemRecentBinding

/**
 * 侧边栏「最近打开」的列表适配器。
 *
 * @param onItemClick 点条目 → 打开文件
 * @param onDetails   点右侧详情按钮 → 看文件详情
 * @param onLongPress 长按条目 → 删除这条记录
 */
class RecentAdapter(
    private val onItemClick: (RecentFile) -> Unit,
    private val onDetails: (RecentFile) -> Unit,
    private val onLongPress: (RecentFile) -> Unit = {}
) : RecyclerView.Adapter<RecentAdapter.Holder>() {

    private val items = mutableListOf<RecentFile>()

    /**
     * 用 DiffUtil 而不是 notifyDataSetChanged：
     * 侧边栏每次回到前台都会刷新列表，整表重建会让抽屉里的滚动位置和点按状态跳一下。
     */
    fun submit(list: List<RecentFile>) {
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = items.size
            override fun getNewListSize(): Int = list.size

            // 同一个文件可能换了入口（URI 变了但路径没变），所以按"能认出是同一份文件"来比
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean {
                val old = items[oldPos]
                val new = list[newPos]
                return old.uri == new.uri || (old.path != null && old.path == new.path)
            }

            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                items[oldPos] == list[newPos]
        })
        items.clear()
        items.addAll(list)
        diff.dispatchUpdatesTo(this)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val inflater = LayoutInflater.from(parent.context)
        return Holder(
            ItemRecentBinding.inflate(inflater, parent, false),
            onItemClick,
            onDetails,
            onLongPress
        )
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    class Holder(
        private val binding: ItemRecentBinding,
        private val onItemClick: (RecentFile) -> Unit,
        private val onDetails: (RecentFile) -> Unit,
        private val onLongPress: (RecentFile) -> Unit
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
            binding.root.setOnLongClickListener {
                onLongPress(file)
                true
            }
            binding.itemDetails.setOnClickListener { onDetails(file) }
            binding.itemDetails.visibility = View.VISIBLE
        }
    }
}
