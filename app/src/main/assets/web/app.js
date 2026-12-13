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

    // 没写语言：让 highlight.js 自己猜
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

  /* 深浅色：Android 侧切换主题时调用，颜色全部由 base.css 的 CSS 变量接管 */
  window.setTheme = function (name) {
    document.documentElement.setAttribute("data-theme", name === "light" ? "light" : "dark");
  };

  /* 还没打开过文件时的引导页：把 index.html 里的 <template> 复制进来，接上两个按钮 */
  window.showWelcome = function () {
    var template = document.getElementById("welcome");
    if (!template) return;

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
  };

  /* Android 侧调用的入口 */
  window.renderMarkdown = function (markdown) {
    var html;
    try {
      html = marked.parse(markdown, { gfm: true, breaks: false });
    } catch (e) {
      html = "<pre>" + escapeHtml(markdown) + "</pre>";
    }

    // 消毒：去掉 <script>、onclick= 这类危险内容
    content.innerHTML = DOMPurify.sanitize(html, { USE_PROFILES: { html: true } });

    decorate();
    window.scrollTo(0, 0);
  };
})();
