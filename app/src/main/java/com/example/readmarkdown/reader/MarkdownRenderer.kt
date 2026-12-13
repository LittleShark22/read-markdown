package com.example.readmarkdown.reader

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * Markdown 渲染器。
 *
 * 渲染工作全部在 WebView 里完成（assets/web/），Kotlin 只负责：
 *   1. 初始化 WebView 设置
 *   2. 把浅色 / 深色选择告诉页面
 *   3. 把 Markdown 文本传给页面的 window.renderMarkdown()
 *   4. 接住页面发来的"复制代码"和引导页按钮的请求
 */
@SuppressLint("SetJavaScriptEnabled")
class MarkdownRenderer(
    context: Context,
    private val webView: WebView,
    private val onOpenFile: () -> Unit = {},
    private val onOpenSample: () -> Unit = {}
) {

    private val appContext = context.applicationContext

    private var pageReady = false
    private var nightMode = true
    private var pendingMarkdown: String? = null
    private var pendingWelcome = false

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
            PageBridge(appContext, onOpenFile, onOpenSample),
            BRIDGE_NAME
        )

        webView.webViewClient = object : WebViewClient() {

            override fun onPageFinished(view: WebView?, url: String?) {
                pageReady = true
                applyTheme()
                pendingMarkdown?.let { markdown ->
                    pendingMarkdown = null
                    evaluate(markdown)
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
        }

        webView.loadUrl(INDEX_PAGE)
    }

    /** 切换深浅色：页面里的颜色全部来自 CSS 变量，改个 data-theme 就行。 */
    fun setNightMode(isNight: Boolean) {
        nightMode = isNight
        applyTheme()
    }

    /** 渲染一段 Markdown。页面还没加载完就先存着，加载完自动补渲染。 */
    fun render(markdown: String) {
        pendingWelcome = false
        if (pageReady) evaluate(markdown) else pendingMarkdown = markdown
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

    private fun evaluate(markdown: String) {
        // JSONObject.quote 负责把文本安全地变成 JS 字符串字面量
        val script = "window.renderMarkdown(${JSONObject.quote(markdown)});"
        webView.evaluateJavascript(script, null)
    }

    /** 暴露给 JS 的接口：复制代码、引导页上的两个按钮 */
    private class PageBridge(
        private val context: Context,
        private val onOpenFile: () -> Unit,
        private val onOpenSample: () -> Unit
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
    }

    private companion object {
        const val INDEX_PAGE = "file:///android_asset/web/index.html"
        const val BRIDGE_NAME = "ReaderBridge"
    }
}
