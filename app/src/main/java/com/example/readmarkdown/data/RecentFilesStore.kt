package com.example.readmarkdown.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 最近打开过的一个文件。只存地址（content:// URI）和显示名，不存文件内容。 */
data class RecentFile(
    val uri: String,
    val name: String,
    val openedAt: Long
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

    fun all(): List<RecentFile> {
        val raw = prefs.getString(KEY_FILES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val uri = item.optString(KEY_URI).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                RecentFile(
                    uri = uri,
                    name = item.optString(KEY_NAME),
                    openedAt = item.optLong(KEY_TIME)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun find(uri: String): RecentFile? = all().firstOrNull { it.uri == uri }

    /** 新打开（或重新打开）的文件放到最前面，同名地址只保留一条。 */
    fun add(uri: String, name: String) {
        val others = all().filterNot { it.uri == uri }
        val entry = RecentFile(uri, name, System.currentTimeMillis())
        save((listOf(entry) + others).take(MAX_ITEMS))
    }

    fun remove(uri: String) {
        save(all().filterNot { it.uri == uri })
    }

    private fun save(list: List<RecentFile>) {
        val array = JSONArray()
        list.forEach { file ->
            array.put(
                JSONObject().apply {
                    put(KEY_URI, file.uri)
                    put(KEY_NAME, file.name)
                    put(KEY_TIME, file.openedAt)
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
        const val MAX_ITEMS = 20
    }
}
