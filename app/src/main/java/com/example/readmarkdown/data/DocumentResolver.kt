package com.example.readmarkdown.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns

/** 从 SAF 的 content:// 地址里能问出来的文件信息。size / lastModified 都可能拿不到。 */
data class DocumentInfo(
    val name: String?,
    val sizeBytes: Long?,
    val lastModified: Long?
)

/**
 * 问 SAF 要文件的基本信息：显示名、大小、修改时间。
 *
 * 只做一件事，不猜真实路径 —— Android 的 SAF 本来就不保证给路径，
 * 分区存储之后（Android 11+）其它应用创建的文件连 MediaStore 都查不到，
 * 所以界面上不再显示路径，这里也就不再尝试解析了。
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

        return DocumentInfo(name, size, modified)
    }
}
