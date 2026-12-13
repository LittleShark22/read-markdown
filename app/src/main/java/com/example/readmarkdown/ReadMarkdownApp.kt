package com.example.readmarkdown

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

class ReadMarkdownApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // 当前阶段只做深色模式，强制固定，不跟随系统
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
    }
}
