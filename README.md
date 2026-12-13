# ReadMarkdown

一个专注阅读体验的 Android Markdown 阅读器。排版与配色对齐 DeepSeek 网页版，
深色/浅色两套主题，代码块用 highlight.js 高亮。

## 功能

- **打开文件**：走系统文件选择器（SAF），不需要存储权限就能读 `.md`
- **最近打开**：侧边栏显示文件名、所在文件夹、最近时间；每条可看详情、删记录，底部可一键清空
- **接着读**：冷启动自动打开最近那篇；一条记录都没有时显示引导页（选文件 / 看示例）
- **主题**：默认深色，可在侧边栏切换浅色，选择会记住
- **代码块**：语言标签 + 一键复制 + 横向滚动，覆盖 Java / Kotlin / C++ / Python / Shell / SQL / JSON 等几十种语言
- **排版**：标题、列表、任务清单、引用、表格、分隔线、行内代码、链接
- **真实路径（可选）**：授予「所有文件访问」后，「下载」「媒体库」来源的文件也能显示 `/storage/...` 路径

## 已知限制

- Mermaid 目前按普通代码块显示，图形渲染留待后续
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
