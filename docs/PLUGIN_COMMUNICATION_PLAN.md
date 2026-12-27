# AICT 插件间通信规划

> 状态：**阶段 1–3 已实现（V6.0.0）** · 适用版本：V6.0.0 · 目标：在不破坏现有「宿主全权、单用户、同步串行」模型的前提下，为插件提供**有序事件广播**与**受控点对点调用**两类通信原语，让多个插件可以协作而不必都绕道宿主或共享 `ctx.storage` 字符串。
>
> 参照文档：[上下文管理规划](CONTEXT_MANAGEMENT_PLAN.md) · [插件开发文档](PLUGINS.md) · [路线图](ROADMAP.md)

## 1. 现状基线

V6.0.0 已在宿主 `PluginManager` 落地 `ipc.emit` 与 `plugins.call` 两类原语（见 §9.8 与下表）。以下是 V5.1.1 之前的可复用基线：

| 能力 | 现状 | 限制 |
|---|---|---|
| 宿主中转的工具调用 | `AICT.host("tools.call", {name, arguments})` 可调用另一个插件的工具 `plugin_<id>_<tool>`，JS `ctx.tools.call` 同理 | 只能调「工具」、只能拿工具返回值；不触发 `beforeTool/afterTool`；每次新建独立 `ToolRoundState`；嵌套上限 8 层；没有事件/状态推送 |
| 观察事件钩子 | 宿主 `pluginEventExecutor` 单线程有序队列派发 `onUserMessage / onReply / onSessionCreate / onSessionDelete / onContextBuild / onError`，按插件加载顺序串行调用 | 只能由**宿主**触发，插件无法 emit；返回值被忽略、无载荷通道；`AICT.on(自定义事件名)` 可以注册但宿主没有派发入口 |
| 运行时隔离 | 每个 JS 插件一个常驻 Rhino 作用域 + 独占单线程串行队列；DEX 插件独立执行器 + 超时；同插件重入自身走临时作用域 | 不同插件互不阻塞，但也没有彼此的引用；跨插件调用需要经宿主转手 |
| 权限与开关 | 15 项权限（`PLUGIN_PERMISSION_KEYS`）+ 权限矩阵可手动授予未声明权限 + 逐功能开关；`minHostVersion` / `dependencies` 校验 | 无通信专用权限，无「谁可以订阅/调用谁」的白名单 |
| 日志与诊断 | 插件 `ctx.log`、插件详情页日志、`onError` 观察钩子 | 无通信链路追踪、无投递统计 |

V6 实现说明：已新增 `ipc` 权限、`provides` / `consumes` 白名单、`AICT.expose` / `ctx.emit` / `ctx.callPlugin` + `AICT.on(自定义事件)`，宿主单线程有序事件队列派发、调用链深度 8 与环检测、64KB 载荷与 512 条队列上限、逐事件/逐通道功能开关、DEX SDK 默认方法；插件间通信仍为进程内、不同步持久化，阶段 4（生命周期/迁移钩子）保持评估中。

## 2. 目标与明确边界

### 目标

1. **发布/订阅**：一个插件广播事件，任意已订阅的插件异步收到，不阻塞发送方，顺序可预测。
2. **点对点调用**：一个插件按目标插件 id + 具名通道请求数据/能力，同步拿到结构化返回或明确错误。
3. **最小授权**：通信能力默认关闭，需清单声明 + 权限矩阵授予 + 目标插件显式导出，且可逐项开关。
4. **不影响主链路**：通信故障 fail-soft，只记日志 / 上报 `onError`，不打断模型生成与工具循环。

### 明确不做（本阶段边界）

- **不做完全对等的 P2P / 共享内存**：所有消息仍由宿主中转，插件拿不到彼此的运行时对象或作用域。
- **不做并行钩子调度**：订阅回调仍按加载顺序串行（链式改写类钩子的语义依赖顺序，并行会破坏现有契约）。
- **不做跨设备 / 跨进程 / 持久化消息队列**：进程内、单次运行有效；需要可靠落盘由插件自行写入 `ctx.storage` 或后端服务。
- **不做自动依赖安装 / 服务发现市场**：目标插件需已安装、启用、版本满足 `dependencies`。
- **不做任意代码执行通道**：点对点调用只允许调用目标**显式导出的通道**，不能借机调用对方的私有函数或 `java` 能力。

## 3. 通信模型设计

提供两类正交原语，均走宿主 `PluginManager` 中转，信封统一为 JSON。

### 3.1 发布/订阅：`ctx.emit(event, payload)` + `AICT.on(event, fn)`

- **发送**：`ctx.emit(event, payload)`，异步 fire-and-forget，返回值 `null`；`event` 为字符串（建议 `com.author.plugin/event` 命名空间以避免冲突），`payload` 为可 JSON 序列化的对象/字符串，上限 **64 KB**。
- **订阅**：`AICT.on(event, function (ctx) { ... })`（与现有 `AICT.registerHook` 同一函数，自定义事件名即订阅总线事件）；回调 `ctx` 含 `{ event, from, payload, sessionId?, timestamp }`，`from` 为发送方插件 id，**只读**。
- **投递路径**：发送方 `emit` 经宿主桥入队到 `pluginEventExecutor`（与宿主观察事件共用同一单线程有序队列），按入队顺序逐个投递给所有订阅该事件的插件；每个事件内按插件加载顺序串行调用。
- **与现有事件的关系**：宿主观察事件（`onContextBuild` 等）保持由宿主触发；插件 emit 的自定义事件与之共用队列、共用 fail-soft 语义，但通过 `from` 字段区分来源，且**不允许插件 emit 宿主保留事件名**（`on*` 前缀由宿主独占，防止伪造 `onReply` / `onError`）。
- **返回值**：忽略；订阅方抛错只记日志，不影响其它订阅方与发送方。

### 3.2 点对点调用：`ctx.callPlugin(pluginId, channel, args)`

- 目标插件在入口脚本用 `AICT.expose(channel, function (args, ctx) { ... })` 导出具名通道；通道在 `describe` 阶段登记元数据（与 `registerTool` 一致）。
- 调用方：
  ```js
  var res = ctx.callPlugin("com.example.provider", "translate", { text: "你好", to: "en" });
  // res = { ok: true, result: ... } 或失败时抛 Error（含明确原因）
  ```
  也可经宿主 API `AICT.host("plugins.call", { pluginId, channel, args })` 调用，供 DEX 插件使用。
- **语义**：同步请求-响应，等待目标返回；`ctx` 含 `{ from, channel, sessionId?, config }`（目标的 `config` 只读）。返回值为可 JSON 序列化数据，上限 **64 KB**（请求参数同限）。
- **目标校验**：目标必须已安装、启用、无加载错误、已声明 `plugins` / `ipc` 相关权限，且 `channel` 存在于其导出表；调用方 `dependencies` 若声明了该目标，版本约束同样生效。
- **与 `tools.call` 的分工**：`tools.call` 继续服务「把另一个插件的工具当模型工具调用」；`callPlugin` 服务「插件间直接交换数据/能力」，不进入模型工具列表、不触发 `beforeTool/afterTool`、不消耗工具轮次。两者的 8 层嵌套上限与循环检测共用同一套调用栈守护。

### 3.3 信封与元数据

| 字段 | 说明 |
|---|---|
| `event` / `channel` | 事件名或通道名，字符串；宿主保留 `on*` 前缀 |
| `from` / `to` | 发送方 / 目标插件 id，由宿主注入且不可伪造 |
| `payload` / `args` / `result` | JSON 值（对象/数组/字符串/数字/布尔/null），≤ 64 KB |
| `sessionId` | 若调用发生在某会话上下文内则由宿主只读附带，便于订阅方对齐会话；后台触发时可为空 |
| `timestamp` | 宿主毫秒时间戳 |

## 4. 权限、安全与防环

### 4.1 权限模型

- 在 `PLUGIN_PERMISSION_KEYS` 新增 **`ipc`**（插件间通信），纳入权限矩阵与功能开关，默认不授予；清单声明 `ipc` 时默认授予，可随时关闭。仅 `emit` 与 `on` 需要 `ipc`；`callPlugin` / `expose` 同样需要 `ipc`（或收敛到 `plugins` 权限，二选一，实现时固定）。
- 清单新增可选字段（均为白名单，缺省即保守）：
  - `provides`: 导出的通道名数组（`expose` 的通道必须在此列出，`describe` 阶段校验，未列出的通道不注册）；
  - `consumes`: `{ events: [...], calls: ["目标插件id/通道名"] }`，声明本插件打算订阅的事件与调用的目标；权限矩阵可在此基础上逐项开关，也可手动授予未声明项（沿用「显式开关优先于清单默认」的现有规则）。
- 每个订阅/通道在权限矩阵中作为独立功能项（`disabledIpcEvents` / `disabledIpcChannels`），关闭立即生效，无需重启插件。

### 4.2 防环、防重入与超时

- **调用栈守护**：宿主维护当前线程/协程的插件调用链（插件 id + 通道/事件栈），深度上限 **8**，检测到环（同一插件+通道再次出现）直接返回明确错误，避免 `A→B→A` 无限递归。
- **自调用**：插件经 `callPlugin` 调用自己时，复用 `PluginJsEngine` 既有的「重入走临时作用域」机制，避免与自身单线程队列互等；递归深度仍受 8 层上限约束。
- **避免死锁**：`emit` 入队即返回，绝不在持有 `PluginManager.lock` 时调用插件运行时（延续现有 `handleHostApi` 注释中的死锁规避）；`callPlugin` 的同步等待在宿主侧的独立执行器上完成，不占用主锁。
- **超时**：沿用现有运行时超时体系——钩子 15s、工具 25s；`callPlugin` 作为一次宿主调用计入调用方超时，等待宿主调用的计时暂停规则（`enterHost/exitHost`）同样适用；目标超时后返回失败并重置目标作用域，调用方收到明确错误而不崩溃。
- **体积与频率**：单次消息 ≤ 64 KB；emit 队列设长度上限（如 512 条），超限丢弃最旧并记日志，防止恶意刷事件拖垮主线程执行器。
- **fail-soft**：订阅回调异常、目标不存在/停用/超时、载荷非法均只影响该次投递，记录到双方插件日志并可选触发 `onError`（`stage=ipc`），不打断任何主流程。

## 5. 与现有架构的衔接

- **运行时**：JS 常驻作用域内用 `AICT.expose` 注册通道，与 `registerTool/registerHook` 同样在 `describe` 阶段落元数据；`ctx.emit` / `ctx.callPlugin` 通过 `makeCtx()` 注入；DEX 侧在 `:plugin-sdk` 的 `DexPluginHost` 增加 `expose` / `emit` / `callPlugin` 默认方法，保持二进制兼容。
- **插件管理器**：`handleHostApi` 增加 `ipc.emit`、`plugins.call`、`plugins.list` 扩展返回导出通道；`dispatchObserveHooks` 的输入源扩展为「宿主事件 + 插件 emit 事件」，仍由 `pluginEventExecutor` 统一有序派发。
- **事件/钩子文档**：`docs/PLUGINS.md` 与 `app/src/main/assets/plugin-docs.md` 同步新增 §「插件间通信」与权限表 `ipc` 行，明确 `AICT.on(自定义事件)` 与总线事件的关系。
- **UI**：插件详情页增加「导出通道 / 订阅事件 / 通信日志」只读展示；权限矩阵增加 `ipc` 开关。

## 6. 分阶段实施路线

### 阶段 1：事件总线（emit / on）

- `PluginManifest` 增 `ipc` 权限与 `consumes.events`；`PluginManager` 增 `ipc.emit` 宿主方法与队列接入；`AICT.on` 注册自定义事件、保留 `on*` 前缀；`ctx.emit` 注入 JS/DEX API。
- 体积上限、队列上限、fail-soft、日志与 `onError(stage=ipc)`。
- 验收：两个插件经 emit/on 有序传递 100 条消息不丢序、不丢消息；任一订阅方抛错不影响其它订阅方与发送方。

### 阶段 2：点对点调用（expose / callPlugin）

- `PluginManifest` 增 `provides` 与 `consumes.calls`；`describe` 阶段登记导出通道；`AICT.expose`、`ctx.callPlugin`、`AICT.host("plugins.call")`；`:plugin-sdk` 兼容方法。
- 调用链守护（深度 8 + 环检测 + 自调用临时作用域）、超时与作用域重置、返回信封。
- 验收：跨插件同步调用返回结构化结果；`A→B→A` 与自调用不死锁、按上限报错；目标停用/超时/通道不存在均返回明确错误。

### 阶段 3：权限矩阵、白名单与可观测性

- 权限矩阵 `ipc` 开关与逐事件/逐通道开关；UI 展示导出通道、订阅关系与通信日志；`onError` 覆盖通信失败。
- 验收：关闭 `ipc` 或单个开关后对应通信立即拒绝；重启后配置保留；文档与宿主 API 同步。

### 阶段 4（评估中）：版本迁移与生命周期钩子

- 插件升级/卸载时的 `onPluginInstalled` / `onPluginUninstalled` 观察事件，便于依赖方清理缓存。
- 仅在阶段 1–3 稳定、确有真实插件提出需求后实施；不做持久化事件总线或跨进程广播。

## 7. 测试计划

1. **事件总线单测**：emit/on 投递顺序、多个订阅方按加载顺序串行、载荷 JSON 往返与 64 KB 上限、`on*` 保留名拒绝、队列溢出丢弃。
2. **点对点单测**：expose 通道登记与 `provides` 校验、命中/未命中/目标停用/超时、结构化返回与错误信封。
3. **并发与防环**：`A→B→A` 环检测、超过 8 层深度拒绝、同插件自调用走临时作用域不死锁、并发 emit 有序、持有主锁期间不调用运行时。
4. **权限与安全**：`ipc` 权限关闭、单事件/单通道关闭、未声明权限手动授予、目标版本校验、伪造 `from`/`to` 被宿主覆盖。
5. **fail-soft**：订阅方抛错、目标作用域超时重建、失败写日志且不中断主流程、可选的 `onError(stage=ipc)`。
6. **端到端冒烟**：安装两个测试插件（生产者 + 消费者），验证 emit 广播触发对方写 `ctx.storage`、callPlugin 取回数据、权限矩阵关闭后失效、卸载后清理。

## 8. 验收指标

- 两个及以上插件可协作完成单个任务，无需经 `tools.call` 伪装的模型工具往返，也无需共享 `ctx.storage` 的约定键。
- 事件投递严格有序、无丢失（队列未溢出时）；订阅方异常不影响发送方与其它订阅方。
- 任意循环调用（含自调用、互调）在 8 层上限内终止，不出现死锁或 ANR，超时后运行时可恢复。
- 关闭 `ipc` 权限或单个开关后，通信立即被拒绝并返回可读原因；所有通信行为在插件日志与详情页可查。
- 文档（含应用内置副本 `linux/app-gtk/src/main/resources/plugin-docs.md`）与实现一致，新增 API 全部纳入单元测试。
