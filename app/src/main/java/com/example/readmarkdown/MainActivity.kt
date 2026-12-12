package com.example.readmarkdown

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.readmarkdown.databinding.ActivityMainBinding
import io.noties.markwon.Markwon
import java.io.IOException

/**
 * 应用唯一的界面（Activity）。
 *
 * 一个 Activity ≈ 一个"屏幕"。它的生命周期由系统调用：
 *   onCreate   → 界面第一次创建（我们在这里搭 UI）
 *   onDestroy  → 界面被销毁
 * 中间还有 onStart / onResume / onPause / onStop，初学阶段先只记住 onCreate。
 *
 * 这个页面只做两件事：
 *   1. 启动时把 assets/sample.md 渲染出来（assets 是打进 APK 的只读文件区）
 *   2. 点右上角"打开"，用系统文件选择器挑一个 .md 文件渲染
 */
class MainActivity : AppCompatActivity() {

    /**
     * ViewBinding：编译期根据 activity_main.xml 自动生成 ActivityMainBinding，
     * 里面每个带 android:id 的控件都变成一个属性，不用到处 findViewById，
     * 而且 id 写错在编译期就会报错。需要在 app/build.gradle.kts 里开启。
     */
    private lateinit var binding: ActivityMainBinding

    /**
     * Markwon 是"Markdown → Android 富文本(Spannable)"的渲染器。
     * by lazy 表示第一次用到时才创建，避免拖慢启动。
     */
    private val markwon: Markwon by lazy { Markwon.create(this) }

    /**
     * 新版启动"选择文件界面"的方式（替代已废弃的 startActivityForResult）。
     * ActivityResultContracts.OpenDocument 就是系统的文件选择器，
     * 好处是：走系统 SAF 框架，**不需要申请任何存储权限**。
     * 用户选了文件会回调拿到 uri；用户返回不选则 uri 为 null。
     */
    private val pickDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri == null) {
                // 用户按了返回键，什么都没选，直接忽略
                return@registerForActivityResult
            }
            openDocument(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // ① 把 XML 布局"充气"成真正的 View 树，并设为这个 Activity 的内容
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // ② 让工具栏充当系统的 ActionBar（主题里已改成 NoActionBar，否则会出现两条标题栏）
        setSupportActionBar(binding.toolbar)

        // ③ 先渲染一张自带的示例文档，保证空手启动也有内容看
        loadSample()
    }

    /**
     * 渲染工具栏右上角的菜单。菜单项定义在 res/menu/menu_main.xml。
     */
    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    /**
     * 菜单被点击时回调。返回 true 表示"这个事件我处理了"。
     */
    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_open -> {
                // arrayOf(...) 允许用户选的文件类型（MIME type）。
                // "text/*" 覆盖 .md/.txt；不少文件管理器把 .md 识别成 octet-stream，所以再加上它。
                pickDocument.launch(arrayOf("text/*", "application/octet-stream"))
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    /** 读取 APK 内打包的 assets/sample.md 并渲染 */
    private fun loadSample() {
        val markdown = assets.open("sample.md").bufferedReader().use { it.readText() }
        render(getString(R.string.sample_title), stripBom(markdown))
    }

    /**
     * 读取用户选中的文件。
     *
     * ⚠️ 关键知识点：**读文件（磁盘 IO）绝不能放在主线程**，
     * 否则文件一大就会卡住界面甚至 ANR（应用无响应）被系统杀掉。
     * 所以这里开一个后台 Thread 读取，读完再切回主线程更新 UI
     * （Android 的 View 只能在主线程操作）。
     */
    private fun openDocument(uri: Uri) {
        Thread {
            val result = runCatching {
                // content:// 这类 Uri 没有真实路径，必须通过 ContentResolver 打开流
                val text = contentResolver.openInputStream(uri)?.use { input ->
                    input.bufferedReader().use { it.readText() }
                } ?: throw IOException("无法打开该文件")

                // 顺便查出文件名，显示在标题栏副标题上
                val name = queryDisplayName(uri)
                stripBom(text) to name
            }

            // 切回主线程：Toast 和设置文字都必须在主线程
            runOnUiThread {
                result.onSuccess { (text, name) -> render(name, text) }
                    .onFailure { e ->
                        Toast.makeText(
                            this,
                            getString(R.string.read_failed, e.message ?: e::class.java.simpleName),
                            Toast.LENGTH_LONG
                        ).show()
                    }
            }
        }.start()
    }

    /** 通过 ContentResolver 查询文件显示名；查不到就退化为 Uri 末尾片段 */
    private fun queryDisplayName(uri: Uri): String {
        val fallback = uri.lastPathSegment ?: getString(R.string.untitled)
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                }
        }.getOrNull() ?: fallback
    }

    /**
     * 去掉文件开头的 UTF-8 BOM（字节序列 EF BB BF，读成字符串后是 \uFEFF）。
     *
     * 为什么必须处理：Windows 记事本、部分导出工具会给 UTF-8 文件加 BOM。
     * 有 BOM 时文件实际是 "\uFEFF# 标题"，Markdown 解析器看到的第一个字符不是 '#'，
     * 于是这一行不会被识别为标题，而是原样显示成 "# 标题"。
     * 这是很多阅读器"第一个标题乱掉"的真正原因。
     */
    private fun stripBom(raw: String): String = raw.removePrefix("\uFEFF")

    /** 把 Markdown 字符串渲染进 TextView，并更新标题、回到顶部 */
    private fun render(title: String, markdown: String) {
        markwon.setMarkdown(binding.content, markdown)
        binding.toolbar.subtitle = title
        binding.scroll.scrollTo(0, 0)
    }
}
