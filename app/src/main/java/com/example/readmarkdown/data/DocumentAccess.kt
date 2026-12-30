package com.example.readmarkdown.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.readmarkdown.R

/** 文件在某一时刻的元数据快照，用来判断它有没有被别的应用改过。 */
data class FileStamp(val sizeBytes: Long?, val modified: Long?)

/** 从 SAF 的元数据生成文件快照；拿不到信息时返回 null。 */
fun stampOf(info: DocumentInfo?): FileStamp? =
    info?.let { FileStamp(it.sizeBytes, it.lastModified) }

/**
 * SAF 层面的文档访问：读文本、申请/释放持久读权限、兜底文件名、去 BOM。
 *
 * Activity 只负责流程编排，不直接碰 ContentResolver 的这些细节。
 */
class DocumentAccess(private val context: Context) {

    private val resolver = context.contentResolver

    /** 读取文档内容。地址是 SAF 给的，读不出来就是文件被移走/删掉了，返回 null 交给调用方。 */
    fun readText(uri: Uri): String? = runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            stream.bufferedReader().use { it.readText() }
        }
    }.getOrNull()

    /** 只确认能不能打开（不读内容），给详情弹窗判断文件是否还可用。 */
    fun canOpen(uri: Uri): Boolean = runCatching {
        resolver.openInputStream(uri)?.use { true } ?: false
    }.getOrDefault(false)

    /** 让 SAF 授予的读权限在重启后依然有效，否则下次从最近列表打开会失败。 */
    fun takePersistablePermission(uri: Uri) {
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun releasePersistablePermission(uri: Uri) {
        runCatching {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** 问不到显示名时的兜底：地址最后一段，实在没有就用「未命名文档」。 */
    fun fallbackName(uri: Uri): String =
        uri.lastPathSegment ?: context.getString(R.string.untitled)

    fun stripBom(raw: String): String = raw.removePrefix("\uFEFF")
}
