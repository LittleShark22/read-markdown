package com.example.readmarkdown.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings

/**
 * 存储权限的开关。
 *
 * 用来把 SAF 给的「文档编号」换算成真实路径：
 * - Android 11（API 30）及以上：需要「所有文件访问」MANAGE_EXTERNAL_STORAGE，
 *   它是个特殊权限，只能跳到系统设置里由用户手动打开；
 * - Android 10 及以下：READ_EXTERNAL_STORAGE 就够，走普通的运行时申请。
 *
 * 这个权限不是读文件的前提（读文件靠 SAF 授权），只是让列表里能显示真实路径。
 */
object StorageAccess {

    /** 是否已经拿到能查 MediaStore 的权限。 */
    fun isGranted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }

    /** 打开申请入口：11+ 跳系统设置，10- 返回 false 交给调用方走运行时申请。 */
    fun openSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val appUri = Uri.parse("package:${context.packageName}")
        val intents = listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, appUri),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        )
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }

    /** 10- 上需要运行时申请的权限名；11+ 返回 null。 */
    fun legacyPermission(): String? =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        } else {
            null
        }
}
