package com.example.readmarkdown.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.readmarkdown.data.RecentFile
import com.example.readmarkdown.databinding.ItemRecentBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 侧边栏「最近打开」的列表适配器。 */
class RecentAdapter(
    private val onItemClick: (RecentFile) -> Unit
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
        return Holder(ItemRecentBinding.inflate(inflater, parent, false), onItemClick)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    class Holder(
        private val binding: ItemRecentBinding,
        private val onItemClick: (RecentFile) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(file: RecentFile) {
            binding.itemName.text = file.name
            binding.itemTime.text = formatTime(file.openedAt)
            binding.root.setOnClickListener { onItemClick(file) }
        }
    }

    companion object {
        /** 今天打开的只显示时刻，更早的显示日期。 */
        fun formatTime(millis: Long): String {
            if (millis <= 0L) return ""
            val now = Calendar.getInstance()
            val then = Calendar.getInstance().apply { timeInMillis = millis }
            val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
                now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
            val pattern = if (sameDay) "今天 HH:mm" else "yyyy-MM-dd HH:mm"
            return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))
        }
    }
}
