package com.example.readmarkdown

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.example.readmarkdown.data.ThemePrefs

class ReadMarkdownApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // 在界面创建之前定好用浅色还是深色，避免启动时闪一下
        AppCompatDelegate.setDefaultNightMode(ThemePrefs.nightMode(this))
    }
}
