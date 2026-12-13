package com.example.readmarkdown

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.GravityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.readmarkdown.data.DocumentInfo
import com.example.readmarkdown.data.DocumentResolver
import com.example.readmarkdown.data.RecentFile
import com.example.readmarkdown.data.RecentFilesStore
import com.example.readmarkdown.data.ReadingPosition
import com.example.readmarkdown.data.StorageAccess
import com.example.readmarkdown.data.ThemePrefs
import com.example.readmarkdown.databinding.ActivityMainBinding
import com.example.readmarkdown.databinding.DialogFileDetailsBinding
import com.example.readmarkdown.databinding.DialogTocBinding
import com.example.readmarkdown.reader.MarkdownRenderer
import com.example.readmarkdown.reader.Toc
import com.example.readmarkdown.ui.Formats
import com.example.readmarkdown.ui.RecentAdapter
import com.example.readmarkdown.ui.TocAdapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import java.io.File
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var renderer: MarkdownRenderer
    private lateinit var recentStore: RecentFilesStore
    private lateinit var recentAdapter: RecentAdapter
    private lateinit var resolver: DocumentResolver

    /** 正在后台给老条目补路径，避免重复起线程 */
    private var resolvingPaths = false

    /** 上次看到的路径权限状态，用来判断用户是不是刚从系统设置里开启回来 */
    private var hadPathPermission = false

    /** 当前正在看的文件；null 表示看的是内置示例 */
    private var currentUri: String? = null
    private var currentTitle: String? = null

    /** 当前显示的是不是内置示例文档（示例没有文件地址，不能靠 URI 判断） */
    private var currentIsSample = false

    /** 当前文档的真实路径（拿得到时），URI 失效后用它兜底读取 */
    private var currentPath: String? = null

    /** 当前文档的目录，以及"目录是否已经算好"（渲染是异步的） */
    private var currentToc: Toc = Toc.EMPTY
    private var tocReady = false

    /** 加载时文件的元数据，用来判断文件在这期间有没有被别的应用改过 */
    private var loadedStamp: FileStamp? = null

    /** 上次查文件元数据的时间（uptime），用于节流 */
    private var lastStampCheckAt = 0L

    /** 当前文档最新的阅读位置（滚动停下 1 秒由页面报上来，只在内存里） */
    private var lastPosition: ReadingPosition? = null

    /** 「文件已更新」提示，避免同一次加载重复弹 */
    private var updateBar: Snackbar? = null

    private lateinit var toolbarTitle: TextView

    private data class FileStamp(val sizeBytes: Long?, val modified: Long?)

    /** 单篇文档的体积上限。再大 DOM 会把 WebView 渲染进程撑爆（系统直接杀进程）。 */
    private val maxRenderBytes = 4L * 1024 * 1024

    private val pickDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) loadUri(uri, knownName = null, fromRecent = false)
        }

    /** Android 10 及以下申请 READ_EXTERNAL_STORAGE 用 */
    private val legacyPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                recentStore.clearPaths()
                refreshRecents()
            }
            updatePermRow()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        setUpToolbarTitle()

        renderer = MarkdownRenderer(
            context = this,
            webView = binding.webview,
            onOpenFile = { pickDocument.launch(OPEN_MIME_TYPES) },
            onOpenSample = { loadSample() },
            onToc = { toc ->
                currentToc = toc
                tocReady = true
            },
            onRendererGone = {
                // 渲染进程已经被系统回收，这个 WebView 不能再用了，只能退出当前文档
                Toast.makeText(this, R.string.render_gone, Toast.LENGTH_LONG).show()
                finish()
            },
            onPosition = { position ->
                // 只放内存，等 onPause 再落盘，避免每滚动一次就写一次 SharedPreferences
                lastPosition = position
            },
            onPositionRestored = { mode, hadPosition ->
                Log.d(TAG, "阅读位置恢复：$mode（有记录=$hadPosition）")
                // 上次的位置对不上了（文件被改得太多），已经回到顶部，这里明说一句
                if (mode == MODE_TOP_MISS && hadPosition) {
                    Toast.makeText(this, R.string.position_reset, Toast.LENGTH_SHORT).show()
                }
            }
        )
        renderer.setNightMode(ThemePrefs.isDark(this))

        recentStore = RecentFilesStore(this)
        resolver = DocumentResolver(contentResolver)
        setUpDrawer()
        setUpRecentList()
        setUpThemeSwitch()
        setUpPermRow()
        binding.clearRow.setOnClickListener { confirmClearRecents() }

        // 切换深浅色、旋转屏幕会让界面重建，这里把原来正在看的文档接着加载回来；
        // 真正的冷启动则直接打开最近读过的那个文件，没有记录就显示引导页
        val restoredUri = savedInstanceState?.getString(KEY_URI)
        if (restoredUri != null) {
            loadUri(
                Uri.parse(restoredUri),
                knownName = savedInstanceState.getString(KEY_TITLE),
                fromRecent = true,
                countAsOpen = false,
                position = savedInstanceState.getString(KEY_POSITION)?.let { ReadingPosition.fromJson(it) }
            )
        } else {
            openMostRecentOrWelcome()
        }
    }

    override fun onStart() {
        super.onStart()
        refreshRecents()
    }

    override fun onResume() {
        super.onResume()
        // 回到前台再恢复页面里的定时器和渲染，省电、也能让切后台的页面及时冻结
        renderer.resume()
        // 用户可能刚从系统设置里打开「所有文件访问」回来
        onPathPermissionMaybeChanged()
        // 文件可能在别的应用里被改过：只在元数据变了的时候提示
        checkForExternalChange()
    }

    override fun onPause() {
        super.onPause()
        // 离开界面前把位置记下来。滚动过程中的位置只在内存里，这里才落盘
        persistPosition()
    }

    override fun onStop() {
        // 放到 onStop 才冻结页面：onPause 里还要读一次位置，暂停太早回调可能回不来
        renderer.pause()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_URI, currentUri)
        outState.putString(KEY_TITLE, currentTitle)
        outState.putString(KEY_POSITION, stampedPosition()?.toJson()?.toString())
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    /** 引导页没有文档，刷新按钮就先藏起来。 */
    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_refresh)?.isVisible = !(currentUri == null && currentTitle == null)
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_refresh) {
            refreshCurrent()
            return true
        }
        if (item.itemId == R.id.action_open) {
            pickDocument.launch(OPEN_MIME_TYPES)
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
            onDetails = { file -> showDetails(file) },
            onLongPress = { file -> confirmForgetRecent(file) }
        )
        binding.recentList.layoutManager = LinearLayoutManager(this)
        // 行高固定，列表更新时不用反复测量
        binding.recentList.setHasFixedSize(true)
        binding.recentList.adapter = recentAdapter
    }

    private fun refreshRecents() {
        if (!::recentAdapter.isInitialized) return
        val files = recentStore.all()
        recentAdapter.submit(files)
        binding.recentEmpty.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
        binding.clearRow.visibility = if (files.isEmpty()) View.GONE else View.VISIBLE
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
        loadUri(
            Uri.parse(file.uri),
            knownName = file.name,
            fromRecent = true,
            position = file.position,
            knownPath = file.path
        )
    }

    private fun setUpThemeSwitch() {
        binding.themeSwitch.isChecked = ThemePrefs.isDark(this)
        binding.themeSwitch.setOnCheckedChangeListener { _, isChecked ->
            // 保存后 AppCompatDelegate 会把 Activity 重建一遍，颜色跟着换掉
            ThemePrefs.setDark(this, isChecked)
        }
        binding.themeRow.setOnClickListener { binding.themeSwitch.toggle() }
    }

    // ---------------------------------------------------------------- 真实路径权限

    private fun setUpPermRow() {
        hadPathPermission = StorageAccess.isGranted(this)
        updatePermRow()
        binding.permRow.setOnClickListener { requestPathPermission() }
    }

    private fun updatePermRow() {
        val granted = StorageAccess.isGranted(this)
        binding.permState.text = getString(if (granted) R.string.perm_path_on else R.string.perm_path_off)
        binding.permState.setTextColor(
            ContextCompat.getColor(
                this,
                if (granted) R.color.code_green else R.color.reader_text_secondary
            )
        )
    }

    /** 用户从系统设置回来时，如果刚把权限打开，就把已有记录里的路径重新解析一遍。 */
    private fun onPathPermissionMaybeChanged() {
        val granted = StorageAccess.isGranted(this)
        updatePermRow()
        if (granted && !hadPathPermission) {
            recentStore.clearPaths()
            refreshRecents()
        }
        hadPathPermission = granted
    }

    private fun requestPathPermission() {
        if (StorageAccess.isGranted(this)) {
            Toast.makeText(this, R.string.perm_granted, Toast.LENGTH_SHORT).show()
            return
        }
        val legacy = StorageAccess.legacyPermission()
        if (legacy != null) {
            // Android 10 及以下：普通运行时权限
            legacyPermission.launch(legacy)
            return
        }
        if (StorageAccess.openSettings(this)) {
            Toast.makeText(this, R.string.perm_opened_settings, Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, R.string.perm_hint_later, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 打开的文件如果拿不到路径，且权限还没给，就问一次要不要去开。
     * 只问一次，避免每次打开下载的文件都弹窗。
     */
    private fun maybeAskForPathPermission(path: String?) {
        if (!path.isNullOrEmpty() || StorageAccess.isGranted(this)) return
        if (ThemePrefs.hasAskedPathPermission(this)) return
        ThemePrefs.markAskedPathPermission(this)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.perm_hint_title)
            .setMessage(R.string.perm_hint_message)
            .setPositiveButton(R.string.perm_hint_go) { _, _ -> requestPathPermission() }
            .setNegativeButton(R.string.perm_hint_later, null)
            .show()
    }

    private fun confirmClearRecents() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.clear_recents_title)
            .setMessage(R.string.clear_recents_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clear) { _, _ -> clearRecents() }
            .show()
    }

    // ---------------------------------------------------------------- 读文件

    /** 冷启动：接着读上次那个文件；一条记录都没有就显示引导页。 */
    private fun openMostRecentOrWelcome() {
        val recent = recentStore.all().firstOrNull()
        if (recent == null) {
            showWelcome()
            return
        }
        // 冷启动打开它不算「又读了一次」，不刷新时间和次数
        loadUri(
            Uri.parse(recent.uri),
            knownName = recent.name,
            fromRecent = true,
            countAsOpen = false,
            position = recent.position,
            knownPath = recent.path
        )
    }

    private fun showWelcome() {
        currentUri = null
        currentTitle = null
        currentPath = null
        currentIsSample = false
        currentToc = Toc.EMPTY
        tocReady = false
        loadedStamp = null
        lastPosition = null
        updateBar?.dismiss()
        toolbarTitle.text = getString(R.string.app_name)
        renderer.showWelcome()
        invalidateOptionsMenu()
    }

    private fun loadSample(keepScroll: Boolean = false) {
        if (keepScroll) {
            renderer.currentPosition { position -> loadSampleAt(position) }
            return
        }
        // 从一篇文件跳到示例文档，同样要先把文件的阅读位置落盘
        flushPosition { loadSampleAt(null) }
    }

    private fun loadSampleAt(position: ReadingPosition?) {
        val markdown = assets.open("sample.md").bufferedReader().use { it.readText() }
        currentUri = null
        currentTitle = getString(R.string.sample_title)
        currentIsSample = true
        loadedStamp = null
        // 示例文档内容固定，按比例还原就够了
        render(currentTitle!!, markdown, position, exact = position != null)
    }

    /**
     * 读取并渲染一个文件。
     *
     * @param knownName  已知的显示名（来自最近列表），省掉一次查询
     * @param fromRecent 是否从最近列表点进来的——是的话打不开就弹窗询问是否移除
     * @param countAsOpen 是否算作一次「打开」。切主题、旋转屏幕会把当前文档重新加载一遍，
     *                    那种情况不该刷新最近打开时间、也不该累加次数
     * @param position    要恢复到的阅读位置；文件自那以后没变过就按比例精确还原，
     *                    变过就按标题找回去
     */
    private fun loadUri(
        uri: Uri,
        knownName: String?,
        fromRecent: Boolean,
        countAsOpen: Boolean = true,
        position: ReadingPosition? = null,
        knownPath: String? = null
    ) {
        // 换成另一篇文件时不会走 onPause，得手动把当前这篇的位置落盘，
        // 否则切回来还是上次退出应用时记下的老位置
        val switching = currentUri != null && currentUri != uri.toString()
        if (switching) {
            flushPosition {
                loadUriBlocking(uri, knownName, fromRecent, countAsOpen, position, knownPath)
            }
            return
        }
        // 点的就是正在看的这篇：当成「重新加载」，接着当前的位置看，别跳回上次存的老位置
        if (countAsOpen && currentUri == uri.toString()) {
            val stamp = loadedStamp
            renderer.currentPosition { live ->
                loadUriBlocking(
                    uri,
                    knownName,
                    fromRecent,
                    countAsOpen,
                    live?.withStamp(stamp?.sizeBytes, stamp?.modified) ?: position,
                    knownPath
                )
            }
            return
        }
        loadUriBlocking(uri, knownName, fromRecent, countAsOpen, position, knownPath)
    }

    private fun loadUriBlocking(
        uri: Uri,
        knownName: String?,
        fromRecent: Boolean,
        countAsOpen: Boolean,
        position: ReadingPosition?,
        knownPath: String?
    ) {
        Thread {
            val info = runCatching { resolver.resolve(uri) }.getOrNull()
            val result = runCatching {
                val text = readDocument(uri, info?.path ?: knownPath ?: currentPath)
                    ?: throw IOException(uri.toString())
                Document(
                    title = knownName ?: info?.name ?: fallbackName(uri),
                    content = stripBom(text),
                    path = info?.path ?: knownPath
                )
            }

            // 调用方没指定位置时，按 URI、再按真实路径找这条记录里存过的位置。
            // 同一个文件可能从下载、文档、媒体库等不同入口打开，位置要共用一份
            val targetPosition = position ?: result.getOrNull()?.let { document ->
                recentStore.find(uri.toString())?.position
                    ?: document.path?.let { path ->
                        recentStore.all().firstOrNull { it.path == path }?.position
                    }
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { document ->
                    // 太大的文档先拦下来：硬渲染会把 WebView 渲染进程撑爆
                    val bytes = info?.sizeBytes
                        ?: document.path?.let { runCatching { File(it).length() }.getOrNull() }
                        // 兜底按真实字节数算：中文一个字三字节，用 length 会低估，上限就形同虚设
                        ?: document.content.toByteArray(Charsets.UTF_8).size.toLong()
                    if (bytes > maxRenderBytes) {
                        showTooLargeDialog(document.title, bytes)
                        return@runOnUiThread
                    }
                    currentUri = uri.toString()
                    currentTitle = document.title
                    currentPath = document.path
                    currentIsSample = false
                    loadedStamp = stampOf(info, document.path)
                    updateBar?.dismiss()
                    // 文件自上次保存位置以来没变过，比例才可信；变过就只能靠标题找回去
                    val exact = targetPosition != null && targetPosition.matchesStamp(
                        loadedStamp?.sizeBytes,
                        loadedStamp?.modified
                    )
                    render(document.title, document.content, targetPosition, exact)
                    if (countAsOpen) rememberRecent(uri, document.title, document.path)
                    takePersistablePermission(uri)
                    maybeAskForPathPermission(document.path)
                }.onFailure { error ->
                    if (fromRecent) showMissingDialog(uri) else showError(error)
                }
            }
        }.start()
    }

    /** 渲染并更新工具栏标题；目录由渲染器异步回填。 */
    private fun render(
        title: String,
        markdown: String,
        position: ReadingPosition? = null,
        exact: Boolean = false
    ) {
        currentToc = Toc.EMPTY
        tocReady = false
        lastPosition = position
        toolbarTitle.text = title
        renderer.render(markdown, position, exact)
        invalidateOptionsMenu()
    }

    /** 内存里的位置补上当前文件的 stamp，这样下次打开才知道文件有没有变过 */
    private fun stampedPosition(): ReadingPosition? =
        lastPosition?.withStamp(loadedStamp?.sizeBytes, loadedStamp?.modified)

    /** 把当前阅读位置写进最近列表（只在退出界面时调用，避免频繁写盘） */
    private fun persistPosition() {
        persistPositionFor(currentUri, loadedStamp, lastPosition)
    }

    /** 把指定文档的阅读位置落盘；位置补上当时的文件 stamp，下次打开才知道文件变没变 */
    private fun persistPositionFor(
        uri: String?,
        stamp: FileStamp?,
        position: ReadingPosition?
    ) {
        if (uri == null || position == null) return
        recentStore.setPosition(uri, position.withStamp(stamp?.sizeBytes, stamp?.modified))
    }

    /**
     * 离开当前文档之前，先向页面要一次实时位置并落盘，再继续后续动作。
     * 滚动时的位置只在内存里（JS 停下 1 秒才上报一次），不主动问的话，
     * 「滚动完立刻点另一个文件」这一下就会丢掉最后一段位置。
     */
    private fun flushPosition(onDone: () -> Unit) {
        val uri = currentUri
        val stamp = loadedStamp
        val fallback = lastPosition
        if (uri == null || fallback == null) {
            onDone()
            return
        }
        renderer.currentPosition { live ->
            persistPositionFor(uri, stamp, live ?: fallback)
            onDone()
        }
    }

    /**
     * 读取文档内容：先走 SAF。
     * 文件被别的程序整体替换后，原来拿到的 document uri 会失效（系统里就没有这个文档了），
     * 这时如果知道真实路径、并且有「所有文件访问」权限，就直读文件兜底。
     */
    private fun readDocument(uri: Uri, path: String?): String? {
        runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                return stream.bufferedReader().use { it.readText() }
            }
        }
        if (path != null && StorageAccess.isGranted(this)) {
            Log.w(TAG, "URI 已失效，改用路径直读：$path")
            return runCatching { File(path).readText() }.getOrNull()
        }
        return null
    }

    // ---------------------------------------------------------------- 目录

    /** 工具栏标题：只显示文件名，点击弹出目录。 */
    private fun setUpToolbarTitle() {
        supportActionBar?.setDisplayShowTitleEnabled(false)
        binding.toolbar.title = null
        binding.toolbar.subtitle = null

        val view = LayoutInflater.from(this)
            .inflate(R.layout.view_toolbar_title, binding.toolbar, false)
        view.setOnClickListener { showToc() }
        binding.toolbar.addView(
            view,
            Toolbar.LayoutParams(
                Toolbar.LayoutParams.WRAP_CONTENT,
                Toolbar.LayoutParams.MATCH_PARENT
            )
        )
        toolbarTitle = view.findViewById(R.id.toolbar_title)
    }

    private fun showToc() {
        // 引导页没有文档，标题只是占位
        if (currentUri == null && currentTitle == null) return
        if (!tocReady) {
            Toast.makeText(this, R.string.toc_not_ready, Toast.LENGTH_SHORT).show()
            return
        }
        if (currentToc.items.isEmpty()) {
            Toast.makeText(this, R.string.toc_empty, Toast.LENGTH_SHORT).show()
            return
        }
        showTocDialog()
    }

    private fun showTocDialog() {
        val dialogBinding = DialogTocBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .setNegativeButton(R.string.details_close, null)
            .create()

        dialogBinding.tocList.layoutManager = LinearLayoutManager(this)
        dialogBinding.tocList.adapter = TocAdapter(currentToc) { item ->
            renderer.scrollToAnchor(item.anchor)
            dialog.dismiss()
        }

        // 行高固定 44dp，条目少就贴内容，多了最多占屏幕 60% 再滚动
        val metrics = resources.displayMetrics
        val rowHeight = (44 * metrics.density).toInt()
        val maxHeight = (metrics.heightPixels * 0.6f).toInt()
        dialogBinding.tocList.layoutParams = dialogBinding.tocList.layoutParams.apply {
            height = minOf(rowHeight * currentToc.items.size, maxHeight)
        }

        dialog.show()
    }

    // ---------------------------------------------------------------- 刷新

    /** 重新读一遍当前文档，尽量停在原来的阅读位置。 */
    private fun refreshCurrent() {
        val uri = currentUri
        if (uri == null) {
            if (currentIsSample) loadSample(keepScroll = true)
            return
        }
        renderer.currentPosition { live ->
            // 位置是照当前显示的内容算的，补上它的 stamp；文件若已经被改过，
            // exact 会自动变成 false，改走标题锚点还原
            val position = (live ?: lastPosition)
                ?.withStamp(loadedStamp?.sizeBytes, loadedStamp?.modified)
            loadUri(
                Uri.parse(uri),
                knownName = currentTitle,
                // 刷新失败不代表文件没了（可能只是暂时读不到），所以不要走"移除记录"那套提示
                fromRecent = false,
                countAsOpen = false,
                position = position,
                knownPath = currentPath
            )
        }
    }

    /** 回到前台时看一眼文件有没有被改过（只读元数据，开销很小）。 */
    private fun checkForExternalChange() {
        val uri = currentUri ?: return
        val stamp = loadedStamp ?: return
        // 刚打开文档时会连着走 onStart/onResume，几次检查都是同一个时间点，1 秒内不重复查
        val now = SystemClock.uptimeMillis()
        if (now - lastStampCheckAt < STAMP_CHECK_INTERVAL_MS) return
        lastStampCheckAt = now
        Thread {
            val info = runCatching { resolver.resolve(Uri.parse(uri)) }.getOrNull()
            // URI 失效（文件被外部程序整体替换过）时，退化成直接看文件本身
            val now = stampOf(info, currentPath) ?: return@Thread
            val changed = now.modified != stamp.modified ||
                (now.sizeBytes != null && stamp.sizeBytes != null && now.sizeBytes != stamp.sizeBytes)
            if (changed) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    showFileUpdatedBar()
                }
            }
        }.start()
    }

    /** 拿到文件的时间戳/大小：优先用 SAF 的元数据，拿不到就 stat 真实路径。 */
    private fun stampOf(info: DocumentInfo?, path: String?): FileStamp? {
        if (info != null) return FileStamp(info.sizeBytes, info.lastModified)
        val file = path?.let { File(it) } ?: return null
        return if (file.canRead()) FileStamp(file.length(), file.lastModified()) else null
    }

    private fun showFileUpdatedBar() {
        if (updateBar?.isShown == true) return
        updateBar = Snackbar
            .make(binding.root, R.string.file_updated, Snackbar.LENGTH_LONG)
            .setAction(R.string.action_refresh) { refreshCurrent() }
        updateBar?.show()
    }

    /** 文件超过渲染上限：说清楚原因，不打开、也不记入最近列表。 */
    private fun showTooLargeDialog(title: String, bytes: Long) {
        val sizeMb = bytes / 1024f / 1024f
        val limitMb = (maxRenderBytes / 1024 / 1024).toInt()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.file_too_large_title)
            .setMessage(getString(R.string.file_too_large_message, title, sizeMb, limitMb))
            .setPositiveButton(android.R.string.ok, null)
            .show()
        if (currentUri == null && currentTitle == null) showWelcome()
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
            .setPositiveButton(R.string.remove) { _, _ -> removeMissingRecent(uri) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * 删掉一条最近记录，界面跟着记录的状态走：
     *
     * - 删的是正在看的那篇 → 打开次新的那条（没有就回引导页）
     * - 删完最后一条 → 页面回到引导页，免得面板空了、页面还停在旧文档上
     * - 其它情况 → 只动列表，正在读的内容不动
     */
    private fun forgetRecent(uri: Uri) {
        val wasCurrent = currentUri == uri.toString()
        recentStore.remove(uri.toString())
        refreshRecents()
        releasePersistablePermission(uri)
        when {
            wasCurrent -> {
                binding.drawerLayout.closeDrawers()
                openMostRecentOrWelcome()
            }

            recentStore.all().isEmpty() -> {
                binding.drawerLayout.closeDrawers()
                showWelcome()
            }
        }
    }

    /** 文件已经打不开：删记录，界面按 [forgetRecent] 的规则调整。 */
    private fun removeMissingRecent(uri: Uri) = forgetRecent(uri)

    /** 长按最近条目：确认之后把这条记录删掉（文件本身不动）。 */
    private fun confirmForgetRecent(file: RecentFile) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.forget_recent_title)
            .setMessage(getString(R.string.forget_recent_message, file.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.details_remove_record) { _, _ ->
                forgetRecent(Uri.parse(file.uri))
                Toast.makeText(this, R.string.record_removed, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun clearRecents() {
        // 列表清空之后主界面也要回到引导页，所以当前这篇同样不再需要读权限
        recentStore.all().forEach { file -> releasePersistablePermission(Uri.parse(file.uri)) }
        recentStore.clear()
        refreshRecents()
        showWelcome()
        binding.drawerLayout.closeDrawers()
        Toast.makeText(this, R.string.recents_cleared, Toast.LENGTH_SHORT).show()
    }

    private fun releasePersistablePermission(uri: Uri) {
        runCatching {
            contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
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
        val uri = Uri.parse(file.uri)
        val path = info?.path ?: file.path

        dialogBinding.detailName.text = file.name
        dialogBinding.detailPath.text = path
            ?: Formats.sourceLabel(file.uri)?.let { getString(R.string.details_path_from_source, getString(it)) }
            ?: getString(R.string.details_path_unknown)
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
            .setNegativeButton(R.string.details_remove_record) { _, _ ->
                forgetRecent(uri)
                Toast.makeText(this, R.string.record_removed, Toast.LENGTH_SHORT).show()
            }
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
        const val TAG = "MainActivity"
        const val KEY_URI = "state_uri"
        const val KEY_TITLE = "state_title"
        const val KEY_POSITION = "state_position"

        /** 页面回传的恢复结果：上次的锚点在改过的文档里找不到了 */
        const val MODE_TOP_MISS = "top-miss"

        /** 同一次回到前台可能连走几轮 onStart/onResume，元数据检查 1 秒内只做一次 */
        const val STAMP_CHECK_INTERVAL_MS = 1000L

        val OPEN_MIME_TYPES = arrayOf("text/*", "application/octet-stream")
    }
}
