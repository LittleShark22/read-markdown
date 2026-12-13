package com.example.readmarkdown.data

import org.json.JSONObject

/**
 * 上次读到这里的位置。
 *
 * 只存比例的话，文件被改过（前面加了一段、删了一段）就会漂到别处；
 * 所以同时记一个「标题锚点」：恢复时先看文件有没有变（stamp），
 * 没变就按比例精确还原，变了就按标题 + 节内偏移还原，内容增删都不会跑偏。
 *
 * @param ratio        整篇的滚动比例（0~1），文件没变时的精确值
 * @param anchor       屏幕顶部上方最近的那个标题的文字，空串表示第一个标题之前
 * @param anchorIndex  同名标题里的第几个（0 起），用来区分重复标题
 * @param anchorOffset 在这一节内部的相对位置（0~1）
 * @param stampSize    保存时文件的大小，-1 表示拿不到
 * @param stampModified 保存时文件的修改时间，-1 表示拿不到
 */
data class ReadingPosition(
    val ratio: Double,
    val anchor: String,
    val anchorIndex: Int,
    val anchorOffset: Double,
    val stampSize: Long,
    val stampModified: Long,
    val savedAt: Long
) {

    fun toJson(): JSONObject = JSONObject().apply {
        put(KEY_RATIO, ratio)
        put(KEY_ANCHOR, anchor)
        put(KEY_ANCHOR_INDEX, anchorIndex)
        put(KEY_ANCHOR_OFFSET, anchorOffset)
        put(KEY_STAMP_SIZE, stampSize)
        put(KEY_STAMP_MODIFIED, stampModified)
        put(KEY_SAVED_AT, savedAt)
    }

    /** 文件还是保存时那一份吗？大小和修改时间都对得上才算。 */
    fun matchesStamp(size: Long?, modified: Long?): Boolean =
        size != null && modified != null && size == stampSize && modified == stampModified

    /** 补上文件戳，写入存储前用。 */
    fun withStamp(size: Long?, modified: Long?): ReadingPosition = copy(
        stampSize = size ?: -1,
        stampModified = modified ?: -1,
        savedAt = System.currentTimeMillis()
    )

    companion object {
        private const val KEY_RATIO = "ratio"
        private const val KEY_ANCHOR = "anchor"
        private const val KEY_ANCHOR_INDEX = "anchorIndex"
        private const val KEY_ANCHOR_OFFSET = "anchorOffset"
        private const val KEY_STAMP_SIZE = "stampSize"
        private const val KEY_STAMP_MODIFIED = "stampModified"
        private const val KEY_SAVED_AT = "savedAt"

        fun fromJson(json: JSONObject?): ReadingPosition? {
            if (json == null || json.length() == 0) return null
            return ReadingPosition(
                ratio = json.optDouble(KEY_RATIO, 0.0).coerceIn(0.0, 1.0),
                anchor = json.optString(KEY_ANCHOR),
                anchorIndex = json.optInt(KEY_ANCHOR_INDEX, 0).coerceAtLeast(0),
                anchorOffset = json.optDouble(KEY_ANCHOR_OFFSET, 0.0).coerceIn(0.0, 1.0),
                stampSize = json.optLong(KEY_STAMP_SIZE, -1),
                stampModified = json.optLong(KEY_STAMP_MODIFIED, -1),
                savedAt = json.optLong(KEY_SAVED_AT, 0)
            )
        }

        fun fromJson(raw: String?): ReadingPosition? {
            if (raw.isNullOrEmpty()) return null
            return runCatching { fromJson(JSONObject(raw)) }.getOrNull()
        }
    }
}
