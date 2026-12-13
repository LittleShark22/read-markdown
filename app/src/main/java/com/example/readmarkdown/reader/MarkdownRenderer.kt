package com.example.readmarkdown.reader

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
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
    private val onPositionRestored: (String, Boolean) -> Unit = { _, _ -> }
) {

    private val appContext = context.applicationContext

    private var pageReady = false
    private var nightMode = true
    private var pendingMarkdown: String? = null
    private var pendingPosition: ReadingPosition? = null
    private var pendingExact = false
    private var pendingWelcome = false
    private var renderStartedAt = 0L

    init {
        webView.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = true          // 必须开，否则读不了 file:///android_asset/
            textZoom = 100
            setSupportZoom(false)
            builtInZoomControls = false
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
                onRestored = onPositionRestored
            ),
            BRIDGE_NAME
        )

        webView.webViewClient = object : WebViewClient() {

            override fun onPageFinished(view: WebView?, url: String?) {
                pageReady = true
                applyTheme()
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
            override fun onRenderProcessGone(
                view: WebView?,
                detail: android.webkit.RenderProcessGoneDetail?
            ): Boolean {
                Log.e(TAG, "渲染进程被系统回收（内存不足），didCrash=${detail?.didCrash()}")
                pageReady = false
                onRendererGone()
                return true
            }
        }

        webView.loadUrl(INDEX_PAGE)
    }

    /** 切换深浅色：页面里的颜色全部来自 CSS 变量，改个 data-theme 就行。 */
    fun setNightMode(isNight: Boolean) {
        nightMode = isNight
        applyTheme()
    }

    /** 渲染一段 Markdown。页面还没加载完就先存着，加载完自动补渲染。 */
    fun render(markdown: String, position: ReadingPosition? = null, exact: Boolean = false) {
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
        if (!pageReady) return
        webView.evaluateJavascript(
            "window.scrollToAnchor(${JSONObject.quote(anchor)});",
            null
        )
    }

    /** 读当前阅读位置。读不到（页面没准备好）就回调 null。 */
    fun currentPosition(onResult: (ReadingPosition?) -> Unit) {
        if (!pageReady) {
            onResult(null)
            return
        }
        webView.evaluateJavascript("JSON.stringify(window.getReadingPosition());") { value ->
            onResult(parsePositionResult(value))
        }
    }

    /** 显示「还没打开文件」的引导页。 */
    fun showWelcome() {
        pendingMarkdown = null
        if (pageReady) {
            webView.evaluateJavascript("window.showWelcome();", null)
        } else {
            pendingWelcome = true
        }
    }

    fun destroy() {
        pendingMarkdown = null
        pendingWelcome = false
        webView.loadUrl("about:blank")
        webView.stopLoading()
        webView.destroy()
    }

    private fun applyTheme() {
        if (!pageReady) return
        val name = if (nightMode) "dark" else "light"
        webView.evaluateJavascript("window.setTheme('$name');", null)
    }

    private fun evaluate(markdown: String, position: ReadingPosition?, exact: Boolean) {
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
        private val onRestored: (String, Boolean) -> Unit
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
    }
}
