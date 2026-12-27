(function () {
  function post(payload) {
    try {
      if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.aict) {
        window.webkit.messageHandlers.aict.postMessage(JSON.stringify(payload));
      }
    } catch (e) {}
  }
  window.aictSetMarkdown = function (text) {
    const doc = document.getElementById("doc");
    doc.innerHTML = AictMd.render(text || "");
    window.scrollTo(0, 0);
  };
  document.addEventListener("click", function (ev) {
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
