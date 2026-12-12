# ReadMarkdown 使用说明

这是一个**最小可运行**的 Markdown 阅读器示例。它证明了整条链路：

`Activity 启动 → 布局加载 → 读取文件 → Markwon 渲染 → TextView 显示`

## 它支持什么

- **粗体**、*斜体*、~~删除线~~、`行内代码`
- 一、二、三级标题（你现在看到的就是二级标题）
- 有序列表与无序列表
- 引用块与分隔线
- 代码块
- 链接
- 长文档滚动阅读

## 代码块的样子

```kotlin
class MainActivity : AppCompatActivity() {
    private val markwon: Markwon by lazy { Markwon.create(this) }
}
```

## 引用块

> 阅读器的核心其实只有一句话：
> 把 Markdown 文本变成用户能舒服读的排版。
> 其余都是围绕这句话的工程细节。

## 列表示例

1. 打开应用，看到这篇示例
2. 点右上角"打开"
3. 选一个 `.md` 文件
4. 阅读

- 不需要申请存储权限（走系统 SAF）
- 大文件在后台线程读取，不卡界面
- 深色模式自动适配

---

## 接下来可以自己动手加的功能

- [ ] 记录阅读进度（用 SharedPreferences 存滚动位置）
- [ ] 字号调节（改 TextView 的 textSize 并持久化）
- [ ] 从"其他应用"里用 `ACTION_VIEW` 直接打开 `.md`（注册 intent-filter）
- [ ] 表格渲染（加 `markwon-ext-tables` 依赖）
- [ ] 最近打开的文件列表

祝学习顺利，慢慢来，每一步都能跑起来再往下走。
