# ReadMarkdown

一个专注阅读体验的 Android Markdown 阅读器。排版与配色对齐 DeepSeek 网页版，
深色/浅色两套主题，代码块用 highlight.js 高亮。

## 功能

- **打开文件**：走系统文件选择器（SAF），不需要存储权限就能读 `.md`
- **最近打开**：侧边栏显示文件名、所在文件夹、最近时间；每条可看详情、长按删记录，底部可一键清空
- **接着读**：冷启动自动打开最近那篇；一条记录都没有时显示引导页（选文件 / 看示例）
- **记住读到哪**：每篇文档单独记位置（标题 + 节内偏移），下次打开、切换文件都能接上；文件改动过就按标题找回去，找不回就回顶部提示一句
- **目录**：点工具栏文件名弹出目录，点标题跳转
- **刷新**：工具栏刷新按钮重读磁盘上的文件；在别的应用里改过文件时，回到前台会提示「文件已更新」
- **主题**：默认深色，可在侧边栏切换浅色，选择会记住
- **字号与缩放**：跟随系统字号，也可以双指放大页面
- **代码块**：语言标签 + 一键复制 + 横向滚动，覆盖 Java / Kotlin / C++ / Python / Shell / SQL / JSON 等几十种语言
- **排版**：标题、列表、任务清单、引用、表格、分隔线、行内代码、链接
- **真实路径（可选）**：授予「所有文件访问」后，「下载」「媒体库」来源的文件也能显示 `/storage/...` 路径

## 已知限制

- Mermaid 目前按普通代码块显示，图形渲染留待后续
- 单篇文档上限 4 MB：再大 WebView 的 DOM 会把渲染进程内存吃满，系统会直接杀进程
- 目录暂不标「当前章节」（留待下一版）
- `MANAGE_EXTERNAL_STORAGE` 上架 Google Play 需要申请豁免；仅自用/国内分发可忽略

## 技术栈

Kotlin + AppCompat + Material + DrawerLayout + ViewBinding。
渲染层是 WebView 里的离线网页（marked + highlight.js + DOMPurify，全部打包在 `assets/web`），
这样排版和代码高亮都能用 CSS 精细控制，不必自己写 span 拼装逻辑。

## 构建

```powershell
$env:JAVA_HOME = "C:\Users\1\.jdks\jdk-25.0.2"   # 换成你自己的 JDK
.\gradlew.bat assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

## 测试

```powershell
.\gradlew.bat testDebugUnitTest   # 单元测试（目录缩进、格式化等纯逻辑）
.\gradlew.bat lintDebug           # 静态检查，当前 0 error
```

## 目录

```
app/src/main/
├─ java/com/example/readmarkdown/
│  ├─ MainActivity.kt          主界面：抽屉、打开文件、最近列表、主题、权限
│  ├─ ReadMarkdownApp.kt       启动时应用主题
│  ├─ data/                    RecentFilesStore、DocumentResolver、ThemePrefs、StorageAccess
│  ├─ reader/MarkdownRenderer.kt  WebView 初始化、渲染调度、JS 桥
│  └─ ui/                      最近列表适配器、时间/大小格式化
├─ assets/web/                 HTML/CSS/JS 渲染层
│  ├─ vendor/                  marked、highlight.js、DOMPurify（本地，离线可用）
│  └─ css/                     按文本块类型拆分的样式
└─ res/                        布局、颜色（values/night 分深浅）、字符串
```
