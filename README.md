# ReadMarkdown

一个专注阅读体验的 Android Markdown 阅读器。排版与配色对齐 DeepSeek 网页版，
深色/浅色两套主题，代码块用 highlight.js 高亮。

## 功能

- **打开文件**：走系统文件选择器（SAF），不需要存储权限就能读 `.md`
- **最近打开**：侧边栏显示文件名和最近时间；每条可看详情（大小、修改时间、打开次数、是否还能读）、长按删记录，底部可一键清空
- **接着读**：冷启动自动打开最近那篇；一条记录都没有时显示引导页（选文件 / 看示例）
- **记住读到哪**：每篇文档单独记位置（标题 + 节内偏移），下次打开、切换文件都能接上；文件改动过就按标题找回去，找不回就回顶部提示一句
- **目录**：点工具栏文件名弹出目录，点标题跳转；打开时自动定位到当前所在章节并高亮（品牌蓝底白字）
- **阅读进度**：工具栏下沿一条 2px 细线，按滚动比例填充，底色沿用顶栏的半透明材质
- **刷新**：工具栏刷新按钮重读磁盘上的文件；在别的应用里改过文件时，回到前台会提示「文件已更新」
- **主题**：默认深色，可在侧边栏切换浅色，选择会记住
- **彩色标题**：h1~h6 按层级区分颜色（蓝紫 / 天蓝 / 青 / 绿 / 琥珀 / 紫）；
  深色用高亮粉彩，浅色同色相压暗，两种主题都保证在白/黑底上看得清
- **半透明顶栏**：工具栏背景是透明的，网页顶上画一层「底色 + 毛玻璃」，正文从它下面滑过去。
  放大时的整屏遮罩用的是同一套颜色和模糊，所以顶栏那块在两种状态下是同一块材质；
  打开 / 关闭时遮罩、工具栏一起 140ms 淡入淡出，不会出现「顶栏没了、遮罩还没上来」的缝（侧边栏仍是实心）
- **字号与缩放**：跟随系统字号，也可以双指放大页面
- **代码块**：语言标签 + 放大 + 一键复制 + 横向滚动，覆盖 Java / Kotlin / C++ / Python / Shell / SQL / JSON 等几十种语言
- **放大看代码**：点代码块右上角「放大」进全屏，默认「横屏样式」——内容整体顺时针转 90°，
  把手机顺时针（顶部朝右）转过来看就是横屏全屏，长行不用折；支持双指缩放、拖动、双击复位，
  右上角可以在横屏 / 竖屏样式之间切换（顶栏按钮不跟着转）
- **Mermaid 图表**：` ```mermaid ` 代码块自动画成流程图/时序图/类图/状态图/饼图/甘特图等；
  每张图右上角可在「图 / 代码」之间切换，点「放大」进全屏：图表态默认竖屏，源码态按代码块处理（默认横屏样式）。
  两种都能在放大后切横竖屏，浮层背景半透明，能看见背后模糊的正文
- **表格**：上方左侧 TABLE 标签、右侧「放大」按钮，点开放大全屏看（默认横屏样式，可缩放、拖动、切横竖）；
  一行里元素太多、太长时不折行，横向滑动看右边的内容
- **排版**：标题、列表、任务清单、引用、分隔线、行内代码、链接

## 已知限制

- 单篇文档上限 4 MB：再大 WebView 的 DOM 会把渲染进程内存吃满，系统会直接杀进程
- 不显示文件的真实路径：系统文件选择器不保证给路径，分区存储之后其它应用创建的文件
  连 MediaStore 都查不到，所以应用不申请存储权限，也不展示 `/storage/...`
- 图表按需渲染：卡片滚到视口附近才画，一次只画一张，超大文档里图多的位置滚过去会短暂看到「渲染中」
- 「横屏样式」不是真的转屏幕，而是把内容转 90°，所以顶栏的「竖屏 / 完成」按钮不会跟着转，
  侧着看时它们也是竖着的；查看期间应用会钉在竖屏，关掉才恢复跟随系统
- 顶栏的毛玻璃是网页自己画的（原生 View 没有 `backdrop-filter`）：每帧要合成一次模糊，
  低端机上滑动可能略微掉帧，可以改 `assets/web/css/chrome.css` 里的 `--chrome-blur` 调小半径，
  或者直接写成纯半透明（删掉 `backdrop-filter` 那两行）。侧边栏做不了模糊，所以保持实心

## 技术栈

Kotlin + AppCompat + Material + DrawerLayout + ViewBinding。
渲染层是 WebView 里的离线网页（marked + highlight.js + DOMPurify + mermaid，全部打包在 `assets/web`），
这样排版和代码高亮都能用 CSS 精细控制，不必自己写 span 拼装逻辑。

Mermaid 用的是 10.9.1 的 UMD 单文件（`assets/web/vendor/mermaid.min.js`，约 3.3 MB）。
换成 11/12 的 ESM 版本在 `file://` 下会被 CORS 拦住（origin 是 null），所以停在 10.x。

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
│  ├─ MainActivity.kt          主界面：打开文件、渲染调度、状态保存与页面回调
│  ├─ ReadMarkdownApp.kt       启动时应用主题
│  ├─ data/                    RecentFilesStore、DocumentResolver、DocumentAccess（SAF 读取）、ThemePrefs、ReadingPosition
│  ├─ reader/MarkdownRenderer.kt  WebView 初始化、渲染调度、JS 桥
│  └─ ui/                      最近列表适配器与控制器、目录弹窗、各类对话框、时间/大小格式化
├─ assets/web/                 HTML/CSS/JS 渲染层
│  ├─ vendor/                  marked、highlight.js、DOMPurify（本地，离线可用）
│  └─ css/                     按文本块类型拆分的样式（mermaid.css 是图表卡片，viewer.css 是全屏查看浮层）
└─ res/                        布局、颜色（values/night 分深浅）、字符串
```
