package com.example.readmarkdown.data

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * 深色 / 浅色模式的偏好。
 *
 * 只有一个开关，存在 SharedPreferences 里；改完之后交给 AppCompatDelegate，
 * 系统会自己重建界面，颜色资源（values / values-night）随之切换。
 */
object ThemePrefs {

    private const val PREFS_NAME = "settings"
    private const val KEY_DARK = "dark_mode"
    private const val KEY_ASKED_PATH_PERMISSION = "asked_path_permission"

    /** 默认深色：第一次装上就是这个观感 */
    fun isDark(context: Context): Boolean = prefs(context).getBoolean(KEY_DARK, true)

    fun nightMode(context: Context): Int =
        if (isDark(context)) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO

    fun setDark(context: Context, dark: Boolean) {
        prefs(context).edit().putBoolean(KEY_DARK, dark).apply()
        AppCompatDelegate.setDefaultNightMode(
            if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
    }

    /** 路径权限的提示只弹一次，弹过就记住。 */
    fun hasAskedPathPermission(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ASKED_PATH_PERMISSION, false)

    fun markAskedPathPermission(context: Context) {
        prefs(context).edit().putBoolean(KEY_ASKED_PATH_PERMISSION, true).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
