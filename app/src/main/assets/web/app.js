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

  /* 工具栏浮在网页上面（见 activity_main.xml），高度由 Android 侧传进来。
     正文用 CSS 变量 --app-bar 自己避开它，读位置时也要把这部分算进去。 */
  var APP_BAR = 0;

  window.setAppBarHeight = function (px) {
    var value = Number(px);
    if (!isFinite(value) || value < 0) value = 0;
    APP_BAR = Math.round(value);
    document.documentElement.style.setProperty("--app-bar", APP_BAR + "px");
  };

  /* ---------------- 阅读进度（工具栏下面那条细线） ----------------
     滚到最顶是 0、滚到最底是 1。滚动事件按帧合并，只改 transform，
     不会触发重排；图表懒渲染、代码按需高亮把版面撑高时，ResizeObserver
     会再算一次，进度条不会停在旧的比例上。 */

  var progressFill = document.querySelector(".app-progress-fill");

  function updateProgress() {
    if (!progressFill) return;
    var max = document.documentElement.scrollHeight - window.innerHeight;
    var ratio = max > 0 ? Math.min(1, Math.max(0, window.scrollY / max)) : 0;
    progressFill.style.transform = "scaleX(" + ratio.toFixed(4) + ")";
  }

  var progressFrame = 0;
  function scheduleProgress() {
    if (progressFrame) return;
    progressFrame = window.requestAnimationFrame(function () {
      progressFrame = 0;
      updateProgress();
    });
  }

  window.addEventListener("resize", scheduleProgress, { passive: true });
  if (window.ResizeObserver) {
    new ResizeObserver(scheduleProgress).observe(document.body);
  }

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

  /* 自动识别语言的预算：单块 8000 字符、整篇累计 120000 字符，超出就按纯文本显示。
     高亮改成按需触发之后，这笔开销是随着滚动一点点付的，不用再卡那么死。 */
  var AUTO_HIGHLIGHT_MAX_CHARS = 8000;
  var AUTO_HIGHLIGHT_TOTAL_BUDGET = 120000;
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

  /* 代码卡片按需高亮 -----------------------------------------------------
     大文档里「所有代码块一起上色」是渲染耗时的大头：几百个小块就得多花
     一百多毫秒，而屏幕外的块用户根本看不见。所以：
       · buildCodeCard 先塞纯文本（行高、换行点都和上色后一致，不会跳）；
       · 滚到视口前后 600px 内才调 highlight.js 上色，上过就不再管；
       · 每轮渲染结束时同步给当前这一屏上色，避免首帧看到没颜色的代码。
     高亮只加 <span>，不改变文本和行高，所以阅读位置、滚动锚点都不受影响。 */

  var codeCards = [];
  var hlObserver = null;

  function ensureHighlighted(card) {
    if (!card || card.dataset.hl !== "pending") return;
    var codeEl = card.querySelector("pre > code");
    if (!codeEl) return;
    card.dataset.hl = "done";
    codeEl.innerHTML = highlightCode(
      codeEl.__raw || codeEl.textContent,
      codeEl.__lang || ""
    );
  }

  function watchCardForHighlight(card) {
    if (!("IntersectionObserver" in window)) {
      ensureHighlighted(card);
      return;
    }
    if (!hlObserver) {
      hlObserver = new IntersectionObserver(
        function (entries) {
          for (var i = 0; i < entries.length; i++) {
            if (!entries[i].isIntersecting) continue;
            hlObserver.unobserve(entries[i].target);
            ensureHighlighted(entries[i].target);
          }
        },
        { rootMargin: "600px 0px" }
      );
    }
    hlObserver.observe(card);
  }

  /* 把当前视口附近（上下各留一点余量）的代码块同步上色一遍 */
  function highlightNearViewport() {
    if (!codeCards.length) return;
    var from = window.scrollY - 800;
    var to = window.scrollY + window.innerHeight * 2;
    for (var i = 0; i < codeCards.length; i++) {
      var card = codeCards[i];
      if (card.dataset.hl !== "pending") continue;
      var top = card.offsetTop;
      if (top > to) break; // 文档顺序，后面的更靠下
      if (top + card.offsetHeight < from) continue;
      ensureHighlighted(card);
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

    var newPre = document.createElement("pre");
    var newCode = document.createElement("code");
    newCode.className = "hljs";
    // 先放纯文本，滚到视口附近再上色：几百个代码块一起高亮是渲染耗时的大头
    newCode.textContent = rawText;
    newCode.__raw = rawText;
    newCode.__lang = lang;
    newPre.appendChild(newCode);

    var zoomBtn = document.createElement("button");
    zoomBtn.className = "copy-btn";
    zoomBtn.type = "button";
    zoomBtn.textContent = "放大";
    zoomBtn.addEventListener("click", function () {
      // 还没滚到过这块就先补上高亮，全屏里不会是黑白字
      ensureHighlighted(card);
      // 横屏样式：内容转 90°，顶栏按钮不转，屏幕锁定竖屏（Kotlin 侧负责锁）
      openViewer(newPre, { kind: "code", title: label, rotated: true });
    });

    var actions = document.createElement("div");
    actions.className = "code-actions";
    actions.appendChild(zoomBtn);
    actions.appendChild(copyBtn);

    head.appendChild(langEl);
    head.appendChild(actions);

    card.appendChild(head);
    card.appendChild(newPre);
    preEl.replaceWith(card);

    card.dataset.hl = "pending";
    codeCards.push(card);
    watchCardForHighlight(card);
  }

  /* 把 <table> 包成带 TABLE 标签和放大按钮的卡片，表体仍可横向滑动 */
  function buildTableCard(table) {
    if (table.closest && table.closest(".table-card")) return;
    var card = document.createElement("div");
    card.className = "table-card";

    var head = document.createElement("div");
    head.className = "code-head";

    var labelEl = document.createElement("span");
    labelEl.className = "code-lang";
    labelEl.textContent = "TABLE";

    var zoomBtn = document.createElement("button");
    zoomBtn.className = "copy-btn";
    zoomBtn.type = "button";
    zoomBtn.textContent = "放大";
    zoomBtn.addEventListener("click", function () {
      // 和代码块一样：默认横屏样式（内容转 90°），全屏里可缩放、拖动、切横竖
      openViewer(table, { kind: "code", title: "TABLE", rotated: true });
    });

    var actions = document.createElement("div");
    actions.className = "code-actions";
    actions.appendChild(zoomBtn);

    head.appendChild(labelEl);
    head.appendChild(actions);

    var wrap = document.createElement("div");
    wrap.className = "table-wrap";

    table.replaceWith(card);
    wrap.appendChild(table);
    card.appendChild(head);
    card.appendChild(wrap);
  }

  /* ------------------------------------------------------------------
     Mermaid 图表

     流程：decorate() 把 ```mermaid 代码块换成卡片，但先不画；
     等卡片滚到视口附近，IntersectionObserver 才真正调用 mermaid 渲染。
     这样大文档里有十几张图也不会一起挤在首屏。

     渲染是异步的，SVG 插进去之后高度会变。如果这张图在视口上方，
     高度一变整个正文就往下跳，所以渲染完要补偿滚动（diffTop 那段）。
     ------------------------------------------------------------------ */

  /* 一张卡片的两种状态：图 / 源码，默认图。按钮文字跟着变。 */
  var MERMAID_LABEL = "MERMAID";
  var chartSeq = 0;
  var chartObserver = null;
  var chartQueue = Promise.resolve();

  /* 深浅两套主题参数：颜色沿用 base.css 的变量值，曲线统一用 basis，看着更顺 */
  function mermaidConfig(themeName) {
    var dark = themeName !== "light";
    return {
      startOnLoad: false,
      // strict：不执行脚本、不绑定点击事件，标签内的 HTML 会被清掉
      securityLevel: "strict",
      theme: dark ? "dark" : "default",
      fontFamily: '-apple-system, "Helvetica Neue", "Noto Sans SC", sans-serif',
      flowchart: { htmlLabels: false, useMaxWidth: false, curve: "basis" },
      sequence: { useMaxWidth: false },
      class: { useMaxWidth: false },
      state: { useMaxWidth: false },
      er: { useMaxWidth: false },
      gantt: { useMaxWidth: false },
      journey: { useMaxWidth: false },
      pie: { useMaxWidth: false },
      themeVariables: dark
        ? {
            background: "transparent",
            primaryColor: "#262a35",
            primaryTextColor: "#e6e6e6",
            primaryBorderColor: "#4d6bfe",
            secondaryColor: "#2b303c",
            tertiaryColor: "#23252b",
            mainBkg: "#262a35",
            nodeBorder: "#4d6bfe",
            clusterBkg: "#23252b",
            clusterBorder: "#3b4152",
            lineColor: "#8b90a0",
            textColor: "#e6e6e6",
            edgeLabelBackground: "#1b1c1f",
            // 饼图用一套亮色，默认的深色系在深背景下会糊成一团
            pie1: "#4d6bfe",
            pie2: "#61afef",
            pie3: "#98c379",
            pie4: "#e5c07b",
            pie5: "#d19a66",
            pie6: "#e06c75",
            pie7: "#c678dd",
            pie8: "#56b6c2",
            pie9: "#7f848e",
            pie10: "#8b9bfa",
            pie11: "#a3e635",
            pie12: "#f472b6",
            // 甘特图：底色压暗，任务条用主色
            sectionBkgColor: "#23252b",
            altSectionBkgColor: "#1b1c1f",
            taskBkgColor: "#4d6bfe",
            taskTextColor: "#ffffff",
            taskTextLightColor: "#ffffff",
            taskTextOutsideColor: "#e6e6e6",
            activeTaskBkgColor: "#6b82ff",
            activeTaskBorderColor: "#8b9bfa",
            doneTaskBkgColor: "#3b4152",
            doneTaskBorderColor: "#5a6172",
            critBkgColor: "#e06c75",
            critBorderColor: "#e06c75",
            gridColor: "#3b4152"
          }
        : {
            background: "transparent",
            primaryColor: "#eef1ff",
            primaryTextColor: "#1b1c1f",
            primaryBorderColor: "#4d6bfe",
            secondaryColor: "#e9edf6",
            tertiaryColor: "#f2f4f8",
            mainBkg: "#eef1ff",
            nodeBorder: "#4d6bfe",
            clusterBkg: "#f2f4f8",
            clusterBorder: "#d7dce6",
            lineColor: "#6b7280",
            textColor: "#1b1c1f",
            edgeLabelBackground: "#ffffff",
            pie1: "#4d6bfe",
            pie2: "#0969da",
            pie3: "#1a7f37",
            pie4: "#9a6700",
            pie5: "#bc4c00",
            pie6: "#cf222e",
            pie7: "#8250df",
            pie8: "#0e7490",
            pie9: "#57606a",
            pie10: "#6366f1",
            pie11: "#65a30d",
            pie12: "#db2777",
            sectionBkgColor: "#f2f4f8",
            altSectionBkgColor: "#ffffff",
            taskBkgColor: "#4d6bfe",
            taskTextColor: "#ffffff",
            activeTaskBkgColor: "#6b82ff",
            activeTaskBorderColor: "#3f57d6",
            doneTaskBkgColor: "#d7dce6",
            doneTaskBorderColor: "#b9c0d0",
            critBkgColor: "#cf222e",
            critBorderColor: "#cf222e",
            gridColor: "#d7dce6"
          }
    };
  }

  function currentThemeName() {
    return document.documentElement.getAttribute("data-theme") === "light"
      ? "light"
      : "dark";
  }

  var mermaidTheme = null;

  function applyMermaidTheme(themeName) {
    if (!window.mermaid) return;
    if (mermaidTheme === themeName) return;
    try {
      window.mermaid.initialize(mermaidConfig(themeName));
      mermaidTheme = themeName;
    } catch (e) {
      /* 初始化失败就让后面的渲染自己去报错 */
    }
  }

  /* 卡片骨架：标题栏 + 图区 + 源码区，这里不碰 mermaid */
  function buildMermaidCard(preEl, codeEl) {
    var raw = codeEl.textContent;

    var card = document.createElement("div");
    card.className = "mermaid-card is-loading";
    card.setAttribute("data-state", "pending");
    card.__source = raw;

    var head = document.createElement("div");
    head.className = "mermaid-head";

    var label = document.createElement("span");
    label.className = "mermaid-label";
    label.textContent = MERMAID_LABEL;

    var actions = document.createElement("div");
    actions.className = "mermaid-actions";

    var toggleBtn = document.createElement("button");
    toggleBtn.type = "button";
    toggleBtn.className = "mermaid-btn mermaid-toggle";
    toggleBtn.textContent = "代码";
    toggleBtn.addEventListener("click", function () {
      var toSource = !card.classList.contains("is-source");
      card.classList.toggle("is-source", toSource);
      toggleBtn.textContent = toSource ? "图表" : "代码";
      toggleBtn.classList.toggle("is-on", toSource);
      // 切回图表时，如果之前没画成功，再给一次机会
      if (!toSource) requestChartRender(card);
    });

    var zoomBtn = document.createElement("button");
    zoomBtn.type = "button";
    zoomBtn.className = "mermaid-btn mermaid-zoom";
    zoomBtn.textContent = "放大";
    zoomBtn.addEventListener("click", function () {
      openChartViewer(card);
    });

    actions.appendChild(toggleBtn);
    actions.appendChild(zoomBtn);
    head.appendChild(label);
    head.appendChild(actions);

    var body = document.createElement("div");
    body.className = "mermaid-body";

    var view = document.createElement("div");
    view.className = "mermaid-view";

    var srcPre = document.createElement("pre");
    srcPre.className = "mermaid-src";
    var srcCode = document.createElement("code");
    srcCode.textContent = raw;
    srcPre.appendChild(srcCode);

    body.appendChild(view);
    body.appendChild(srcPre);

    card.appendChild(head);
    card.appendChild(body);
    preEl.replaceWith(card);

    observeChart(card);
  }

  /* 懒渲染：视口上下各扩一屏，滚到附近才画 */
  function observeChart(card) {
    if (!("IntersectionObserver" in window)) {
      requestChartRender(card);
      return;
    }
    if (!chartObserver) {
      chartObserver = new IntersectionObserver(
        function (entries) {
          for (var i = 0; i < entries.length; i++) {
            var entry = entries[i];
            if (!entry.isIntersecting) continue;
            chartObserver.unobserve(entry.target);
            requestChartRender(entry.target);
          }
        },
        // 只提前半屏左右预渲染：卡片没画之前只有一块很矮的骨架，
        // 边距放太大会一次把整篇的图全排上队，懒加载就没意义了
        { rootMargin: "50% 0px 50% 0px" }
      );
    }
    chartObserver.observe(card);
  }

  /* 所有渲染串成一条链：mermaid 内部有全局状态，并行画会互相打架 */
  function requestChartRender(card) {
    var state = card.getAttribute("data-state");
    if (state === "rendered" || state === "rendering") return;
    if (!window.mermaid) {
      card.classList.remove("is-loading");
      card.classList.add("is-source");
      return;
    }
    chartQueue = chartQueue
      .then(function () {
        return renderChart(card);
      })
      .catch(function () {
        /* 单张失败不能把整条链断掉 */
      });
  }

  function renderChart(card) {
    card.setAttribute("data-state", "rendering");
    card.classList.add("is-loading");
    applyMermaidTheme(currentThemeName());

    var view = card.querySelector(".mermaid-view");
    var topBefore = documentTop(card);
    var id = "mmd-" + ++chartSeq;

    return window.mermaid
      .render(id, card.__source)
      .then(function (result) {
        var svg = result && result.svg ? result.svg : "";
        // mermaid 自己做过一轮消毒，这里再用 SVG profile 过一遍，
        // style 标签要留着，否则节点配色全丢
        var clean = window.DOMPurify
          ? window.DOMPurify.sanitize(svg, {
              USE_PROFILES: { svg: true, svgFilters: true },
              ADD_TAGS: ["style"],
              ADD_ATTR: ["style"]
            })
          : svg;
        view.innerHTML = clean;
        if (result && typeof result.bindFunctions === "function") {
          try {
            result.bindFunctions(view);
          } catch (e) {
            /* 交互绑定失败不影响看图 */
          }
        }
        // 之前失败过的提示去掉
        var oldNote = card.querySelector(".mermaid-error");
        if (oldNote) oldNote.parentElement.removeChild(oldNote);
        card.classList.remove("is-loading");
        card.setAttribute("data-state", "rendered");
        syncWideMode(card, (result && result.diagramType) || "");
        if (card.classList.contains("is-source")) {
          // 用户在看源码，画好了也不抢视图
        }
      })
      .catch(function (err) {
        var message = (err && (err.str || err.message)) || "语法可能有误";
        // 解析失败时 mermaid 会把自带的「Syntax error」小图标留在 body 里，清掉
        var strayHost = document.getElementById("d" + id);
        if (strayHost && strayHost.parentElement) {
          strayHost.parentElement.removeChild(strayHost);
        }
        view.innerHTML = "";
        var note = document.createElement("div");
        note.className = "mermaid-error";
        note.textContent = "这张图渲染失败：" + String(message).split("\n")[0];
        // 提示放在源码上面：失败时会自动展开源码，放在 view 里就被藏起来了
        var body = card.querySelector(".mermaid-body");
        if (body) body.insertBefore(note, body.firstChild);
        // 失败就把源码摊开，方便对照着改
        card.classList.remove("is-loading");
        card.classList.add("is-source");
        card.setAttribute("data-state", "error");
        var btn = card.querySelector(".mermaid-toggle");
        if (btn) {
          btn.textContent = "图表";
          btn.classList.add("is-on");
        }
      })
      .then(function () {
        // 高度变了：图如果在视口上方，把正文拉回原位，避免阅读位置漂移
        if (!document.body.contains(card)) return; // 文档已经换掉了
        var delta = documentTop(card) - topBefore;
        if (delta && topBefore < window.scrollY) {
          window.scrollBy(0, delta);
        }
      });
  }

  /* 图太宽时改成横向滚动，别硬压到看不清 */
  function syncWideMode(card, diagramType) {
    var body = card.querySelector(".mermaid-body");
    var svg = card.querySelector(".mermaid-view > svg");
    if (!body || !svg) return;
    var intrinsic = 0;
    if (svg.viewBox && svg.viewBox.baseVal && svg.viewBox.baseVal.width) {
      intrinsic = svg.viewBox.baseVal.width;
    } else {
      var attr = parseFloat(svg.getAttribute("width") || "0");
      intrinsic = attr || (svg.getBBox ? svg.getBBox().width : 0);
    }
    var available = body.clientWidth - 24;
    // 2.5 倍以内先整体缩进卡片（大多还能看清），再宽就改成横向滚动
    var wide = intrinsic > available * 2.5;
    // 甘特图/时间线天生横着排日期，硬缩会把刻度挤成一团，直接给横向滚动。
    // 10.9.1 的 render() 不一定回传 diagramType，所以再看一眼源码第一行
    var head = (card.__source || "").replace(/^[\s]+/, "").slice(0, 16).toLowerCase();
    if (
      diagramType === "gantt" ||
      diagramType === "timeline" ||
      head.indexOf("gantt") === 0 ||
      head.indexOf("timeline") === 0
    ) {
      wide = true;
    }
    card.classList.toggle("is-wide", wide);
    // mermaid 给的是 width="100%"，光靠 max-width:none 还会被压回容器宽度，
    // 所以要显式写成原始宽度，横向滚动才有内容可滚
    if (wide) {
      svg.style.maxWidth = "none";
      svg.style.width = Math.ceil(intrinsic) + "px";
    } else {
      svg.style.maxWidth = "";
      svg.style.width = "";
    }
  }

  /* ---------------- 全屏查看（图表 / 代码共用） ----------------

     两种内容共用一套浮层：
       · 图表（svg）——默认竖屏铺满，双击/双指缩放；
       · 代码（pre）——默认「横屏样式」：内容整体顺时针转 90°，
         顶栏按钮不转（仍然竖屏方向），拿手机向右倒过来看，
         相当于横屏全屏读代码，但又不会真的让系统转屏。
     手势只作用在外层 .viewer-pan 上（translate + scale），
     旋转在内层 .viewer-content，所以拖动时内容始终跟着手指走。 */

  var overlayEl = null;
  var stageEl = null;
  var panEl = null;
  var contentEl = null;
  var titleEl = null;
  var rotateBtn = null;

  var viewScale = 1;
  var viewX = 0;
  var viewY = 0;
  var viewMinScale = 0.35;
  var viewFitScale = 1;
  var viewKind = "chart";   // chart | code
  var viewRotated = false;  // true = 横屏样式（内容顺时针 90°）
  var natW = 1;             // 内容未旋转时的尺寸（CSS px）
  var natH = 1;
  var closeTimer = null;    // 关闭动画结束后的收尾定时器

  var pointers = {};
  var pinchStart = null;
  var lastTapAt = 0;
  var lastTapX = 0;
  var lastTapY = 0;

  var VIEW_PAD = 16;
  var VIEW_MAX_SCALE = 6;

  function ensureOverlay() {
    if (overlayEl) return;

    overlayEl = document.createElement("div");
    overlayEl.className = "viewer-overlay";
    overlayEl.innerHTML =
      '<div class="viewer-bar">' +
      '<span class="viewer-title"></span>' +
      '<span class="viewer-actions">' +
      '<button type="button" class="viewer-btn viewer-rotate">横屏</button>' +
      '<button type="button" class="viewer-btn viewer-close">完成</button>' +
      "</span>" +
      "</div>" +
      '<div class="viewer-stage">' +
      '<div class="viewer-backdrop"></div>' +
      '<div class="viewer-pan"><div class="viewer-content"></div></div>' +
      "</div>" +
      '<div class="viewer-hint">双指缩放 · 拖动查看 · 双击复位</div>';
    document.body.appendChild(overlayEl);

    stageEl = overlayEl.querySelector(".viewer-stage");
    panEl = overlayEl.querySelector(".viewer-pan");
    contentEl = overlayEl.querySelector(".viewer-content");
    titleEl = overlayEl.querySelector(".viewer-title");
    rotateBtn = overlayEl.querySelector(".viewer-rotate");

    overlayEl
      .querySelector(".viewer-close")
      .addEventListener("click", function () {
        window.closeViewer();
      });
    rotateBtn.addEventListener("click", toggleRotation);
    overlayEl.addEventListener("click", function (e) {
      if (e.target === overlayEl) window.closeViewer();
    });

    bindViewerGestures();

    // 打开时工具栏会收起，可视区变大，这里跟着重新算一次比例
    window.addEventListener("resize", function () {
      if (!overlayEl.classList.contains("is-open")) return;
      applyFitLimits();
      if (viewScale <= viewFitScale * 1.05) viewScale = Math.min(viewFitScale, 1);
      viewScale = Math.min(VIEW_MAX_SCALE, Math.max(viewMinScale, viewScale));
      resetPlacement();
      applyViewTransform();
    });
  }

  function stageCenter() {
    var rect = stageEl.getBoundingClientRect();
    return {
      cx: rect.left + rect.width / 2,
      cy: rect.top + rect.height / 2,
      rect: rect
    };
  }

  /* 旋转后占的地方是宽高互换 */
  function visualSize(scale) {
    var s = scale || viewScale;
    return {
      w: (viewRotated ? natH : natW) * s,
      h: (viewRotated ? natW : natH) * s
    };
  }

  function applyViewTransform() {
    if (!panEl) return;
    panEl.style.transform =
      "translate(" + viewX + "px," + viewY + "px) scale(" + viewScale + ")";
  }

  function applyRotation() {
    if (!contentEl) return;
    if (viewRotated) contentEl.classList.add("is-rotated");
    else contentEl.classList.remove("is-rotated");
    if (rotateBtn) {
      rotateBtn.textContent = viewRotated ? "竖屏" : "横屏";
      if (viewRotated) rotateBtn.classList.add("is-strong");
      else rotateBtn.classList.remove("is-strong");
    }
  }

  /* 以屏幕点 (px,py) 为锚点缩放 */
  function zoomAt(px, py, nextScale) {
    var scale = Math.min(VIEW_MAX_SCALE, Math.max(viewMinScale, nextScale));
    if (scale === viewScale) return;
    var c = stageCenter();
    var k = scale / viewScale;
    viewX = px - c.cx - (px - c.cx - viewX) * k;
    viewY = py - c.cy - (py - c.cy - viewY) * k;
    viewScale = scale;
    clampView();
    applyViewTransform();
  }

  /* 别把内容拖到完全看不见 */
  function clampView() {
    if (!stageEl) return;
    var rect = stageEl.getBoundingClientRect();
    var s = visualSize();
    var limitX = Math.max(rect.width * 0.4, s.w / 2 + rect.width * 0.2);
    var limitY = Math.max(rect.height * 0.4, s.h / 2 + rect.height * 0.2);
    if (viewX > limitX) viewX = limitX;
    if (viewX < -limitX) viewX = -limitX;
    if (viewY > limitY) viewY = limitY;
    if (viewY < -limitY) viewY = -limitY;
  }

  /* 逐轴摆位：装得下的轴居中，装不下的轴贴「阅读方向的起点」。
     横屏样式时内容顺时针转了 90°：内容的水平方向对应屏幕竖直方向
     （阅读的左边 = 屏幕的顶边），内容的竖直方向对应屏幕水平方向
     （阅读的上边 = 屏幕的右边）。所以旋转状态下超出屏幕高度的要贴右，
     否则阅读时开头会被挤到屏幕底部，看着像跑到了左下角。 */
  function resetPlacement() {
    var rect = stageEl.getBoundingClientRect();
    var s = visualSize();
    var innerW = rect.width - VIEW_PAD * 2;
    var innerH = rect.height - VIEW_PAD * 2;
    if (viewRotated) {
      // 旋转后：内容宽度 = s.h（屏幕竖直），内容高度 = s.w（屏幕水平）
      viewY = s.h <= innerH ? 0 : VIEW_PAD - (rect.height - s.h) / 2;
      viewX = s.w <= innerW ? 0 : rect.width / 2 - VIEW_PAD - s.w / 2;
      return;
    }
    viewX = s.w <= innerW ? 0 : VIEW_PAD - (rect.width - s.w) / 2;
    viewY = s.h <= innerH ? 0 : VIEW_PAD - (rect.height - s.h) / 2;
  }

  /* 代码：整块能塞进可视区就缩到刚好放下，否则保持 1:1（字最清楚） */
  function codeFit() {
    var rect = stageEl.getBoundingClientRect();
    var w = viewRotated ? natH : natW;
    var h = viewRotated ? natW : natH;
    return Math.min(
      1,
      (rect.width - VIEW_PAD * 2) / w,
      (rect.height - VIEW_PAD * 2) / h
    );
  }

  /* 图表：竖向放不下才缩；横向不够时只有缩完不至于太小才连宽度一起收，
     否则保持 100% 让用户横向拖——像 1223×127 那种超宽图按宽度缩会变成一条细线 */
  function chartFit() {
    var rect = stageEl.getBoundingClientRect();
    var w = viewRotated ? natH : natW;
    var h = viewRotated ? natW : natH;
    var fit = Math.min(1, (rect.height - 48) / h);
    if (w * fit > rect.width - 48) {
      var fitW = (rect.width - 48) / w;
      if (fitW >= 0.55) fit = fitW;
    }
    return fit;
  }

  function currentFit() {
    return viewKind === "code" ? codeFit() : chartFit();
  }

  function applyFitLimits() {
    var fit = currentFit();
    viewFitScale = Math.max(0.15, fit);
    viewMinScale =
      viewKind === "code"
        ? Math.max(0.15, Math.min(viewFitScale, 0.5))
        : Math.min(1, viewFitScale);
  }

  /**
   * 打开全屏查看器。
   * @param {Element} sourceEl 要展示的元素（<svg> 或 <pre>）
   * @param {{kind?: string, title?: string, rotated?: boolean}} opts
   */
  function openViewer(sourceEl, opts) {
    if (!sourceEl) return;
    opts = opts || {};
    ensureOverlay();

    viewKind = opts.kind === "code" ? "code" : "chart";
    // 屏幕本身已经是横的（宽 > 高）时直接吃满宽度，不再把内容转 90°，
    // 否则「横屏样式」反而变成竖的了
    viewRotated =
      !!opts.rotated && window.innerHeight >= window.innerWidth;
    titleEl.textContent =
      opts.title || (viewKind === "code" ? "代码" : "Mermaid 图表");

    // 关键顺序：先让浮层参与排版但看不见（is-measuring → visibility: hidden），
    // 量尺寸、转方向、算比例全在「没露脸」的时候做完，最后才切到 is-open。
    // 之前是先 is-open 再 applyRotation，中间那一帧会被画出来，
    // 看起来就是「先竖屏闪一下再转成横屏」。
    // 上一次关闭的淡出还没收尾就又被打开了：先取消收尾，别让它把浮层收掉
    if (closeTimer) {
      clearTimeout(closeTimer);
      closeTimer = null;
    }
    overlayEl.classList.remove("is-open");
    overlayEl.classList.remove("is-closing");
    overlayEl.classList.add("is-measuring");
    document.body.classList.add("viewer-open");

    // 先按「未旋转、未缩放」量一遍真实尺寸，再套旋转和缩放
    contentEl.classList.remove("is-rotated");
    contentEl.innerHTML = "";
    var clone = sourceEl.cloneNode(true);
    // mermaid 卡片的源码块平时是 display:none，克隆进来要让它显形
    if (clone.classList) clone.classList.remove("mermaid-src");
    contentEl.appendChild(clone);
    panEl.style.transform = "none";

    var box = clone.getBoundingClientRect();
    natW = Math.max(1, Math.round(box.width));
    natH = Math.max(1, Math.round(box.height));

    applyRotation();
    applyFitLimits();
    // 代码默认 1:1，图表默认缩到看得全
    viewScale = viewKind === "code" ? 1 : viewFitScale;
    resetPlacement();
    applyViewTransform();

    // 到这里方向、缩放、位置都摆好了，再露出来
    overlayEl.classList.remove("is-measuring");
    overlayEl.classList.add("is-open");

    if (window.ReaderBridge && window.ReaderBridge.onOverlayOpen) {
      try {
        window.ReaderBridge.onOverlayOpen(true);
      } catch (e) {
        /* 桥不在就算了 */
      }
    }
  }

  /* 横屏样式 ⇄ 竖屏样式：只换 CSS 类，缩放和平移状态尽量保留 */
  function toggleRotation() {
    var wasFit = viewScale <= viewFitScale * 1.05;
    viewRotated = !viewRotated;
    applyRotation();
    applyFitLimits();
    if (wasFit) viewScale = Math.min(viewFitScale, 1);
    viewScale = Math.min(VIEW_MAX_SCALE, Math.max(viewMinScale, viewScale));
    resetPlacement();
    applyViewTransform();
  }

  function pointerCount() {
    var n = 0;
    for (var key in pointers) {
      if (Object.prototype.hasOwnProperty.call(pointers, key)) n++;
    }
    return n;
  }

  function pointerList() {
    var list = [];
    for (var key in pointers) {
      if (Object.prototype.hasOwnProperty.call(pointers, key)) list.push(pointers[key]);
    }
    return list;
  }

  function pinchInfo() {
    var list = pointerList();
    if (list.length < 2) return null;
    var a = list[0];
    var b = list[1];
    var dx = b.x - a.x;
    var dy = b.y - a.y;
    return {
      dist: Math.sqrt(dx * dx + dy * dy) || 1,
      cx: (a.x + b.x) / 2,
      cy: (a.y + b.y) / 2,
      scale: viewScale,
      x: viewX,
      y: viewY
    };
  }

  function bindViewerGestures() {
    stageEl.addEventListener("pointerdown", function (e) {
      try {
        stageEl.setPointerCapture(e.pointerId);
      } catch (err) {
        /* 某些 WebView 不支持，忽略 */
      }
      pointers[e.pointerId] = { x: e.clientX, y: e.clientY };
      if (pointerCount() === 2) pinchStart = pinchInfo();
    });

    stageEl.addEventListener("pointermove", function (e) {
      var p = pointers[e.pointerId];
      if (!p) return;
      var dx = e.clientX - p.x;
      var dy = e.clientY - p.y;
      p.x = e.clientX;
      p.y = e.clientY;

      if (pointerCount() === 1) {
        viewX += dx;
        viewY += dy;
        clampView();
        applyViewTransform();
      } else if (pointerCount() >= 2 && pinchStart) {
        var now = pinchInfo();
        if (!now) return;
        var k = now.dist / pinchStart.dist;
        var target = Math.min(
          VIEW_MAX_SCALE,
          Math.max(viewMinScale, pinchStart.scale * k)
        );
        // 先按起始状态还原，再以两指中点为中心缩放到目标比例
        var ratio = target / pinchStart.scale;
        var c = stageCenter();
        viewX = now.cx - c.cx - (pinchStart.cx - c.cx - pinchStart.x) * ratio;
        viewY = now.cy - c.cy - (pinchStart.cy - c.cy - pinchStart.y) * ratio;
        viewScale = target;
        clampView();
        applyViewTransform();
      }
    });

    function endPointer(e) {
      if (pointers[e.pointerId]) delete pointers[e.pointerId];
      if (pointerCount() < 2) pinchStart = null;
    }

    stageEl.addEventListener("pointerup", function (e) {
      endPointer(e);
      // 双击：在「看得全」和「看清楚」之间切换，只对单指轻点生效
      if (pointerCount() === 0 && !pinchStart) {
        var now = Date.now();
        if (now - lastTapAt < 320) {
          var dist =
            Math.abs(e.clientX - lastTapX) + Math.abs(e.clientY - lastTapY);
          if (dist < 48) {
            var atFit = viewScale <= viewFitScale * 1.05;
            var target = atFit ? Math.max(1, viewFitScale) : viewFitScale;
            zoomAt(e.clientX, e.clientY, target);
            lastTapAt = 0;
            return;
          }
        }
        lastTapAt = now;
        lastTapX = e.clientX;
        lastTapY = e.clientY;
      }
    });

    stageEl.addEventListener("pointercancel", endPointer);

    stageEl.addEventListener(
      "wheel",
      function (e) {
        e.preventDefault();
        var factor = e.deltaY < 0 ? 1.15 : 1 / 1.15;
        zoomAt(e.clientX, e.clientY, viewScale * factor);
      },
      { passive: false }
    );

    // 双指在触屏上还会触发 pinch 手势，交给上面的 pointer 事件处理，这里挡掉
    stageEl.addEventListener("gesturestart", function (e) {
      e.preventDefault();
    });
  }

  /* mermaid 卡片的「放大」：图表态看图，源码态当代码块处理 */
  function openChartViewer(card) {
    var sourceMode = card.classList.contains("is-source");
    var target = sourceMode
      ? card.querySelector(".mermaid-body > pre")
      : card.querySelector(".mermaid-view > svg");

    if (!target) {
      // 还没画出来就直接点放大：先让它画
      requestChartRender(card);
      return;
    }

    if (sourceMode) {
      openViewer(target, { kind: "code", title: "MERMAID 源码", rotated: true });
    } else {
      openViewer(target, { kind: "chart", title: "MERMAID 图表", rotated: false });
    }
  }

  function prefersReducedMotion() {
    return (
      window.matchMedia &&
      window.matchMedia("(prefers-reduced-motion: reduce)").matches
    );
  }

  /* 淡出结束后才真正收起来：去掉类、恢复滚动、把克隆的内容清掉 */
  function finishClose() {
    if (closeTimer) {
      clearTimeout(closeTimer);
      closeTimer = null;
    }
    if (!overlayEl) return;
    overlayEl.classList.remove("is-closing");
    overlayEl.classList.remove("is-open");
    overlayEl.classList.remove("is-measuring");
    document.body.classList.remove("viewer-open");
    if (contentEl) contentEl.innerHTML = "";
  }

  window.closeViewer = function () {
    if (!overlayEl) return false;
    var wasOpen = overlayEl.classList.contains("is-open");
    var wasClosing = overlayEl.classList.contains("is-closing");
    // 摆位途中被打断（比如刚好换了文档）也要收拾干净
    if (!wasOpen && !wasClosing && !overlayEl.classList.contains("is-measuring")) {
      return false;
    }
    // 工具栏要和遮罩一起淡回来，所以这一条立刻发；DOM 收尾等动画结束
    if (wasOpen && window.ReaderBridge && window.ReaderBridge.onOverlayOpen) {
      try {
        window.ReaderBridge.onOverlayOpen(false);
      } catch (e) {
        /* 桥不在就算了 */
      }
    }
    overlayEl.classList.remove("is-open");
    overlayEl.classList.remove("is-measuring");
    if (wasOpen && !prefersReducedMotion()) {
      overlayEl.classList.add("is-closing");
      if (closeTimer) clearTimeout(closeTimer);
      closeTimer = setTimeout(finishClose, 130);
    } else {
      finishClose();
    }
    return true;
  };

  /* 旧名字保留：Kotlin 侧的返回键和渲染前清理都在调它 */
  window.closeChartOverlay = window.closeViewer;


  /* 主题变了要把已经画好的图按新配色重画一遍 */
  function rerenderCharts() {
    if (!content) return;
    var cards = content.querySelectorAll(".mermaid-card[data-state='rendered']");
    for (var i = 0; i < cards.length; i++) {
      var card = cards[i];
      card.setAttribute("data-state", "pending");
      requestChartRender(card);
    }
  }

  /* 渲染之后统一做结构增强 */
  function decorate() {
    // 1. 代码块 → 卡片（mermaid 走图表卡片，其它走代码卡片）
    var codes = content.querySelectorAll("pre > code");
    for (var i = 0; i < codes.length; i++) {
      var codeEl = codes[i];
      var preEl = codeEl.parentElement;
      if (languageOf(codeEl) === "mermaid") {
        buildMermaidCard(preEl, codeEl);
      } else {
        buildCodeCard(preEl, codeEl);
      }
    }

    // 2. 表格 → 卡片（TABLE 标签 + 放大），表体仍走横向滚动容器
    var tables = content.querySelectorAll("table");
    for (var j = 0; j < tables.length; j++) {
      buildTableCard(tables[j]);
    }

    // 3. 任务列表 → 打标记（去圆点、已完成变灰由 lists.css 负责）
    //    绝大多数文档没有复选框：整段跳过，省掉一次全量 li 扫描
    if (content.querySelector("input[type='checkbox']")) {
      var items = content.querySelectorAll("li");
      for (var k = 0; k < items.length; k++) {
        var li = items[k];
        if (li.classList.contains("task")) continue;
        // 只认 li 直接子节点上的复选框，或者 li > p > 复选框
        var box = li.querySelector("input[type='checkbox']");
        if (!box) continue;
        var holder = box.parentElement;
        if (holder !== li && (!holder || holder.parentElement !== li)) continue;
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
  /* 标题上面的图是懒渲染的：从目录跳过去时，滚动途中图才画出来会把版面撑高，
     动画停在旧坐标上就落偏了。等滚动真的停下来（150ms 没新事件）再对齐一次；
     没偏就不动。用户一碰屏幕就放弃这次对齐，免得把人拽回去。
     注意不能一开始就用定时器硬对齐：平滑滚动还在跑的时候插一个 scrollTo，
     WebView 会把剩余动画叠上去，反而冲过头（实测冲了 100px 多）。 */
  var anchorTarget = null;
  var anchorSettleTimer = 0;

  window.addEventListener("scroll", function () {
    if (!anchorTarget) return;
    if (anchorSettleTimer) clearTimeout(anchorSettleTimer);
    anchorSettleTimer = setTimeout(function () {
      var el = anchorTarget;
      anchorTarget = null;
      if (!el || !document.body.contains(el)) return;
      var target = Math.max(0, documentTop(el) - APP_BAR);
      if (Math.abs(window.scrollY - target) > 4) window.scrollTo(0, target);
    }, 150);
  }, { passive: true });

  window.addEventListener("touchstart", function () { anchorTarget = null; }, { passive: true });
  window.addEventListener("wheel", function () { anchorTarget = null; }, { passive: true });
  window.addEventListener("keydown", function () { anchorTarget = null; });

  window.scrollToAnchor = function (anchor) {
    var el = anchor ? document.getElementById(anchor) : null;
    if (!el) return false;
    anchorTarget = el;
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

  /* 当前读到哪个标题：屏幕顶部（让出工具栏）再往下 60px 以内、
     文档里最后一个已经滚过去的标题。保存阅读位置和目录里锁定当前项
     用的是同一个判断，所以两边不会对不上。 */
  function currentHeadingIndex() {
    if (!headingEls.length) return -1;
    var limit = 60;
    var line = window.scrollY + APP_BAR + limit;

    // 标题在文档里是按顺序往下排的，所以直接二分：
    // 上千个标题时逐个数一遍 getBoundingClientRect 要 30ms+，二分只要十来次
    var lo = 0;
    var hi = headingEls.length - 1;
    var chosen = -1;
    while (lo <= hi) {
      var mid = (lo + hi) >> 1;
      if (documentTop(headingEls[mid].el) <= line) {
        chosen = mid;
        lo = mid + 1;
      } else {
        hi = mid - 1;
      }
    }
    return chosen;
  }

  /* Android 侧在打开目录之前调这个，拿到的下标就是目录里的第几项 */
  window.getCurrentHeadingIndex = currentHeadingIndex;

  window.getReadingPosition = function () {
    var max = document.documentElement.scrollHeight - window.innerHeight;
    var ratio = max > 0 ? Math.min(1, Math.max(0, window.scrollY / max)) : 0;
    var position = { ratio: ratio, anchor: "", anchorIndex: 0, anchorOffset: 0 };
    if (!headingEls.length) return position;

    // 找屏幕顶部上方最近的标题（第一个标题之前的正文就没有锚点，只剩比例）
    // 顶部那段被工具栏盖住了，参照点往下让出 APP_BAR
    var top = window.scrollY + APP_BAR;
    var chosen = currentHeadingIndex();
    if (chosen < 0) return position;

    var start = documentTop(headingEls[chosen].el);
    var end = (chosen + 1 < headingEls.length)
      ? documentTop(headingEls[chosen + 1].el)
      : document.documentElement.scrollHeight;
    var span = end - start;

    position.anchor = headingEls[chosen].text;
    position.anchorIndex = headingEls[chosen].sameTextIndex;
    position.anchorOffset = span > 0
      ? Math.min(1, Math.max(0, (top - start) / span))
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
    // 减去工具栏高度：让那一节的开头顶在工具栏下面，而不是被它挡住
    window.scrollTo(0, Math.max(0, Math.round(start + (end - start) * offset - APP_BAR)));
    return "anchor";
  };

  /* 滚动时节流上报：停手 1 秒后告诉 Android 侧当前位置（只进内存，不写盘） */
  var positionTimer = null;
  var positionEnabled = false;

  window.addEventListener("scroll", function () {
    scheduleProgress();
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
    var next = name === "light" ? "light" : "dark";
    var prev = document.documentElement.getAttribute("data-theme");
    document.documentElement.setAttribute("data-theme", next);
    // 每次页面加载完 Android 都会调一次，颜色没变就别把图重画一遍
    if (prev === next) return;
    if (mermaidTheme && mermaidTheme !== next) {
      applyMermaidTheme(next);
      rerenderCharts();
    }
  };

  /* 还没打开过文件时的引导页：把 index.html 里的 <template> 复制进来，接上两个按钮 */
  window.showWelcome = function () {
    var template = document.getElementById("welcome");
    if (!template) return;

    document.body.classList.add("is-welcome");
    window.closeChartOverlay();
    if (chartObserver) {
      chartObserver.disconnect();
      chartObserver = null;
    }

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
    updateProgress();
    // 引导页没有标题，目录要清空
    reportToc({ minLevel: 1, items: [] });
  };

  /* Android 侧调用的入口 */
  window.renderMarkdown = function (markdown, positionJson, exact) {
    var started = performance.now();
    document.body.classList.remove("is-welcome");
    // 换文档时如果还开着看图浮层，先关掉，别让浮层里留着上一篇的图
    window.closeChartOverlay();
    // 顺手把浮层的 DOM 先建好（display:none，不影响排版），
    // 免得第一次点「放大」时才创建，那一帧容易闪
    ensureOverlay();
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

    // 上一轮的代码卡片和观察者都作废
    codeCards = [];
    if (hlObserver) {
      hlObserver.disconnect();
      hlObserver = null;
    }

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
    // 位置恢复之后再给这一屏上色，保证首帧就是有颜色的
    highlightNearViewport();
    updateProgress();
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
