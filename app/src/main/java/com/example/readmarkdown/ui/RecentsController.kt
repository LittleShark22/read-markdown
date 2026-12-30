package com.example.readmarkdown.ui

import android.net.Uri
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.readmarkdown.R
import com.example.readmarkdown.data.DocumentAccess
import com.example.readmarkdown.data.RecentFile
import com.example.readmarkdown.data.RecentFilesStore
import com.example.readmarkdown.data.ThemePrefs
import com.example.readmarkdown.databinding.ActivityMainBinding

/**
 * 侧边栏里的最近打开列表与主题开关。
 *
 * 列表内容来自 [RecentFilesStore]；打开文件、查看详情、删除后该显示什么
 * 由调用方通过回调决定，这里只负责界面状态与存储/权限的收尾。
 */
class RecentsController(
    private val activity: AppCompatActivity,
    private val binding: ActivityMainBinding,
    private val store: RecentFilesStore,
    private val access: DocumentAccess,
    private val isCurrent: (String) -> Boolean,
    private val onOpen: (RecentFile) -> Unit,
    private val onDetails: (RecentFile) -> Unit,
    private val onRemovedCurrent: () -> Unit,
    private val onShowWelcome: () -> Unit
) {

    private val adapter = RecentAdapter(
        onItemClick = { file ->
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            onOpen(file)
        },
        onDetails = { file -> onDetails(file) },
        onLongPress = { file -> confirmForget(file) }
    )

    /** 绑定列表、清空按钮与主题开关。 */
    fun setUp() {
        binding.recentList.layoutManager = LinearLayoutManager(activity)
        // 行高固定，列表更新时不用反复测量
        binding.recentList.setHasFixedSize(true)
        binding.recentList.adapter = adapter
        binding.clearRow.setOnClickListener {
            Dialogs.confirmClearRecents(activity) { clearAll() }
        }
        setUpThemeSwitch()
    }

    /** 把最新的记录刷到列表，并切换空状态提示。 */
    fun refresh() {
        val files = store.all()
        adapter.submit(files)
        binding.recentEmpty.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
        binding.clearRow.visibility = if (files.isEmpty()) View.GONE else View.VISIBLE
    }

    /** 记下一次打开（刷新时间、累加次数）并刷新列表。 */
    fun remember(uri: String, name: String) {
        store.add(uri, name)
        refresh()
    }

    /**
     * 删掉一条最近记录，界面跟着记录的状态走：
     *
     * - 删的是正在看的那篇 → 交给调用方打开次新的那条（没有就回引导页）
     * - 删完最后一条 → 通知调用方回到引导页，免得面板空了、页面还停在旧文档上
     * - 其它情况 → 只动列表，正在读的内容不动
     */
    fun forget(uri: Uri) {
        val wasCurrent = isCurrent(uri.toString())
        store.remove(uri.toString())
        refresh()
        access.releasePersistablePermission(uri)
        when {
            wasCurrent -> {
                binding.drawerLayout.closeDrawer(GravityCompat.START)
                onRemovedCurrent()
            }

            store.all().isEmpty() -> {
                binding.drawerLayout.closeDrawer(GravityCompat.START)
                onShowWelcome()
            }
        }
    }

    private fun confirmForget(file: RecentFile) {
        Dialogs.confirmForgetRecent(activity, file) {
            forget(Uri.parse(file.uri))
            Toast.makeText(activity, R.string.record_removed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun clearAll() {
        // 列表清空之后主界面也要回到引导页，所以当前这篇同样不再需要读权限
        store.all().forEach { file -> access.releasePersistablePermission(Uri.parse(file.uri)) }
        store.clear()
        refresh()
        onShowWelcome()
        binding.drawerLayout.closeDrawer(GravityCompat.START)
        Toast.makeText(activity, R.string.recents_cleared, Toast.LENGTH_SHORT).show()
    }

    private fun setUpThemeSwitch() {
        binding.themeSwitch.isChecked = ThemePrefs.isDark(activity)
        binding.themeSwitch.setOnCheckedChangeListener { _, isChecked ->
            // 保存后 AppCompatDelegate 会把 Activity 重建一遍，颜色跟着换掉
            ThemePrefs.setDark(activity, isChecked)
        }
        binding.themeRow.setOnClickListener { binding.themeSwitch.toggle() }
    }
}
