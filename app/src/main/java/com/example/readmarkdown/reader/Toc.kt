package com.example.readmarkdown.reader

/** 目录里的一条：Markdown 标题 + 页面里的锚点 id。 */
data class TocItem(
    val level: Int,
    val text: String,
    val anchor: String
)

/**
 * 一篇文档的目录。
 *
 * @param minLevel 文档里最浅的标题级别。缩进以它为基准，
 *                 这样从 "###" 开始的文档不会整列右移。
 */
data class Toc(
    val minLevel: Int,
    val items: List<TocItem>
) {
    /** 缩进层级（0 表示最浅的一级）。 */
    fun depthOf(item: TocItem): Int = (item.level - minLevel).coerceIn(0, 5)

    companion object {
        val EMPTY = Toc(1, emptyList())
    }
}
