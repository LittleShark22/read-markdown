package com.example.readmarkdown

import android.content.res.Configuration
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import com.example.readmarkdown.data.DocumentAccess
import com.example.readmarkdown.data.DocumentResolver
import com.example.readmarkdown.data.FileStamp
import com.example.readmarkdown.data.RecentFile
import com.example.readmarkdown.data.RecentFilesStore
import com.example.readmarkdown.data.ReadingPosition
import com.example.readmarkdown.data.ThemePrefs
import com.example.readmarkdown.data.stampOf
import com.example.readmarkdown.databinding.ActivityMainBinding
import com.example.readmarkdown.reader.MarkdownRenderer
import com.example.readmarkdown.reader.Toc
import com.example.readmarkdown.ui.Dialogs
import com.example.readmarkdown.ui.RecentsController
import com.example.readmarkdown.ui.installToolbarTitle
import com.example.readmarkdown.ui.showTocDialog
import com.google.android.material.snackbar.Snackbar
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var renderer: MarkdownRenderer
    private lateinit var recentStore: RecentFilesStore
    private lateinit var access: DocumentAccess
    private lateinit var resolver: DocumentResolver
    private lateinit var recents: RecentsController

    /** 当前正在看的文件；null 表示看的是内置示例 */
    private var currentUri: String? = null
    private var currentTitle: String? = null

    /** 当前显示的是不是内置示例文档（示例没有文件地址，不能靠 URI 判断） */
    private var currentIsSample = false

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

    /** 单篇文档的体积上限。再大 DOM 会把 WebView 渲染进程撑爆（系统直接杀进程）。 */
    private val maxRenderBytes = 4L * 1024 * 1024

    private val pickDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) loadUri(uri, knownName = null, fromRecent = false)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        toolbarTitle = installToolbarTitle(this, binding.toolbar) { showToc() }

        // 工具栏是浮在 WebView 上面的，布局完成后再把它的高度告诉网页
        binding.toolbar.post {
            if (!isFinishing) renderer.setAppBarHeight(binding.toolbar.height)
        }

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
            },
            onOverlayOpen = { open ->
                // 查看器打开期间把屏幕钉在当前方向上：用户把手机一倒，
                // 系统再转一次会让内容跟着歪，还会重建界面把浮层弄丢。
                // 钉「当前方向」而不是死锁竖屏，是因为手机本来就是横的时候
                // 锁竖屏会立刻重建一次；那种情况直接吃满屏幕宽度就行。
                requestedOrientation = if (!open) {
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                } else if (resources.configuration.orientation ==
                    Configuration.ORIENTATION_LANDSCAPE
                ) {
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                // 全屏看图/看代码时把工具栏收起来，把整块屏幕让出来。
                // 用淡入淡出而不是直接 GONE：网页那层毛玻璃是渐变的，工具栏硬切会显得图标凭空消失。
                fadeToolbarInOut(!open)
            }
        )
        renderer.setNightMode(ThemePrefs.isDark(this))

        recentStore = RecentFilesStore(this)
        access = DocumentAccess(this)
        resolver = DocumentResolver(contentResolver)
        recents = RecentsController(
            activity = this,
            binding = binding,
            store = recentStore,
            access = access,
            isCurrent = { uri -> currentUri == uri },
            onOpen = { file -> openRecent(file) },
            onDetails = { file -> showDetails(file) },
            onRemovedCurrent = { openMostRecentOrWelcome() },
            onShowWelcome = { showWelcome() }
        )
        setUpDrawer()
        recents.setUp()

        // 全屏看图时按返回键，先关浮层；没开浮层才走默认的退出逻辑
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    // 先关全屏看图，再关侧边栏，最后才退出
                    if (renderer.closeChartOverlay()) return
                    if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                        binding.drawerLayout.closeDrawers()
                        return
                    }
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        )

        // 切换深浅色、旋转屏幕会让界面重建，这里把原来正在看的文档接着加载回来；
        // 真正的冷启动则直接打开最近读过的那个文件，没有记录就显示引导页
        val restoredUri = savedInstanceState?.getString(KEY_URI)
        when {
            restoredUri != null -> loadUri(
                Uri.parse(restoredUri),
                knownName = savedInstanceState.getString(KEY_TITLE),
                fromRecent = true,
                countAsOpen = false,
                position = savedInstanceState.getString(KEY_POSITION)?.let { ReadingPosition.fromJson(it) }
            )
            // 示例文档没有 URI，靠这个标记才能在旋转 / 切主题后回到原处
            savedInstanceState?.getBoolean(KEY_SAMPLE) == true -> loadSampleAt(
                savedInstanceState.getString(KEY_POSITION)?.let { ReadingPosition.fromJson(it) }
            )
            else -> openMostRecentOrWelcome()
        }
    }

    override fun onStart() {
        super.onStart()
        recents.refresh()
    }

    override fun onResume() {
        super.onResume()
        // 回到前台再恢复页面里的定时器和渲染，省电、也能让切后台的页面及时冻结
        renderer.resume()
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
        outState.putBoolean(KEY_SAMPLE, currentIsSample)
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

    private fun openRecent(file: RecentFile) {
        loadUri(
            Uri.parse(file.uri),
            knownName = file.name,
            fromRecent = true,
            position = file.position
        )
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
            position = recent.position
        )
    }

    private fun showWelcome() {
        currentUri = null
        currentTitle = null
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
        position: ReadingPosition? = null
    ) {
        // 换成另一篇文件时不会走 onPause，得手动把当前这篇的位置落盘，
        // 否则切回来还是上次退出应用时记下的老位置
        val switching = currentUri != null && currentUri != uri.toString()
        if (switching) {
            flushPosition {
                loadUriBlocking(uri, knownName, fromRecent, countAsOpen, position)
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
                    live?.withStamp(stamp?.sizeBytes, stamp?.modified) ?: position
                )
            }
            return
        }
        loadUriBlocking(uri, knownName, fromRecent, countAsOpen, position)
    }

    private fun loadUriBlocking(
        uri: Uri,
        knownName: String?,
        fromRecent: Boolean,
        countAsOpen: Boolean,
        position: ReadingPosition?
    ) {
        Thread {
            val info = runCatching { resolver.resolve(uri) }.getOrNull()
            val result = runCatching {
                val text = access.readText(uri) ?: throw IOException(uri.toString())
                Document(
                    title = knownName ?: info?.name ?: access.fallbackName(uri),
                    content = access.stripBom(text)
                )
            }

            // 调用方没指定位置时，用这条记录里存过的位置
            val targetPosition = position ?: recentStore.find(uri.toString())?.position

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { document ->
                    // 太大的文档先拦下来：硬渲染会把 WebView 渲染进程撑爆
                    val bytes = info?.sizeBytes
                        // 兜底按真实字节数算：中文一个字三字节，用 length 会低估，上限就形同虚设
                        ?: document.content.toByteArray(Charsets.UTF_8).size.toLong()
                    if (bytes > maxRenderBytes) {
                        Dialogs.showTooLargeDialog(this, document.title, bytes, maxRenderBytes)
                        // 引导页没有当前文档，提示关掉后继续保持引导页
                        if (currentUri == null && currentTitle == null) showWelcome()
                        return@runOnUiThread
                    }
                    currentUri = uri.toString()
                    currentTitle = document.title
                    currentIsSample = false
                    loadedStamp = stampOf(info)
                    updateBar?.dismiss()
                    // 文件自上次保存位置以来没变过，比例才可信；变过就只能靠标题找回去
                    val exact = targetPosition != null && targetPosition.matchesStamp(
                        loadedStamp?.sizeBytes,
                        loadedStamp?.modified
                    )
                    render(document.title, document.content, targetPosition, exact)
                    if (countAsOpen) recents.remember(uri.toString(), document.title)
                    access.takePersistablePermission(uri)
                }.onFailure { error ->
                    if (fromRecent) {
                        Dialogs.showMissingDialog(
                            this,
                            recentStore.find(uri.toString())?.name ?: currentTitle
                        ) { recents.forget(uri) }
                    } else {
                        showError(error)
                    }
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

    // ---------------------------------------------------------------- 目录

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
        // 先问网页「现在读到第几个标题」，再拿这个下标去高亮和定位
        renderer.currentHeadingIndex { index ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    showTocDialog(this, currentToc, index ?: -1) { item ->
                        renderer.scrollToAnchor(item.anchor)
                    }
                }
            }
        }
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
                position = position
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
            val now = stampOf(info) ?: return@Thread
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

    private fun showFileUpdatedBar() {
        if (updateBar?.isShown == true) return
        updateBar = Snackbar
            .make(binding.root, R.string.file_updated, Snackbar.LENGTH_LONG)
            .setAction(R.string.action_refresh) { refreshCurrent() }
        updateBar?.show()
    }

    // ---------------------------------------------------------------- 提示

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
            val readable = access.canOpen(uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Dialogs.showFileDetailsDialog(this, file, info, readable) {
                    recents.forget(uri)
                    Toast.makeText(this, R.string.record_removed, Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private data class Document(val title: String, val content: String)

    /**
     * 工具栏淡出 / 淡入。
     *
     * 用 visibility=GONE 硬切的话，打开全屏时标题和两个图标会「凭空消失」，
     * 和网页那层渐渐变浓的毛玻璃对不上。这里让它和遮罩用同样的时长一起变淡；
     * 淡出结束才设 INVISIBLE，避免一个透明的工具栏继续吃掉顶部的点击。
     */
    /** show = true 淡入工具栏，false 淡出 */
    private fun fadeToolbarInOut(show: Boolean) {
        val toolbar = binding.toolbar
        toolbar.animate().cancel()
        if (show) {
            toolbar.visibility = View.VISIBLE
            toolbar.alpha = 0f
            toolbar.animate()
                .alpha(1f)
                .setDuration(TOOLBAR_FADE_MS)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            toolbar.animate()
                .alpha(0f)
                .setDuration(TOOLBAR_FADE_MS)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    if (!isFinishing && !isDestroyed && toolbar.alpha == 0f) {
                        toolbar.visibility = View.INVISIBLE
                    }
                }
                .start()
        }
    }

    private companion object {
        const val TAG = "MainActivity"
        const val KEY_URI = "state_uri"
        const val KEY_TITLE = "state_title"
        const val KEY_POSITION = "state_position"
        const val KEY_SAMPLE = "state_sample"

        /** 页面回传的恢复结果：上次的锚点在改过的文档里找不到了 */
        const val MODE_TOP_MISS = "top-miss"

        /** 同一次回到前台可能连走几轮 onStart/onResume，元数据检查 1 秒内只做一次 */
        const val STAMP_CHECK_INTERVAL_MS = 1000L

        /** 工具栏淡入淡出时长，跟网页遮罩的 transition 对齐（140ms） */
        const val TOOLBAR_FADE_MS = 140L

        val OPEN_MIME_TYPES = arrayOf("text/*", "application/octet-stream")
    }
}
