package com.example.readmarkdown

import com.example.readmarkdown.ui.Formats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 列表和详情弹窗里那些格式化的小工具。
 *
 * 这些方法在界面里到处用，但都是纯函数，值得单独盯住：
 * 之前「位置未知」和「已完/成」这类显示问题，都是从这里出去的。
 */
class FormatsTest {

    @Test
    fun parentDir_keepsTrailingSlash() {
        assertEquals("/storage/emulated/0/Download/", Formats.parentDir("/storage/emulated/0/Download/a.md"))
        assertEquals("/a/", Formats.parentDir("/a/b.md"))
    }

    @Test
    fun parentDir_handlesMissingPath() {
        assertNull(Formats.parentDir(null))
        assertNull(Formats.parentDir(""))
        // 没有斜杠的路径原样返回，总比显示空字符串强
        assertEquals("a.md", Formats.parentDir("a.md"))
    }

    @Test
    fun size_usesReadableUnits() {
        assertEquals("—", Formats.size(null))
        assertEquals("—", Formats.size(-1))
        assertEquals("0 B", Formats.size(0))
        assertEquals("512 B", Formats.size(512))
        assertEquals("1.0 KB", Formats.size(1024))
        assertEquals("1.5 KB", Formats.size(1536))
        assertEquals("1.0 MB", Formats.size(1024L * 1024))
        assertEquals("1.0 GB", Formats.size(1024L * 1024 * 1024))
    }

    @Test
    fun relativeTime_emptyForMissingValue() {
        assertEquals("", Formats.relativeTime(0))
        assertEquals("", Formats.relativeTime(-5))
    }

    @Test
    fun dateTime_emptyForMissingValue() {
        assertEquals("—", Formats.dateTime(0))
    }

    @Test
    fun relativeTime_todayShowsTimeOnly() {
        val now = System.currentTimeMillis()
        assertEquals(true, Formats.relativeTime(now).startsWith("今天"))
    }
}
