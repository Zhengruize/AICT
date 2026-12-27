(function () {
  const el = document.getElementById("messages");
  const empty = document.getElementById("empty");
  let currentMessages = [];

  function esc(s) { return AictMd.escapeHtml(s); }

  function post(payload) {
    try {
      if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.aict) {
        window.webkit.messageHandlers.aict.postMessage(JSON.stringify(payload));
      }
    } catch (e) {}
  }

  function fmtTime(ms) {
    try {
      const d = new Date(ms);
      const p = (n) => String(n).padStart(2, "0");
      return p(d.getMonth() + 1) + "-" + p(d.getDate()) + " " + p(d.getHours()) + ":" + p(d.getMinutes());
    } catch (e) { return ""; }
  }

  function renderAttachments(attachments) {
    if (!attachments || !attachments.length) return "";
    let html = '<div class="attachments">';
    for (const a of attachments) {
      html += '<div class="attachment">';
      if (a.dataUrl) {
        html += '<img src="' + a.dataUrl + '" alt="' + esc(a.name) + '">';
      } else {
        html += esc(a.label || a.name || a.type || "附件");
      }
      if (a.dataUrl) html += '<div>' + esc(a.label || a.name || "") + "</div>";
      html += "</div>";
    }
    html += "</div>";
    return html;
  }

  function renderToolRun(run) {
    let html = '<div class="tool-card">';
    html += '<div class="tool-head">工具 <span class="tool-name">' + esc(run.name || "") + "</span>"
      + (run.status ? " · " + esc(run.status) : "") + "</div>";
    if (run.error) {
      html += '<div class="error">' + esc(run.error) + "</div>";
    }
    if (run.resultText) {
      html += '<details><summary>工具结果</summary><pre>' + esc(run.resultText) + "</pre></details>";
    }
    if (run.asset) {
      html += '<div class="tool-asset"><div class="tool-head">素材：' + esc(run.asset.title || run.asset.id || "") + "</div>";
      if (run.imagePng) {
        html += '<img src="data:image/png;base64,' + run.imagePng + '" alt="asset">';
      } else if (run.asset.svg) {
        html += run.asset.svg;
      }
      html += "</div>";
    }
    if (run.viewingAssetId && !run.imagePng && run.asset && run.asset.svg) {
      html += '<div class="tool-asset">' + run.asset.svg + "</div>";
    }
    html += "</div>";
    return html;
  }

  function renderSearch(search) {
    if (!search) return "";
    let html = '<details><summary>联网搜索';
    if (search.query) html += "：" + esc(search.query);
    html += "</summary>";
    if (search.error) html += '<div class="error">' + esc(search.error) + "</div>";
    if (search.results && search.results.length) {
      html += "<ul>";
      for (const r of search.results) {
        html += "<li>";
        if (r.url) html += '<a href="' + esc(r.url) + '">' + esc(r.title || r.url) + "</a>";
        else html += esc(r.title || "");
        if (r.snippet) html += "<div>" + esc(r.snippet) + "</div>";
        html += "</li>";
      }
      html += "</ul>";
    }
    html += "</details>";
    return html;
  }

  function renderUsage(u) {
    if (!u) return "";
    const total = u.totalTokens || 0;
    if (!total && !u.inputTokens && !u.outputTokens) return "";
    return '<div class="usage">tokens：输入 ' + (u.inputTokens || 0) + " · 输出 " + (u.outputTokens || 0) + " · 共 " + total + "</div>";
  }

  function msgHtml(m, index, total, obj) {
    const isUser = m.role === "USER" || m.role === "user" || m.role === 0;
    const roleCls = isUser ? "user" : "assistant";
    const streamingThis = !!obj.streaming && obj.streamingMessageId === m.id;
    let html = '<div class="msg ' + roleCls + '" data-id="' + esc(m.id || "") + '">';
    html += '<div class="msg-head"><span class="role">' + (isUser ? "你" : "助手") + "</span>";
    const metaParts = [];
    if (m.providerName) metaParts.push(m.providerName);
    if (m.modelId) metaParts.push(m.modelId);
    if (m.createdAt) metaParts.push(fmtTime(m.createdAt));
    html += '<span class="meta">' + esc(metaParts.join(" · ")) + "</span>";
    html += '<span class="actions">';
    html += '<button data-act="copy">复制</button>';
    if (isUser) html += '<button data-act="edit">编辑并分支</button>';
    if (!isUser && !obj.streaming && index === total - 1) html += '<button data-act="regenerate">重新生成</button>';
    html += "</span></div>";

    if (m.reasoning) {
      html += '<details class="reasoning"><summary>思考过程</summary><div class="md">' + AictMd.render(m.reasoning) + "</div></details>";
    }
    if (m.processText) {
      html += '<details class="process"><summary>过程文字</summary><div class="md">' + AictMd.render(m.processText) + "</div></details>";
    }
    const runs = m.toolRuns || [];
    for (const r of runs) html += renderToolRun(r);
    const text = m.content || "";
    if (text || (streamingThis && !isUser)) {
      html += '<div class="content md' + (streamingThis ? " cursor" : "") + '">' + AictMd.render(text || "…") + "</div>";
    }
    html += renderAttachments(m.attachments);
    html += renderSearch(m.search);
    if (m.error) html += '<div class="error">' + esc(m.error) + "</div>";
    if (m.stopped) html += '<div class="stopped">已手动停止生成</div>';
    html += renderUsage(m.usage);
    html += "</div>";
    return html;
  }

  function render(obj) {
    const nearBottom = (window.innerHeight + window.scrollY) >= (document.documentElement.scrollHeight - 80);
    const messages = (obj && obj.messages) || [];
    currentMessages = messages;
    if (!messages.length) {
      el.innerHTML = "";
      empty.style.display = "block";
      return;
    }
    empty.style.display = "none";
    let html = "";
    for (let i = 0; i < messages.length; i++) {
      html += msgHtml(messages[i], i, messages.length, obj || {});
    }
    el.innerHTML = html;
    if (nearBottom || (obj && obj.streaming)) {
      window.scrollTo(0, document.documentElement.scrollHeight);
    }
  }

  window.aictPush = function (obj) {
    try { render(obj); } catch (e) {
      el.innerHTML = '<div class="error">渲染失败：' + esc(e && e.message ? e.message : String(e)) + "</div>";
    }
  };

  document.addEventListener("click", function (ev) {
    const btn = ev.target.closest ? ev.target.closest("button[data-act]") : null;
    if (btn) {
      const msgEl = btn.closest(".msg");
      const id = msgEl ? msgEl.getAttribute("data-id") : "";
      const act = btn.getAttribute("data-act");
      const m = currentMessages.find((x) => x.id === id);
      if (act === "copy" && m) {
        post({ action: "copy", text: m.content || "" });
      } else if (act === "edit" && m) {
        post({ action: "edit", messageId: m.id, text: m.content || "" });
      } else if (act === "regenerate") {
        post({ action: "regenerate" });
      }
      ev.preventDefault();
      return;
    }
    const a = ev.target.closest ? ev.target.closest("a[href]") : null;
    if (a) {
      const href = a.getAttribute("href") || "";
      if (/^(https?:|mailto:)/i.test(href)) {
        post({ action: "openUrl", url: href });
        ev.preventDefault();
      }
    }
  });
})();
