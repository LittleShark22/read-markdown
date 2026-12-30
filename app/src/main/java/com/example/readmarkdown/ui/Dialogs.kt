package com.example.readmarkdown.ui

import androidx.appcompat.app.AppCompatActivity
import com.example.readmarkdown.R
import com.example.readmarkdown.data.DocumentInfo
import com.example.readmarkdown.data.RecentFile
import com.example.readmarkdown.databinding.DialogFileDetailsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** 一组只负责弹窗的函数：文案与按钮回调由调用方给，不碰 Activity 的状态。 */
object Dialogs {

    /** 文件超过渲染上限：说清楚原因。 */
    fun showTooLargeDialog(
        activity: AppCompatActivity,
        title: String,
        bytes: Long,
        maxRenderBytes: Long
    ) {
        val sizeMb = bytes / 1024f / 1024f
        val limitMb = (maxRenderBytes / 1024 / 1024).toInt()
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.file_too_large_title)
            .setMessage(activity.getString(R.string.file_too_large_message, title, sizeMb, limitMb))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** 最近列表里的文件打不开了：告诉用户，并问要不要把它移出列表。 */
    fun showMissingDialog(
        activity: AppCompatActivity,
        name: String?,
        onRemove: () -> Unit
    ) {
        val message = if (name.isNullOrBlank()) {
            activity.getString(R.string.file_missing_gone)
        } else {
            activity.getString(R.string.file_missing_message, name)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.file_missing_title)
            .setMessage(message)
            .setPositiveButton(R.string.remove) { _, _ -> onRemove() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 文件详情：名称、大小、修改时间、打开记录和当前是否可读。 */
    fun showFileDetailsDialog(
        activity: AppCompatActivity,
        file: RecentFile,
        info: DocumentInfo?,
        readable: Boolean,
        onRemoveRecord: () -> Unit
    ) {
        val dialogBinding = DialogFileDetailsBinding.inflate(activity.layoutInflater)

        dialogBinding.detailName.text = file.name
        dialogBinding.detailSize.text = Formats.size(info?.sizeBytes)
        dialogBinding.detailModified.text = Formats.dateTime(info?.lastModified ?: 0L)
        dialogBinding.detailOpened.text = Formats.dateTime(file.openedAt)
        dialogBinding.detailCount.text = activity.getString(R.string.details_count_value, file.openCount)
        dialogBinding.detailStatus.text = activity.getString(
            if (readable) R.string.details_status_ok else R.string.details_status_missing
        )

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.details_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.details_close, null)
            .setNegativeButton(R.string.details_remove_record) { _, _ -> onRemoveRecord() }
            .show()
    }

    /** 清空最近打开记录前的确认。 */
    fun confirmClearRecents(activity: AppCompatActivity, onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.clear_recents_title)
            .setMessage(R.string.clear_recents_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clear) { _, _ -> onConfirm() }
            .show()
    }

    /** 长按最近条目：确认之后把这条记录删掉（文件本身不动）。 */
    fun confirmForgetRecent(
        activity: AppCompatActivity,
        file: RecentFile,
        onConfirm: () -> Unit
    ) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.forget_recent_title)
            .setMessage(activity.getString(R.string.forget_recent_message, file.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.details_remove_record) { _, _ -> onConfirm() }
            .show()
    }
}
