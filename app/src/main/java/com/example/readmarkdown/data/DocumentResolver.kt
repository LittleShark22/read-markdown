package com.example.readmarkdown.data

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log

/** 从 SAF 的 content:// 地址里能问出来的文件信息。path / size / lastModified 都可能拿不到。 */
data class DocumentInfo(
    val name: String?,
    val path: String?,
    val sizeBytes: Long?,
    val lastModified: Long?
)

/**
 * 把 content:// 地址翻译成「人看得懂的文件信息」。
 *
 * SAF 只承诺给我们一个文档 ID，并不承诺给真实路径，所以这里按 provider 分情况推：
 * - 外部存储：`primary:Download/x.md` → `/storage/emulated/0/Download/x.md`（SD 卡是 `1A2B-3C4D:...`）
 * - 下载：新版本给 `raw:/storage/...`，老版本给纯数字主键，得回头查 MediaStore
 * - 媒体库：`image:1234` 这类，按类型查对应集合取 `_data`
 *
 * 别的 provider（网盘、第三方文件管理器）一律返回 null，界面显示「位置未知」。
 */
class DocumentResolver(private val resolver: ContentResolver) {

    fun resolve(uri: Uri): DocumentInfo {
        var name: String? = null
        var size: Long? = null
        var modified: Long? = null

        runCatching {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    .takeIf { it >= 0 }?.let { name = cursor.getString(it) }
                cursor.getColumnIndex(OpenableColumns.SIZE)
                    .takeIf { it >= 0 && !cursor.isNull(it) }?.let { size = cursor.getLong(it) }
                cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    .takeIf { it >= 0 && !cursor.isNull(it) }?.let { modified = cursor.getLong(it) }
            }
        }

        return DocumentInfo(name, pathOf(uri), size, modified)
    }

    private fun pathOf(uri: Uri): String? {
        val authority = uri.authority ?: return null
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        return when (authority) {
            AUTHORITY_EXTERNAL_STORAGE -> externalStoragePath(docId)
            AUTHORITY_DOWNLOADS -> downloadPath(docId)
            AUTHORITY_MEDIA -> mediaPath(docId)
            else -> null
        }
    }

    private fun externalStoragePath(docId: String): String? {
        val parts = docId.split(':', limit = 2)
        if (parts.size != 2) return null
        val root = if (parts[0] == "primary") primaryVolume() else "/storage/${parts[0]}"
        return if (parts[1].isEmpty()) root else "$root/${parts[1]}"
    }

    private fun downloadPath(docId: String): String? = when {
        docId.startsWith("raw:") -> docId.removePrefix("raw:")
        docId.startsWith("msf:") ->
            queryDataColumn(MediaStore.Files.getContentUri("external"), docId.removePrefix("msf:"))
        docId.toLongOrNull() != null -> queryDownloads(docId)
        else -> null
    }

    private fun mediaPath(docId: String): String? {
        val parts = docId.split(':', limit = 2)
        if (parts.size != 2) return null
        return when (parts[0]) {
            "image" -> queryDataColumn(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, parts[1])
            "video" -> queryDataColumn(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, parts[1])
            "audio" -> queryDataColumn(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, parts[1])
            "downloads" -> queryDownloads(parts[1])
            // 非媒体文件（.md 之类）会被媒体库当作普通文档，编号落在 Files 集合里
            "document" -> queryDataColumn(MediaStore.Files.getContentUri("external"), parts[1])
            else -> null
        }
    }

    /**
     * 按主键查下载集合的路径。
     *
     * `MediaStore.Downloads` 是 API 29 才有的类，minSdk 24 的机器上直接引用会
     * NoClassDefFoundError，所以老系统统一退回用途更广的 Files 集合。
     */
    private fun queryDownloads(id: String): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryDataColumn(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
        } else {
            queryDataColumn(MediaStore.Files.getContentUri("external"), id)
        }

    /** MediaStore 的 `_data` 就是绝对路径。虽然被标记为废弃，但这里是唯一能问到的来源。 */
    @Suppress("DEPRECATION")
    private fun queryDataColumn(collection: Uri, id: String): String? = runCatching {
        resolver.query(collection, arrayOf(MediaStore.MediaColumns.DATA), "_id=?", arrayOf(id), null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) {
                    // 查询本身没报错，但一行都看不到：没有存储权限时 MediaStore 只返回本应用的文件
                    Log.d(TAG, "MediaStore 查不到 _id=$id（无存储权限，看不到其它 App 创建的文件）")
                    return@use null
                }
                cursor.getString(0)
            }
    }.getOrElse { error ->
        // 没有存储权限时这里会抛 SecurityException，调用方按「查不到路径」处理
        Log.d(TAG, "查询 _data 失败: $collection _id=$id (${error.javaClass.simpleName})")
        null
    }

    @Suppress("DEPRECATION")
    private fun primaryVolume(): String = Environment.getExternalStorageDirectory().absolutePath

    private companion object {
        const val TAG = "DocumentResolver"
        const val AUTHORITY_EXTERNAL_STORAGE = "com.android.externalstorage.documents"
        const val AUTHORITY_DOWNLOADS = "com.android.providers.downloads.documents"
        const val AUTHORITY_MEDIA = "com.android.providers.media.documents"
    }
}
