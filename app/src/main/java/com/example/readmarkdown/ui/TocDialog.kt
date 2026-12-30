package com.example.readmarkdown.ui

import android.view.LayoutInflater
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.readmarkdown.R
import com.example.readmarkdown.databinding.DialogTocBinding
import com.example.readmarkdown.reader.Toc
import com.example.readmarkdown.reader.TocItem
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** 工具栏标题：只显示文件名，点击弹出目录。返回标题 TextView 供更新文字。 */
fun installToolbarTitle(
    activity: AppCompatActivity,
    toolbar: Toolbar,
    onTitleClick: () -> Unit
): TextView {
    activity.supportActionBar?.setDisplayShowTitleEnabled(false)
    toolbar.title = null
    toolbar.subtitle = null

    val view = LayoutInflater.from(activity)
        .inflate(R.layout.view_toolbar_title, toolbar, false)
    view.setOnClickListener { onTitleClick() }
    toolbar.addView(
        view,
        Toolbar.LayoutParams(
            Toolbar.LayoutParams.WRAP_CONTENT,
            Toolbar.LayoutParams.MATCH_PARENT
        )
    )
    return view.findViewById(R.id.toolbar_title)
}

/**
 * 弹出目录弹窗：当前章节高亮，点条目后滚到对应锚点。
 *
 * @param currentIndex 读到的段落对应目录里的下标，-1 表示还没有定位到
 */
fun showTocDialog(
    activity: AppCompatActivity,
    toc: Toc,
    currentIndex: Int,
    onSelect: (TocItem) -> Unit
) {
    val dialogBinding = DialogTocBinding.inflate(activity.layoutInflater)
    val dialog = MaterialAlertDialogBuilder(activity)
        .setView(dialogBinding.root)
        .setNegativeButton(R.string.details_close, null)
        .create()

    val layoutManager = LinearLayoutManager(activity)
    dialogBinding.tocList.layoutManager = layoutManager
    dialogBinding.tocList.adapter = TocAdapter(toc, currentIndex) { item ->
        onSelect(item)
        dialog.dismiss()
    }

    // 行高固定 44dp，条目少就贴内容，多了最多占屏幕 60% 再滚动
    val metrics = activity.resources.displayMetrics
    val rowHeight = (44 * metrics.density).toInt()
    val maxHeight = (metrics.heightPixels * 0.6f).toInt()
    dialogBinding.tocList.layoutParams = dialogBinding.tocList.layoutParams.apply {
        height = minOf(rowHeight * toc.items.size, maxHeight)
    }

    dialog.show()

    // 打开时直接停在当前那一节，上面留两行上下文；章节靠后就贴到底部，不强行留白
    if (currentIndex >= 0) {
        val target = (currentIndex - 2).coerceAtLeast(0)
        dialogBinding.tocList.post {
            layoutManager.scrollToPositionWithOffset(target, 0)
        }
    }
}
