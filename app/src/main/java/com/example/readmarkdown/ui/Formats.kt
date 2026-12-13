package com.example.readmarkdown.ui

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 界面上反复用到的几种格式化，集中在这里，列表和详情弹窗共用。 */
object Formats {

    /** "/a/b/c.md" → "/a/b/"，也就是「文件所在的文件夹」。 */
    fun parentDir(path: String?): String? {
        if (path.isNullOrEmpty()) return null
        val cut = path.lastIndexOf('/')
        return if (cut > 0) path.substring(0, cut + 1) else path
    }

    /** 今天 → "今天 12:49"，今年更早 → "12-11 09:20"，跨年 → "2025-12-31"。 */
    fun relativeTime(millis: Long): String {
        if (millis <= 0L) return ""
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = millis }
        val pattern = when {
            now.get(Calendar.YEAR) != then.get(Calendar.YEAR) -> "yyyy-MM-dd"
            now.get(Calendar.DAY_OF_YEAR) != then.get(Calendar.DAY_OF_YEAR) -> "MM-dd HH:mm"
            else -> "今天 HH:mm"
        }
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))
    }

    /** 详情弹窗里的完整时间，不省略年份。 */
    fun dateTime(millis: Long): String {
        if (millis <= 0L) return "—"
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(millis))
    }

    /** 208 B / 12.4 KB / 3.1 MB。 */
    fun size(bytes: Long?): String {
        if (bytes == null || bytes < 0) return "—"
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB")
        var value = bytes / 1024.0
        var index = 0
        while (value >= 1024 && index < units.lastIndex) {
            value /= 1024
            index++
        }
        return String.format(Locale.getDefault(), "%.1f %s", value, units[index])
    }
}
