package com.example.readmarkdown.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 最近打开过的一个文件。
 * 只存地址（content:// URI）和界面要显示的信息，不存文件内容。
 *
 * @param openCount 用本应用打开过多少次
 * @param position  上次读到的位置，没读过时为 null
 */
data class RecentFile(
    val uri: String,
    val name: String,
    val openedAt: Long,
    val openCount: Int,
    val position: ReadingPosition? = null
)

/**
 * 「最近打开」列表的持久化。
 *
 * 用 SharedPreferences 存一段 JSON，文件少、结构简单，不值得为它引入数据库。
 * 地址是 SAF 给的 content:// URI，配合 takePersistableUriPermission 可以长期有效，
 * 所以重启应用之后仍然能直接打开；文件被移动或删除时 URI 会读不出来，由调用方处理。
 */
class RecentFilesStore(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 解析好的一份快照。
     *
     * 列表就 20 条、每次改动都会整份重写，所以干脆常驻内存：
     * 打开一个文件要读四五次列表，没必要每次都重新解析一遍 JSON。
     * 任何写入都会同步替换这里的快照，不会出现内存与磁盘不一致。
     */
    private var cached: List<RecentFile>? = null

    fun all(): List<RecentFile> {
        cached?.let { return it }
        return parse().also { cached = it }
    }

    private fun parse(): List<RecentFile> {
        val raw = prefs.getString(KEY_FILES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val uri = item.optString(KEY_URI).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                RecentFile(
                    uri = uri,
                    name = item.optString(KEY_NAME),
                    openedAt = item.optLong(KEY_TIME),
                    openCount = item.optInt(KEY_COUNT, 1),
                    position = ReadingPosition.fromJson(item.optJSONObject(KEY_POSITION))
                )
            }
        }.getOrDefault(emptyList())
    }

    fun find(uri: String): RecentFile? = all().firstOrNull { it.uri == uri }

    /**
     * 新打开（或重新打开）的文件放到最前面，同一个地址只保留一条，打开次数累加。
     */
    fun add(uri: String, name: String) {
        val existing = all()
        val previous = existing.firstOrNull { it.uri == uri }
        val others = existing.filterNot { it.uri == uri }
        val entry = RecentFile(
            uri = uri,
            name = name.ifBlank { previous?.name.orEmpty() },
            openedAt = System.currentTimeMillis(),
            openCount = (previous?.openCount ?: 0) + 1,
            position = previous?.position
        )
        save((listOf(entry) + others).take(MAX_ITEMS))
    }

    /** 记下某篇文档读到哪了。列表里没有这条记录时什么也不做。 */
    fun setPosition(uri: String, position: ReadingPosition) {
        val current = all()
        if (current.none { it.uri == uri }) return
        save(current.map { if (it.uri == uri) it.copy(position = position) else it })
    }

    fun remove(uri: String) {
        save(all().filterNot { it.uri == uri })
    }

    /** 清空整个列表。 */
    fun clear() {
        cached = emptyList()
        prefs.edit().remove(KEY_FILES).apply()
    }

    private fun save(list: List<RecentFile>) {
        cached = list
        val array = JSONArray()
        list.forEach { file ->
            array.put(
                JSONObject().apply {
                    put(KEY_URI, file.uri)
                    put(KEY_NAME, file.name)
                    put(KEY_TIME, file.openedAt)
                    put(KEY_COUNT, file.openCount)
                    file.position?.let { put(KEY_POSITION, it.toJson()) }
                }
            )
        }
        prefs.edit().putString(KEY_FILES, array.toString()).apply()
    }

    private companion object {
        const val PREFS_NAME = "recent_files"
        const val KEY_FILES = "list"
        const val KEY_URI = "uri"
        const val KEY_NAME = "name"
        const val KEY_TIME = "openedAt"
        const val KEY_COUNT = "openCount"
        const val KEY_POSITION = "position"
        const val MAX_ITEMS = 20
    }
}
