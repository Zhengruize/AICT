// 插件工坊（com.aict.forge）——让 AICT 自己给自己开发 JS 插件
// 工具对外名：plugin_com_aict_forge_<id> 。宿主 V5.1+ 的 JS 运行时是常驻作用域 + 单线程串行队列：入口脚本只在 describe 时执行一次，顶层变量/函数跨调用保留；但超时或异常会重建作用域并丢失顶层状态（可靠持久化请用 ctx.storage）；插件在自己的宿主回调中重入自身时使用临时作用域，不共享顶层变量。
// 所有项目文件都保存在本插件私有目录：~/projects/<插件id>/...，打包产物在 ~/dist/<id>-<version>.zip

var PERM_KEYS = ["network", "filesystem", "java", "tools", "providers", "hooks", "sessions", "settings", "search", "ui", "storage", "core", "plugins", "dex"];
var SETTING_TYPES = ["text", "textarea", "password", "switch", "number", "select"];

function str(v) { return v === undefined || v === null ? "" : String(v); }
function fail(msg) { throw new Error(msg); }
function isArray(v) { return Object.prototype.toString.call(v) === "[object Array]"; }
function trim(s) { return String(s).replace(/^\s+|\s+$/g, ""); }
function pad2(n) { return n < 10 ? "0" + n : "" + n; }
function repeatStr(ch, n) { var s = ""; for (var i = 0; i < n; i++) s += ch; return s; }
function cmpVer(a, b) {
  var pa = String(a).split("."), pb = String(b).split(".");
  for (var i = 0; i < 3; i++) {
    var x = parseInt(pa[i] || "0", 10) || 0, y = parseInt(pb[i] || "0", 10) || 0;
    if (x !== y) return x < y ? -1 : 1;
  }
  return 0;
}

// ---------------- 路径与项目读取 ----------------

function checkProjectId(raw) {
  var id = trim(str(raw));
  if (!/^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$/.test(id)) fail("项目 id 不合法：需 2–64 位字母/数字/._-，且以字母或数字开头（收到：" + id + "）");
  return id;
}

function normalizeRel(raw) {
  var p = trim(str(raw)).replace(/\\/g, "/");
  if (!p || p.charAt(0) === "/" || p.indexOf("://") >= 0 || p.indexOf("\u0000") >= 0) return null;
  var segs = p.split("/");
  for (var i = 0; i < segs.length; i++) {
    var s = segs[i];
    if (s === "" || s === "." || s === ".." || s.indexOf(":") >= 0) return null;
  }
  return segs.join("/");
}

function checkRel(raw) {
  var rel = normalizeRel(raw);
  if (rel === null) fail("文件路径不合法：" + str(raw) + "（必须是项目内相对路径，不能含 ..、绝对路径、冒号或反斜杠）");
  return rel;
}

function rootOf(pid) { return "~/projects/" + pid; }

function walkFiles(ctx, absDir, relPrefix, acc) {
  var entries = ctx.files.list(absDir);
  for (var i = 0; i < entries.length; i++) {
    var e = entries[i];
    var rel = relPrefix ? relPrefix + "/" + e.name : e.name;
    if (e.isDir) walkFiles(ctx, e.path, rel, acc);
    else acc.push({ rel: rel, abs: e.path, size: e.size });
  }
}

function projectFiles(ctx, pid) {
  var root = rootOf(pid);
  if (!ctx.files.exists(root)) fail("项目不存在：" + pid + "（请先用 forge_init 创建）");
  var st = ctx.files.stat(root);
  var out = [];
  walkFiles(ctx, st.path, "", out);
  out.sort(function (a, b) { return a.rel < b.rel ? -1 : (a.rel > b.rel ? 1 : 0); });
  return { root: root, rootAbs: st.path, files: out };
}

function projectIndex(pf) {
  var byRel = {};
  for (var i = 0; i < pf.files.length; i++) byRel[pf.files[i].rel] = pf.files[i];
  return byRel;
}

// ---------------- 校验 ----------------

function hasPermission(manifest, key) {
  var perms = isArray(manifest.permissions) ? manifest.permissions : [];
  for (var i = 0; i < perms.length; i++) {
    var k = trim(str(perms[i])).split(":")[0].toLowerCase();
    if (k === "*" || k === key) return true;
  }
  return false;
}

function scanIds(content, marker) {
  var ids = [];
  var idx = 0;
  while (true) {
    var p = content.indexOf(marker, idx);
    if (p < 0) break;
    var seg = content.slice(p, p + 500);
    var mm = /\bid\s*:\s*["']([^"']+)["']/.exec(seg);
    if (mm) ids.push(mm[1]);
    idx = p + marker.length;
  }
  return ids;
}

function scanFirstArg(content, marker) {
  var ids = [];
  var re = new RegExp(marker.replace(/\./g, "\\.") + "\\s*\\(\\s*[\"']([^\"']+)[\"']", "g");
  var m;
  while ((m = re.exec(content)) !== null) ids.push(m[1]);
  return ids;
}

function scanCount(content, pattern) {
  var m = content.match(pattern);
  return m ? m.length : 0;
}

function validateProject(ctx, pid) {
  var errors = [];
  var warnings = [];
  var pf = projectFiles(ctx, pid);
  var byRel = projectIndex(pf);
  var totalBytes = 0;
  for (var fi = 0; fi < pf.files.length; fi++) totalBytes += pf.files[fi].size;
  var manifest = null;
  var features = { tools: [], hooks: 0, providers: 0, protocols: 0, actions: [], themes: [], panelHandlers: [] };

  if (pf.files.length > 400) errors.push("项目文件数 " + pf.files.length + " 超过 zip 条目上限 400");
  for (var x = 0; x < pf.files.length; x++) {
    if (pf.files[x].size > 16 * 1024 * 1024) errors.push("文件过大（单文件上限 16MB）：" + pf.files[x].rel);
  }
  if (totalBytes > 40 * 1024 * 1024) errors.push("项目总体积超过 40MB 上限");
  if (totalBytes + pf.files.length * 160 + 22 > 25 * 1024 * 1024) errors.push("打包后的 zip 预计超过 25MB 上限");

  if (!byRel["plugin.json"]) {
    errors.push("项目根目录缺少 plugin.json");
    return { ok: false, errors: errors, warnings: warnings, manifest: null, features: features, stats: { files: pf.files.length, totalBytes: totalBytes }, files: pf.files };
  }

  var raw = ctx.files.read(rootOf(pid) + "/plugin.json");
  try {
    manifest = JSON.parse(raw);
  } catch (e) {
    errors.push("plugin.json 不是合法 JSON：" + e.message);
    return { ok: false, errors: errors, warnings: warnings, manifest: null, features: features, stats: { files: pf.files.length, totalBytes: totalBytes }, files: pf.files };
  }
  if (!manifest || typeof manifest !== "object" || isArray(manifest)) {
    errors.push("plugin.json 顶层必须是 JSON 对象");
    return { ok: false, errors: errors, warnings: warnings, manifest: null, features: features, stats: { files: pf.files.length, totalBytes: totalBytes }, files: pf.files };
  }

  if (manifest.schemaVersion !== 1) errors.push("schemaVersion 必须为 1（当前：" + str(manifest.schemaVersion) + "）");
  var mid = trim(str(manifest.id));
  if (!/^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$/.test(mid)) errors.push("id 不合法：需 2–64 位字母/数字/._-，且以字母或数字开头");
  if (mid && mid !== pid) warnings.push("清单 id（" + mid + "）与项目目录名（" + pid + "）不一致，建议保持一致");
  if (!trim(str(manifest.name))) errors.push("缺少 name");
  if (!trim(str(manifest.version))) errors.push("缺少 version");
  var runtime = trim(str(manifest.runtime || "js")).toLowerCase();
  if (runtime !== "js") errors.push("插件工坊只支持 JS 插件（runtime 必须为 js；DEX 需要 javac+d8，无法在设备上生成）");

  var entry = normalizeRel(str(manifest.entry || "main.js"));
  if (entry === null) errors.push("entry 路径不合法：" + str(manifest.entry));
  else if (!byRel[entry]) errors.push("找不到入口文件：" + entry);

  var perms = manifest.permissions === undefined ? [] : manifest.permissions;
  if (!isArray(perms)) { errors.push("permissions 必须是字符串数组"); perms = []; }
  for (var pi = 0; pi < perms.length; pi++) {
    var pv = trim(str(perms[pi]));
    if (!pv) continue;
    if (pv === "*") continue;
    var pk = pv.split(":")[0].toLowerCase();
    if (PERM_KEYS.indexOf(pk) < 0) warnings.push("permissions 含未知权限：" + pv + "（可用：" + PERM_KEYS.join("/") + " 或 *）");
  }

  var domains = manifest.networkDomains === undefined ? [] : manifest.networkDomains;
  if (!isArray(domains)) { errors.push("networkDomains 必须是字符串数组"); domains = []; }
  for (var di = 0; di < domains.length; di++) {
    var dv = trim(str(domains[di]));
    if (dv === "*") continue;
    if (!/^(\*\.)?[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$/i.test(dv)) {
      warnings.push("networkDomains 域名格式可能不合法：" + dv + "（示例：api.example.com 或 *.example.com）");
    }
  }

  var settings = manifest.settings === undefined ? [] : manifest.settings;
  if (!isArray(settings)) { errors.push("settings 必须是数组"); settings = []; }
  var settingKeys = {};
  if (settings.length > 30) warnings.push("settings 字段较多（" + settings.length + " 个），配置页会比较长");
  for (var si = 0; si < settings.length; si++) {
    var f = settings[si];
    if (!f || typeof f !== "object") { errors.push("settings[" + si + "] 必须是对象"); continue; }
    var key = trim(str(f.key));
    if (!/^[A-Za-z0-9_.-]{1,40}$/.test(key)) errors.push("配置字段 key 不合法：" + key + "（1–40 位字母/数字/_.-）");
    else if (settingKeys[key]) errors.push("配置字段 key 重复：" + key);
    settingKeys[key] = true;
    if (!trim(str(f.label))) errors.push("配置字段 " + key + " 缺少 label");
    var ft = trim(str(f.type || "text")).toLowerCase();
    if (SETTING_TYPES.indexOf(ft) < 0) errors.push("配置字段 " + key + " 的 type 不支持：" + str(f.type) + "（可用：text/textarea/password/switch/number/select）");
    if (ft === "select" && (!isArray(f.options) || f.options.length === 0)) errors.push("select 字段 " + key + " 需要非空的 options 数组");
  }

  var panels = manifest.panels === undefined ? [] : manifest.panels;
  if (!isArray(panels)) { errors.push("panels 必须是数组"); panels = []; }
  var panelIds = {};
  for (var qi = 0; qi < panels.length; qi++) {
    var pp = panels[qi];
    if (!pp || typeof pp !== "object") { errors.push("panels[" + qi + "] 必须是对象"); continue; }
    var pid2 = trim(str(pp.id));
    if (!/^[A-Za-z0-9_.-]{1,40}$/.test(pid2)) errors.push("面板 id 不合法：" + pid2);
    else if (panelIds[pid2]) errors.push("面板 id 重复：" + pid2);
    panelIds[pid2] = true;
    if (!trim(str(pp.title))) errors.push("面板 " + pid2 + " 缺少 title");
    var pentry = normalizeRel(str(pp.entry));
    if (pentry === null) errors.push("面板入口路径不合法：" + str(pp.entry));
    else {
      if (!byRel[pentry]) errors.push("找不到面板文件：" + pentry);
      if (!/\.html?$/i.test(pentry)) errors.push("面板入口必须是 .html/.htm 文件：" + pentry);
    }
  }

  var hostVer = "";
  try { var ai = ctx.host("app.info", {}); if (ai && ai.versionName) hostVer = str(ai.versionName); } catch (e) {}
  if (manifest.minHostVersion !== undefined && trim(str(manifest.minHostVersion)) !== "") {
    var mhv = trim(str(manifest.minHostVersion));
    if (!/^\d+\.\d+(\.\d+)?$/.test(mhv)) errors.push("minHostVersion 格式不合法：" + mhv + "（示例：5.1.0）");
    else if (hostVer && cmpVer(hostVer, mhv) < 0) errors.push("minHostVersion（" + mhv + "）高于当前宿主版本 " + hostVer + "，宿主会拒绝安装/加载");
  }
  var deps = manifest.dependencies === undefined ? [] : manifest.dependencies;
  if (!isArray(deps)) { errors.push("dependencies 必须是字符串数组"); deps = []; }
  else {
    if (deps.length > 30) errors.push("dependencies 最多 30 项（当前 " + deps.length + "）");
    for (var dpi = 0; dpi < deps.length; dpi++) {
      var dtxt = trim(str(deps[dpi]));
      var dm = /^([A-Za-z0-9][A-Za-z0-9._-]{1,63})(?:>=(\d+\.\d+(?:\.\d+)?))?$/.exec(dtxt);
      if (!dm) errors.push("dependencies[" + dpi + "] 格式不合法：" + dtxt + "（应为 插件id 或 插件id>=1.2.0）");
      else if (mid && dm[1] === mid) warnings.push("dependencies 里包含插件自身 id：" + dm[1]);
    }
  }

  var script = entry && byRel[entry] ? ctx.files.read(rootOf(pid) + "/" + entry) : "";
  features.tools = scanIds(script, "AICT.registerTool").concat(scanIds(script, "Aict.registerTool"));
  features.actions = scanIds(script, "AICT.registerAction").concat(scanIds(script, "Aict.registerAction"));
  features.themes = scanIds(script, "AICT.registerTheme").concat(scanIds(script, "Aict.registerTheme"));
  features.panelHandlers = scanFirstArg(script, "AICT.registerPanelHandler").concat(scanFirstArg(script, "Aict.registerPanelHandler"));
  features.hooks = scanCount(script, /(?:AICT|Aict)\.registerHook\s*\(|(?:AICT|Aict)\.on\s*\(/g);
  features.providers = scanCount(script, /(?:AICT|Aict)\.registerProvider\s*\(/g);
  features.protocols = scanCount(script, /(?:AICT|Aict)\.registerProtocol\s*\(/g);

  if (entry && byRel[entry]) {
    if (trim(script) === "") warnings.push("入口脚本 " + entry + " 为空");
    else if (script.indexOf("AICT.") < 0 && script.indexOf("Aict.") < 0) warnings.push("入口脚本没有调用任何 AICT.* 注册接口（插件将什么都不做）");
    if (script.indexOf("console.log") >= 0) warnings.push("沙箱里的 console.log 不会输出内容，请改用 ctx.log(...) 写插件日志");
    if (/=>|\?\.|\?\?|\basync\b|\bawait\b|\bclass\s+\w+/.test(script)) {
      warnings.push("脚本里出现了箭头函数/可选链/空值合并/async/await/class 等较新语法；Rhino 支持有限，建议改用 var + function 的 ES5 写法");
    }
    if (features.tools.length > 0 && !hasPermission(manifest, "tools")) warnings.push("脚本注册了工具，但 permissions 未声明 tools（模型将无法调用）");
    if (features.hooks > 0 && !hasPermission(manifest, "hooks")) warnings.push("脚本注册了钩子，但 permissions 未声明 hooks（钩子不会触发）");
    if ((features.providers > 0 || features.protocols > 0) && !hasPermission(manifest, "providers")) warnings.push("脚本注册了提供商/协议，但 permissions 未声明 providers");
    if ((features.actions.length > 0 || features.themes.length > 0 || features.panelHandlers.length > 0) && !hasPermission(manifest, "ui")) {
      warnings.push("脚本注册了动作/主题/面板处理器，但 permissions 未声明 ui（对应功能不可用）");
    }
    if (panels.length > 0 && features.panelHandlers.length === 0) warnings.push("清单声明了面板，但入口脚本没有调用 AICT.registerPanelHandler");
    if (features.panelHandlers.length > 0 && panels.length === 0) warnings.push("入口脚本注册了面板处理器，但清单 panels 为空（面板无法打开）");
    if (/(ctx\.files|AICT\.files|Aict\.files)/.test(script) && !hasPermission(manifest, "filesystem")) warnings.push("脚本使用了 ctx.files/AICT.files，但 permissions 未声明 filesystem");
    if (/(ctx\.http|AICT\.host\s*\(\s*["']http["']|Aict\.host\s*\(\s*["']http["']|AICT\.registerProtocol|Aict\.registerProtocol)/.test(script) && !hasPermission(manifest, "network")) warnings.push("脚本使用了网络能力，但 permissions 未声明 network");
    if (/(ctx\.settings|AICT\.settings|Aict\.settings|["']settings\.)/.test(script) && !hasPermission(manifest, "settings")) warnings.push("脚本使用了设置读写，但 permissions 未声明 settings");
    if (/(ctx\.sessions|AICT\.sessions|Aict\.sessions|["']sessions\.)/.test(script) && !hasPermission(manifest, "sessions")) warnings.push("脚本使用了会话读写，但 permissions 未声明 sessions");
    if (/(ctx\.search|AICT\.search|Aict\.search|["']search\.)/.test(script) && !hasPermission(manifest, "search")) warnings.push("脚本使用了搜索服务管理，但 permissions 未声明 search");
    if (/(ctx\.providers|AICT\.providers|Aict\.providers|["']providers\.)/.test(script) && !hasPermission(manifest, "providers")) warnings.push("脚本使用了提供商管理，但 permissions 未声明 providers");
    if (/["']plugins\.install["']/.test(script) && !hasPermission(manifest, "plugins")) warnings.push("脚本调用了 plugins.install，但 permissions 未声明 plugins");
    // 检查写死的宿主方法名是否存在（防止模型臆造 ui.prompt / ui.confirm 等不存在的 API）
    var knownHost = ("app.info settings.get settings.update providers.list providers.add providers.update providers.remove providers.setApiKey providers.getApiKey providers.setCurrent " +
      "search.list search.add search.update search.remove search.setApiKey search.setCurrent sessions.list sessions.get sessions.create sessions.update sessions.remove " +
      "tools.list tools.call files.read files.readBase64 files.write files.writeBase64 files.append files.exists files.delete files.mkdirs files.list files.stat " +
      "ui.notify ui.setThemeColor ui.dialog ui.ask plugins.list plugins.install http").split(" ");
    var hostRe = /(?:ctx\.host|AICT\.host|Aict\.host)\s*\(\s*["']([A-Za-z]+\.[A-Za-z]+)["']/g;
    var hostMatch;
    var seenBadHost = {};
    while ((hostMatch = hostRe.exec(script)) !== null) {
      var hm = hostMatch[1];
      if (knownHost.indexOf(hm) < 0 && !seenBadHost[hm]) {
        seenBadHost[hm] = true;
        warnings.push("调用了未知宿主方法 " + hm + "（宿主会返回未知方法错误）；弹对话框/问用户请用 ctx.ui.dialog / ctx.ui.ask 或 host(\"ui.dialog\" / \"ui.ask\")，完整列表见速查 host 章节");
      }
    }
    if (/\bjava\.|\bPackages\.|__aict_app|__aict_android_context/.test(script) && !hasPermission(manifest, "java")) warnings.push("脚本引用了 Java 对象，但 permissions 未声明 java（沙箱中会直接报错）");
  }

  return {
    ok: errors.length === 0,
    errors: errors,
    warnings: warnings,
    manifest: {
      id: mid,
      name: str(manifest.name),
      version: str(manifest.version),
      runtime: runtime,
      entry: entry || "",
      permissions: perms,
      networkDomains: domains,
      settingsCount: settings.length,
      panelsCount: panels.length
    },
    features: features,
    stats: { files: pf.files.length, totalBytes: totalBytes },
    files: pf.files
  };
}

// ---------------- 纯 JS ZIP（store 无压缩）与 Base64 ----------------

function utf8Bytes(text) {
  var out = [];
  for (var i = 0; i < text.length; i++) {
    var c = text.charCodeAt(i);
    if (c >= 0xD800 && c <= 0xDBFF && i + 1 < text.length) {
      var d = text.charCodeAt(i + 1);
      if (d >= 0xDC00 && d <= 0xDFFF) {
        var cp = 0x10000 + ((c - 0xD800) << 10) + (d - 0xDC00);
        out.push(0xF0 | (cp >> 18), 0x80 | ((cp >> 12) & 0x3F), 0x80 | ((cp >> 6) & 0x3F), 0x80 | (cp & 0x3F));
        i++;
        continue;
      }
    }
    if (c < 0x80) out.push(c);
    else if (c < 0x800) out.push(0xC0 | (c >> 6), 0x80 | (c & 0x3F));
    else out.push(0xE0 | (c >> 12), 0x80 | ((c >> 6) & 0x3F), 0x80 | (c & 0x3F));
  }
  return out;
}

function makeCrcTable() {
  var t = [];
  for (var n = 0; n < 256; n++) {
    var c = n;
    for (var k = 0; k < 8; k++) c = (c & 1) ? (0xEDB88320 ^ (c >>> 1)) : (c >>> 1);
    t.push(c >>> 0);
  }
  return t;
}

function crc32(bytes) {
  var table = makeCrcTable();
  var c = 0xFFFFFFFF;
  for (var i = 0; i < bytes.length; i++) c = ((c >>> 8) ^ table[(c ^ bytes[i]) & 0xFF]) >>> 0;
  return (c ^ 0xFFFFFFFF) >>> 0;
}

function writeU16(arr, v) { arr.push(v & 255, (v >>> 8) & 255); }
function writeU32(arr, v) { arr.push(v & 255, (v >>> 8) & 255, (v >>> 16) & 255, (v >>> 24) & 255); }

function buildZip(entries) {
  var now = new Date();
  var dosTime = ((now.getHours() & 31) << 11) | ((now.getMinutes() & 63) << 5) | (Math.floor(now.getSeconds() / 2) & 31);
  var year = Math.max(1980, now.getFullYear());
  var dosDate = (((year - 1980) & 127) << 9) | (((now.getMonth() + 1) & 15) << 5) | (now.getDate() & 31);
  var out = [];
  var central = [];
  var offset = 0;
  for (var i = 0; i < entries.length; i++) {
    var nameBytes = utf8Bytes(entries[i].name);
    var data = utf8Bytes(entries[i].content);
    var crc = crc32(data);
    var size = data.length;
    var local = [];
    writeU32(local, 0x04034b50);
    writeU16(local, 20);
    writeU16(local, 0x0800);
    writeU16(local, 0);
    writeU16(local, dosTime);
    writeU16(local, dosDate);
    writeU32(local, crc);
    writeU32(local, size);
    writeU32(local, size);
    writeU16(local, nameBytes.length);
    writeU16(local, 0);
    for (var a = 0; a < local.length; a++) out.push(local[a]);
    for (var b = 0; b < nameBytes.length; b++) out.push(nameBytes[b]);
    for (var c = 0; c < data.length; c++) out.push(data[c]);

    var cd = [];
    writeU32(cd, 0x02014b50);
    writeU16(cd, 20);
    writeU16(cd, 20);
    writeU16(cd, 0x0800);
    writeU16(cd, 0);
    writeU16(cd, dosTime);
    writeU16(cd, dosDate);
    writeU32(cd, crc);
    writeU32(cd, size);
    writeU32(cd, size);
    writeU16(cd, nameBytes.length);
    writeU16(cd, 0);
    writeU16(cd, 0);
    writeU16(cd, 0);
    writeU16(cd, 0);
    writeU32(cd, 0);
    writeU32(cd, offset);
    for (var d = 0; d < cd.length; d++) central.push(cd[d]);
    for (var e = 0; e < nameBytes.length; e++) central.push(nameBytes[e]);

    offset += 30 + nameBytes.length + size;
  }
  var eocd = [];
  writeU32(eocd, 0x06054b50);
  writeU16(eocd, 0);
  writeU16(eocd, 0);
  writeU16(eocd, entries.length);
  writeU16(eocd, entries.length);
  writeU32(eocd, central.length);
  writeU32(eocd, offset);
  writeU16(eocd, 0);
  for (var f = 0; f < central.length; f++) out.push(central[f]);
  for (var g = 0; g < eocd.length; g++) out.push(eocd[g]);
  return out;
}

function base64Encode(bytes) {
  var chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  var out = [];
  for (var i = 0; i < bytes.length; i += 3) {
    var b0 = bytes[i] & 255;
    var has1 = i + 1 < bytes.length;
    var has2 = i + 2 < bytes.length;
    var b1 = has1 ? (bytes[i + 1] & 255) : 0;
    var b2 = has2 ? (bytes[i + 2] & 255) : 0;
    out.push(chars.charAt(b0 >> 2));
    out.push(chars.charAt(((b0 & 3) << 4) | (b1 >> 4)));
    out.push(has1 ? chars.charAt(((b1 & 15) << 2) | (b2 >> 6)) : "=");
    out.push(has2 ? chars.charAt(b2 & 63) : "=");
  }
  return out.join("");
}

// ---------------- 打包 / 安装 ----------------

function packProject(ctx, pid, outName) {
  var v = validateProject(ctx, pid);
  if (!v.ok) fail("校验未通过，先修正以下错误：\n- " + v.errors.join("\n- "));
  var pf = { files: v.files };
  var entries = [];
  var entryRel = v.manifest.entry;
  var first = [];
  var rest = [];
  for (var i = 0; i < pf.files.length; i++) {
    var rel = pf.files[i].rel;
    if (rel === "plugin.json") first.unshift(pf.files[i]);
    else if (rel === entryRel) first.push(pf.files[i]);
    else rest.push(pf.files[i]);
  }
  var ordered = first.concat(rest);
  var names = [];
  for (var j = 0; j < ordered.length; j++) {
    entries.push({ name: ordered[j].rel, content: ctx.files.read(ordered[j].abs) });
    names.push(ordered[j].rel);
  }
  var bytes = buildZip(entries);
  var name = trim(str(outName || ""));
  if (!name) name = v.manifest.id + "-" + v.manifest.version + ".zip";
  if (!/\.zip$/i.test(name)) name += ".zip";
  if (!/^[A-Za-z0-9][A-Za-z0-9._-]{0,80}\.zip$/.test(name)) fail("out 必须是简单文件名（字母/数字/._-，以 .zip 结尾），不能带目录：" + name);
  var zipAbs = ctx.files.writeBase64("~/dist/" + name, base64Encode(bytes));
  return {
    ok: true,
    project: pid,
    zipName: name,
    zipPath: zipAbs,
    size: bytes.length,
    fileCount: names.length,
    files: names,
    manifest: v.manifest,
    warnings: v.warnings
  };
}

function requestInstall(ctx, zipAbs) {
  var res = ctx.host("plugins.install", { path: zipAbs });
  return res;
}

// ---------------- API 速查（供模型写插件时查阅） ----------------

function referenceText(section) {
  var all = {
    quickstart: [
      "【插件工坊 · 速查 1/5：开发流程】",
      "1. forge_init 创建项目（id/name/description/template）；项目在 ~/projects/<id>/。",
      "2. forge_write 写入或批量写入文件（plugin.json、main.js、ui/index.html 等）；支持 files:[{path,content}]。",
      "3. forge_validate 校验清单与脚本；必须把 errors 清空，warnings 尽量处理。",
      "4. forge_install 打包并调用宿主 plugins.install，应用会弹出「确认安装插件」对话框，由用户点同意后安装生效；工具会返回 pending_confirmation，不要反复重试安装。",
      "只需要 zip 不安装时用 forge_pack（产物在 ~/dist/）。",
      "",
      "关键规则：",
      "- 入口脚本为常驻作用域：describe 时执行一次，顶层变量/函数跨调用保留；但超时或异常会重建作用域并丢失顶层状态，需要可靠持久化的数据请写入 ctx.storage 或 ctx.config。插件在自己的宿主回调中重入自身时使用临时作用域（不共享顶层变量）。",
      "- 用 ES5 写法（var、function、字符串拼接）：避免箭头函数、可选链 ?.、空值合并 ??、async/await、class；不要用 console.log（用 ctx.log）。",
      "- 宿主全局对象名为 AICT（旧写法 Aict 作为兼容别名仍然可用，新插件请统一写 AICT）。",
      "- 不要访问 Java / 网络，除非确实需要并在 permissions 里声明且用户同意；默认沙箱无 Java、无网络。",
      "- 插件工具对外名是 plugin_<插件id非字母数字转下划线>_<工具id>，例如插件 com.aict.forge 的 forge_init → plugin_com_aict_forge_forge_init。",
      "- 工具 run 返回对象/数组会自动 JSON.stringify；字符串直接返回；抛 Error 表示工具失败。"
    ].join("\n"),
    manifest: [
      "【插件工坊 · 速查 2/5：plugin.json 清单】",
      "{",
      '  "schemaVersion": 1, "id": "com.example.myplugin", "name": "显示名", "version": "1.0.0",',
      '  "author": "作者", "description": "说明", "runtime": "js", "entry": "main.js",',
      '  "minHostVersion": "5.1.0", "dependencies": ["com.example.base>=1.0.0"],',
      '  "permissions": ["tools", "hooks", "ui", "storage"],',
      '  "networkDomains": [],',
      '  "settings": [{"key":"prefix","label":"前缀","type":"text","default":"","placeholder":"","description":""},',
      '               {"key":"on","label":"开关","type":"switch","default":"true"},',
      '               {"key":"mode","label":"模式","type":"select","options":["简洁","详细"],"default":"简洁"}],',
      '  "panels": [{"id":"main","title":"面板标题","entry":"ui/index.html"}]',
      "}",
      "- id：2–64 位字母/数字/._-，以字母或数字开头；同 id 重新安装即升级并保留配置。",
      "- settings 类型：text/textarea/password/switch/number/select；传给脚本的 ctx.config 会按类型转换（switch→布尔，number→数字）。",
      "- panels.entry 必须是存在且以 .html/.htm 结尾的相对路径。",
      "- networkDomains：精确域名或 *.example.com；为空或含 * 且已授予 network 权限时无域名限制（要收紧必须显式列域名）；未授予 network 则拒绝全部联网。",
      "- 可选字段：minHostVersion（宿主版本低于此值拒绝安装/加载，当前宿主 5.1.0）；dependencies（插件 id 或 id>=x.y.z，最多 30 个；依赖须已安装、启用且版本满足，有依赖者时被依赖插件不可卸载；不做自动安装）。"
    ].join("\n"),
    api: [
      "【插件工坊 · 速查 3/5：JS 注册 API 与 ctx】",
      "AICT.registerTool({ id, title, description, parameters:{type:'object',properties:{...},required:[...]}, run:function(args, ctx){ return ...; } });",
      "AICT.registerProvider({ id, name, protocol:'openai-chat'|'openai-responses'|'anthropic'|'plugin:<协议id>', baseUrl, headers:{}, models:[{id,name,vision?,pdf?,reasoning?,params?}] });",
      "AICT.registerHook('beforeRequest', function(ctx){ return null | '追加文本' | {systemPromptAppend:'...'} | {systemPrompt:'完整替换'} | {params:{...合并进模型参数}}; });",
      "AICT.registerHook('beforeTool', function(ctx){ /* ctx:{tool,args,config} */ return null | {args:{...改写参数}} | {skip:true, result:'直接返回给模型的结果'}; });",
      "AICT.registerHook('afterTool', function(ctx){ /* ctx:{tool,args,result,config} */ return null | '文本' | {result:'改写后的结果'}; });",
      "AICT.registerHook('generateTitle', function(ctx){ /* ctx:{userText, replyText, config,...} */ return null | '标题' | {title:'标题'}; });",
      "AICT.registerHook('onUserMessage'|'onReply'|'onSessionCreate'|'onSessionDelete'|'onContextBuild'|'onError', function(ctx){ /* 只观察，返回值忽略 */ });",
      "onContextBuild 只读收到本次上下文规划统计（estimatedTokens、inputBudget、分区 token、compacted、summaryCoveredCount 等）；onError 收到 stage（model/tool/context/protocol/draft/tool_rounds/generation）、message、modelId、toolName 等。钩子/事件按插件加载顺序串行执行，失败只记日志。",
      "AICT.registerPanelHandler('面板id', function(action, data, ctx){ return 对象/字符串; });",
      "AICT.registerAction({ id, title, description, placement:'chat'|'settings', run:function(ctx){ return '提示条文字'; } });",
      "AICT.registerTheme({ id, name, primary:'#RRGGBB', secondary, background });",
      "AICT.registerProtocol({ id, name, description, buildRequest:function(ctx, api){ return {url,method,headers,body,stream,state}; }, onEvent:function(event, state, api){ return {events:[...],state}; }, onResponse:function(body, state, api){ return {events:[...],state}; } });",
      "协议事件 type：text{delta} / reasoning{delta} / usage{usage} / toolCalls{calls:[{id,name,arguments}]} / done{finishReason} / error{message}。",
      "",
      "ctx（工具/钩子/动作/面板处理器/协议函数共用）：",
      "ctx.config 配置对象；ctx.http({url,method,headers,body,timeoutMs})→{ok,status,body,headers}；",
      "ctx.storage.get(key)/set(key, value)/remove(key)（值均为字符串）；ctx.log(msg)；ctx.notify(msg)；ctx.host(method,args)；",
      "ctx.app.info()；ctx.settings.get()/update(patch)；ctx.providers.list/add/update/remove/setApiKey/getApiKey/setCurrent；",
      "ctx.search.list/add/update/remove/setApiKey/setCurrent；ctx.sessions.list/get/create/update/remove；ctx.tools.list()/call(name,args)；",
      "ctx.files.read/write/append/readBase64/writeBase64/exists/list/delete/mkdirs/stat（相对路径或 ~/ 落在插件私有目录）；",
      "ctx.ui.notify(msg)/setThemeColor('#RRGGBB')/dialog(spec)/ask(question,options?,opts?)。",
      "面板 HTML 内：AictPanel.getConfig()/storageGet/Set/Remove/call(action, JSON字符串)/log/notify；面板禁止直接联网，需 AictPanel.call → 插件处理器 → ctx.http。"
    ].join("\n"),
    host: [
      "【插件工坊 · 速查 4/5：宿主 API（AICT.host / ctx.host，需要对应权限）】",
      "app.info {} → {versionName,packageName,sdkInt,filesDir,pluginsDir,currentProviderId,currentModelId,pluginCount}（无需权限）",
      "settings.get {} / settings.update {任意 AppSettings 字段}（settings）",
      "providers.list/add/update/remove/setApiKey/getApiKey/setCurrent（providers）",
      "search.list/add/update/remove/setApiKey/setCurrent（search）",
      "sessions.list/get/create/update/remove（sessions）",
      "tools.list {} / tools.call {name, arguments}（tools；嵌套上限 8 层）",
      "files.read/readBase64/write/append/writeBase64/exists/delete/mkdirs/list/stat（filesystem）",
      "ui.notify {message} / ui.setThemeColor {color:'#RRGGBB'}（ui）",
      "ui.dialog {type:'info'|'confirm'|'input'|'select'|'multiSelect'|'ask', title, message?, options?, confirmText?, cancelText?, defaultValue?, placeholder?, allowCustom?, multiline?, danger?, timeoutMs?}（ui）→ 弹出原生对话框并阻塞等待用户，返回 {confirmed,answered,cancelled,timedOut,value,text,input,customText,choice,selected,labels}",
      "ui.ask {question, options?（字符串或 {id,label,description}）, allowCustom?, placeholder?, timeoutMs?}（ui）→ 阻塞式提问，支持预设选项 + 自定义文本；自定义文本优先，text 为最终回答，超时默认 120 秒（5–300 秒可调）",
      "plugins.list {} → [{id,name,version,runtime,enabled,error}]（plugins）",
      "plugins.install {path} → 仅接受插件私有目录（~/，即 filesDir/plugin-files/...）内由插件生成的 zip；会校验清单并弹出安装确认框，用户同意后才安装（plugins）",
      "注意：permissions 里写 \"*\" 表示请求全部权限（安装时用户会看到极高权限提示）；按需声明最小权限更容易被用户信任。"
    ].join("\n"),
    rules: [
      "【插件工坊 · 速查 5/5：限制与排错】",
      "- zip 限制：≤25MB、解压后 ≤40MB、单文件 ≤16MB、条目 ≤400；路径只能是项目内相对路径（无 ..、无绝对路径、无反斜杠）。",
      "- 调用超时：describe 约 8 秒、钩子 15 秒、工具 25 秒、面板 25 秒、协议 45 秒、动作与分类 60 秒；等待宿主对话框 / ask_user 期间暂停计时。超时后该插件的常驻作用域会被废弃，下次调用重新执行入口脚本（顶层变量丢失，ctx.storage 保留）。",
      "- 工具结果超过 50000 字符会被截断；describe 阶段入口脚本顶层只做注册，不要做耗时操作。",
      "- 沙箱默认无 Java：不要写 java.*、Packages、new java.io.File 等；声明带参数权限 network:api.example.com 可限定域名。permissions 声明 java 并被授予后等同应用内任意代码执行（安装与详情会显示红色高风险提示），仅确有需要时声明。",
      "- 钩子失败不打断对话，只记日志；beforeTool 返回 skip:true 会跳过该工具（第一个 skip 生效并终止后续 beforeTool 插件）；钩子只作用于顶层工具调用（run_js 内 SDK 子调用不单独触发）；工具抛错会作为失败结果让模型看到。",
      "- 常见错误：依赖顶层变量做持久状态（超时/异常重建后会丢失，改存 ctx.storage）；在钩子里阻塞等待 ui.dialog / ask_user 虽不计时但会同步阻塞后续插件；面板处理器 id 与清单 panels.id 不一致；select 字段缺 options；声明了面板却没注册 registerPanelHandler；忘记给工具声明 tools 权限。",
      "- 插件详情页可查看日志（最近 80 条）；安装/升级同 id 会保留已有配置。"
    ].join("\n")
  };
  var sec = trim(str(section || "")).toLowerCase();
  if (!sec || sec === "all") {
    return [all.quickstart, "", all.manifest, "", all.api, "", all.host, "", all.rules].join("\n");
  }
  if (!all[sec]) {
    return "未知章节：" + section + "（可用：quickstart / manifest / api / host / rules / all）\n\n" + all.quickstart;
  }
  return all[sec];
}

// ---------------- 模板 ----------------

function toolTemplate(name) {
  return [
    "// " + name + " —— 由插件工坊生成",
    "AICT.registerTool({",
    '  id: "hello",',
    '  title: "' + name + ' 示例工具",',
    '  description: "接收一段文本，返回长度与反转结果。",',
    "  parameters: {",
    '    type: "object",',
    "    properties: {",
    '      text: { type: "string", description: "要处理的文本" }',
    "    },",
    '    required: ["text"]',
    "  },",
    "  run: function (args, ctx) {",
    '    var text = String(args.text == null ? "" : args.text);',
    '    ctx.storage.set("last_text", text.slice(0, 200));',
    '    ctx.log("hello 处理了 " + text.length + " 个字符");',
    "    return {",
    "      length: text.length,",
    '      reversed: text.split("").reverse().join(""),',
    '      previous: ctx.storage.get("last_text") || ""',
    "    };",
    "  }",
    "});",
    ""
  ].join("\n");
}

function panelTemplateMain(name) {
  return [
    "// " + name + " —— 由插件工坊生成（HTML 面板示例）",
    "AICT.registerPanelHandler(\"main\", function (action, data, ctx) {",
    "  if (action === \"ping\") {",
    "    var n = parseInt(ctx.storage.get(\"count\") || \"0\", 10) + 1;",
    "    ctx.storage.set(\"count\", String(n));",
    "    return { pong: true, echo: data.text || \"\", count: n };",
    "  }",
    "  return { error: \"unknown action: \" + action };",
    "});",
    ""
  ].join("\n");
}

function panelTemplateHtml(name) {
  return [
    "<!DOCTYPE html>",
    '<html lang="zh-CN">',
    "<head>",
    '  <meta charset="utf-8">',
    '  <meta name="viewport" content="width=device-width, initial-scale=1">',
    "  <title>" + name + "</title>",
    "  <style>",
    "    body { font-family: system-ui, -apple-system, sans-serif; padding: 16px; background: #ffffff; color: #1b1b1f; }",
    "    h3 { margin: 0 0 12px; }",
    "    button { padding: 9px 16px; border-radius: 10px; border: 1px solid #9a9aa5; background: #f2f2f6; font-size: 14px; }",
    "    pre { margin-top: 14px; padding: 12px; background: #f4f4f8; border-radius: 10px; white-space: pre-wrap; word-break: break-all; font-size: 13px; }",
    "  </style>",
    "</head>",
    "<body>",
    "  <h3>" + name + "</h3>",
    '  <button onclick="ping()">调用插件处理器</button>',
    '  <pre id="out">点击按钮试试</pre>',
    "  <script>",
    "    function ping() {",
    '      var raw = AictPanel.call("ping", JSON.stringify({ text: "hello panel" }));',
    '      document.getElementById("out").textContent = raw;',
    "    }",
    "  </script>",
    "</body>",
    "</html>",
    ""
  ].join("\n");
}

// ---------------- 注册工具 ----------------

AICT.registerTool({
  id: "forge_reference",
  title: "插件开发速查",
  description: "返回 AICT JS 插件开发速查手册（清单格式、注册 API、ctx 与宿主 API、限制与排错）。写插件前不确定 API 时先查。",
  parameters: {
    type: "object",
    properties: {
      section: { type: "string", description: "章节名：quickstart / manifest / api / host / rules / all（默认 all）" }
    }
  },
  run: function (args, ctx) {
    return referenceText(args.section);
  }
});

AICT.registerTool({
  id: "forge_init",
  title: "初始化插件项目",
  description: "在插件私有工作区创建新的插件项目：写入 plugin.json、入口 main.js（可选模板），panel 模板还会生成 ui/index.html。项目文件位于 ~/projects/<id>/。",
  parameters: {
    type: "object",
    properties: {
      id: { type: "string", description: "插件 id，如 com.example.myplugin（2–64 位字母/数字/._-）" },
      name: { type: "string", description: "插件显示名" },
      description: { type: "string", description: "插件说明" },
      author: { type: "string", description: "作者，缺省用插件设置里的默认作者" },
      version: { type: "string", description: "版本号，默认 1.0.0" },
      template: { type: "string", enum: ["tool", "panel", "minimal", "blank"], description: "项目模板：tool=带示例工具和配置；panel=带 HTML 面板示例；minimal=最小工具；blank=只建清单与空脚本（默认 tool）" },
      permissions: { type: "array", items: { type: "string" }, description: "权限列表，如 [\"tools\",\"hooks\",\"ui\"]；缺省按模板自动选择" },
      networkDomains: { type: "array", items: { type: "string" }, description: "网络白名单域名；默认空数组" },
      settings: { type: "array", items: { type: "object" }, description: "插件配置字段声明数组（key/label/type/default/options 等）" },
      panels: { type: "array", items: { type: "object" }, description: "面板声明数组（id/title/entry）" },
      mainJs: { type: "string", description: "自定义入口脚本内容；提供后忽略 template 的 main.js 生成" },
      overwrite: { type: "boolean", description: "项目已存在时是否覆盖重建（默认 false）" }
    },
    required: ["id", "name"]
  },
  run: function (args, ctx) {
    var pid = checkProjectId(args.id);
    var name = trim(str(args.name));
    if (!name) fail("缺少插件显示名 name");
    var root = rootOf(pid);
    if (ctx.files.exists(root + "/plugin.json") && args.overwrite !== true) {
      fail("项目已存在：" + pid + "。如需覆盖重建请传 overwrite:true，或直接用 forge_write 修改现有文件");
    }
    var template = trim(str(args.template || "tool")).toLowerCase();
    if (["tool", "panel", "minimal", "blank"].indexOf(template) < 0) fail("template 只能是 tool / panel / minimal / blank");
    var desc = trim(str(args.description || ""));
    var author = trim(str(args.author || (ctx.config && ctx.config.defaultAuthor) || "AICT 工坊"));
    var version = trim(str(args.version || "1.0.0"));
    if (!/^[0-9A-Za-z][0-9A-Za-z._+-]{0,31}$/.test(version)) fail("version 格式不合法（示例：1.0.0）");

    var permissions = [];
    if (isArray(args.permissions)) {
      for (var i = 0; i < args.permissions.length; i++) permissions.push(trim(str(args.permissions[i])));
      permissions = permissions.filter ? permissions.filter(function (x) { return !!x; }) : permissions;
    } else {
      if (template === "tool" || template === "minimal") permissions = ["tools"];
      else if (template === "panel") permissions = ["ui"];
      else permissions = [];
    }

    var panels = [];
    if (isArray(args.panels)) {
      for (var j = 0; j < args.panels.length; j++) panels.push(args.panels[j]);
    } else if (template === "panel") {
      panels = [{ id: "main", title: name + " 面板", entry: "ui/index.html" }];
    }

    var settings = isArray(args.settings) ? args.settings : [];
    if (!isArray(args.settings) && (template === "tool" || template === "panel")) {
      settings = [
        { key: "greeting", label: "问候语", type: "text", default: "你好", placeholder: "会通过 ctx.config.greeting 传入脚本", description: "演示声明式配置表单" }
      ];
    }

    var networkDomains = [];
    if (isArray(args.networkDomains)) {
      for (var k = 0; k < args.networkDomains.length; k++) networkDomains.push(trim(str(args.networkDomains[k])));
    }

    var manifest = {
      schemaVersion: 1,
      id: pid,
      name: name,
      version: version,
      author: author,
      description: desc,
      runtime: "js",
      entry: "main.js",
      permissions: permissions,
      networkDomains: networkDomains,
      settings: settings,
      panels: panels
    };

    var mainContent;
    if (typeof args.mainJs === "string" && trim(args.mainJs) !== "") {
      mainContent = args.mainJs;
    } else if (template === "panel") {
      mainContent = panelTemplateMain(name);
    } else if (template === "blank") {
      mainContent = "// " + name + " —— 由插件工坊生成\n// 在这里用 AICT.registerTool / registerHook / registerPanelHandler / registerAction / registerTheme 扩展功能\n";
    } else {
      mainContent = toolTemplate(name);
    }

    var written = [];
    ctx.files.write(root + "/plugin.json", JSON.stringify(manifest, null, 2));
    written.push("plugin.json");
    ctx.files.write(root + "/main.js", mainContent);
    written.push("main.js");
    if (template === "panel" && typeof args.mainJs !== "string") {
      ctx.files.write(root + "/ui/index.html", panelTemplateHtml(name));
      written.push("ui/index.html");
    }
    var st = ctx.files.stat(root);
    ctx.log("forge_init " + pid + " (" + template + ")");
    return {
      ok: true,
      project: pid,
      projectDir: st.path,
      template: template,
      files: written,
      manifest: manifest,
      next: [
        "用 forge_write 修改或补充插件文件（可一次传 files 数组）",
        "用 forge_validate 校验清单与脚本，清空 errors",
        "用 forge_install 打包并请求安装（会弹出确认框，由用户点同意）"
      ]
    };
  }
});

AICT.registerTool({
  id: "forge_write",
  title: "写入插件文件",
  description: "向插件项目写入文本文件（plugin.json、main.js、ui/index.html、assets 等）。支持单个 path+content，或一次传 files:[{path,content,append?}] 批量写入。",
  parameters: {
    type: "object",
    properties: {
      project: { type: "string", description: "项目 id" },
      path: { type: "string", description: "项目内相对路径，如 main.js 或 ui/index.html" },
      content: { type: "string", description: "文件内容（完整覆盖；append=true 时追加）" },
      append: { type: "boolean", description: "是否追加到文件末尾（默认 false 覆盖）" },
      files: { type: "array", items: { type: "object", properties: { path: { type: "string" }, content: { type: "string" }, append: { type: "boolean" } }, required: ["path", "content"] }, description: "批量写入列表" }
    },
    required: ["project"]
  },
  run: function (args, ctx) {
    var pid = checkProjectId(args.project);
    var root = rootOf(pid);
    if (!ctx.files.exists(root + "/plugin.json")) fail("项目不存在：" + pid + "（请先用 forge_init 创建）");
    var items = [];
    if (args.files !== undefined && args.files !== null) {
      if (!isArray(args.files)) fail("files 必须是数组");
      if (args.files.length > 40) fail("单次最多写入 40 个文件");
      for (var i = 0; i < args.files.length; i++) {
        var it = args.files[i] || {};
        items.push({ path: it.path, content: str(it.content), append: it.append === true });
      }
    }
    if (args.path !== undefined && args.path !== null && trim(str(args.path)) !== "") {
      items.push({ path: args.path, content: str(args.content), append: args.append === true });
    }
    if (items.length === 0) fail("请提供 path + content，或 files 数组");

    var written = [];
    for (var j = 0; j < items.length; j++) {
      var rel = checkRel(items[j].path);
      if (items[j].content.length > 200000) fail("文件内容过长（上限 200000 字符）：" + rel);
      if (rel === "plugin.json") {
        try { JSON.parse(items[j].content); } catch (e) { fail("plugin.json 不是合法 JSON：" + e.message); }
      }
      if (items[j].append) ctx.files.append(root + "/" + rel, items[j].content);
      else ctx.files.write(root + "/" + rel, items[j].content);
      written.push({ path: rel, chars: items[j].content.length, append: items[j].append });
    }
    return { ok: true, project: pid, written: written, count: written.length, tip: "写完记得 forge_validate 校验" };
  }
});

AICT.registerTool({
  id: "forge_read",
  title: "读取插件文件",
  description: "读取插件项目内的文本文件内容（超过 60000 字符会截断）。",
  parameters: {
    type: "object",
    properties: {
      project: { type: "string", description: "项目 id" },
      path: { type: "string", description: "项目内相对路径" }
    },
    required: ["project", "path"]
  },
  run: function (args, ctx) {
    var pid = checkProjectId(args.project);
    var rel = checkRel(args.path);
    var root = rootOf(pid);
    if (!ctx.files.exists(root + "/" + rel)) fail("文件不存在：" + pid + "/" + rel);
    var text = ctx.files.read(root + "/" + rel);
    if (text.length > 60000) return text.slice(0, 60000) + "\n\n...（已截断，原文共 " + text.length + " 字符）";
    return text;
  }
});

AICT.registerTool({
  id: "forge_list",
  title: "列出项目或文件",
  description: "不传 project 时列出工坊里的所有项目和已打包的 zip；传 project 时递归列出该项目的文件与大小。",
  parameters: {
    type: "object",
    properties: {
      project: { type: "string", description: "项目 id（可选）" }
    }
  },
  run: function (args, ctx) {
    if (args.project !== undefined && args.project !== null && trim(str(args.project)) !== "") {
      var pid = checkProjectId(args.project);
      var pf = projectFiles(ctx, pid);
      var files = [];
      for (var i = 0; i < pf.files.length; i++) files.push({ path: pf.files[i].rel, size: pf.files[i].size });
      return { project: pid, root: pf.rootAbs, files: files, totalBytes: (function () { var t = 0; for (var q = 0; q < pf.files.length; q++) t += pf.files[q].size; return t; })() };
    }
    var projects = [];
    try {
      var entries = ctx.files.list("~/projects");
      for (var j = 0; j < entries.length; j++) {
        if (!entries[j].isDir) continue;
        var info = { id: entries[j].name };
        try {
          var m = JSON.parse(ctx.files.read(entries[j].path + "/plugin.json"));
          info.name = str(m.name);
          info.version = str(m.version);
          info.description = str(m.description);
        } catch (e) {
          info.invalid = "plugin.json 缺失或无法解析";
        }
        projects.push(info);
      }
    } catch (e) {}
    var dist = [];
    try {
      var dz = ctx.files.list("~/dist");
      for (var k = 0; k < dz.length; k++) {
        if (dz[k].isDir || !/\.zip$/i.test(dz[k].name)) continue;
        dist.push({ name: dz[k].name, size: dz[k].size, path: dz[k].path });
      }
    } catch (e2) {}
    return { projects: projects, dist: dist, tip: "用 forge_install 打包并请求安装，或 forge_pack 只生成 zip" };
  }
});

AICT.registerTool({
  id: "forge_validate",
  title: "校验插件项目",
  description: "校验插件项目的 plugin.json（id/name/version/entry/permissions/settings/panels）与入口脚本，并扫描注册的工具/钩子等，返回 errors、warnings、清单摘要与文件统计。打包前必须先通过。",
  parameters: {
    type: "object",
    properties: {
      project: { type: "string", description: "项目 id" }
    },
    required: ["project"]
  },
  run: function (args, ctx) {
    var pid = checkProjectId(args.project);
    return validateProject(ctx, pid);
  }
});

AICT.registerTool({
  id: "forge_pack",
  title: "打包插件 zip",
  description: "校验并打包插件项目为 zip（纯 JS 生成，写入 ~/dist/），返回 zip 路径、大小与文件列表。可传 install:true 同时请求安装；通常直接使用 forge_install 即可。",
  parameters: {
    type: "object",
    properties: {
      project: { type: "string", description: "项目 id" },
      out: { type: "string", description: "输出文件名（仅文件名，默认 <id>-<version>.zip）" },
      install: { type: "boolean", description: "打包后立即调用 plugins.install 弹出安装确认（默认 false）" }
    },
    required: ["project"]
  },
  run: function (args, ctx) {
    var pid = checkProjectId(args.project);
    var res = packProject(ctx, pid, args.out);
    if (args.install === true) {
      res.install = requestInstall(ctx, res.zipPath);
      res.tip = "已请求安装：请在应用弹出的「确认安装插件」对话框中点击同意";
    }
    return res;
  }
});

AICT.registerTool({
  id: "forge_install",
  title: "打包并请求安装插件",
  description: "校验、打包插件项目为 zip，并调用宿主 plugins.install 弹出应用内「确认安装插件」对话框。用户点击同意后新插件立即安装（同 id 视为升级并保留配置）。返回 pending_confirmation 表示等待用户确认，不要重复调用。",
  parameters: {
    type: "object",
    properties: {
      project: { type: "string", description: "项目 id" },
      out: { type: "string", description: "输出文件名（仅文件名，默认 <id>-<version>.zip）" }
    },
    required: ["project"]
  },
  run: function (args, ctx) {
    var pid = checkProjectId(args.project);
    var res = packProject(ctx, pid, args.out);
    var inst = requestInstall(ctx, res.zipPath);
    var status = inst && inst.status ? str(inst.status) : "";
    return {
      ok: true,
      project: pid,
      zipName: res.zipName,
      zipPath: res.zipPath,
      size: res.size,
      fileCount: res.fileCount,
      manifest: res.manifest,
      warnings: res.warnings,
      install: inst,
      tip: status === "pending_confirmation"
        ? "安装确认框已弹出，请用户在应用内点击「同意并安装」；在用户确认前不要重复调用安装。"
        : "安装请求已提交。"
    };
  }
});

AICT.registerTool({
  id: "forge_delete",
  title: "删除插件项目",
  description: "删除工坊里的一个插件项目（~/projects/<id>）；removeDist:true 时顺带删除 ~/dist 下以 <id>- 开头的 zip 产物。不会卸载已安装的插件。",
  parameters: {
    type: "object",
    properties: {
      project: { type: "string", description: "项目 id" },
      removeDist: { type: "boolean", description: "是否同时删除该项目的 zip 产物（默认 false）" }
    },
    required: ["project"]
  },
  run: function (args, ctx) {
    var pid = checkProjectId(args.project);
    var root = rootOf(pid);
    var deletedProject = false;
    if (ctx.files.exists(root)) {
      ctx.files.delete(root);
      deletedProject = true;
    }
    var deletedDist = [];
    if (args.removeDist === true) {
      try {
        var dz = ctx.files.list("~/dist");
        for (var i = 0; i < dz.length; i++) {
          if (!dz[i].isDir && dz[i].name.indexOf(pid + "-") === 0 && /\.zip$/i.test(dz[i].name)) {
            ctx.files.delete(dz[i].path);
            deletedDist.push(dz[i].name);
          }
        }
      } catch (e) {}
    }
    if (!deletedProject) fail("项目不存在：" + pid);
    return { ok: true, project: pid, deletedProject: deletedProject, deletedDist: deletedDist };
  }
});

// ---------------- 钩子 / 动作 ----------------

var FORGE_HINT = [
  "【插件工坊可用】当前已启用「插件工坊」（com.aict.forge），你可以直接为用户开发 AICT 的 JS 插件并安装：",
  "1) 不确定 API 时先调用 plugin_com_aict_forge_forge_reference 查速查；",
  "2) plugin_com_aict_forge_forge_init 创建项目（id、name、template、permissions 等）；",
  "3) plugin_com_aict_forge_forge_write 写入文件（可一次传 files 数组：plugin.json、main.js、ui/index.html 等）；",
  "4) plugin_com_aict_forge_forge_validate 校验，按返回的 errors 逐项修正直到 ok=true；",
  "5) plugin_com_aict_forge_forge_install 打包并请求安装，应用会弹出「确认安装插件」对话框；返回 pending_confirmation 时提醒用户去点同意即可，不要重复安装。",
  "写插件要点：ES5 写法（var + function）；入口脚本为常驻作用域，顶层变量跨调用保留，但超时/异常会重建并丢失，可靠状态放 ctx.storage / ctx.config；默认无 Java、无网络，按需声明最小 permissions。",
  "用户描述不清时先问清功能与权限需求；完成后说明插件提供了哪些工具/钩子/面板及使用方法。"
].join("\n");

AICT.registerHook("beforeRequest", function (ctx) {
  if (ctx.config && ctx.config.autoHint === false) return null;
  var text = str(ctx.userText || "") + "\n" + str(ctx.lastUserText || "");
  if (!text) return null;
  if (!/(插件|plugin|扩展|脚本|forge|自举)/i.test(text)) return null;
  var devVerb = /(写|做|开发|创建|生成|制作|实现|修改|改|修|优化|新增|加|升级|更新|打包|build|create|make|develop|write|fix)/i.test(text);
  if (!devVerb) return null;
  // 只对"插件/plugin/自举"相关请求注入，避免普通对话被污染
  if (!/(插件|plugin|自举|forge)/i.test(text) && !/扩展/.test(text)) return null;
  return { systemPromptAppend: FORGE_HINT };
});

AICT.registerAction({
  id: "guide",
  title: "插件工坊使用说明",
  description: "查看如何让 AI 自己开发并安装插件",
  placement: "settings",
  run: function (ctx) {
    var g = ctx.host("plugins.list", {});
    var list = isArray(g) ? g : (g && isArray(g.plugins) ? g.plugins : []);
    var names = [];
    for (var i = 0; i < list.length; i++) names.push(str(list[i].name) + " v" + str(list[i].version));
    return "在对话里直接说「帮我做一个 XXX 插件」即可：工坊会依次初始化项目 → 写代码 → 校验 → 打包并弹出安装确认。当前已安装插件：" + (names.length ? names.join("、") : "无");
  }
});
