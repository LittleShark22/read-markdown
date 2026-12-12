// 【Kotlin 语法】package：声明本文件属于哪个包，必须和目录结构一致：
//   java/com/example/readmarkdown/MainActivity.kt  →  package com.example.readmarkdown
package com.example.readmarkdown

// 【Kotlin 语法】import：引入用到的其它类，相当于 C 的 #include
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
 * 应用唯一的界面。
 *
 * Android 没有 main() 方法。真正的入口在系统框架里，它创建这个类的对象之后，
 * 会调用下面的 onCreate()。
 *
 * 本文件按「什么时候执行」分成三段，从上到下就是阅读顺序：
 *   一、启动流程 —— 界面创建时，系统自动调用
 *   二、菜单流程 —— 系统回调：要显示菜单时 / 用户点了菜单项时
 *   三、打开文件 —— 用户选完文件之后
 *
 * 这三段不是顺序执行的：一 是启动时跑一遍；二、三 是你操作时才触发。
 */

// 【Kotlin 语法】class 定义类；":" 后面是父类，"()" 表示调用父类的构造函数
class MainActivity : AppCompatActivity() {

    // ===================== 用到的成员 =====================
    //
    // activity_main.xml 里每个 android:id 都对应这里的一个字段（XML → 代码的桥）：
    //     @+id/toolbar  →  binding.toolbar
    //     @+id/scroll   →  binding.scroll
    //     @+id/content  →  binding.content
    //     最外层无 id  →  binding.root
    //
    // 【Kotlin 语法】lateinit var：先声明、稍后再赋值（必须写明类型）
    //              var = 可变；val = 只读（类似 Java 的 final）
    private lateinit var binding: ActivityMainBinding

    // Markdown 渲染器
    // 【Kotlin 语法】by lazy { }：第一次被用到时才执行大括号里的代码，之后一直复用
    private val markwon: Markwon by lazy { Markwon.create(this) }

    // 系统文件选择器：用户选完文件后，会执行大括号里的代码
    // 【Kotlin 语法】尾随 lambda：当最后一个参数是函数时，可以把它写到大括号外面
    // 【Kotlin 语法】Uri? 末尾的 ? 表示这个参数可能为 null
    private val pickDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) openDocument(uri)
        }

    // ====================================================================
    // 一、启动流程（界面创建时，系统自动调用）
    //     执行顺序：onCreate → loadSample → stripBom → render
    // ====================================================================

    // 【Kotlin 语法】override：重写父类的方法，系统会回调它
    // 【Kotlin 语法】savedInstanceState: Bundle? —— 参数名: 类型，? 表示可为空
    override fun onCreate(savedInstanceState: Bundle?) {
        // 必须先调用父类的同名方法
        super.onCreate(savedInstanceState)

        // 1. 加载布局：把 activity_main.xml 变成真正的控件对象（View 树）
        //    执行完这一行，binding.toolbar / binding.content 才有值（之前是 null）
        binding = ActivityMainBinding.inflate(layoutInflater)

        // 2. 挂到窗口：把这棵控件树显示出来，用户才看得见
        //    漏掉这一行 = 界面一片空白
        setContentView(binding.root)

        // 3. 指定标题栏：让布局里的 toolbar 充当系统 ActionBar
        //    这一步同时决定了"菜单最终显示在哪个工具栏上"
        setSupportActionBar(binding.toolbar)

        // 4. 显示内置的示例文档 → 进入下面的 loadSample()
        loadSample()
    }

    // 4.1 读取 assets 里的示例文档
    // 【Kotlin 语法】use { } 会自动关闭文件流（相当于 Java 的 try-with-resources）
    private fun loadSample() {
        val markdown = assets.open("sample.md").bufferedReader().use { it.readText() }
        // 4.2 去掉 BOM → 4.3 显示
        render(getString(R.string.sample_title), stripBom(markdown))
    }

    // 4.2 去掉文件开头的 BOM（记事本保存的文件常有；不去掉第一个标题会显示成 "# xxx"）
    // 【Kotlin 语法】单表达式函数：函数体只有一行时，可以用 = 直接返回，省掉 { return }
    private fun stripBom(raw: String): String = raw.removePrefix("\uFEFF")

    // 4.3 把 Markdown 显示到屏幕上
    private fun render(title: String, markdown: String) {
        // binding.content → XML 里 @+id/content 的那个 TextView
        markwon.setMarkdown(binding.content, markdown)
        // binding.toolbar → XML 里 @+id/toolbar
        binding.toolbar.subtitle = title
        // binding.scroll  → XML 里 @+id/scroll（滚回顶部）
        binding.scroll.scrollTo(0, 0)
    }

    // ====================================================================
    // 二、菜单流程（系统回调，不在上面的启动顺序里）
    //     时机：工具栏要显示菜单时 → 用户点了菜单项时
    // ====================================================================

    // 时机：系统准备显示菜单，来问"你有哪些菜单项"
    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        // 把 menu_main.xml 里的菜单项填进系统给的 menu 对象
        menuInflater.inflate(R.menu.menu_main, menu)
        // 返回 true = "有菜单"；false = "没有菜单"
        return true
    }

    // 时机：用户点了菜单里的某一项
    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        // item.itemId 是被点那一项的编号，和 XML 里 @+id/action_open 对应
        if (item.itemId == R.id.action_open) {
            // 弹出系统文件选择器；选完后会走到上面的 pickDocument 回调
            pickDocument.launch(arrayOf("text/*", "application/octet-stream"))
            return true  // 表示"这个点击我处理了"
        }
        // 不是我处理的，交回给系统
        return super.onOptionsItemSelected(item)
    }

    // ====================================================================
    // 三、打开文件流程（用户选完文件后）
    //     执行顺序：openDocument → queryDisplayName → stripBom → render
    // ====================================================================

    // 3.1 读取用户选中的文件
    private fun openDocument(uri: Uri) {
        // 开一个后台线程读文件，避免卡住界面
        // 【Kotlin 语法】Thread { } 同样是尾随 lambda，大括号里的代码在另一个线程执行
        Thread {
            // 【Kotlin 语法】runCatching { } 把可能抛异常的代码包成 Result，统一处理成功/失败
            val result = runCatching {
                // 【Kotlin 语法】?. 安全调用：左边为 null 就整体返回 null，不会崩溃
                val text = contentResolver.openInputStream(uri)?.use { input ->
                    input.bufferedReader().use { it.readText() }
                // 【Kotlin 语法】?: 猫王运算符：左边为 null 时取右边的值（这里选择抛异常）
                } ?: throw IOException("无法打开该文件")

                // 【Kotlin 语法】"a to b" 生成一个键值对 Pair，把正文和文件名一起带回
                stripBom(text) to queryDisplayName(uri)
            }

            // 回到主线程才能改界面
            runOnUiThread {
                // 【Kotlin 语法】(text, name) 是解构赋值：把 Pair 拆成两个变量
                result.onSuccess { (text, name) -> render(name, text) }
                    .onFailure { e ->  // 读失败就弹提示
                        Toast.makeText(
                            this,
                            getString(R.string.read_failed, e.message ?: e::class.java.simpleName),
                            Toast.LENGTH_LONG
                        ).show()
                    }
            }
        }.start()  // 别忘了 start()，否则线程根本不会启动
    }

    // 3.2 查询文件名，显示在标题栏下面（查不到就用 Uri 末尾那段）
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
}
