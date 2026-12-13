package com.example.readmarkdown

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.readmarkdown.data.DocumentInfo
import com.example.readmarkdown.data.DocumentResolver
import com.example.readmarkdown.data.RecentFile
import com.example.readmarkdown.data.RecentFilesStore
import com.example.readmarkdown.data.ThemePrefs
import com.example.readmarkdown.databinding.ActivityMainBinding
import com.example.readmarkdown.databinding.DialogFileDetailsBinding
import com.example.readmarkdown.reader.MarkdownRenderer
import com.example.readmarkdown.ui.Formats
import com.example.readmarkdown.ui.RecentAdapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var renderer: MarkdownRenderer
    private lateinit var recentStore: RecentFilesStore
    private lateinit var recentAdapter: RecentAdapter
    private lateinit var resolver: DocumentResolver

    /** 正在后台给老条目补路径，避免重复起线程 */
    private var resolvingPaths = false

    /** 当前正在看的文件；null 表示看的是内置示例 */
    private var currentUri: String? = null
    private var currentTitle: String? = null

    private val pickDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) loadUri(uri, knownName = null, fromRecent = false)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        renderer = MarkdownRenderer(this, binding.webview)
        renderer.setNightMode(ThemePrefs.isDark(this))

        recentStore = RecentFilesStore(this)
        resolver = DocumentResolver(contentResolver)
        setUpDrawer()
        setUpRecentList()
        setUpThemeSwitch()

        // 切换深浅色会让界面重建，这里把原来正在看的文档接着加载回来
        val restoredUri = savedInstanceState?.getString(KEY_URI)
        if (restoredUri != null) {
            loadUri(
                Uri.parse(restoredUri),
                knownName = savedInstanceState.getString(KEY_TITLE),
                fromRecent = true,
                countAsOpen = false
            )
        } else {
            loadSample()
        }
    }

    override fun onStart() {
        super.onStart()
        refreshRecents()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_URI, currentUri)
        outState.putString(KEY_TITLE, currentTitle)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_open) {
            pickDocument.launch(arrayOf("text/*", "application/octet-stream"))
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        renderer.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 侧边栏

    private fun setUpDrawer() {
        val toggle = ActionBarDrawerToggle(
            this,
            binding.drawerLayout,
            binding.toolbar,
            R.string.drawer_open,
            R.string.drawer_close
        )
        binding.drawerLayout.addDrawerListener(toggle)
        toggle.syncState()
    }

    private fun setUpRecentList() {
        recentAdapter = RecentAdapter(
            onItemClick = { file -> openRecent(file) },
            onDetails = { file -> showDetails(file) }
        )
        binding.recentList.layoutManager = LinearLayoutManager(this)
        binding.recentList.adapter = recentAdapter
    }

    private fun refreshRecents() {
        if (!::recentAdapter.isInitialized) return
        val files = recentStore.all()
        recentAdapter.submit(files)
        binding.recentEmpty.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
        backfillPaths(files)
    }

    /**
     * 早先的记录只存了地址。这里在后台把路径补上，补完刷新一次列表。
     * 解析不出来的（第三方 provider）就一直是「位置未知」，不会再反复重试。
     */
    private fun backfillPaths(files: List<RecentFile>) {
        val missing = files.filter { it.path.isNullOrEmpty() }
        if (missing.isEmpty() || resolvingPaths) return

        resolvingPaths = true
        Thread {
            var changed = false
            missing.forEach { file ->
                val path = runCatching { resolver.resolve(Uri.parse(file.uri)).path }.getOrNull()
                if (!path.isNullOrEmpty()) {
                    recentStore.setPath(file.uri, path)
                    changed = true
                }
            }
            runOnUiThread {
                resolvingPaths = false
                if (changed && !isFinishing && !isDestroyed) refreshRecents()
            }
        }.start()
    }

    private fun openRecent(file: RecentFile) {
        binding.drawerLayout.closeDrawer(GravityCompat.START)
        loadUri(Uri.parse(file.uri), knownName = file.name, fromRecent = true)
    }

    private fun setUpThemeSwitch() {
        binding.themeSwitch.isChecked = ThemePrefs.isDark(this)
        binding.themeSwitch.setOnCheckedChangeListener { _, isChecked ->
            // 保存后 AppCompatDelegate 会把 Activity 重建一遍，颜色跟着换掉
            ThemePrefs.setDark(this, isChecked)
        }
        binding.themeRow.setOnClickListener { binding.themeSwitch.toggle() }
    }

    // ---------------------------------------------------------------- 读文件

    private fun loadSample() {
        val markdown = assets.open("sample.md").bufferedReader().use { it.readText() }
        currentUri = null
        currentTitle = getString(R.string.sample_title)
        render(currentTitle!!, markdown)
    }

    /**
     * 读取并渲染一个文件。
     *
     * @param knownName  已知的显示名（来自最近列表），省掉一次查询
     * @param fromRecent 是否从最近列表点进来的——是的话打不开就弹窗询问是否移除
     * @param countAsOpen 是否算作一次「打开」。切主题、旋转屏幕会把当前文档重新加载一遍，
     *                    那种情况不该刷新最近打开时间、也不该累加次数
     */
    private fun loadUri(
        uri: Uri,
        knownName: String?,
        fromRecent: Boolean,
        countAsOpen: Boolean = true
    ) {
        Thread {
            val info = runCatching { resolver.resolve(uri) }.getOrNull()
            val result = runCatching {
                val text = contentResolver.openInputStream(uri)?.use { stream ->
                    stream.bufferedReader().use { it.readText() }
                } ?: throw IOException(uri.toString())
                Document(knownName ?: info?.name ?: fallbackName(uri), stripBom(text), info?.path)
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { document ->
                    currentUri = uri.toString()
                    currentTitle = document.title
                    render(document.title, document.content)
                    if (countAsOpen) rememberRecent(uri, document.title, document.path)
                    takePersistablePermission(uri)
                }.onFailure { error ->
                    if (fromRecent) showMissingDialog(uri) else showError(error)
                }
            }
        }.start()
    }

    private fun render(title: String, markdown: String) {
        binding.toolbar.subtitle = title
        renderer.render(markdown)
    }

    private fun rememberRecent(uri: Uri, name: String, path: String?) {
        recentStore.add(uri.toString(), name, path)
        refreshRecents()
    }

    /** 让 SAF 授予的读权限在重启后依然有效，否则下次从最近列表打开会失败。 */
    private fun takePersistablePermission(uri: Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    /** 问不到显示名时的兜底：地址最后一段，实在没有就用「未命名文档」。 */
    private fun fallbackName(uri: Uri): String =
        uri.lastPathSegment ?: getString(R.string.untitled)

    private fun stripBom(raw: String): String = raw.removePrefix("\uFEFF")

    // ---------------------------------------------------------------- 提示

    /** 最近列表里的文件打不开了：告诉用户，并问要不要把它移出列表。 */
    private fun showMissingDialog(uri: Uri) {
        val name = recentStore.find(uri.toString())?.name ?: currentTitle
        val message = if (name.isNullOrBlank()) {
            getString(R.string.file_missing_gone)
        } else {
            getString(R.string.file_missing_message, name)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.file_missing_title)
            .setMessage(message)
            .setPositiveButton(R.string.remove) { _, _ -> removeRecent(uri) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun removeRecent(uri: Uri) {
        recentStore.remove(uri.toString())
        runCatching {
            contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        // 正在看的正是这个已经打不开的文件：把当前地址清掉，
        // 免得切主题重建界面时又对着同一个死地址读一遍、再弹一次窗
        if (currentUri == uri.toString()) {
            currentUri = null
        }
        refreshRecents()
    }

    private fun showError(error: Throwable) {
        val reason = error.message ?: error::class.java.simpleName
        Toast.makeText(this, getString(R.string.read_failed, reason), Toast.LENGTH_LONG).show()
    }

    // ---------------------------------------------------------------- 文件详情

    /** 详情里的元数据要现查（文件可能已经被改动），所以先到后台问一遍再弹窗。 */
    private fun showDetails(file: RecentFile) {
        val uri = Uri.parse(file.uri)
        Thread {
            val info = runCatching { resolver.resolve(uri) }.getOrNull()
            val readable = runCatching {
                contentResolver.openInputStream(uri)?.use { true } ?: false
            }.getOrDefault(false)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                showDetailsDialog(file, info, readable)
            }
        }.start()
    }

    private fun showDetailsDialog(file: RecentFile, info: DocumentInfo?, readable: Boolean) {
        val dialogBinding = DialogFileDetailsBinding.inflate(layoutInflater)
        val path = info?.path ?: file.path

        dialogBinding.detailName.text = file.name
        dialogBinding.detailPath.text = path ?: getString(R.string.details_path_unknown)
        dialogBinding.detailSize.text = Formats.size(info?.sizeBytes)
        dialogBinding.detailModified.text = Formats.dateTime(info?.lastModified ?: 0L)
        dialogBinding.detailOpened.text = Formats.dateTime(file.openedAt)
        dialogBinding.detailCount.text = getString(R.string.details_count_value, file.openCount)
        dialogBinding.detailStatus.text = getString(
            if (readable) R.string.details_status_ok else R.string.details_status_missing
        )

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.details_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.details_close, null)
        if (path != null) {
            builder.setNeutralButton(R.string.details_copy_path) { _, _ -> copyPath(path) }
        }
        builder.show()
    }

    private fun copyPath(path: String) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.details_path), path))
        Toast.makeText(this, R.string.path_copied, Toast.LENGTH_SHORT).show()
    }

    private data class Document(val title: String, val content: String, val path: String?)

    private companion object {
        const val KEY_URI = "state_uri"
        const val KEY_TITLE = "state_title"
    }
}
