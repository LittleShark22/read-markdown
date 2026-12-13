package com.example.readmarkdown.reader

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 目录缩进只取决于「和最浅标题的级差」。
 *
 * 这条规则是用户定的：从 ### 开始的文档，整列不应该右移；
 * 断层级（h2 直接跳到 h4）也不应该凭空多缩进两格。
 */
class TocTest {

    private fun item(level: Int) = TocItem(level = level, text = "t$level", anchor = "h-$level")

    @Test
    fun depth_isRelativeToMinLevel() {
        val toc = Toc(minLevel = 2, items = emptyList())
        assertEquals(0, toc.depthOf(item(2)))
        assertEquals(1, toc.depthOf(item(3)))
        assertEquals(2, toc.depthOf(item(4)))
    }

    @Test
    fun depth_neverNegative() {
        // 文档里出现了比 minLevel 还浅的标题（数据异常时）也只按 0 算
        val toc = Toc(minLevel = 3, items = emptyList())
        assertEquals(0, toc.depthOf(item(1)))
    }

    @Test
    fun depth_isCappedAtFive() {
        val toc = Toc(minLevel = 1, items = emptyList())
        assertEquals(5, toc.depthOf(item(6)))
        assertEquals(5, toc.depthOf(item(99)))
    }

    @Test
    fun emptyTocHasNothing() {
        assertEquals(0, Toc.EMPTY.items.size)
        assertEquals(1, Toc.EMPTY.minLevel)
    }
}
