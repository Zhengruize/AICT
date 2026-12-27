# AICT 插件开发文档

> **Linux 版说明（`AICT_Linux` 分支）**：Linux 桌面版**仅支持 `js` 运行时**；`dex` 插件会在安装/加载时被明确拒绝（下文 DEX 章节仅适用于 Android `main` 分支，保留供 API 对照）。Linux 的 Java 互操作对应 JVM/Java 类，不注入 Android Context。HTML 面板由本地 `127.0.0.1` 随机端口 + token 提供，并用 CSP 限制只能访问本地同源资源。

AICT 支持用 **zip 插件包** 扩展应用功能：注册工具（模型可调用）、注册模型提供商预设、注入工作流钩子（请求前 / 工具后改写）、提供声明式配置表单、附带 HTML 界面面板。插件有两种运行时：

| 运行时 | 说明 | 适用 |
| --- | --- | --- |
| `js`（推荐） | Rhino 解释模式执行 `main.js`。默认禁止 Java 类访问，文件/网络/设置/会话等由权限矩阵逐项控制；声明 `"*"` 或 `java` 权限并开启后允许 JVM/Java 完整互操作（等同任意代码执行） | 绝大多数插件：工具、提供商预设与自定义协议、钩子、面板、动作、主题；Linux 版支持 |
| `dex`（实验/高风险） | `DexClassLoader` 加载 `classes.dex`，实现 `AictDexPlugin` 接口，在应用进程内以原生代码运行（仅 Android `main` 分支；Linux 分支拒绝） | 需要 Java/Kotlin 原生性能或复杂逻辑的受信任插件（Android） |

> 插件在设置 → 插件 → 插件管理中导入。安装前会展示 zip 的 SHA-256 指纹、清单声明的权限并弹出确认框；声明 `java` 互操作时会有单独的红色高风险提示。Linux 分支会直接拒绝 `runtime=dex` 的插件（不写入已安装列表）。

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
  "minHostVersion": "6.0.0",
  "dependencies": [],
  "provides": ["translate"],
  "consumes": { "events": ["com.example.updated"], "calls": ["com.example.dict/*"] },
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
| `networkDomains` | 否 | 网络白名单：精确域名或 `*.example.com`（匹配子域名与主域名）；`"*"` 表示任意域名。**为空或包含 `"*"` 时不限制域名**；未授予 `network` 权限则拒绝全部联网。要收紧访问范围必须显式列出域名 |
| `minHostVersion` | 否 | 最低宿主版本（`1` / `1.2` / `1.2.3` 形式，如 `6.0.0`）；当前宿主版本低于它时拒绝安装，已安装插件加载时报错且不启用 |
| `dependencies` | 否 | 依赖的其他插件数组（最多 30 项）：`插件id` 或 `插件id>=1.2.0`；依赖必须已安装、启用且满足版本要求；有插件依赖时不能卸载被依赖者。仅做基础声明校验，不做依赖自动安装或版本求解 |
| `settings` | 否 | 声明式配置表单，最多每字段 key 唯一，`key` 为 1–40 位 `[A-Za-z0-9_.-]`；类型：`text` / `textarea` / `password` / `switch` / `number` / `select`（`select` 必须提供 `options`） |
| `panels` | 否 | HTML 面板列表：`id`（1–40 位 `[A-Za-z0-9_.-]`）、`title`、`entry`（`.html`/`.htm` 相对路径） |
| `provides` | 否 | V6 插件间通信：本插件导出的具名通道白名单（最多 30 项，1–64 位 `[A-Za-z0-9._-]`）；`AICT.expose` 的通道必须在此列出才会注册 |
| `consumes` | 否 | V6 插件间通信白名单：`{events:[...], calls:[...]}`，各最多 30 项。`events` 为允许订阅的自定义事件名（`*` 表示全部）；`calls` 为允许调用的目标 `插件id/通道名`、`插件id/*` 或 `*`。缺省为空表示不允许 |

### 配置值的类型

- 表单/存储中原样保存为字符串。
- 传给插件的 `config`（JS 的 `ctx.config`、DEX 的 `host.getConfig()`）会按类型转换：`switch` → 布尔值，`number` → 数字（无法解析则保留字符串），其余 → 字符串。
- 面板桥 `AictPanel.getConfig()` 返回的是原始字符串键值 JSON。

---

## 3. 权限与信任模型

- JS 脚本运行在 Rhino 沙箱：`ClassShutter` 拒绝所有 Java 类，`WrapFactory` 不暴露宿主对象，无文件/网络/Java 访问；只有宿主注入的 `AICT` API 可用。
- `ctx.http` / `AictPanel.call → 插件 JS → ctx.http` / `AICT.http` 的请求由 **network 权限** 与 `networkDomains` 共同控制：未授予 `network` 权限直接拒绝；已授予且 `networkDomains` 为空或包含 `"*"` 时无任何域名限制；`networkDomains` 非空且不含 `"*"` 时按白名单（精确域名或 `*.domain`）过滤。注意：**`networkDomains` 为空不是禁网**；需要完全禁止联网请不要授予 `network` 权限。
- 插件私有存储按插件 id 隔离（Android 为 SharedPreferences；Linux 为 `~/.local/share/aict/plugin-storage/<插件id>.json`）；卸载时清除。
- HTML 面板在 WebView 中运行：Linux 版由本地 HTTP 服务（`127.0.0.1` 随机端口 + 随机 token）提供，响应带 CSP `default-src 'self' data: blob: 'unsafe-inline' 'unsafe-eval'; connect-src 'self'`；Android 版禁止 `blockNetworkLoads` 直连。两端都拦截外部跳转；需要网络时必须经 `AictPanel.call` 调用插件处理器，再走 `ctx.http` 白名单。
- **DEX 插件没有沙箱**：可访问应用进程内一切数据、绕过白名单、导致崩溃。只安装完全可信的 DEX 插件。**Linux 版不加载 DEX 插件**。
- 安装确认对话框会列出清单中声明的权限；请只安装来源可信的插件包。

---

## 4. JS 插件 API（`runtime: "js"`）

入口脚本会被注入一个全局对象 `AICT`（旧插件仍可使用兼容别名 `Aict`）和 `console`。运行时模型：

- **常驻作用域 + 单插件单线程**：入口脚本只在首次初始化（`describe` 阶段）执行一次；之后的工具 / 钩子 / 面板 / 协议 / 分类 / 事件调用复用同一 Rhino 作用域。顶层变量与函数**跨调用保持**（如 `var counter = 0` 会持续累加），不再每次调用重放 `main.js`。
- **串行顺序**：同一插件的所有调用在独占线程上按提交顺序串行执行；不同插件各自独立、互不阻塞。观察事件按插件加载顺序依次分发。
- **顶层仍然只做注册与轻量初始化**：`describe` 阶段限时约 8 秒；耗时或副作用操作请放进工具/钩子内懒执行。跨进程持久化仍请用 `ctx.storage` 或后端服务。
- **超时会重建作用域**：工具 25 秒 / 钩子 15 秒 / 面板 25 秒 / 协议 45 秒 / 动作与分类 60 秒；等待宿主调用（如 `ui.ask`）期间暂停计时。超时后该作用域会被废弃，下次调用重新执行入口脚本（顶层变量丢失）；已写入 `storage` 的数据保留。
- **可重入**：插件在自己的宿主回调（如 `tools.call`）里再次调用自己时，会使用独立临时作用域执行，不共享顶层变量（避免与自身串行队列互等）。

### 4.1 注册工具

```js
AICT.registerTool({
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
| `ctx.ui.dialog(spec)` | 弹出插件对话框并阻塞等待用户响应，返回回答对象（见 9.6，需要 `ui` 权限） |
| `ctx.ui.ask(question, options?, opts?)` | 向用户发起阻塞式提问，支持预设选项与自定义文本（见 9.6，需要 `ui` 权限） |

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
AICT.registerProvider({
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
- `protocol` 可以是内置的 `openai-chat` / `openai-responses` / `anthropic`，也可以是 **`plugin:<协议id>`** 使用插件通过 `AICT.registerProtocol` 注册的自定义协议（见 4.6 节）。
- 可选模型字段：`vision`、`pdf`、`audio`、`video`、`reasoning`、`contextWindow`、`maxOutput`、`params`（原始参数 JSON 字符串，默认 `"{}"`）。
- 禁用或卸载插件时，它注册的提供商会自动移除（API Key 仍保留在加密存储中，重新启用后继续可用）。

### 4.3 工作流钩子

插件可以注册多种钩子（`beforeRequest` / `beforeTool` / `afterTool` / `generateTitle` / 观察事件），启用后对所有会话自动生效。多个插件按安装/加载顺序**串行**执行；单个钩子的失败只记日志，不中断其它插件与主流程。

#### `beforeRequest` — 请求前追加/替换系统提示词、合并模型参数

每次用户提问开始生成时调用一次（在工具说明之后、联网搜索上下文之前拼接）。

```js
AICT.registerHook("beforeRequest", function (ctx) {
  // ctx: { sessionId, providerId, modelId, providerName, userText, lastUserText,
  //        messageCount, systemPrompt, config }
  var prefix = String(ctx.config.apiPrefix || "");
  if (!prefix) return null;
  return { systemPromptAppend: prefix };
  // 也可以直接 return "一段要追加到系统提示词末尾的文字"
});
```

- 返回字符串：直接追加到系统提示词末尾。
- 返回 `{ systemPromptAppend: "..." }`：同样追加；空/`null` 表示不追加。
- 返回 `{ systemPrompt: "..." }`：**替换整个系统提示词**（包含内置工具说明在内的最终文本）；多个插件依次执行时，最后一个非空替换生效。
- 返回 `{ params: {...} }`：浅合并进本次请求的模型参数（仅本次提问生效，不修改设置）；多个插件依次合并，后者覆盖前者同名键。受保护字段（`model` / `messages` / `stream` / `tools` 等）不可覆盖。
- 钩子执行约 15 秒超时（等待宿主调用期间暂停），失败只记日志不影响提问。

#### `afterTool` — 工具结果回传模型前改写

每次顶层工具调用成功返回后、把结果发回模型前调用（`reply` 除外；`run_js` 内通过 SDK 的子调用不单独触发，统一作用于 `run_js` 的结果）。

```js
AICT.registerHook("afterTool", function (ctx) {
  // ctx: { tool, args, result, config }
  if (ctx.tool === "word_count") {
    return { result: String(ctx.result) + "\n[插件] 统计完成" };
  }
  return null;
});
```

- 返回字符串或 `{ result: "..." }` 改写结果文本；返回 `null` 表示不改。
- 多个插件按顺序链式改写；不能改变工具实际对草稿/素材产生的副作用，只影响模型看到的结果文本。
- `beforeTool` 同理只作用于顶层工具调用（`run_js` 内通过 SDK 的子调用不单独触发）：可返回 `{ args: {...} }` 供后续插件继续改写，或返回 `{ skip: true, result: "..." }` 跳过执行并直接给出结果；**第一个 `skip: true` 的插件生效并终止后续 `beforeTool` 插件**，可用来拦截/替换任意内置工具（包括 `draft`、`websearch` 等）。

#### 观察事件（只读，不能阻断主流程）

除上述改写类钩子外，还可监听宿主内置事件；事件钩子返回值被忽略，失败只记日志：

| 事件 | 触发时机 | `ctx` 主要字段 |
| --- | --- | --- |
| `onContextBuild` | 每次模型请求完成上下文预算规划后（包括自动摘要重试前后的每次请求；手动压缩请求本身不触发） | `sessionId, providerId, modelId, providerName, messageCount, totalRounds, sentRounds, summarizedMessages, droppedRounds, droppedMessages, contextWindow, reservedOutput, safetyMargin, inputBudget, softLimit, hardLimit, systemTokens, toolsTokens, summaryTokens, historyTokens, totalTokens, slimmed, degradedAttachments, removedImages, truncatedToolRuns, needsSummary, summaryFailed, droppedMessageIds, blocked` |
| `onError` | 模型请求失败、工具执行失败、上下文拦截、插件协议不可用、draft 工作流未发布答复、达到最大工具轮次、生成异常 | `sessionId, stage, message`，按阶段附带 `providerId, providerName, modelId, toolName`；`stage` 取值：`model / tool / context / protocol / draft / tool_rounds / generation` |
| `onUserMessage` / `onReply` / `onSessionCreate` / `onSessionDelete` | 对应用户消息写入、最终答复发布、会话创建、会话删除之后 | 对应事件字段（如 `sessionId, messageId, text` / `sessionId, content`） |

- 观察事件由宿主放入单线程有序队列，按触发顺序依次送达各插件（`onUserMessage`、`onSessionCreate` 等不会因协程并发乱序）；每个事件内再按插件加载顺序串行调用各插件回调。观察事件**不改写**预算结果、错误处理或消息内容，仅用于记录、监控或触发插件自己的副作用。
- 也可注册任意自定义事件名，但宿主不会自动触发（无内置派发入口）。

#### 执行范围补充

- 钩子只对顶层工具调用生效：`run_js` 内通过 `aict` SDK 调用子工具时不会逐个触发 `beforeTool` / `afterTool`（作用在 `run_js` 自身结果上）。
- 钩子链与事件分发是同步、串行的：插件越多，单个请求上累加的钩子耗时越多；一个慢钩子会推迟后续插件与后续流程，但失败不影响其它插件。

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
AICT.registerPanelHandler("stats", function (action, data, ctx) {
  // action: 字符串；data: 面板 JSON.parse 后传入的对象；ctx 同工具 ctx
  if (action === "get_last") {
    return { last: ctx.storage.get("last_text") || "", config: ctx.config };
  }
  return { error: "unknown action" };
});
```

- 面板 HTML 可直接使用相对路径引用 zip 内的 CSS/JS/图片（`file://` 本地加载）。
- 面板页面被限制在本地同源环境（Linux：`127.0.0.1` 随机端口 + 随机 token + CSP；Android：`blockNetworkLoads`），并拦截外部页面跳转；所有网络请求必须经 `AictPanel.call` → 插件处理器 → `ctx.http`（受 `networkDomains` 限制）。
- `AictPanel.call` 返回 JSON 信封字符串：`{"ok":true,"result":"..."}`（`result` 是处理器返回值字符串化后的文本，可能是 JSON 字符串）；处理器抛错或超时返回 `{"ok":false,"error":"..."}`。
- 面板单次调用同样受约 25 秒超时限制。

### 4.6 自定义协议适配器（`providers` 权限）

`AICT.registerProtocol` 注册一个完整的模型协议适配器，之后用 `protocol: "plugin:<协议id>"` 的提供商预设即可像内置 OpenAI/Anthropic 协议一样参与正常对话、流式输出、工具调用与用量统计。

```js
AICT.registerProtocol({
  id: "my-proto",
  name: "我的自定义协议",
  description: "任意厂商接口适配",
  // ctx: { provider:{id,name,baseUrl,headers}, model:{id,name,params}, apiKey, systemPrompt,
  //        history:[{role,content,attachments,toolCalls,toolRuns,reasoning,processText}], tools:[{name,description,parameters}] }
  // 返回：{ url, method?, headers?, body?(字符串或对象), stream?(默认 true), state?(任意 JSON 初始状态) }
  buildRequest: function (ctx, api) {
    return {
      url: "https://api.example.com/v1/chat/stream",
      method: "POST",
      headers: { "Content-Type": "application/json", "Authorization": "Bearer " + ctx.apiKey },
      body: JSON.stringify({
        model: ctx.model.id,
        question: ctx.history[ctx.history.length - 1].content
      }),
      stream: true,
      state: { toolCalls: [] }        // 会原样传给后续 onEvent / onResponse，并跨事件保存
    };
  },
  // SSE 每一条 data 触发一次；event 为 data 内容字符串，state 为上次返回的 state，api 为完整 ctx API
  // 返回 { events: [...], state?: 新状态 }
  onEvent: function (event, state, api) {
    var obj = JSON.parse(event);
    var events = [];
    if (obj.text) events.push({ type: "text", delta: obj.text });
    if (obj.reasoning) events.push({ type: "reasoning", delta: obj.reasoning });
    if (obj.usage) events.push({ type: "usage", usage: obj.usage });
    if (obj.tool_calls) events.push({ type: "toolCalls", calls: obj.tool_calls });
    if (obj.done) events.push({ type: "done", finishReason: obj.finish_reason || "stop" });
    if (obj.error) events.push({ type: "error", message: String(obj.error) });
    return { events: events, state: state };
  },
  // 非流式（stream:false）时收到完整响应体后调用
  onResponse: function (body, state, api) {
    return { events: [{ type: "text", delta: body }, { type: "done" }], state: state };
  }
});
```

**事件格式**（`events` 数组元素）：

| type | 字段 | 说明 |
| --- | --- | --- |
| `text` | `delta`（或 `text` / `content`） | 流式正文增量 |
| `reasoning` / `thinking` | `delta`（或 `text`） | 思考内容增量 |
| `usage` | `usage: {prompt_tokens,input_tokens,completion_tokens,output_tokens,total_tokens,reasoning_tokens,cached_tokens}` | Token 用量（可放在事件顶层或 `usage` 子对象） |
| `toolCalls` / `tool_calls` / `tool_call` | `calls:[{id?,name,arguments}]` 或事件本身 `{name,arguments}` | 模型请求工具调用；`arguments` 可为 JSON 字符串或对象 |
| `done` / `finish` | `finishReason` | 结束本次响应 |
| `error` / `failure` | `message` | 返回错误（按失败展示） |

- 适配器实现运行在当前插件运行时：JS 在常驻作用域中执行（顶层变量可跨事件保持，仍建议把协议状态放在 `state` 里以便 DEX/JS 一致）；DEX 在 `onInvoke("protocol", "<id>/build|event|response", payload)` 中处理，返回同样的 JSON 字符串。
- 自定义协议收到的 `ctx.history` 是宿主上下文管理（摘要覆盖、保留最近轮数、瘦身、整轮裁剪）之后的请求历史，并同样受模型窗口预算保护；历史项里仍附带 `reasoning` / `processText` 等元数据，它们不计入内置协议估算，协议实现可按需忽略以控制请求体积。
- 请求由宿主 OkHttp 发出（`stream:true` 时宿主按 SSE `data:` 行解析并逐条调用 `onEvent`；非标准逐行响应的每个非空行也会作为事件传入）；响应非 2xx 直接显示 HTTP 错误。
- 该能力受 `providers` 权限 + 提供商预设功能开关 + 对应协议功能开关三重控制；任意一项关闭，该提供商的对话请求会提示“插件自定义协议不可用”。

---

## 5. DEX 插件（`runtime: "dex"`，实验/高风险 · Android main 分支）

> **Linux 分支不支持 DEX**：安装/加载 `runtime: "dex"` 的插件会被拒绝。以下内容仅适用于 Android `main` 分支，保留供接口对照与未来可能的兼容层设计参考。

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
    // V4 新增（默认方法，旧插件二进制兼容）
    default String call(String method, String argsJson) { ... }
    default void registerProtocol(String metaJson) { }
    default void registerAction(String metaJson) { }
    default void registerTheme(String metaJson) { }
}
```

`host.call(method, argsJson)` 与 JS 的 `AICT.host(method, args)` 完全等价（同样的方法名、参数与 `{"ok":true,"result":...}` 返回信封），因此 DEX 插件也能使用设置/会话/提供商/搜索/工具/文件/界面等全部宿主 API；`registerProtocol` / `registerAction` / `registerTheme` 对应 `AICT.registerProtocol` / `registerAction` / `registerTheme`，之后 `onInvoke("protocol","<协议id>/<action>",payload)`、`onInvoke("action",actionId,ctxJson)` 与 panel 一样被分发。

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
- DEX 调用在插件专属单线程执行器上串行执行，并带超时保护：`describe` 15 秒、工具 30 秒、钩子 15 秒、面板 25 秒、协议 45 秒、动作/分类 60 秒。超时返回失败并重置插件实例与执行器；若 DEX 代码卡在不可中断的原生/阻塞调用中，旧线程可能继续存在直到返回（daemon 线程，不再阻塞宿主）。
- 不支持加载 `.so` 原生库；`classes.dex` 之外的 dex 分包、资源文件（`resources.arsc`）不会被 Android 资源系统识别。面板/配置/说明请使用清单声明的文件路径。

---

## 6. 完整 JS 示例（文字工具箱）

下面是一个完整的文字工具箱示例（仅作文档示例，应用内不再预置示例插件）；将 `plugin.json`、`main.js` 与 `ui/` 目录打包为 zip 后，在插件页点「导入插件 (.zip)」安装。

```js
AICT.registerTool({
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

AICT.registerHook("beforeRequest", function (ctx) {
  var prefix = String(ctx.config.prefix || "");
  return prefix ? { systemPromptAppend: prefix } : null;
});

AICT.registerHook("afterTool", function (ctx) {
  if (ctx.tool === "word_count") {
    return { result: String(ctx.result) + "\n[工具箱] 统计完成" };
  }
  return null;
});

AICT.registerPanelHandler("stats", function (action, data, ctx) {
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

打包（在包含 `plugin.json` 与 `main.js` 的插件目录中执行）：

```bash
zip -r aict.sample.toolbox.zip plugin.json main.js ui
```

---

## 7. 调试与排错

- 插件详情页展示：启用开关、注册的工具/提供商/钩子/面板、配置表单、最近 80 条插件日志（`ctx.log` 与框架错误）。
- 安装失败常见原因：zip 根缺少 `plugin.json`、id/entry 不合法、JS 入口或面板文件不存在、`classes.dex` 缺失、路径包含 `..`、zip 超限。
- 工具调用失败：看插件日志里的 JS 行号错误或 `ctx.http` 白名单拒绝信息（错误会同时以工具失败形式返回给模型）。
- `beforeRequest` / `afterTool` 钩子失败不会打断对话，只记日志；若发现追加/改写未生效，检查返回值形状。
- 面板空白：检查 `entry` 路径与 zip 内文件大小写；面板内不能直接 `fetch` 外网，请用 `AictPanel.call`。

## 8. 版本与兼容

- 当前插件规范 `schemaVersion = 1`，宿主版本 6.0.0。
- 应用升级时保持 `plugin-sdk` 接口向后兼容为原则；破坏性变更会提升 `schemaVersion` 并在安装时拒绝旧包。
- 插件持久化：`filesDir/plugins/<id>/`（解压文件）、`filesDir/plugins/installed.json`（启停与配置）、SharedPreferences `aict_plugin_storage_<id>`（私有存储）。卸载即删除目录与私有存储，配置随索引移除。


---

## 9. V4：全权限、全组件扩展接口与权限矩阵（4.0.0 起，4.1.0 新增对话框）

### 9.1 权限清单与默认规则

| 权限 key | 作用 | 未显式覆盖时的默认值 |
| --- | --- | --- |
| `network` | `ctx.http` / `AICT.host("http")` / 面板经插件请求网络；`networkDomains` 为空或含 `*` 时无域名限制 | 清单声明 `network`/`http` 或 `networkDomains` 非空 |
| `filesystem` | `ctx.files` / `AICT.files` 读写任意文件（相对路径落在插件私有目录 `filesDir/plugin-files/<插件id>/`，绝对路径以应用进程权限访问） | 清单声明 `filesystem`/`files` |
| `java` | JS 的 Rhino JVM/Java 互操作：脚本可直接使用 `java.*`、`javax.*`、`Packages`、`new java.io.File(...)`，以及注入的 `__aict_app`（AppViewModel 实例）、`__aict_plugin_manager`；Android 版还注入 `__aict_android_context`（Linux 版无此对象） | 清单声明 `java` |
| `tools` | 注册工具并被模型 / `run_js` SDK 调用；使用 `tools.call` 调用任意内置/插件工具 | 清单声明 `tools`/`tool` |
| `providers` | 注册提供商预设、执行自定义协议适配器、通过宿主 API 读写提供商与 API Key | 清单声明 `providers`/`provider` |
| `hooks` | 执行所有钩子（beforeRequest / beforeTool / afterTool / generateTitle / onContextBuild / onError / 会话事件等观察事件） | 清单声明 `hooks`/`workflow` |
| `sessions` | `sessions.*` 读取/创建/修改/删除会话与消息；`onUserMessage` / `onReply` 等事件 | 清单声明 `sessions`/`session` |
| `settings` | `settings.get` / `settings.update` 读写全部应用设置（主题、自定义主色、默认模型与参数、提示词、搜索模式、AI 标题开关、工具轮次上限等） | 清单声明 `settings` |
| `search` | `search.*` 读写搜索服务配置/Key、切换当前搜索服务 | 清单声明 `search` |
| `ui` | HTML 面板、聊天栏/详情动作按钮、主题预设、`ui.notify` / `ui.setThemeColor` | 清单声明 `ui` 或含 panels |
| `storage` | `ctx.storage` 私有键值存储（面板 `AictPanel.storage*` 同样受控） | 默认开启（兼容旧插件） |
| `core` | 核心行为覆盖类扩展（generateTitle 钩子、beforeTool 替换内置工具等） | 清单声明 `core` |
| `plugins` | 列出已安装插件、通过 `plugins.install` 暂存并请求安装新的插件 zip（安装前仍弹出确认对话框） | 清单声明 `plugins` |
| `ipc` | V6 插件间通信：广播/订阅事件、导出通道与点对点调用其它插件 | 清单声明 `ipc` |
| `dex` | DEX 原生插件加载（仅 Android）；Linux 版无论是否开启都不会加载 DEX 插件 | `runtime=dex` 时默认开启（Android） |

- `plugin.json` 的 `permissions` 写 `"*"` 表示请求并默认授予全部权限。
- 权限矩阵（`PluginGrants.permissions`）中显式 `true/false` 优先于清单默认值：**未声明的权限也可以由用户在权限矩阵中手动授予**；声明的权限也可以随时关闭。
- 功能开关：`disabledTools / disabledHooks / disabledPanels / disabledProviders / disabledProtocols / disabledActions / disabledThemes / disabledCategories / disabledIpcEvents / disabledIpcChannels`，在权限授予的基础上再逐项开关。
- 关闭权限/功能立即生效：相关调用返回“未授予 X 权限 / 已在权限矩阵中关闭”；`java`、`dex` 权限变化会重新构建插件运行时。

### 9.2 全开放 Java 互操作（`java` 权限）

- 当 `java` 权限开启时，插件脚本运行在未安装 `ClassShutter`/受限 `WrapFactory` 的 Rhino 上下文中，并注入：
  - `__aict_android_context`：Android `Context`（仅 Android 版；Linux 版不注入，会得到 `undefined`）；
  - `__aict_app`：`AppViewModel` 实例（可直接调用其公开方法、读取 `state` 等）；
  - `__aict_plugin_manager`：`PluginManager` 实例；Linux 版还可直接使用 JVM 标准库类（`java.*`），但没有 Android API。
- 示例：
  ```js
  AICT.registerTool({
    id: "java_demo", title: "Java 互操作", description: "演示直接用 Java 写文件",
    parameters: { type: "object", properties: {} },
    run: function (args, ctx) {
      var f = new java.io.File(__aict_android_context.getFilesDir(), "from_js.txt");
      var fw = new java.io.FileWriter(f);
      fw.write("hello from java interop");
      fw.close();
      return f.getAbsolutePath() + " exists=" + f.exists();
    }
  });
  ```
- 该权限等同在应用进程内执行任意 Java 代码，风险最高；关闭后该脚本立即无法访问任何 Java 类。安装确认框中声明 `java` 权限会以红色高风险框提示，并明确说明其可绕过沙箱、网络白名单与权限矩阵。
- 超时（指令计数）仍然生效，但阻塞式 Java 调用无法被强制中断。

### 9.3 宿主 API（JS `AICT.host` / `ctx` 与 DEX `host.call` 通用）

JS 中既可 `AICT.host(method, args)`，也可使用封装好的命名空间；DEX 调用 `host.call(method, argsJson)`，返回同样的 `{"ok":true,"result":...}` JSON 信封（失败 `{"ok":false,"error":"..."}`）。JS 封装会在 `ok=false` 时抛出 `Error`。

| 方法 | 参数 | 返回 | 所需权限 |
| --- | --- | --- | --- |
| `app.info` | `{}` | `{versionName,packageName,sdkInt,filesDir,pluginsDir,currentProviderId,currentModelId,pluginCount}` | — |
| `settings.get` | `{}` | 完整 `AppSettings` JSON | `settings` |
| `settings.update` | 任意 AppSettings 字段（如 `{themeMode:"DARK"}`, `{customColorEnabled:true,customColor:4294198070}`, `{globalSystemPrompt:"..."}`, `{aiGenerateTitle:false}`, `{maxToolRounds:30}`, `{currentProviderId,currentModelId}`, `{searchMode:"FORCE"}`, `{searchProviderId}`） | 更新后的 AppSettings JSON；`themeMode` 接受大小写 | `settings` |
| `providers.list` | `{}` | `ProviderConfig[]` | `providers` |
| `providers.add` | `ProviderConfig`（id 可省略；可附 `apiKey` 字段一并保存） | 保存后的 `ProviderConfig` | `providers` |
| `providers.update` | `{id, ...部分字段}`，与现有提供商合并 | 更新后的 `ProviderConfig` | `providers` |
| `providers.remove` | `{id}` | `{}` | `providers` |
| `providers.setApiKey` / `getApiKey` | `{id,key}` / `{id}` | `{}` / 字符串 | `providers` |
| `providers.setCurrent` | `{providerId,modelId}` | `{}` | `providers` |
| `search.list / add / update / remove / setApiKey / setCurrent` | 对应 `SearchProviderConfig`（`kind`: `DEEPSEEK` / `TAVILY`） | 配置/数组/`{}` | `search` |
| `sessions.list` | `{}` | `ChatSession[]`（含全部消息） | `sessions` |
| `sessions.get` | `{id}` | `ChatSession` | `sessions` |
| `sessions.create` | 可选 `{title,systemPrompt,...}` / 完整 ChatSession | 新会话 | `sessions` |
| `sessions.update` | `{id, ...部分字段}`，与现有会话合并（可修改 title、messages、systemPrompt、会话级工具/搜索/调用方式设置） | 更新后的会话 | `sessions` |
| `sessions.remove` | `{id}` | `{}` | `sessions` |
| `tools.list` | `{}` | `[{name,description,parameters}]`（当前模型/会话设置下的内置+插件工具） | `tools` |
| `tools.call` | `{name, arguments}`（`arguments` 可为对象或 JSON 字符串） | 工具结果文本；内置/其它插件工具均可调用（嵌套上限 8 层，草稿/素材状态为临时 state，不回写会话） | `tools` |
| `files.read` / `files.readBase64` | `{path}` | 文本 / Base64 | `filesystem` |
| `files.write` / `files.append` / `files.writeBase64` | `{path,content}` / `{path,base64}` | 绝对路径 | `filesystem` |
| `files.exists` / `files.delete` / `files.mkdirs` | `{path}` | 布尔 | `filesystem` |
| `files.list` | `{path}`（`~` 或 `.` 为插件私有目录） | `[{name,path,isDir,size,lastModified}]` | `filesystem` |
| `files.stat` | `{path}` | `{path,name,isDir,isFile,size,lastModified}` | `filesystem` |
| `ui.notify` | `{message}` | `{}`（应用内提示） | `ui` |
| `ui.setThemeColor` | `{color:"#RRGGBB"}` | 颜色字符串（写入自定义主色） | `ui` |
| `ui.dialog` | 对话框 spec（`type`、`title`、`message`、`options`、`confirmText`、`cancelText`、`defaultValue`、`placeholder`、`allowCustom`、`multiline`、`timeoutMs` 等，见 9.6） | 回答对象 `{confirmed,answered,cancelled,timedOut,value,text,input,customText,choice,selected,labels}` | `ui` |
| `ui.ask` | `{question|title, message?, options?, allowCustom?, placeholder?, timeoutMs?}` 或与 `ui.dialog` 相同字段 | 回答对象；`text` 为最终回答（自定义文本优先于预设选项） | `ui` |
| `plugins.list` | `{}` | `[{id,name,version,runtime,enabled,error}]` | `plugins` |
| `plugins.install` | `{path}`（仅限 `filesDir/plugin-files/` 下的 zip，即插件 `ctx.files` 的 `~/` 目录） | `{status:"pending_confirmation",message,manifest:{id,name,version,runtime,permissions}}`；校验清单（含 `minHostVersion` / `dependencies`）并弹出包含 SHA-256 指纹与风险提示的安装确认框，用户点同意后才真正安装 | `plugins` |
| `ipc.emit` | `{event, payload}`（`event` 非空、≤120 字符、不能以 `on` 开头；`payload` ≤64KB） | `true`（异步有序广播，不阻塞发送方） | `ipc` |
| `plugins.call` | `{pluginId, channel, args}`（`args` ≤64KB） | 目标通道返回值（≤64KB） | `ipc` |

JS 命名空间示例：
```js
AICT.registerTool({
  id: "night_mode", title: "切换深色", description: "把应用切到深色主题",
  parameters: { type: "object", properties: {} },
  run: function (args, ctx) {
    var s = ctx.settings.update({ themeMode: "DARK" });
    return "主题：" + s.themeMode;
  }
});
```

`ctx`（工具 / 钩子 / 动作 / 协议处理器）包含：`config`、`http`、`storage`、`log`、`notify`、`host`、`app`、`settings`、`providers`、`search`、`sessions`、`tools`、`files`、`ui`、`emit(event, payload)`、`callPlugin(pluginId, channel, args)`。

### 9.4 扩展点总览

| 扩展点 | 注册方式 | 执行入口 / 权限 | 说明 |
| --- | --- | --- | --- |
| 工具 | `AICT.registerTool(...)` | `plugin_<插件>_<id>`；`tools` + 功能开关 | 自动进入会话工具列表与 `run_js` 的 `aict.call` |
| 提供商预设 | `AICT.registerProvider(...)` | `providers` + 功能开关 | `protocol:"plugin:<协议id>"` 使用自定义协议 |
| 自定义协议 | `AICT.registerProtocol({id,name,description,buildRequest,onEvent,onResponse})` | `providers` + 协议功能开关 | 见 4.6 |
| `beforeRequest` 钩子 | `AICT.registerHook("beforeRequest", fn)` | `hooks` + 钩子开关 | 返回字符串 = 追加提示词；返回对象：`{systemPromptAppend?, systemPrompt?(替换), params?(合并进模型参数，仅本次提问)}` |
| `beforeTool` 钩子 | `AICT.registerHook("beforeTool", fn)` | `hooks` + 钩子开关 | ctx `{tool,args,config}`；返回 `{args:{...}}` 改写参数；返回 `{skip:true,result:"..."}` 跳过执行并直接返回结果（可拦截/替换任意内置工具） |
| `afterTool` 钩子 | `AICT.registerHook("afterTool", fn)` | `hooks` + 钩子开关 | 返回字符串或 `{result:"..."}` 改写工具回传结果 |
| `generateTitle` 钩子 | `AICT.registerHook("generateTitle", fn)` | `hooks` + 钩子开关 | 返回字符串或 `{title:"..."}` 直接作为会话标题（无需 API Key，覆盖内置标题生成） |
| 事件钩子 | `AICT.registerHook(event, fn)` | `hooks` + 钩子开关 | 已触发事件：`onUserMessage`、`onReply`、`onSessionCreate`、`onSessionDelete`、`onContextBuild`、`onError`；也可注册自定义事件名（无内置触发）。事件只观察不阻断，按插件加载顺序串行分发，字段见 4.3 |
| HTML 面板 | `panels` + `AICT.registerPanelHandler` | `ui` + 面板开关 | 见 4.4；`ctx` 同样拥有全部宿主 API |
| 对话框 / 提问 | `ctx.ui.dialog(spec)` / `ctx.ui.ask(...)`（或宿主 API） | `ui` + 0 个额外功能开关 | 应用原生对话框（Linux 为 libadwaita `Adw.Dialog`，Android 为 Material 3）；阻塞插件调用直到用户响应或超时，见 9.6 |
| 动作按钮 | `AICT.registerAction({id,title,description,placement,run(ctx)})` | `ui` + 动作开关 | `placement:"chat"` 显示在聊天输入栏上方；其它（如 `"settings"`）显示在插件详情页“运行”按钮；`run(ctx)` 返回值以提示条展示 |
| 提供商页分类 | `AICT.registerCategory({id,title,subtitle?,description?,panel?,entries?,onEntry?})` | `ui` + 分类开关 | 在「提供商」页顶部切换条新增任意分类：`entries` 渲染条目列表（点击调用 `onEntry(entryId, ctx)`，可返回 `{message}` 或 `{panel:"面板id"}`）；填写 `panel` 时直接把该插件 HTML 面板嵌入分类页（见 9.7） |
| 主题预设 | `AICT.registerTheme({id,name,primary:"#RRGGBB",secondary?,background?})` | `ui` + 主题开关 | 插件详情页“主题预设”中一键应用主色到应用主题 |
| DEX 原生扩展（Android only） | `classes.dex` + `AictDexPlugin` | `dex` 权限 | 支持工具/提供商/钩子/协议/动作/主题/面板/全部 host.call API；Linux 分支拒绝 DEX |

### 9.5 权限与功能矩阵界面

**设置 → 插件 → 权限与功能管理**（或在插件详情点击“逐项开关权限与功能”）：

- 每个插件一张卡片：启用总开关；
- **权限**：15 个权限标签（网络、文件系统、Java 互操作、工具、提供商与协议、工作流钩子、会话读写、设置读写、搜索服务管理、界面扩展、插件私有存储、核心功能覆盖、插件管理、插件间通信、DEX 原生代码），高亮=已授予，点按切换；附“查看权限说明”和“恢复清单默认”；
- **功能开关**：按类别列出该插件注册的每个工具、工作流钩子、面板、提供商预设、自定义协议、界面动作与主题，逐项开关；
- 所有开关立即持久化到 `installed.json` 并即时影响运行中的调用；`java`/`dex` 变化会重新加载插件运行时。

### 9.6 插件对话框与阻塞式提问（4.1.0）

插件可以弹出**应用原生对话框**（Linux 为 libadwaita `Adw.Dialog`，Android 为 Material 3）并**阻塞等待用户响应**；对话框挂载在应用根节点，在任意页面都会显示。需要 `ui` 权限（`ctx.ui.*` 与宿主 API `ui.dialog` / `ui.ask` 共用；权限关闭后调用直接报错）。同一时刻只允许一个插件对话框，重复调用会返回错误。

```js
// 阻塞式提问：预设选项 + 自定义文本
var ans = ctx.ui.ask("你想把结果保存到哪里？", [
  { id: "draft", label: "存为草稿", description: "只写入当前会话草稿" },
  { id: "file", label: "导出文件" }
], { allowCustom: true, placeholder: "或者直接输入路径/说明", timeoutMs: 120000 });
// ans: { confirmed, answered, cancelled, timedOut, text, value, choice, selected, labels, customText, input }
if (ans.answered) ctx.notify("你选择了：" + ans.text);
```

```js
// 通用对话框：info / confirm / input / select / multiSelect / ask
var r = ctx.ui.dialog({
  type: "confirm",            // info | confirm | input | select | multiSelect | ask（也接受 alert/text/single/multi/question 等别名）
  title: "删除全部记录？",
  message: "该操作不可撤销。",
  confirmText: "删除", cancelText: "取消", danger: true
});
if (r.confirmed) { /* ... */ }

var q = ctx.ui.dialog({ type: "select", title: "选择语言", options: ["中文", "English"], defaultValue: "中文" });
// q.value = 选项 id（字符串选项的 id 即文本），q.labels = ["中文"]

var f = ctx.ui.dialog({ type: "input", title: "你的名字", placeholder: "请输入", multiline: false });
// f.confirmed, f.value / f.input
```

**对话框类型**

| type | 说明 | `confirmed` 时的回答 |
| --- | --- | --- |
| `info` | 标题 + 说明 + 单个确认按钮 | `value/text` 为空 |
| `confirm` | 确认/取消（`danger:true` 仅影响按钮语义提示） | `value/text` 为空 |
| `input` | 单行/多行文本输入（`defaultValue`、`placeholder`、`multiline`） | `input`；`value = input` |
| `select` | 单选列表；`options:[{id,label,description?}]` 或字符串数组；可选 `allowCustom` | `selected`(1 项)、`choice`、`labels`；`value` 为 id（自定义文本非空时 `value=customText`，`text=customText`） |
| `multiSelect` | 多选列表（Checkbox），可选 `allowCustom` | `selected`(按选项顺序)、`labels`；`text` 为标签以「、」连接，若填了自定义文本则以「；」拼接 |
| `ask` | 提问 + 预设选项 + 可选自定义文本（`allowCustom` 默认 `true`） | `text` 为最终回答：自定义文本优先，否则为所选标签；`choice` 为所选 id；`value` 同理 |

**字段说明**

- `title`（必填或默认）、`message`（`ask` 时可用 `question`）、`confirmText` / `cancelText`、`placeholder`、`defaultValue`、`multiline`、`danger`。
- `options`：最多 30 项，元素可为字符串或 `{id,label,description}`；id 重复会被忽略。
- `allowCustom`：是否显示「其他（自定义回答）」输入框；`ask` 默认 `true`，其它类型默认 `false`。`customLabel` 可改自定义输入框标题。
- `timeoutMs`：等待用户回答的超时时间，默认 `120000`，范围 `5000–300000`（5 秒–5 分钟）。超时或用户取消返回 `{confirmed:false, cancelled:true, timedOut:true/false}`；用户点确认但未作答不会发生（`select`/`multiSelect`/`ask` 在未选择且未输入时确认按钮禁用）。
- 阻塞调用期间 JS 执行超时暂停计时，用户思考时间不会导致插件工具 25 秒超时；对话框自身受 `timeoutMs` 限制。
- 也可直接调用宿主 API：`AICT.host("ui.dialog", spec)` / `AICT.host("ui.ask", {...})`（DEX 用 `host.call("ui.dialog", argsJson)`），返回同样的回答 JSON；`AICT.ui.dialog` / `AICT.ui.ask` 为 JS 快捷别名。
- 在面板 HTML 内仍通过 `AictPanel.call` 调用插件处理器，再由处理器使用 `ctx.ui.dialog/ask`（WebView 桥接线程会被阻塞直到用户回答）。
- AICT 本体 4.2.0 起还内置原生工具 `ask_user`（模型可直接调用，不依赖插件），与 `ui.ask` 共用同一套原生提问对话框；插件内也可用 `ctx.tools.call("ask_user", {question, options?})` 复用。

### 9.7 插件自定义分类：扩展「提供商」页（4.3.0）

「提供商」页顶部是 `模型 / 搜索` 切换条；插件可通过 `AICT.registerCategory` 继续追加任意分类，把「提供商」页变成可扩展的统一管理页。需要 `ui` 权限；每个分类在权限矩阵「功能开关 → 提供商页分类」中可单独关闭。

```js
AICT.registerCategory({
  id: "images",                 // 分类 id（插件内唯一）
  title: "图像服务",            // 顶部切换条上的名称
  subtitle: "可选说明",         // 分类页顶部说明（可选）
  description: "",
  // 方式一：条目列表（推荐）
  entries: [
    { id: "dalle", title: "DALL·E", subtitle: "api.openai.com", badge: "已配置", description: "OpenAI 图像生成" },
    { id: "flux",  title: "Flux",    subtitle: "自建端点",      badge: "本地" }
  ],
  onEntry: function (entryId, ctx) {
    // 点击条目时调用，可读写配置/存储、调用宿主 API、弹对话框等
    if (entryId === "dalle") {
      ctx.ui.notify("已选择 DALL·E");
      return { message: "已选择 DALL·E" };        // 作为界面提示
    }
    return { panel: "image_panel" };               // 或跳转/打开指定插件面板
  }
});

// 方式二：直接嵌入 HTML 面板（完全自定义界面）
AICT.registerCategory({
  id: "custom_panel",
  title: "自定义工具",
  panel: "main"                 // 指向 manifest.panels 中的面板 id（需在 manifest 声明该面板并授予 ui 权限）
});
```

要点：

- 条目元数据在插件 `describe` 阶段上报并持久化在 `PluginInfo.categories`；`onEntry` 在每次点击时通过 `AICT` 脚本分发调用（模式 `category`，`onInvoke("category", "分类id/条目id", payload)` 供 DEX 插件使用）。
- Android 版 `panel` 非空时分类页直接嵌入该插件的 HTML 面板（与插件详情中打开的面板共用同一套 `AictPanel` 桥与权限校验）；**Linux 版当前分类页只列出条目并调用 `onEntry`（点击「执行」），不内嵌面板**，需要面板时请在插件详情页打开；面板被权限矩阵关闭或文件缺失时显示不可用提示。
- 分类仅在插件启用、具备 `ui` 权限且分类功能开关开启时出现在「提供商」页；「模型 / 搜索」两个内置分类始终在。
- 宿主 API 中 `PluginInfo.categories` / `PluginInfo.featureEnabled("category", id)` / `PluginManager.invokeCategory(pluginId, categoryId, entryId)` 提供同样的能力；JS 侧还可用 `ctx.tools.call` 等方式在 `onEntry` 中复用全部宿主能力。

### 9.8 插件间通信（V6，6.0.0 起）

插件之间新增两类受控通信原语，统一经宿主中转（插件拿不到彼此的运行时对象或作用域），默认关闭，需清单声明 `ipc` 权限并配置白名单。

**1. 发布/订阅（异步广播）**

- 发送：`ctx.emit(event, payload)` 或 `AICT.host("ipc.emit", {event, payload})`；异步入队、不阻塞发送方，按触发顺序依次投递。
- 订阅：`AICT.on(event, function (ctx) { ... })`（自定义事件名，不能以 `on` 开头；宿主保留 `on*` 事件由宿主触发，不经过总线）。`ctx` 含只读 `event / from / payload / timestamp / _chain`。
- 订阅方须：声明 `ipc` + `hooks` 权限、`consumes.events` 包含该事件名（或 `*`）、权限矩阵中 `ipc` 与对应事件开关均开启。

**2. 点对点调用（同步请求-响应）**

- 导出：`AICT.expose(channel, function (args, ctx) { ... })`，通道名须在清单 `provides` 中列出；`ctx` 含 `from / channel / args / config / timestamp / _chain`。
- 调用：`ctx.callPlugin(pluginId, channel, args)` 或 `AICT.host("plugins.call", {pluginId, channel, args})`，返回目标通道返回值；失败抛出带原因的 Error。
- 调用方须：`ipc` 权限、`consumes.calls` 包含 `目标插件id/通道名`、`目标插件id/*` 或 `*`；目标插件须启用、已授权 `ipc`、通道已导出且通道功能开关开启。

**白名单与边界**
- 单次 `payload` / `args` / 返回值 ≤ 64 KB；事件队列上限 512 条（满则丢弃最旧并记日志）；调用链深度 ≤ 8 层，检测到环（如 `A→B→A`）直接返回错误；允许一层自调用（JS 重入使用临时作用域）。
- 失败只记日志，不打断主流程；`AICT.on` 自定义事件与宿主观察事件共用同一套按加载顺序串行分发的语义。
- 权限矩阵中新增 `ipc` 权限开关与「订阅事件（插件间通信）」「导出通道（插件间通信）」逐项开关；插件详情与安装确认框展示 `provides` / `consumes`。
- DEX 插件：`DexPluginHost` 新增默认方法 `registerIpcChannel(name)` / `registerIpcEvent(name)` / `emit(event, payloadJson)` / `callPlugin(pluginId, channel, argsJson)`，通过 `onInvoke("ipc", 通道名, payloadJson)` 接收调用。旧 DEX 插件二进制兼容。

**示例**

```js
// 插件 A：导出通道（plugin.json：permissions 含 "ipc"，provides: ["translate"]）
AICT.expose("translate", function (args, ctx) {
  return { text: String(args.text || "").toUpperCase(), from: ctx.from };
});

// 插件 B：订阅事件并调用通道（permissions 含 "ipc"、"hooks"；
// consumes: { events: ["com.example.updated"], calls: ["com.example.a/translate"] }）
AICT.on("com.example.updated", function (ctx) {
  ctx.log("收到来自 " + ctx.from + " 的更新：" + JSON.stringify(ctx.payload));
});
var res = ctx.callPlugin("com.example.a", "translate", { text: "hello" });
```

---

## 10. 已知限制

- **钩子同步串行**：同一请求上的钩子/事件按插件加载顺序逐个同步执行，没有并行、优先级或依赖调度；一个慢插件（工具/协议 25–45 秒超时）会推迟后续插件与请求。宿主调用等待（对话框等）期间不计入 JS 超时，但整体延迟仍会累积。
- **JS 作用域重建会丢顶层状态**：单插件单线程常驻作用域能跨调用保留顶层变量，但超时/异常后会重建；需要可靠持久化的状态请写入 `ctx.storage`。同一插件在宿主回调中重入自身时使用独立临时作用域，不共享顶层变量。
- **`java` 权限为全有或全无**：开启后 Rhino `ClassShutter` 与 `WrapFactory` 限制被移除，等同应用进程内任意代码执行；阻塞式 Java 调用无法被超时中断。安装确认框会显示红色高风险提示。
- **DEX 无沙箱（仅 Android）**：原生代码在应用进程内运行；超时保护只能让调用方提前返回并重置执行器，无法强制终止卡死的本地线程（daemon，不阻塞后续调用）。Linux 分支不支持 DEX 插件。
- **无插件签名/市场**：安装确认框会展示 zip 的 SHA-256 指纹供人工核对，但不做签名验证或来源背书；`minHostVersion` / `dependencies` 只做基础安装与加载校验，不会自动安装依赖或求解版本冲突。
- **自定义协议上下文**：`ctx.history` 已过统一预算/摘要/瘦身，但仍包含 `reasoning` / `processText` 等未计入内置估算的元数据；协议实现可按需忽略以控制体积。
- **观察事件不保证事务性**：`onError` / `onContextBuild` 等只读事件失败只记日志，不会回滚或重试；需要可靠投递请由插件自行落盘与去重。
- **插件间通信**：V6 已提供 `ctx.emit` / `AICT.on` 事件总线与 `AICT.expose` / `ctx.callPlugin` 点对点调用（需 `ipc` 权限与 `provides` / `consumes` 白名单），详见 V6 章节与 [插件间通信规划](PLUGIN_COMMUNICATION_PLAN.md)。
