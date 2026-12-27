(function () {
  function escapeHtml(s) {
    return String(s == null ? "" : s)
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;")
      .replace(/'/g, "&#39;");
  }

  function renderMarkdown(src) {
    const text = String(src == null ? "" : src);
    if (!text) return "";
    const math = [];
    function addMath(tex, display) {
      const id = math.length;
      math.push({ tex: tex.trim(), display: display });
      return "@@AICTMATH" + id + "@@";
    }

    // 按围栏代码块切分，避免代码块内的 $ / $$ 被当作公式
    const parts = text.split(/(```[\s\S]*?```|~~~[\s\S]*?~~~)/g);
    for (let i = 0; i < parts.length; i += 2) {
      let seg = parts[i];
      // 块级公式：$$...$$ 与 \[...\]
      seg = seg.replace(/\$\$([\s\S]+?)\$\$/g, (m, tex) => addMath(tex, true));
      seg = seg.replace(/\\\[([\s\S]+?)\\\]/g, (m, tex) => addMath(tex, true));
      // 行内公式：\(...\) 与 $...$
      seg = seg.replace(/\\\(([\s\S]+?)\\\)/g, (m, tex) => addMath(tex, false));
      seg = seg.replace(/(^|[^\\$])\$(?!\s)([^$\n]+?)(?<!\s)\$/g, (m, pre, tex) => {
        if (/^\d[\d,.]*$/.test(tex.trim())) return m;
        return pre + addMath(tex, false);
      });
      parts[i] = seg;
    }
    const joined = parts.join("");
    let html = marked.parse(joined, { gfm: true, breaks: true });

    html = html.replace(/@@AICTMATH(\d+)@@/g, (m, idStr) => {
      const item = math[Number(idStr)];
      if (!item) return m;
      try {
        const rendered = katex.renderToString(item.tex, {
          displayMode: item.display,
          throwOnError: false,
          strict: "ignore",
        });
        return item.display ? '<div class="math-block">' + rendered + "</div>" : rendered;
      } catch (e) {
        return '<code class="math-error">' + escapeHtml(item.tex) + "</code>";
      }
    });
    return html;
  }

  window.AictMd = { render: renderMarkdown, escapeHtml: escapeHtml };
})();
