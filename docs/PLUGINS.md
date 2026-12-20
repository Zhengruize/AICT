# AICT 插件开发文档

AICT 支持用 **zip 插件包** 扩展应用功能：注册工具（模型可调用）、注册模型提供商预设、注入工作流钩子（请求前 / 工具后改写）、提供声明式配置表单、附带 HTML 界面面板。插件有两种运行时：

| 运行时 | 说明 | 适用 |
| --- | --- | --- |
| `js`（推荐） | Rhino 解释模式沙箱执行 `main.js`，禁止访问 Java 类/文件；网络请求只能经宿主桥并受域名白名单限制 | 绝大多数插件：工具、提供商预设、钩子、面板 |
| `dex`（实验/高风险） | `DexClassLoader` 加载 `classes.dex`，实现 `AictDexPlugin` 接口，在应用进程内以原生代码运行 | 需要 Java/Kotlin 原生性能或复杂逻辑的受信任插件 |

> 插件在设置 → 插件 → 插件管理中导入。安装前会展示清单声明的权限并要求确认；DEX 插件有单独的红色高风险提示。

---

## 1. zip 包结构

```
my-plugin.zip
├── plugin.json           # 必需：插件清单
├── main.js               # runtime=js 时的入口脚本（entry 可改）
├── classes.dex           # runtime=dex 时必需
├── ui/index.html         # 可选：HTML 面板
└── assets/...            # 可选：面板引用的 CSS / JS / 图片
```

- 所有文件放在 zip 根目录；或统一放在**同一个顶层文件夹**内（自动剥离该层）。
- 路径不能包含 `..`、绝对路径、盘符或反斜杠逃逸；zip 最大 25 MB，解压后最大 40 MB，单文件 16 MB，条目上限 400。
- 入口文件与面板文件必须真实存在于 zip 内。

## 2. plugin.json 清单

```json
{
  "schemaVersion": 1,
  "id": "com.example.myplugin",
  "name": "我的插件",
  "version": "1.0.0",
  "author": "作者名",
  "description": "插件说明",
  "runtime": "js",
  "entry": "main.js",
  "permissions": ["tools", "providers", "hooks", "ui", "storage", "network"],
  "networkDomains": ["api.example.com", "*.example.org"],
  "settings": [
    { "key": "apiPrefix", "label": "提示词前缀", "type": "text", "default": "", "placeholder": "例如：请用简洁风格回答", "description": "每次请求前追加到系统提示词" },
    { "key": "enabledFeature", "label": "启用增强", "type": "switch", "default": "true" },
    { "key": "limit", "label": "最大条数", "type": "number", "default": "5" },
    { "key": "style", "label": "风格", "type": "select", "options": ["简洁", "详细"], "default": "简洁" },
    { "key": "token", "label": "密钥", "type": "password", "default": "" }
  ],
  "panels": [
    { "id": "stats", "title": "统计面板", "entry": "ui/index.html" }
  ]
}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `schemaVersion` | 是 | 固定为 `1` |
| `id` | 是 | 全局唯一插件 id：2–64 位字母/数字/`._-`，以字母或数字开头；同 id 重新安装视为升级（保留配置） |
| `name` | 是 | 显示名称 |
| `version` | 是 | 版本号（建议 semver） |
| `author` / `description` | 否 | 作者、说明 |
| `runtime` | 否 | `js`（默认）或 `dex` |
| `entry` | 否 | JS 为相对 zip 根目录的脚本路径（默认 `main.js`）；DEX 为完整类名（如 `com.example.MyPlugin`） |
| `permissions` | 否 | 权限声明，安装确认时展示。常用：`tools`、`providers`、`hooks`、`ui`、`storage`、`network`；可带参数如 `network:api.example.com` |
| `networkDomains` | 否 | 网络白名单：精确域名或 `*.example.com`（匹配子域名与主域名）；`"*"` 表示任意域名。**为空则禁止任何网络请求** |
| `settings` | 否 | 声明式配置表单，最多每字段 key 唯一，`key` 为 1–40 位 `[A-Za-z0-9_.-]`；类型：`text` / `textarea` / `password` / `switch` / `number` / `select`（`select` 必须提供 `options`） |
| `panels` | 否 | HTML 面板列表：`id`（1–40 位 `[A-Za-z0-9_.-]`）、`title`、`entry`（`.html`/`.htm` 相对路径） |

### 配置值的类型

- 表单/存储中原样保存为字符串。
- 传给插件的 `config`（JS 的 `ctx.config`、DEX 的 `host.getConfig()`）会按类型转换：`switch` → 布尔值，`number` → 数字（无法解析则保留字符串），其余 → 字符串。
- 面板桥 `AictPanel.getConfig()` 返回的是原始字符串键值 JSON。

---

## 3. 权限与信任模型

- JS 脚本运行在 Rhino 沙箱：`ClassShutter` 拒绝所有 Java 类，`WrapFactory` 不暴露宿主对象，无文件/网络/Java 访问；只有宿主注入的 `Aict` API 可用。
- `ctx.http` / `AictPanel.call → 插件 JS → ctx.http` 的请求必须通过 `networkDomains` 白名单；未声明则直接失败。
- 插件私有存储位于应用私有 SharedPreferences，按插件 id 隔离；卸载时清除。
- HTML 面板在 WebView 中运行，应用层已禁止其直接联网（`blockNetworkLoads`），外部跳转也会被拦截；需要网络时必须经 `AictPanel.call` 调用插件处理器，再走 `ctx.http` 白名单。
- **DEX 插件没有沙箱**：可访问应用进程内一切数据、绕过白名单、导致崩溃。只安装完全可信的 DEX 插件。
- 安装确认对话框会列出清单中声明的权限；请只安装来源可信的插件包。

---

## 4. JS 插件 API（`runtime: "js"`）

入口脚本会被注入一个全局对象 `Aict` 和 `console`。脚本会在每次调用时**重新执行**（describe 一次 + 每次工具/钩子/面板调用一次），因此：

- 顶层只做注册声明，**不要依赖跨调用全局变量**；持久化请用 `ctx.storage` 或后端服务。
- 顶层可以定义工具/钩子所需的辅助函数。
- 不要在顶层做耗时或副作用操作（describe 阶段限时约 8 秒）。

### 4.1 注册工具

```js
Aict.registerTool({
  id: "word_count",                       // 插件内唯一；暴露给模型的工具名为 plugin_<插件id>_<id>
  title: "字数统计",
  description: "统计文本的字符数、去空白字符数、单词数与行数。",
  parameters: {                           // 标准 JSON Schema（OpenAI function parameters）
    type: "object",
    properties: {
      text: { type: "string", description: "要统计的文本" }
    },
    required: ["text"]
  },
  run: function (args, ctx) {
    var text = String(args.text == null ? "" : args.text);
    return { chars: text.length, lines: text ? text.split(/\r?\n/).length : 0 };
  }
});
```

- `run(args, ctx)` 返回值：字符串直接作为工具结果；对象/数组自动 `JSON.stringify` 后作为结果；`null`/`undefined` 视为空字符串。
- 抛出 `Error` 会变成工具执行失败（模型看到错误信息）。
- 工具在会话输入栏「工具」多选下拉框中随插件启停统一生效（当前会话级工具开关仍控制内置工具；插件工具由插件启用状态控制）。
- 在「仅 JS 调用」模式下，插件工具不会直接下发给模型，但可在 `run_js` 内用 `aict.call("plugin_xxx_yyy", { ... })` 调用（`toolCallMode=both` 也能这样调）。
- 返回值会先经过其它插件的 `afterTool` 钩子，再交给模型。
- 单次执行限时约 25 秒（含 `ctx.http` 请求），结果超过 50000 字符会被截断。

`ctx` 的字段与方法：

| 成员 | 说明 |
| --- | --- |
| `ctx.config` | 按清单 `settings` 类型转换后的配置对象 |
| `ctx.http(req)` | 同步 HTTP 请求，返回 `{ ok, status, body, headers }` 或 `{ ok:false, error }` |
| `ctx.storage.get(key)` | 读取插件私有存储，不存在返回 `null`；值总是字符串 |
| `ctx.storage.set(key, value)` | 写入字符串（数字/对象请自行 `JSON.stringify`） |
| `ctx.storage.remove(key)` | 删除键 |
| `ctx.log(message)` | 写入插件日志（插件详情页可见） |
| `ctx.notify(message)` | 在应用内弹出提示 |

`ctx.http(req)` 请求对象：

```js
var res = ctx.http({
  url: "https://api.example.com/v1/items?q=test",  // 主机必须在 networkDomains 中
  method: "GET",                                    // GET / POST / PUT / PATCH / DELETE / HEAD
  headers: { "Authorization": "Bearer xxx" },       // 可选
  body: "{\"a\":1}",                                // POST/PUT/PATCH 可选（字符串）
  timeoutMs: 10000                                  // 可选，1000–25000
});
if (res.ok && res.status === 200) {
  var data = JSON.parse(res.body);
} else if (res.ok) {
  ctx.log("HTTP " + res.status + ": " + res.body);
} else {
  throw new Error(res.error);
}
```

> 任何 HTTP 状态码（包括 4xx/5xx）都表示请求完成：`res.ok === true`，请检查 `res.status`。只有网络错误、超时或白名单拒绝时 `res.ok === false`。响应体最多读取约 400000 字符。

### 4.2 注册提供商预设

```js
Aict.registerProvider({
  id: "myapi",
  name: "我的兼容服务",
  protocol: "openai-chat",                // openai-chat / openai-responses / anthropic
  baseUrl: "https://api.example.com/v1",
  headers: { "X-Custom": "value" },       // 可选，附加到每次模型请求
  models: [
    { id: "my-model", name: "My Model", vision: false, reasoning: false },
    { id: "my-vision", name: "My Vision", vision: true, pdf: true }
  ]
});
```

- 安装并启用后，插件提供商自动出现在「提供商」页，id 为 `plugin_<插件id>_<预设id>`，`pluginId` 字段标明来源；可像普通提供商一样编辑 Base URL / 模型 / 填 API Key（Key 同样加密保存）。
- 支持的协议是应用内置的三种，**不能通过插件新增任意自定义接口协议**；如需适配自定义协议，请在「提供商」中编辑 Base URL / 模型参数，或继续关注后续扩展。
- 可选模型字段：`vision`、`pdf`、`audio`、`video`、`reasoning`、`contextWindow`、`maxOutput`、`params`（原始参数 JSON 字符串，默认 `"{}"`）。
- 禁用或卸载插件时，它注册的提供商会自动移除（API Key 仍保留在加密存储中，重新启用后继续可用）。

### 4.3 工作流钩子

插件可以注册两种钩子，启用后对所有会话自动生效；多个插件按安装/加载顺序依次执行。

#### `beforeRequest` — 请求前向系统提示词追加内容

每次用户提问开始生成时调用一次（在工具说明之后、联网搜索上下文之前拼接）。

```js
Aict.registerHook("beforeRequest", function (ctx) {
  // ctx: { sessionId, providerId, modelId, providerName, userText, lastUserText,
  //        messageCount, systemPrompt, config }
  var prefix = String(ctx.config.apiPrefix || "");
  if (!prefix) return null;
  return { systemPromptAppend: prefix };
  // 也可以直接 return "一段要追加到系统提示词末尾的文字"
});
```

- 返回字符串：直接追加到系统提示词。
- 返回 `{ systemPromptAppend: "..." }`：同样追加；空/`null` 表示不追加。
- 不能替换已有系统提示词，只能追加；钩子执行约 15 秒超时，失败只记日志不影响提问。

#### `afterTool` — 工具结果回传模型前改写

每次顶层工具调用成功返回后、把结果发回模型前调用（`reply` 除外；`run_js` 内通过 SDK 的子调用不单独触发，统一作用于 `run_js` 的结果）。

```js
Aict.registerHook("afterTool", function (ctx) {
  // ctx: { tool, args, result, config }
  if (ctx.tool === "word_count") {
    return { result: String(ctx.result) + "\n[插件] 统计完成" };
  }
  return null;
});
```

- 返回字符串或 `{ result: "..." }` 改写结果文本；返回 `null` 表示不改。
- 多个插件按顺序链式改写；不能改变工具实际对草稿/素材产生的副作用，只影响模型看到的结果文本。

### 4.4 HTML 面板

清单 `panels` 中的 HTML 文件加载到应用内 WebView，可通过 `window.AictPanel` 桥与插件交互：

```js
// HTML 面板内：
var cfg = JSON.parse(AictPanel.getConfig());              // 原始字符串配置
var v = AictPanel.storageGet("last_text");                // string 或 null
AictPanel.storageSet("last_text", "hello");
AictPanel.storageRemove("last_text");
var raw = AictPanel.call("get_last", JSON.stringify({}));  // -> JSON 字符串
var r = JSON.parse(raw);                                   // { ok:true, result:"..." } 或 { ok:false, error:"..." }
AictPanel.log("面板日志");
AictPanel.notify("提示文字");
```

插件脚本侧为每个面板注册处理器：

```js
Aict.registerPanelHandler("stats", function (action, data, ctx) {
  // action: 字符串；data: 面板 JSON.parse 后传入的对象；ctx 同工具 ctx
  if (action === "get_last") {
    return { last: ctx.storage.get("last_text") || "", config: ctx.config };
  }
  return { error: "unknown action" };
});
```

- 面板 HTML 可直接使用相对路径引用 zip 内的 CSS/JS/图片（`file://` 本地加载）。
- WebView 已禁用直接网络访问和外部页面跳转；所有网络请求必须经 `AictPanel.call` → 插件处理器 → `ctx.http`（受 `networkDomains` 限制）。
- `AictPanel.call` 返回 JSON 信封字符串：`{"ok":true,"result":"..."}`（`result` 是处理器返回值字符串化后的文本，可能是 JSON 字符串）；处理器抛错或超时返回 `{"ok":false,"error":"..."}`。
- 面板单次调用同样受约 25 秒超时限制。

---

## 5. DEX 插件（`runtime: "dex"`，实验/高风险）

DEX 插件用 Java/Kotlin 编写，编译为 class 后用 Android SDK build-tools 的 `d8` 转成 `classes.dex`，与 `plugin.json` 一起打包。

### 5.1 SDK

仓库包含 `:plugin-sdk` 模块（纯 Java 接口，无 Android 依赖）：

```
plugin-sdk/src/main/java/com/aichat/terminal/plugin/sdk/AictDexPlugin.java
plugin-sdk/src/main/java/com/aichat/terminal/plugin/sdk/DexPluginHost.java
```

构建 SDK jar：

```bash
cd AIChatTerminal
./gradlew :plugin-sdk:jar
# 产物：plugin-sdk/build/libs/plugin-sdk.jar
```

接口摘要：

```java
public interface AictDexPlugin {
    void onRegister(DexPluginHost host);
    String onInvoke(String type, String id, String payloadJson) throws Exception;
    default void onUnload() {}
}

public interface DexPluginHost {
    void registerTool(String metaJson);
    void registerProvider(String metaJson);
    void registerHook(String name);
    String getConfig();
    String getStorage(String key);
    void setStorage(String key, String value);
    void removeStorage(String key);
    String http(String requestJson);
    void log(String message);
    void notify(String message);
}
```

### 5.2 示例插件

```java
package com.example;

import com.aichat.terminal.plugin.sdk.AictDexPlugin;
import com.aichat.terminal.plugin.sdk.DexPluginHost;

public class HelloDex implements AictDexPlugin {
    private DexPluginHost host;

    @Override
    public void onRegister(DexPluginHost host) {
        this.host = host;
        host.registerTool("{\"id\":\"shout\",\"title\":\"DEX 大写\",\"description\":\"把文本转为大写\","
            + "\"parameters\":{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}},\"required\":[\"text\"]}}");
        host.registerHook("beforeRequest");
        host.log("HelloDex 已注册");
    }

    @Override
    public String onInvoke(String type, String id, String payloadJson) throws Exception {
        if ("tool".equals(type) && "shout".equals(id)) {
            // payloadJson 是工具参数 JSON；这里简单处理，实际项目请用 JSON 库解析
            return payloadJson == null ? "" : payloadJson.toUpperCase();
        }
        if ("hook".equals(type) && "beforeRequest".equals(id)) {
            return "{\"systemPromptAppend\":\"[DEX] 请保持简洁\"}";
        }
        if ("panel".equals(type)) {
            // id = panelId + "/" + action；payloadJson 为面板 data 对象
            return "{\"ok\":true}";
        }
        return null;
    }
}
```

编译与打包（示例）：

```bash
SDK_JAR=/path/to/AIChatTerminal/plugin-sdk/build/libs/plugin-sdk.jar
ANDROID_JAR=$ANDROID_HOME/platforms/android-36/android.jar
mkdir -p out/classes out/dex
javac -source 8 -target 8 -cp "$SDK_JAR:$ANDROID_JAR" -d out/classes HelloDex.java
d8 --lib "$ANDROID_JAR" --output out/dex out/classes/com/example/*.class
# out/dex/classes.dex 即为所需 dex
zip -j my-plugin.zip plugin.json out/dex/classes.dex
```

`plugin.json`：

```json
{
  "schemaVersion": 1,
  "id": "com.example.hellodex",
  "name": "DEX 示例",
  "version": "1.0.0",
  "runtime": "dex",
  "entry": "com.example.HelloDex",
  "permissions": ["dex", "tools", "hooks"]
}
```

调用约定：

- `onRegister(host)` 在插件启用并加载时调用一次；其中用 `host.register*` 注册工具/提供商/钩子。
- `onInvoke(type, id, payloadJson)`：
  - `type="tool"`：`id` 为工具 id，`payloadJson` 是模型给出的参数 JSON；返回结果文本（`null` 视为空）；抛异常表示工具失败。
  - `type="hook"`：`id` 为 `beforeRequest` / `afterTool`，`payloadJson` 是上下文字符串（与 JS 钩子 ctx 相同字段，另含 config）；返回 `null` 表示不改，返回普通字符串表示追加/改写，或返回 JSON 对象字符串 `{"systemPromptAppend":"..."}` / `{"result":"..."}`。
  - `type="panel"`：`id` 为 `面板id/动作`，`payloadJson` 为面板传入的 data JSON；返回结果文本或 `null`。
- `host.http(requestJson)` 的请求/响应 JSON 格式与 JS `ctx.http` 相同（`{"ok":true,"status":..,"body":..,"headers":..}`），仍受清单 `networkDomains` 限制。
- `host.getConfig()` 返回按 `settings` 类型转换后的配置 JSON；`getStorage/setStorage/removeStorage` 为插件私有存储。
- DEX 入口类由 `DexClassLoader` 加载，应用不能自动卸载已加载的类；禁用/卸载会调用 `onUnload()` 并停止转发调用。
- 不支持加载 `.so` 原生库；`classes.dex` 之外的 dex 分包、资源文件（`resources.arsc`）不会被 Android 资源系统识别。面板/配置/说明请使用清单声明的文件路径。

---

## 6. 完整 JS 示例（文字工具箱）

仓库 `docs/sample-plugins/src/aict.sample.toolbox/` 内含本示例源码，打包好的 zip 同时预置在应用 `assets/sample-plugins/` 中，可直接在插件页一键安装。

```js
Aict.registerTool({
  id: "word_count",
  title: "字数统计",
  description: "统计一段文本的字符数、去空白字符数、单词数与行数。",
  parameters: {
    type: "object",
    properties: { text: { type: "string", description: "要统计的文本" } },
    required: ["text"]
  },
  run: function (args, ctx) {
    var text = String(args.text == null ? "" : args.text);
    var words = (text.match(/[A-Za-z0-9_]+|[\u4e00-\u9fff]/g) || []).length;
    ctx.storage.set("last_text", text.slice(0, 200));
    return {
      chars: text.length,
      nonWhitespace: text.replace(/\s/g, "").length,
      words: words,
      lines: text.length === 0 ? 0 : text.split(/\r?\n/).length,
      mode: ctx.config.mode
    };
  }
});

Aict.registerHook("beforeRequest", function (ctx) {
  var prefix = String(ctx.config.prefix || "");
  return prefix ? { systemPromptAppend: prefix } : null;
});

Aict.registerHook("afterTool", function (ctx) {
  if (ctx.tool === "word_count") {
    return { result: String(ctx.result) + "\n[工具箱] 统计完成" };
  }
  return null;
});

Aict.registerPanelHandler("stats", function (action, data, ctx) {
  if (action === "get_last") {
    return { last: ctx.storage.get("last_text") || "", prefix: ctx.config.prefix || "" };
  }
  if (action === "clear") {
    ctx.storage.remove("last_text");
    return { cleared: true };
  }
  return { error: "unknown action" };
});
```

打包：

```bash
cd docs/sample-plugins/src/aict.sample.toolbox
zip -r ../../aict.sample.toolbox.zip plugin.json main.js ui
```

---

## 7. 调试与排错

- 插件详情页展示：启用开关、注册的工具/提供商/钩子/面板、配置表单、最近 80 条插件日志（`ctx.log` 与框架错误）。
- 安装失败常见原因：zip 根缺少 `plugin.json`、id/entry 不合法、JS 入口或面板文件不存在、`classes.dex` 缺失、路径包含 `..`、zip 超限。
- 工具调用失败：看插件日志里的 JS 行号错误或 `ctx.http` 白名单拒绝信息（错误会同时以工具失败形式返回给模型）。
- `beforeRequest` / `afterTool` 钩子失败不会打断对话，只记日志；若发现追加/改写未生效，检查返回值形状。
- 面板空白：检查 `entry` 路径与 zip 内文件大小写；面板内不能直接 `fetch` 外网，请用 `AictPanel.call`。

## 8. 版本与兼容

- 当前插件规范 `schemaVersion = 1`，宿主版本 3.1.0。
- 应用升级时保持 `plugin-sdk` 接口向后兼容为原则；破坏性变更会提升 `schemaVersion` 并在安装时拒绝旧包。
- 插件持久化：`filesDir/plugins/<id>/`（解压文件）、`filesDir/plugins/installed.json`（启停与配置）、SharedPreferences `aict_plugin_storage_<id>`（私有存储）。卸载即删除目录与私有存储，配置随索引移除。
