/* =====================================================================
   app.js —— 渲染管线
   1. marked 把 Markdown 解析成 HTML
   2. DOMPurify 去掉危险内容（脚本、on* 事件等）
   3. 后处理：代码块做成卡片、表格包滚动容器、任务列表打标记
   Android 侧通过 window.renderMarkdown(md) 调用。
   ===================================================================== */

(function () {
  "use strict";

  var content = document.getElementById("content");

  /* 语言代码 → 卡片上显示的名字 */
  var LANG_LABELS = {
    js: "JavaScript", javascript: "JavaScript", mjs: "JavaScript",
    ts: "TypeScript", typescript: "TypeScript",
    py: "Python", python: "Python", java: "Java",
    kt: "Kotlin", kotlin: "Kotlin",
    json: "JSON", jsonc: "JSON",
    c: "C", h: "C", cpp: "C++", "c++": "C++", cc: "C++", hpp: "C++",
    cs: "C#", csharp: "C#", go: "Go", rust: "Rust", rs: "Rust",
    php: "PHP", rb: "Ruby", ruby: "Ruby", swift: "Swift",
    sh: "Shell", bash: "Bash", shell: "Shell", zsh: "Shell", bat: "Batch", ps1: "PowerShell",
    sql: "SQL", html: "HTML", xml: "XML", css: "CSS", scss: "SCSS", less: "LESS",
    yaml: "YAML", yml: "YAML", toml: "TOML", ini: "INI", properties: "Properties",
    md: "Markdown", markdown: "Markdown", mermaid: "Mermaid", diff: "Diff",
    dockerfile: "Dockerfile", makefile: "Makefile", cmake: "CMake",
    lua: "Lua", perl: "Perl", r: "R", scala: "Scala", dart: "Dart",
    gradle: "Gradle", groovy: "Groovy", proto: "Protobuf", graphql: "GraphQL",
    plaintext: "Text", text: "Text", txt: "Text"
  };

  function escapeHtml(text) {
    return text
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;");
  }

  /* 自动识别语言的预算：单块 8000 字符、整篇累计 40000 字符，超出就按纯文本显示 */
  var AUTO_HIGHLIGHT_MAX_CHARS = 8000;
  var AUTO_HIGHLIGHT_TOTAL_BUDGET = 40000;
  var autoHighlightBudget = AUTO_HIGHLIGHT_TOTAL_BUDGET;

  /* 取出 ```java 这种围栏标注的语言 */
  function languageOf(codeEl) {
    for (var i = 0; i < codeEl.classList.length; i++) {
      var cls = codeEl.classList[i];
      if (cls.indexOf("language-") === 0) {
        return cls.slice("language-".length).toLowerCase();
      }
    }
    return "";
  }

  function highlightCode(rawText, lang) {
    if (!window.hljs) return escapeHtml(rawText);

    // 明确写了语言：能识别就高亮，不能识别就保持纯文本
    // （mermaid 目前就是这种情况：先当普通代码块显示）
    if (lang) {
      if (hljs.getLanguage(lang)) {
        try {
          return hljs.highlight(rawText, { language: lang, ignoreIllegals: true }).value;
        } catch (e) {
          return escapeHtml(rawText);
        }
      }
      return escapeHtml(rawText);
    }

    // 没写语言：让 highlight.js 自己猜。
    // 自动识别要把所有语言都试一遍，是渲染大文档时最贵的一步：
    // 超长片段和高亮次数超额之后就不再猜，直接按纯文本显示（能读，只是没颜色）。
    if (rawText.length > AUTO_HIGHLIGHT_MAX_CHARS || autoHighlightBudget <= 0) {
      return escapeHtml(rawText);
    }
    autoHighlightBudget -= rawText.length;
    try {
      return hljs.highlightAuto(rawText).value;
    } catch (e) {
      return escapeHtml(rawText);
    }
  }

  /* 把 <pre><code> 变成带标题栏和复制按钮的卡片 */
  function buildCodeCard(preEl, codeEl) {
    var lang = languageOf(codeEl);
    var label = LANG_LABELS[lang] || (lang ? lang.toUpperCase() : "TEXT");
    var rawText = codeEl.textContent;

    var card = document.createElement("div");
    card.className = "code-card";

    var head = document.createElement("div");
    head.className = "code-head";

    var langEl = document.createElement("span");
    langEl.className = "code-lang";
    langEl.textContent = label;

    var copyBtn = document.createElement("button");
    copyBtn.className = "copy-btn";
    copyBtn.type = "button";
    copyBtn.textContent = "复制";

    copyBtn.addEventListener("click", function () {
      try {
        // 优先走 Android 剪贴板（WebView 里 navigator.clipboard 不可靠）
        if (window.ReaderBridge && window.ReaderBridge.copy) {
          window.ReaderBridge.copy(rawText);
        } else if (navigator.clipboard) {
          navigator.clipboard.writeText(rawText);
        }
      } catch (e) { /* 忽略 */ }

      copyBtn.textContent = "已复制";
      copyBtn.classList.add("copied");
      setTimeout(function () {
        copyBtn.textContent = "复制";
        copyBtn.classList.remove("copied");
      }, 1500);
    });

    head.appendChild(langEl);
    head.appendChild(copyBtn);

    var newPre = document.createElement("pre");
    var newCode = document.createElement("code");
    newCode.className = "hljs";
    newCode.innerHTML = highlightCode(rawText, lang);
    newPre.appendChild(newCode);

    card.appendChild(head);
    card.appendChild(newPre);
    preEl.replaceWith(card);
  }

  /* 渲染之后统一做结构增强 */
  function decorate() {
    // 1. 代码块 → 卡片
    var codes = content.querySelectorAll("pre > code");
    for (var i = 0; i < codes.length; i++) {
      buildCodeCard(codes[i].parentElement, codes[i]);
    }

    // 2. 表格 → 外面包一层横向滚动容器
    var tables = content.querySelectorAll("table");
    for (var j = 0; j < tables.length; j++) {
      var table = tables[j];
      if (table.parentElement && table.parentElement.classList.contains("table-wrap")) {
        continue;
      }
      var wrap = document.createElement("div");
      wrap.className = "table-wrap";
      table.replaceWith(wrap);
      wrap.appendChild(table);
    }

    // 3. 任务列表 → 打标记（去圆点、已完成变灰由 lists.css 负责）
    var items = content.querySelectorAll("li");
    for (var k = 0; k < items.length; k++) {
      var li = items[k];
      if (li.classList.contains("task")) continue;
      var box = li.querySelector(
        ":scope > input[type='checkbox'], :scope > p > input[type='checkbox']"
      );
      if (box) {
        li.classList.add("task");
        if (box.checked) li.classList.add("done");
      }
    }
  }

  /* ------------------------------------------------------------------
     标题编号 + 目录
     Markdown 解析成 HTML 之后，marked 不给标题加 id，这里自己编号，
     顺手把目录交给 Android 侧（点工具栏文件名时用）。
     用 h-0 / h-1 这种序号而不是标题文字：中文、标点、同名标题都不会撞。
     ------------------------------------------------------------------ */

  /* 标题元素列表，给「阅读位置」算锚点用：{el, text, sameTextIndex} */
  var headingEls = [];

  function buildToc() {
    var headings = content.querySelectorAll("h1, h2, h3, h4, h5, h6");
    var items = [];
    var minLevel = 7;
    var seenText = {};

    headingEls = [];
    for (var i = 0; i < headings.length; i++) {
      var el = headings[i];
      var level = parseInt(el.tagName.charAt(1), 10);
      if (level < minLevel) minLevel = level;

      var anchor = "h-" + i;
      el.id = anchor;
      var text = (el.textContent || "").trim();
      var same = seenText[text] || 0;
      seenText[text] = same + 1;
      headingEls.push({ el: el, text: text, sameTextIndex: same });

      items.push({
        level: level,
        text: text,
        anchor: anchor
      });
    }

    return {
      // 文档可能从 ### 开始，缩进以最浅的那级为基准，免得整列右移
      minLevel: headings.length ? minLevel : 1,
      items: items
    };
  }

  function reportToc(toc) {
    try {
      if (window.ReaderBridge && window.ReaderBridge.onToc) {
        window.ReaderBridge.onToc(JSON.stringify(toc));
      }
    } catch (e) { /* 桥没准备好就算了 */ }
  }

  /* 点击目录条目后滚动到对应标题 */
  window.scrollToAnchor = function (anchor) {
    var el = anchor ? document.getElementById(anchor) : null;
    if (!el) return false;
    el.scrollIntoView({ behavior: "smooth", block: "start" });
    return true;
  };

  /* 阅读位置用「比例」保存：内容变了高度也会变，比例比绝对像素稳 */
  window.getScrollRatio = function () {
    var max = document.documentElement.scrollHeight - window.innerHeight;
    if (max <= 0) return 0;
    return Math.min(1, Math.max(0, window.scrollY / max));
  };

  window.setScrollRatio = function (ratio) {
    var value = typeof ratio === "number" && isFinite(ratio) ? ratio : 0;
    var max = document.documentElement.scrollHeight - window.innerHeight;
    if (max <= 0) return;
    window.scrollTo(0, Math.round(max * Math.min(1, Math.max(0, value))));
  };

  /* ------------------------------------------------------------------
     阅读位置：比例 + 标题锚点

     只存比例的话，文件被改过（前面加了一段、删了一段）就会漂到别处；
     所以同时记住「屏幕顶部上方最近的那个标题」以及在这一节里的相对位置。
     Android 侧判断文件没变时用比例精确还原，变了就按标题找回去。
     ------------------------------------------------------------------ */

  /* 标题在文档里的滚动位置（用文档坐标，不受当前滚到哪里影响） */
  function documentTop(el) {
    return el.getBoundingClientRect().top + window.scrollY;
  }

  window.getReadingPosition = function () {
    var max = document.documentElement.scrollHeight - window.innerHeight;
    var ratio = max > 0 ? Math.min(1, Math.max(0, window.scrollY / max)) : 0;
    var position = { ratio: ratio, anchor: "", anchorIndex: 0, anchorOffset: 0 };
    if (!headingEls.length) return position;

    // 找屏幕顶部上方最近的标题（第一个标题之前的正文就没有锚点，只剩比例）
    var limit = 60;
    var chosen = -1;
    for (var i = 0; i < headingEls.length; i++) {
      if (documentTop(headingEls[i].el) <= window.scrollY + limit) {
        chosen = i;
      } else {
        break;
      }
    }
    if (chosen < 0) return position;

    var start = documentTop(headingEls[chosen].el);
    var end = (chosen + 1 < headingEls.length)
      ? documentTop(headingEls[chosen + 1].el)
      : document.documentElement.scrollHeight;
    var span = end - start;

    position.anchor = headingEls[chosen].text;
    position.anchorIndex = headingEls[chosen].sameTextIndex;
    position.anchorOffset = span > 0
      ? Math.min(1, Math.max(0, (window.scrollY - start) / span))
      : 0;
    return position;
  };

  /* 按标题文字（加上同名序号）找回来，找不到返回 -1 */
  function findHeading(text, index) {
    if (!text) return -1;
    var seen = 0;
    for (var i = 0; i < headingEls.length; i++) {
      if (headingEls[i].text !== text) continue;
      if (seen === index) return i;
      seen++;
    }
    return -1;
  }

  /**
   * 恢复到指定位置，返回用了哪种方式：
   *   "exact"  文件没变，按比例精确还原
   *   "anchor" 文件变了，按标题 + 节内偏移还原
   *   "ratio"  文档本来就没有标题，只能按比例
   *   "top-miss" 有锚点但对不上了（文件改动太大），回顶部并让 Android 侧提示
   *   "top"    没有可用的位置，正常回到顶部
   */
  window.restoreReadingPosition = function (position, exact) {
    if (!position) {
      window.scrollTo(0, 0);
      return "top";
    }

    if (exact && typeof position.ratio === "number" && position.ratio > 0) {
      window.setScrollRatio(position.ratio);
      return "exact";
    }

    // 整篇没有标题：没有锚点可用，只能按比例
    if (!position.anchor) {
      if (typeof position.ratio === "number" && position.ratio > 0) {
        window.setScrollRatio(position.ratio);
        return "ratio";
      }
      window.scrollTo(0, 0);
      return "top";
    }

    var index = findHeading(position.anchor, position.anchorIndex || 0);
    if (index < 0) {
      // 有锚点但对不上，说明文件改动太大，别再猜，回顶部
      window.scrollTo(0, 0);
      return "top-miss";
    }

    var start = documentTop(headingEls[index].el);
    var end = (index + 1 < headingEls.length)
      ? documentTop(headingEls[index + 1].el)
      : document.documentElement.scrollHeight;
    var offset = typeof position.anchorOffset === "number" ? position.anchorOffset : 0;
    window.scrollTo(0, Math.round(start + (end - start) * offset));
    return "anchor";
  };

  /* 滚动时节流上报：停手 1 秒后告诉 Android 侧当前位置（只进内存，不写盘） */
  var positionTimer = null;
  var positionEnabled = false;

  window.addEventListener("scroll", function () {
    if (!positionEnabled || positionTimer) return;
    positionTimer = setTimeout(function () {
      positionTimer = null;
      if (!positionEnabled) return;
      try {
        if (window.ReaderBridge && window.ReaderBridge.onPositionChange) {
          window.ReaderBridge.onPositionChange(JSON.stringify(window.getReadingPosition()));
        }
      } catch (e) { /* 桥没了就算了 */ }
    }, 1000);
  }, { passive: true });

  /* 深浅色：Android 侧切换主题时调用，颜色全部由 base.css 的 CSS 变量接管 */
  window.setTheme = function (name) {
    document.documentElement.setAttribute("data-theme", name === "light" ? "light" : "dark");
  };

  /* 还没打开过文件时的引导页：把 index.html 里的 <template> 复制进来，接上两个按钮 */
  window.showWelcome = function () {
    var template = document.getElementById("welcome");
    if (!template) return;

    // 引导页没有正文，阅读位置和锚点都清掉
    positionEnabled = false;
    headingEls = [];

    var fragment = template.content.cloneNode(true);
    if (content.replaceChildren) {
      content.replaceChildren(fragment);
    } else {
      content.innerHTML = "";
      content.appendChild(fragment);
    }

    var openBtn = content.querySelector('[data-action="open"]');
    if (openBtn) {
      openBtn.addEventListener("click", function () {
        if (window.ReaderBridge && window.ReaderBridge.requestOpenFile) {
          window.ReaderBridge.requestOpenFile();
        }
      });
    }

    var sampleBtn = content.querySelector('[data-action="sample"]');
    if (sampleBtn) {
      sampleBtn.addEventListener("click", function () {
        if (window.ReaderBridge && window.ReaderBridge.openSample) {
          window.ReaderBridge.openSample();
        }
      });
    }

    window.scrollTo(0, 0);
    // 引导页没有标题，目录要清空
    reportToc({ minLevel: 1, items: [] });
  };

  /* Android 侧调用的入口 */
  window.renderMarkdown = function (markdown, positionJson, exact) {
    var started = performance.now();
    // 渲染 + 恢复期间的滚动不是用户操作，先暂停上报
    positionEnabled = false;
    // 每次渲染重置自动识别语言的预算
    autoHighlightBudget = AUTO_HIGHLIGHT_TOTAL_BUDGET;
    var html;
    try {
      html = marked.parse(markdown, { gfm: true, breaks: false });
    } catch (e) {
      html = "<pre>" + escapeHtml(markdown) + "</pre>";
    }

    // 消毒：去掉 <script>、onclick= 这类危险内容
    content.innerHTML = DOMPurify.sanitize(html, { USE_PROFILES: { html: true } });

    decorate();
    var tocStarted = performance.now();
    var toc = buildToc();
    // 这两个耗时只用于性能排查（logcat 里能看到），不影响显示
    toc.tocCost = Math.round(performance.now() - tocStarted);
    toc.totalCost = Math.round(performance.now() - started);
    reportToc(toc);

    // 恢复上次读到的位置（没有记录就回到顶部）
    var position = null;
    try {
      position = positionJson ? JSON.parse(positionJson) : null;
    } catch (e) {
      position = null;
    }
    var mode = window.restoreReadingPosition(position, exact === true);
    try {
      if (window.ReaderBridge && window.ReaderBridge.onPositionRestored) {
        window.ReaderBridge.onPositionRestored(mode, position !== null);
      }
    } catch (e) { /* 桥没准备好就算了 */ }

    // 等版面稳定（图片/字体）之后再开始上报，避免把恢复动作本身存成新位置
    window.setTimeout(function () {
      positionEnabled = true;
    }, 300);
  };

})();
