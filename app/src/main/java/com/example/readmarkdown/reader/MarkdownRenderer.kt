package com.example.readmarkdown.reader

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import com.example.readmarkdown.data.ReadingPosition
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Markdown 渲染器。
 *
 * 渲染工作全部在 WebView 里完成（assets/web/），Kotlin 只负责：
 *   1. 初始化 WebView 设置
 *   2. 把浅色 / 深色选择告诉页面
 *   3. 把 Markdown 文本传给页面的 window.renderMarkdown()
 *   4. 接住页面发来的"复制代码"、引导页按钮、阅读位置上报
 */
@SuppressLint("SetJavaScriptEnabled")
class MarkdownRenderer(
    context: Context,
    private val webView: WebView,
    private val onOpenFile: () -> Unit = {},
    private val onOpenSample: () -> Unit = {},
    /** 页面渲染完、标题收集好之后回调（引导页会回调一个空目录）。 */
    private val onToc: (Toc) -> Unit = {},
    /** WebView 渲染进程被系统回收（通常是文档太大）时回调，避免整个应用跟着崩。 */
    private val onRendererGone: () -> Unit = {},
    /** 滚动停下 1 秒后上报的最新阅读位置（只进内存，落盘由外部决定）。 */
    private val onPosition: (ReadingPosition) -> Unit = {},
    /** 渲染后恢复位置的结果：mode = exact / anchor / ratio / top。 */
    private val onPositionRestored: (String, Boolean) -> Unit = { _, _ -> },
    /** 全屏查看器开合（图表 / 代码共用），打开时要锁竖屏。 */
    private val onOverlayOpen: (Boolean) -> Unit = {}
) {

    private val appContext = context.applicationContext

    private var pageReady = false

    /** WebView 已经销毁：之后任何 evaluateJavascript 都不能再发（会抛异常甚至崩进程）。 */
    private var destroyed = false

    /** 主页面加载失败，已经换成错误页：这时页面里没有渲染器，别再往里塞 Markdown。 */
    private var loadFailed = false

    private var nightMode = true
    /** 工具栏高度（CSS px），网页用它给正文留白 */
    private var appBarCssPx = 0
    private var pendingMarkdown: String? = null
    private var pendingPosition: ReadingPosition? = null
    private var pendingExact = false
    private var pendingWelcome = false
    private var renderStartedAt = 0L

    /** 全屏看图浮层的开合状态，返回键要据此决定是关浮层还是退出应用。 */
    private var chartOverlayOpen = false

    init {
        webView.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = true          // 必须开，否则读不了 file:///android_asset/
            // 跟随系统字号：WebView 默认固定 100%，读长文的人往往把系统字号调大了
            textZoom = systemTextZoom()
            // 允许双指缩放（页面里已经禁用了双击放大，缩放只影响查看，不改版面）
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }

        webView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        webView.isVerticalScrollBarEnabled = false
        webView.overScrollMode = WebView.OVER_SCROLL_NEVER

        // 页面里的按钮通过 ReaderBridge 回调 Kotlin
        webView.addJavascriptInterface(
            PageBridge(
                context = appContext,
                onOpenFile = onOpenFile,
                onOpenSample = onOpenSample,
                onToc = ::handleToc,
                onPosition = onPosition,
                onRestored = onPositionRestored,
                onOverlay = {
                    chartOverlayOpen = it
                    onOverlayOpen(it)
                }
            ),
            BRIDGE_NAME
        )

        webView.webViewClient = object : WebViewClient() {

            override fun onPageFinished(view: WebView?, url: String?) {
                // 销毁时最后的 about:blank 也会走到这里，不能再往页面里塞东西
                if (destroyed || loadFailed) return
                pageReady = true
                applyTheme()
                applyAppBarHeight()
                pendingMarkdown?.let { markdown ->
                    val position = pendingPosition
                    val exact = pendingExact
                    pendingMarkdown = null
                    pendingPosition = null
                    evaluate(markdown, position, exact)
                }
                if (pendingWelcome) {
                    pendingWelcome = false
                    webView.evaluateJavascript("window.showWelcome();", null)
                }
            }

            // 文档里的普通链接交给系统浏览器，不让 WebView 自己跳走
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri: Uri = request?.url ?: return false
                return when (uri.scheme) {
                    "http", "https", "mailto", "tel" -> {
                        runCatching { view?.context?.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        true
                    }
                    // 页面自身的 file:// 跳转（锚点）放行
                    "file" -> false
                    else -> true
                }
            }

            // 渲染进程被系统杀掉（内存不足）：返回 true 表示"我处理了"，应用不会跟着退出
            // 回调和 didCrash() 都是 API 26 才有的，老系统不会调到，注解声明即可
            @RequiresApi(Build.VERSION_CODES.O)
            override fun onRenderProcessGone(
                view: WebView?,
                detail: android.webkit.RenderProcessGoneDetail?
            ): Boolean {
                Log.e(TAG, "渲染进程被系统回收（内存不足），didCrash=${detail?.didCrash()}")
                pageReady = false
                onRendererGone()
                return true
            }

            // 连本地页面都没加载出来（asset 损坏、WebView 数据被清等）：给一页能看懂的提示
            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (destroyed || request?.isForMainFrame != true) return
                Log.e(TAG, "页面加载失败 code=${error?.errorCode} desc=${error?.description}")
                pageReady = false
                loadFailed = true
                view?.loadDataWithBaseURL(null, ERROR_PAGE, "text/html", "utf-8", null)
            }
        }

        webView.loadUrl(INDEX_PAGE)
    }

    /** 切换深浅色：页面里的颜色全部来自 CSS 变量，改个 data-theme 就行。 */
    fun setNightMode(isNight: Boolean) {
        nightMode = isNight
        applyTheme()
    }

    /**
     * 系统字号 → WebView 的文字缩放百分比。
     *
     * 1.0 是系统默认字号，对应 100%；限制在 85%~200% 之间，
     * 太小看不清、太大一屏放不下几个字，两个极端都没意义。
     */
    private fun systemTextZoom(): Int {
        val scale = appContext.resources.configuration.fontScale
        return (scale * 100).toInt().coerceIn(85, 200)
    }

    /**
     * 应用退到后台时冻结页面。
     *
     * 页面里只有阅读用的静态内容，没必要在后台继续跑定时器和动画；
     * pauseTimers 是进程级的，本应用只有一个 WebView，不会误伤别人。
     */
    fun pause() {
        if (destroyed) return
        webView.onPause()
        webView.pauseTimers()
    }

    /** 回到前台：恢复页面里的定时器。 */
    fun resume() {
        if (destroyed) return
        webView.resumeTimers()
        webView.onResume()
    }

    /** 渲染一段 Markdown。页面还没加载完就先存着，加载完自动补渲染。 */
    fun render(markdown: String, position: ReadingPosition? = null, exact: Boolean = false) {
        if (destroyed) return
        pendingWelcome = false
        if (pageReady) {
            evaluate(markdown, position, exact)
        } else {
            pendingMarkdown = markdown
            pendingPosition = position
            pendingExact = exact
        }
    }

    /** 滚动到某个标题（目录点击）。 */
    fun scrollToAnchor(anchor: String) {
        if (destroyed || !pageReady) return
        webView.evaluateJavascript(
            "window.scrollToAnchor(${JSONObject.quote(anchor)});",
            null
        )
    }

    /** 读当前阅读位置。读不到（页面没准备好）就回调 null。 */
    fun currentPosition(onResult: (ReadingPosition?) -> Unit) {
        if (destroyed || !pageReady) {
            onResult(null)
            return
        }
        webView.evaluateJavascript("JSON.stringify(window.getReadingPosition());") { value ->
            onResult(parsePositionResult(value))
        }
    }

    /**
     * 当前读到哪个标题：返回目录里的下标（对应 headingEls 的顺序），
     * 还没到第一个标题或页面没准备好时回调 null。
     *
     * 判断规则和保存阅读位置完全一致（app.js 的 currentHeadingIndex），
     * 目录里的高亮和「上次读到哪」不会指向不同的标题。
     */
    fun currentHeadingIndex(onResult: (Int?) -> Unit) {
        if (destroyed || !pageReady) {
            onResult(null)
            return
        }
        webView.evaluateJavascript(
            "window.getCurrentHeadingIndex ? window.getCurrentHeadingIndex() : -1;"
        ) { value ->
            onResult(value?.trim()?.toIntOrNull()?.takeIf { it >= 0 })
        }
    }

    /** 显示「还没打开文件」的引导页。 */
    fun showWelcome() {
        if (destroyed) return
        pendingMarkdown = null
        chartOverlayOpen = false
        if (pageReady) {
            webView.evaluateJavascript("window.showWelcome();", null)
        } else {
            pendingWelcome = true
        }
    }

    /** 全屏看图浮层是不是开着。 */
    fun isChartOverlayOpen(): Boolean = chartOverlayOpen

    /**
     * 关掉全屏看图浮层。
     * 返回 true 表示确实关了一个，调用方（返回键）就不要再把 Activity 关掉。
     */
    fun closeChartOverlay(): Boolean {
        if (destroyed || !pageReady || !chartOverlayOpen) return false
        chartOverlayOpen = false
        webView.evaluateJavascript("window.closeChartOverlay();", null)
        return true
    }

    fun destroy() {
        destroyed = true
        pageReady = false
        pendingMarkdown = null
        pendingWelcome = false
        chartOverlayOpen = false
        runCatching { webView.loadUrl("about:blank") }
        webView.stopLoading()
        webView.destroy()
    }

    private fun applyTheme() {
        if (destroyed || !pageReady) return
        val name = if (nightMode) "dark" else "light"
        webView.evaluateJavascript("window.setTheme('$name');", null)
    }

    /**
     * 把工具栏的高度告诉网页。
     *
     * 工具栏是浮在 WebView 上面的（见 activity_main.xml），全屏查看时把它藏起来
     * 不会改变 WebView 的尺寸，网页就不会重排；代价是正文得自己让出这块高度，
     * 所以这里传过去，页面用 CSS 变量 --app-bar 处理。
     */
    fun setAppBarHeight(px: Int) {
        if (destroyed) return
        val density = webView.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        appBarCssPx = Math.round(px / density)
        applyAppBarHeight()
    }

    private fun applyAppBarHeight() {
        if (destroyed || !pageReady) return
        webView.evaluateJavascript("window.setAppBarHeight($appBarCssPx);", null)
    }

    private fun evaluate(markdown: String, position: ReadingPosition?, exact: Boolean) {
        if (destroyed) return
        // JSONObject.quote 负责把文本安全地变成 JS 字符串字面量
        val positionJson = position?.let { JSONObject.quote(it.toJson().toString()) } ?: "null"
        renderStartedAt = SystemClock.uptimeMillis()
        val script =
            "window.renderMarkdown(${JSONObject.quote(markdown)}, $positionJson, $exact);"
        webView.evaluateJavascript(script, null)
    }

    /** evaluateJavascript 返回的是 JSON 编码过的字符串（带引号、内部转义），先解一层 */
    private fun parsePositionResult(raw: String?): ReadingPosition? {
        if (raw.isNullOrBlank() || raw == "null") return null
        val json = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return null
        return ReadingPosition.fromJson(json)
    }

    /** 目录回来 = 解析、消毒、排版都做完了，顺手记一下耗时。 */
    private fun handleToc(toc: Toc) {
        if (renderStartedAt > 0) {
            Log.d(
                TAG,
                "渲染完成：${SystemClock.uptimeMillis() - renderStartedAt} ms，标题 ${toc.items.size} 个"
            )
            renderStartedAt = 0
        }
        onToc(toc)
    }

    /** 暴露给 JS 的接口：复制代码、引导页上的两个按钮、目录 */
    private class PageBridge(
        private val context: Context,
        private val onOpenFile: () -> Unit,
        private val onOpenSample: () -> Unit,
        private val onToc: (Toc) -> Unit,
        private val onPosition: (ReadingPosition) -> Unit,
        private val onRestored: (String, Boolean) -> Unit,
        private val onOverlay: (Boolean) -> Unit
    ) {

        private val mainHandler = Handler(Looper.getMainLooper())

        @JavascriptInterface
        fun copy(text: String) {
            val clip = ClipData.newPlainText("code", text)
            mainHandler.post {
                val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                manager.setPrimaryClip(clip)
            }
        }

        @JavascriptInterface
        fun requestOpenFile() {
            mainHandler.post { onOpenFile() }
        }

        @JavascriptInterface
        fun openSample() {
            mainHandler.post { onOpenSample() }
        }

        /** 渲染完的目录：{"minLevel":2,"items":[...],"tocCost":12,"totalCost":180} */
        @JavascriptInterface
        fun onToc(json: String) {
            val toc = runCatching { parseToc(json) }.getOrNull() ?: Toc.EMPTY
            // 页面自己的耗时仅供参考：tocCost = 收集标题，totalCost = 解析+消毒+排版+标题
            val root = runCatching { JSONObject(json) }.getOrNull()
            if (root != null) {
                Log.d(
                    TAG,
                    "页面耗时：总计 ${root.optInt("totalCost")} ms，其中收集目录 ${root.optInt("tocCost")} ms"
                )
            }
            mainHandler.post { onToc(toc) }
        }

        /** 滚动停下后上报的位置：{"ratio":0.31,"anchor":"...","anchorIndex":0,...} */
        @JavascriptInterface
        fun onPositionChange(json: String) {
            val position = ReadingPosition.fromJson(json) ?: return
            mainHandler.post { onPosition(position) }
        }

        /** 渲染后恢复位置的结果，mode = exact / anchor / ratio / top */
        @JavascriptInterface
        fun onPositionRestored(mode: String, hadPosition: Boolean) {
            mainHandler.post { onRestored(mode, hadPosition) }
        }

        /** 全屏看图浮层开合：true 打开、false 关闭。 */
        @JavascriptInterface
        fun onOverlayOpen(open: Boolean) {
            mainHandler.post { onOverlay(open) }
        }

        private fun parseToc(json: String): Toc {
            val root = JSONObject(json)
            val array: JSONArray = root.optJSONArray("items") ?: JSONArray()
            val items = ArrayList<TocItem>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val anchor = item.optString("anchor")
                if (anchor.isEmpty()) continue
                items += TocItem(
                    level = item.optInt("level", 1),
                    text = item.optString("text"),
                    anchor = anchor
                )
            }
            return Toc(minLevel = root.optInt("minLevel", 1), items = items)
        }
    }

    private companion object {
        const val TAG = "MarkdownRenderer"
        const val INDEX_PAGE = "file:///android_asset/web/index.html"
        const val BRIDGE_NAME = "ReaderBridge"

        /** 页面本身加载失败时的兜底页：深/浅色跟随系统，只说清楚发生了什么。 */
        val ERROR_PAGE = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
              html { color-scheme: light dark; }
              body {
                margin: 0; padding: 32px 24px;
                font-family: system-ui, -apple-system, "Noto Sans CJK SC", sans-serif;
                color: #1B1C1F; background: #FFFFFF;
                line-height: 1.7;
              }
              h1 { font-size: 20px; margin: 0 0 12px; }
              p { margin: 0 0 8px; color: #6B7280; font-size: 14px; }
              @media (prefers-color-scheme: dark) {
                body { color: #E6E6E6; background: #1B1C1F; }
                p { color: #A8ABB2; }
              }
            </style></head>
            <body>
              <h1>页面没能加载出来</h1>
              <p>渲染界面没有初始化成功，关掉应用重新打开即可。</p>
              <p>如果反复出现，可能是系统里 WebView 的数据被清理了。</p>
            </body></html>
        """.trimIndent()
    }
}
