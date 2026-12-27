(function () {
  const cfg = window.__AICT_PANEL || { pluginId: "", panelId: "", token: "" };
  const qs = (extra) => {
    let s = "?pluginId=" + encodeURIComponent(cfg.pluginId) + "&panelId=" + encodeURIComponent(cfg.panelId);
    if (cfg.token) s += "&token=" + encodeURIComponent(cfg.token);
    if (extra) s += "&" + extra;
    return s;
  };
  function xhrSync(method, url, body) {
    const xhr = new XMLHttpRequest();
    xhr.open(method, url, false);
    if (body != null) xhr.setRequestHeader("Content-Type", "application/json");
    xhr.send(body == null ? null : JSON.stringify(body));
    return xhr;
  }
  function withToken(body) {
    return Object.assign({ token: cfg.token }, body);
  }
  function getJsonString(url) {
    const xhr = xhrSync("GET", url, null);
    if (xhr.status >= 200 && xhr.status < 300) return xhr.responseText;
    throw new Error(xhr.responseText || ("HTTP " + xhr.status));
  }
  function postJson(url, body) {
    const xhr = xhrSync("POST", url, withToken(body));
    if (xhr.status >= 200 && xhr.status < 300) return xhr.responseText;
    throw new Error(xhr.responseText || ("HTTP " + xhr.status));
  }
  window.AictPanel = {
    getConfig: function () {
      return getJsonString("/api/panel/config" + qs());
    },
    storageGet: function (key) {
      const xhr = xhrSync("GET", "/api/panel/storage/get" + qs("key=" + encodeURIComponent(String(key == null ? "" : key))), null);
      if (xhr.status === 204) return null;
      if (xhr.status >= 200 && xhr.status < 300) return xhr.responseText;
      throw new Error(xhr.responseText || ("HTTP " + xhr.status));
    },
    storageSet: function (key, value) {
      postJson("/api/panel/storage/set", {
        pluginId: cfg.pluginId, panelId: cfg.panelId,
        key: String(key == null ? "" : key),
        value: String(value == null ? "" : value)
      });
    },
    storageRemove: function (key) {
      postJson("/api/panel/storage/remove", {
        pluginId: cfg.pluginId, panelId: cfg.panelId,
        key: String(key == null ? "" : key)
      });
    },
    call: function (action, dataJson) {
      return postJson("/api/panel/call", {
        pluginId: cfg.pluginId, panelId: cfg.panelId,
        action: String(action == null ? "" : action),
        dataJson: String(dataJson == null ? "{}" : dataJson)
      });
    },
    log: function (message) {
      try {
        postJson("/api/panel/log", {
          pluginId: cfg.pluginId, panelId: cfg.panelId,
          message: String(message == null ? "" : message)
        });
      } catch (e) {}
    },
    notify: function (message) {
      try {
        postJson("/api/panel/notify", {
          pluginId: cfg.pluginId, panelId: cfg.panelId,
          message: String(message == null ? "" : message)
        });
      } catch (e) {}
    }
  };
})();
