# AICT 技术参考

> 面向开发者、插件作者以及想了解实现细节的用户。**第一次了解或安装 AICT，请先看 [主 README](../README.md)。**
>
> 相关文档：[开发与测试](DEVELOPMENT.md) · [插件开发](PLUGINS.md) · [上下文管理规划](CONTEXT_MANAGEMENT_PLAN.md) · [常见问题](FAQ.md) · [更新记录](../CHANGELOG.md) · [路线图](ROADMAP.md)
>
> 适用版本：V6.0.0

Android 原生 AI 对话终端：**直接接入你自己的 API**，支持多个提供商、三种协议、任意模型与任意参数；流式文本输出（含思考过程）、Markdown / 表格 / **LaTeX 公式（KaTeX 字体与度量）**、多模态输入，以及模型可调用的 **websearch / draw-svg / draw-chart / draw-flow / view-assets / run_js / ask_user / recall_context** 与 **draft / read_draft / edit_draft / add_assets / reply** 草稿工作流工具。

- 技术栈：Kotlin 2.5.0 · Jetpack Compose（BOM 2026.12.00）· Material 3 · OkHttp 5.5.1 · kotlinx.serialization 1.13.0
- 包名 / 应用 ID：`com.aichat.terminal` · 版本 **6.0.0** · minSdk 26（Android 8.0+）· targetSdk 36 · compileSdk 37.2
- 协议：Apache License 2.0（见 `LICENSE`）

---

## 功能

### 提供商与协议
- **OpenAI Chat Completions**、**OpenAI Responses**、**Anthropic Messages** 三种原生协议（请求构建 + SSE 流解析 + 工具调用）
- 预置：
  - **Agnes CN（中国站）**：`https://api.agnes-ai.cn/v1`，`agnes-3.0-flash`（图片 + 视频画面 + 思考，512K）、`agnes-2.5-pro`（1M）、`agnes-2.5-flash`
  - **DeepSeek**：`https://api.deepseek.com/v1`，`deepseek-flash`（V4.1 Flash，1M / 384K，思考 + 图片理解）、`deepseek-v4-pro`（V4 Pro，1M / 384K，思考，不支持图片）。旧别名 `deepseek-chat` / `deepseek-reasoner` 已停用，旧配置会自动迁移并保留参数
- 添加模板：OpenAI Chat 兼容、OpenAI Responses、Anthropic Messages、OpenRouter、Ollama 等
- 每个提供商可配置名称、协议、Base URL、API Key、自定义请求头（JSON）、启用开关、模型列表、测试连接、从 `/models` 拉取模型

### 模型与任意参数
- 模型能力可手动覆盖：图片 / PDF / 音频 / 视频（`video_url`）/ 推理；上下文窗口、最大输出
- 每个模型一份**参数 JSON**，支持表单 + 原始 JSON 双模式：
  - 表单：`temperature`、`top_p`、`max_tokens` / `max_output_tokens`、`top_k`、`presence_penalty`、`frequency_penalty`、`seed`、`stop` / `stop_sequences`、`reasoning_effort`、`reasoning.effort`、`reasoning.summary`、`thinking.budget_tokens`
  - JSON：任意字段原样合并进请求体；`model` / `messages` / `input` / `stream` / `instructions` / `system` / `tools` 受保护
- Chat 协议自动附加 `stream_options.include_usage`，服务返回 400 时自动去掉重试

### 多模态输入（依据模型能力自动开放菜单项）

| 输入 | Chat Completions | Responses | Anthropic Messages |
|---|---|---|---|
| 图片（相册 / 拍照 / 粘贴剪贴板） | `image_url` data URL | `input_image` | `image` block |
| PDF 文档 | `file`（`file_data`） | `input_file` | `document` block |
| 音频 WAV / MP3（文件 / 录音） | `input_audio` | `input_audio` | 不支持 |
| 视频 MP4（≤30MB） | `video_url` | 不支持 | 不支持 |
| 文本文件（txt / md / json…） | 以内联 `<file>` 文本附加 | | |

- 图片自动压缩（最长边 2048、JPEG 88、EXIF 校正、透明底铺白）；录音为 16kHz 单声道 WAV
- 不支持的附件类型菜单置灰并说明原因，发送前再次校验

### 对话与 Markdown / 公式渲染
- 流式输出、停止生成、重新生成、复制、Markdown 渲染：
  - 标题、粗斜体、删除线、链接、行内代码、代码块（横向滚动 + 复制按钮）、分割线、列表（含任务列表）
  - **引用块**内部递归解析（支持列表、公式、表格等）
  - **GFM 表格**：表头背景、单元格边框、对齐方式、列宽自适应（超宽横向滚动）、单元格内支持行内 Markdown 与公式
  - **LaTeX 公式**：行内 `$...$`、`$$...$$`、`\(...\)`，块级 `$$...$$`、`\[...\]`；使用 `io.github.huarangmeng:latex-renderer`（内置 KaTeX 字体与度量）原生 Compose 绘制，支持 `\frac`、`\sqrt`、`\sum`、`\int`、矩阵、`aligned`、`cases` 等；过宽块级公式可横向滚动，渲染失败时回退显示源码
- **思考过程**：流式时展开，结束后自动折叠，可点击切换
- Token 统计：每次完整问答（包含全部工具循环）只在末尾显示一次合计 `↑ 输入 · ↓ 输出 · 思考 · 缓存命中 · 共 N tokens`；会话与设置页累计统计
- **整轮合并展示**：同一用户消息后的所有工具循环合并为一条助手消息，只显示一个头像；整轮结束后统一显示一次 token 合计、复制、重新生成与模型名
- **工作过程整体折叠**：搜索、思考、过程文字与全部工具卡片收进一个「工作过程」总卡片——执行中自动展开，提交答复（`reply` / 停止 / 出错）后自动折叠，并在标题显示总用时与步数；展开后内部各卡片仍各自默认折叠
- **按执行顺序展示**：工作过程内部按 搜索卡片 → 思考过程 → 过程文字 → 工具卡片（按调用顺序）排列 → 最终答复正文始终显示在总卡片下方
- 多会话管理、重命名、清空、删除、**搜索对话**（顶栏放大镜：按标题与消息全文检索，不区分大小写，显示命中片段与条数，点击直达会话）；全局 + 会话级系统提示词
- **AI 生成会话标题**：全局设置「对话」中可开关「要求 AI 生成会话标题」，开启后首次提问结束自动生成简短标题；重命名会话对话框内也可手动点击「AI 生成」
- 导出 / 导入 JSON（含思考过程、Token、附件、搜索来源、工具调用记录与生成的图表资产）
- 错误处理：HTTP 错误、网络错误、协议不支持等显示在消息气泡并可重试
- **长按用户消息 → 编辑并创建分支**：弹出底部编辑面板，确认后新建「分支 · …」会话，复制该消息之前的全部历史与系统提示词，用修改后的消息重新提问；原会话不变
- **长按回复消息 → 选择 / 全选复制**：回复正文处于可选中状态（系统选择手柄 / 工具栏），下方也有一键复制按钮

### 联网搜索（作为工具，不再强制）
- **搜索模式、工具开关与调用方式按会话独立设置**：输入栏上方有 `搜索：禁止 / 按需 / 强制`、`工具：全部 / n/7 / 关闭` 与 `调用：两者 / 仅 JS / 仅一般` 三个下拉框（工具下拉框内复选 `run_js` / `ask_user` / `recall_context` / `draw-svg` / `draw-chart` / `draw-flow` / `view-assets`），仅作用于当前会话
- **搜索模式**选择框可切换：
  - **禁止**：不提供 `websearch` 工具，也不自动搜索
  - **按需（默认）**：把 `websearch` 作为工具提供给模型，模型在需要最新信息时自行调用（工具调用循环自动执行并回传结果）
  - **强制**：每次提问先按最新用户消息搜索，把结果注入 system prompt 再让模型回答
- **聊天页不再切换搜索服务**；搜索服务与模型统一在「提供商」页管理：顶部 `模型 / 搜索` 切换，搜索页可自行添加（DeepSeek 兼容 / Tavily 兼容）与删除搜索服务
- 搜索服务（预置 DeepSeek 搜索 / Tavily）：
  - **DeepSeek 搜索**：`POST https://api.deepseek.com/v1/tools/search`（Bearer；默认 5 条、`need_content=true`）；Key 留空时自动复用 DeepSeek 提供商 Key
  - **Tavily**：`POST https://api.tavily.com/search`（Bearer；默认 5 条、`basic` 深度）
  - 可改名称、端点 URL、API Key（Keystore 独立加密）、返回条数（1–20）、额外请求参数 JSON；带「测试搜索」
- 搜索结果显示为可折叠来源卡片（标题 / 站点 / 日期 / 摘要，点击用浏览器打开）

### 工具调用（Function Calling / Tool Use）
三种协议均支持工具调用（Chat：`tools` + `tool_calls` + `role=tool`；Responses：`function_call` / `function_call_output`；Anthropic：`tool_use` / `tool_result`），并带多轮自动循环（可随时停止；默认每次提问最多 20 轮，可在「设置 → 工具调用」中调整为 1–100 轮；达到上限会停止并在消息中提示）。

| 工具 | 说明 |
|---|---|
| `websearch` | 联网搜索（受搜索模式与 Key 配置控制） |
| `draw-svg` | 模型传入完整 SVG 源码，应用解析校验、用 AndroidSVG 离屏渲染并展示为图片卡片（点击可全屏查看） |
| `draw-chart` | 结构化数据绘制 `bar` / `line` / `area` / `pie` / `doughnut` 图表（自动生成 SVG：坐标轴、网格、图例、数值刻度、中文字体） |
| `draw-flow` | 节点 + 连线自动分层布局绘制流程图 / 框图 / 架构图（TD / LR，支持 box / round / diamond / circle / start / end 与连线标签） |
| `view-assets` | 将已生成的图片渲染为 PNG，作为视觉输入回传给**支持视觉的模型**，用于检查排版与改进；非视觉模型不会获得该工具 |
| `run_js` | 内置 Rhino JavaScript 引擎（解释模式）充当计算器：让模型执行 JS 做复杂数值计算、统计、验证；用 `print()` / `console.log()` 输出或返回最后一个表达式；支持 `Math` / `JSON` / `BigInt` / `Date`；单次 10 秒超时、输出上限 8000 字符，不能访问网络、文件或 Java 类 |
| `ask_user` | 弹出原生提问对话框并阻塞等待用户回答（预设选项 + 自定义文本）；返回 JSON（answered / answer / choice / selected / cancelled / timedOut）；等待期间的用时不计入工作过程 |
| `recall_context` | 从当前会话的本地历史原文按关键词检索片段（覆盖已被摘要压缩的更早对话、助手过程文字与工具结果），只返回匹配片段而不把旧历史放回上下文；参数 `query`、`limit`（1–10）；默认开启，可在会话「工具」下拉单独关闭，也可在 `run_js` 内用 `aict.recallContext({query, limit?})` 调用 |
| `draft` | 打草稿：写入完整 Markdown 草稿；草稿已存在时再次调用直接覆盖 |
| `read_draft` | 读取当前草稿全文 |
| `edit_draft` | 修改草稿（仅草稿存在时可用）：按 `old_string` / `new_string` 精确匹配替换，默认要求唯一匹配，可设 `replace_all` |
| `add_assets` | 把素材按编号与上下文（`above` 上文 / `below` 下文，至少一个）插入草稿指定位置 |
| `reply` | 把当前草稿直接作为正式答复发布，调用后本轮工具循环立即结束 |

- **run_js 内置 SDK**：脚本中可用的全局对象 `aict` 把现有工具封装成同步方法，参数与直接调用对应工具相同、返回值就是该工具的结果文本（失败抛 `Error`）：`aict.drawSvg({svg, title?, description?})`、`aict.drawChart({chart_type, labels, series, ...})`、`aict.drawFlow({nodes, edges, ...})`、`aict.draft({content})`、`aict.readDraft()`、`aict.editDraft({old_string, new_string, replace_all?})`、`aict.addAssets({asset_id, above?, below?})`、`aict.reply()`、`aict.askUser({question, options?, allowCustom?, timeoutSeconds?, title?, placeholder?})`、`aict.recallContext({query, limit?})`（兼容 snake_case 别名）；`websearch` 与 `view-assets` 不能在 `run_js` 内调用。`aict.askUser` 会阻塞弹出原生提问对话框并返回 JSON 文本（`JSON.parse` 后按 `answered / answer / choice / selected` 在同一个脚本里分支处理，省去往返 Token；等待用户回答期间不计入 10 秒超时）。SDK 调用与直接调用共用同一套工具实现和素材编号规则（同一轮内多个素材按生成顺序递增），例如在 JS 里算出函数坐标后直接拼进 SVG 并调用 `aict.drawSvg`；SDK 生成的素材同样会出现在消息工具卡片中、可用于 `add_assets` / `view-assets`
- 每个会话在输入栏的「工具」下拉框中复选启用 `run_js` / `ask_user` / `recall_context` / `draw-svg` / `draw-chart` / `draw-flow` / `view-assets`（不开启的工具不会发送给模型）；草稿工作流由系统提示词对话框中的「要求遵从 draft 模式」复选框控制（默认勾选：附带 5 个草稿工作流工具并注入强引导；取消勾选则不下发、普通文字直接作为最终答复）。工具全关且搜索禁止时同样退回普通对话
- **工具调用方式（会话级）**：输入栏 `调用` 下拉框可切换三种模式——
  - **两者皆允许（默认）**：工具既可被直接调用，也可在 `run_js` 内通过 `aict` SDK 调用
  - **仅 JS 调用**：只下发 `run_js` 一个工具；`websearch` / `view-assets` 不可用（无 SDK 等价物），绘图、草稿工作流与提问（`aict.askUser`）只能经 `aict` 调用；提示词会强制「一次或多次 run_js 内通过 aict.draft → aict.reply 发布」
  - **仅一般调用**：常规工具照常下发，`run_js` 仅作计算器，不安装 `aict` SDK
  - SDK 可调用的工具随本会话的工具开关收缩（关闭 `draw-svg` 后 `aict.drawSvg` 也会报「未启用」）；切换方式随会话保存并支持导出 / 导入、分支继承
- **最大工具调用轮次**：全局设置「工具调用」中可调整（1–100，默认 20），达到上限后停止当前轮的工具循环并提示调整位置；输入栏「工具」下拉框底部也会显示当前上限
- **素材编号**：`前缀_轮数_本轮第几个`，如 `svg_001_01`、`chart_002_01`、`flow_004_03`；轮数在整个会话内累计（每条助手消息对应一次模型调用），本轮序号从 `01` 起按成功生成的素材递增
- **草稿工作流**：系统提示要求「先做素材 → `draft` 打草稿 → `add_assets` 插入素材 → 需要时 `read_draft` / `edit_draft` → `reply` 发布」；`reply` 之前的普通输出只作为折叠的「过程文字」，未调用 `reply` 结束本轮会直接报错
- **默认折叠**：工作过程总卡片在完成后默认折叠（执行中自动展开，定稿自动收起，显示用时与步数）；所有工具卡片（绘图、查看图片、草稿、读/改草稿、加入素材、给出答复）与过程文字卡片默认折叠，点击展开；展开绘图卡片时才渲染图片
- 最终答复中的素材按插入位置渲染为图片块（点击可全屏），素材编号显示在图片下方
- 工具执行记录随消息持久化：来源卡片、图表 / 流程图 / SVG 预览卡片、view-assets 缩略图、草稿工作流记录；导出 / 导入会一并保留
- `view-assets` 图像回传：Chat / Responses 在工具结果后追加一条图片 user 消息；Anthropic 直接放入 `tool_result` 的 content 数组

### 插件系统（V3.1 起，V4 完善）
- **设置 → 插件管理**：从文件选择 `.zip` 插件包导入；安装前弹出确认对话框，展示 zip 的 **SHA-256 指纹**、清单声明的最小宿主版本 / 依赖 / 权限 / 网络白名单 / 配置项 / 面板与运行方式；声明 `java` 互操作或提供 DEX 原生代码时显示单独的红色高风险提示；支持启用/停用、插件详情、配置表单、日志、HTML 面板与卸载
- **插件包格式**：`plugin.json`（schemaVersion / id / name / version / author / description / minHostVersion / dependencies / runtime / entry / permissions / networkDomains / settings / panels）+ JS 入口（`main.js`）或 `classes.dex` + 可选 HTML 面板与本地资源；支持单层顶层文件夹自动剥离
  - 安全与兼容限制：zip ≤ 25 MB、解压 ≤ 40 MB、单文件 ≤ 16 MB、≤ 400 条目；拒绝 `..` / 绝对路径 / 盘符逃逸；校验 id、入口文件、面板文件、DEX 类名；`minHostVersion` 高于当前宿主版本时拒绝安装/加载报错；`dependencies`（`插件id` 或 `插件id>=1.2.0`）要求依赖已安装、启用且满足版本，存在依赖者时禁止卸载被依赖插件
- **JS 运行时（V5.1）**：每个插件一个常驻 Rhino 作用域 + 独占单线程队列——入口脚本只在首次初始化（describe）执行一次，顶层变量/函数跨调用保持；同一插件的工具/钩子/事件/面板/协议调用串行执行，不同插件互不阻塞；超时（工具 25s / 钩子 15s / 面板 25s / 协议 45s / 动作与分类 60s；等待宿主对话框期间暂停）后重建作用域；可重入调用使用独立临时作用域
- **JS 插件（推荐，Rhino 沙箱）**：通过全局 `AICT` 注册——
  - **工具**：`AICT.registerTool({id, title, description, parameters, run(args, ctx)})`，暴露给模型的工具名为 `plugin_<插件id>_<工具id>`；插件工具在非「仅 JS」模式直接下发，在所有允许 JS 的模式下可在 `run_js` 内用 `aict.call(工具名, 参数)` 调用；工具结果同样经过 `afterTool` 钩子再回传模型
  - **提供商预设**：`AICT.registerProvider({id, name, protocol, baseUrl, headers?, models})`，自动出现在「提供商」页（id 为 `plugin_<插件id>_<预设id>`，`pluginId` 标明来源），可正常配置 API Key、编辑模型
  - **工作流钩子**：`beforeRequest`（返回字符串或 `{systemPromptAppend}` 追加系统提示词，`{systemPrompt}` 完全替换，`{params}` 合并本次模型参数）、`beforeTool`（改写参数或 `skip:true` 替换内置工具结果）、`afterTool`（工具结果回传前改写；`reply` 除外）、`generateTitle`（无需 API Key 接管标题）
  - **观察钩子（V5.1）**：`onContextBuild`（每次请求上下文规划后只读收到预算、分区 token、瘦身/裁剪/摘要与拦截状态）与 `onError`（模型失败 / 工具失败 / 上下文拦截 / 协议 / draft / 轮次 / 生成异常，带 `stage` 与消息）；另有 `onUserMessage / onReply / onSessionCreate / onSessionDelete`。事件按插件加载顺序串行分发，失败只记日志
  - **声明式配置**：`settings` 支持 `text / textarea / password / switch / number / select`，应用原生渲染表单；插件通过 `ctx.config` 获取（switch→布尔、number→数字）
  - **宿主能力**：`ctx.http` 同步 HTTP（仅限 `networkDomains` 精确域名或 `*.domain` 白名单；返回 `{ok,status,body,headers}` / `{ok:false,error}`）、`ctx.storage` 插件私有键值存储、`ctx.log`、`ctx.notify`
  - **HTML 面板**：面板 HTML 在应用内 WebView 打开，通过 `window.AictPanel`（getConfig / storage / call / log / notify）与插件交互；WebView 禁止直接联网与外跳，网络必须经 `AictPanel.call → 插件处理器 → ctx.http` 白名单
- **DEX 插件（实验，高风险）**：`DexClassLoader` 加载 `classes.dex`，入口类实现 `:plugin-sdk` 模块的 `AictDexPlugin`（`onRegister(DexPluginHost)` + `onInvoke(type, id, payloadJson)` + `onUnload`），可注册工具 / 提供商 / 钩子并使用配置、存储、HTTP 白名单与日志；在应用进程内运行、无沙箱隔离，调用在插件专属单线程执行器上串行执行并带超时（工具 30s / 钩子 15s / 面板 25s / 协议 45s / 动作与分类 60s），超时后返回失败并重置插件实例与执行器；只应安装可信来源
- **V4 全权限与全组件开放**：
  - **权限矩阵**：设置 → 插件 → 权限与功能管理（一个界面按插件逐项开关）——15 个权限（network / filesystem / java / tools / providers / hooks / sessions / settings / search / ui / storage / core / plugins / dex）+ 每个工具 / 钩子 / 面板 / 提供商预设 / 自定义协议 / 界面动作 / 主题预设的独立开关；关闭立即生效，可恢复清单默认；显式开关优先于清单默认，未声明的权限也可手动授予
  - **JS Java 互操作**：清单声明 `"*"` 或 `java` 且权限开启后，移除 Rhino ClassShutter/WrapFactory 限制，脚本可直接使用 `java.*`、`Packages`，并注入 `__aict_android_context` / `__aict_app` / `__aict_plugin_manager`；关闭即回到沙箱
  - **宿主 API**：`AICT.host(method, args)`（DEX 为 `host.call(method, argsJson)`）统一提供 `app.info`、`settings.get/update`、`providers.*`（含 API Key）、`search.*`、`sessions.*`（读/建/改/删完整会话）、`tools.list/call`（调用任意内置与插件工具）、`files.*`（文本/Base64 读写、追加、列表、stat、删除、mkdirs，相对路径落在插件私有目录）、`ui.notify/setThemeColor`、`plugins.list/install`（列出插件、请求安装新插件并弹出确认框）；JS `ctx` 同时暴露这些命名空间
  - **网络/文件全面开放**：授予 network 且 `networkDomains` 为空或 `*` 时无域名限制；`filesystem` 权限可读写绝对路径；关闭权限即拒绝
  - **自定义协议适配器**：`AICT.registerProtocol({id,name,buildRequest,onEvent,onResponse})` + 提供商 `protocol:"plugin:<id>"`，宿主负责 OkHttp 发包与 SSE 逐行回调，插件解析任意厂商协议为 text / reasoning / usage / toolCalls / done / error 事件；支持跨事件 state 与工具调用
  - **钩子/核心覆盖**：`beforeRequest` 支持追加或完全替换系统提示词并合并模型 `params`；新增 `beforeTool`（改写参数或 `skip:true` 直接替换结果，可拦截/替换任意内置工具）、`generateTitle`（无需 API Key 接管标题生成）；事件钩子 `onUserMessage` / `onReply` / `onSessionCreate` / `onSessionDelete`
  - **界面扩展**：`AICT.registerAction`（`chat` 动作显示在聊天输入栏上方，`settings` 动作显示在插件详情并可运行）、`AICT.registerTheme`（插件详情一键应用主色）、HTML 面板保持并可使用全部宿主 API
  - **DEX 完善**：`plugin-sdk` 新增默认方法 `host.call(method,args)`、`registerProtocol/registerAction/registerTheme`（旧 DEX 插件二进制兼容）；DEX 示例更新为工具 + 钩子 + 动作（调用 host.call(app.info)）+ 主题
- **插件开发文档**：内置在「设置 → 插件管理 → 开发文档」（即仓库 [`docs/PLUGINS.md`](PLUGINS.md)），包含清单字段、JS/DEX API、钩子与面板协议、DEX 编译打包步骤、示例与排错；`plugin-sdk` 模块可单独构建 `plugin-sdk/build/libs/plugin-sdk.jar`

### 上下文管理（V5）
- **按请求现拼 + 本地预算**：每次请求前估算 system / 工具定义 / 摘要 / 历史各分区 token（中文约 1 token/字、英文约 0.3/字符，整体 ×1.15，图片/音频/视频按档位），可用输入预算 = 模型上下文窗口 − 预留输出（`maxOutput`，至少 1024）− 安全余量（8% 或 2048 取大）；`contextWindow` 缺省按 32K，可在模型编辑中覆盖
- **分层整理（只影响请求副本，绝不改写本地原文）**：
  1. 摘要覆盖：已压缩的更早消息不再发送，摘要作为「此前对话纪要」追加进 system；
  2. 始终完整保留最近 N 轮（默认 6，可配 2–12；含当前轮）；
  3. 超过软阈值（默认 75%）→ 无损瘦身：最近 2 轮之外的历史图片/PDF/音频/视频/文本附件降级为占位文本（保留引用 id）、`view-assets` 渲染 PNG 移除并留占位标记、超出最近 N 轮的历史工具结果截断为头 70% + 尾 20%（默认 2000 字符）；最近 2 轮图像完整保留；
  4. 超过硬阈值（默认 90%）→ 自动调用摘要模型滚动压缩更早轮次（默认跟随当前模型，可在独立设置页跨提供商指定摘要模型；按摘要模型窗口限制输入长度；指定的提供商未配置 Key 或模型失效时回退当前模型；失败自动降级），仍需压缩则从最旧轮次整轮裁剪（保留至少当前轮），最后兜底强制截断当前轮工具结果；
  5. 若系统提示词 + 工具定义或当前消息本身超过可用输入预算 → 拦截请求并在消息中给出可操作提示（精简提示词/关闭工具/缩短内容/换更大窗口模型），不再发出注定 400 的请求
- **轮次/配对安全**：按用户消息切分轮次、只在轮边界裁剪与摘要，不拆开工具调用与结果；`draft` 重试的临时校验消息与强制搜索注入不落盘、不参与摘要
- **诊断与控制**：对话页菜单「上下文与压缩」打开面板：预算条与分区 token（系统/工具/摘要/历史）、模型窗口、软/硬阈值、上次实际输入（API usage 校准）、上次瘦身/裁剪/摘要失败提示；查看/编辑/清空摘要；「立即压缩上下文」（保留最近 N 轮，压缩更早且未摘要的消息）
- **设置 → 上下文 → 上下文与压缩**（独立设置页）：当前模型预算概览（窗口/预留输出/安全余量/可用输入/软硬阈值 token）；压缩策略（自动压缩开关、保留最近轮数 2–12 滑块、软阈值 30–95% 与硬阈值 35–99% 滑块并保证硬 > 软）；摘要模型选择器（列出所有提供商的模型，支持搜索、跨提供商选择、显示窗口与预算、未配置 Key 提示；留空跟随当前模型，旧配置仅模型 id 仍按当前提供商解析）；预算规则说明与「恢复默认设置」
- **持久化与导出**：`ChatSession.contextSummary`（覆盖到消息 id / 条数、纪要文本、token、模型、时间）与 `contextMeta`（最近估算/真实输入 token、压缩次数、被裁剪消息 id）；导出格式升级 version 2 并完整往返，旧版本导出/会话兼容（无摘要 = 完整历史）
- **检索式回看（V5.1）**：`recall_context(query, limit?)` 从本地历史原文按关键词检索并返回片段（不把旧历史放回窗口），默认开启、可在会话工具下拉关闭，也可在 `run_js` 内用 `aict.recallContext` 调用
- **插件观察与协议统一（V5.1）**：`onContextBuild` 只读钩子在每次请求规划后收到分区用量、预算、瘦身/裁剪/摘要/拦截状态；自定义协议先经宿主统一预算、摘要、瘦身再把历史交给插件

### 界面
- **Material You**：动态取色（Android 12+）、亮 / 暗 / 跟随系统；行高针对中文阅读放宽
- **自定义主题色**：「设置 → 外观」开启后可选择预设色板或输入 `#RRGGBB`，根据所选主色派生整套 Material 3 配色（主色 / 容器 / 次级 / 第三色）
- 已移除旧「终端 CRT」主题
- 中文界面，边到边显示，底部导航：对话 / 提供商 / 设置
- 「设置 → 关于」只保留一张入口卡片，点击进入关于子页面查看协议、工具、存储与隐私说明
- 自适应图标（`>_` 终端提示符）

### 隐私与存储
- 数据保存在应用私有目录：会话、配置、附件
- **API Key 使用 Android Keystore 的 AES-256-GCM 主密钥加密**后存储；`allowBackup=false`
- 无遥测、无云同步，请求直接从本机发往你配置的 API 地址
- 允许明文 HTTP（`usesCleartextTraffic=true`），方便 Ollama / 内网服务；公网请使用 HTTPS


---

## 快速上手

1. 安装 APK，打开应用。
2. 点击「新对话」→「去配置」，或切到「提供商」点击预置 **Agnes CN / DeepSeek** 填入 API Key 并保存。
3. 会话页顶部模型名可切换模型；右上角图标调整模型参数。
4. 输入框左侧 `+` 添加附件；上方 `搜索：禁止 / 按需 / 强制` 切换本会话搜索模式，`工具` 下拉框复选本会话启用的工具（含 `run_js` 计算器与 `recall_context` 历史回看），`调用：两者 / 仅 JS / 仅一般` 选择工具调用方式。
5. 「设置」：
   - 外观：主题模式、动态取色、自定义主题色
   - 对话：全局系统提示词、要求 AI 生成会话标题
   - 工具调用：最大工具调用轮次（1–100，默认 20）、draft 模式未回复重试次数（0–10，默认 3）
   - 上下文：进入「上下文与压缩」独立设置页——当前模型预算、自动压缩、保留最近轮数、软/硬阈值、摘要模型选择（对话页菜单「上下文与压缩」可查看用量与手动压缩）
   - 联网搜索：在「提供商 → 搜索」管理、添加搜索服务与 API Key（搜索模式在各会话输入栏）
   - 关于：点击进入子页面查看说明



---

## 已知限制与说明

- **视频**：仅 OpenAI Chat Completions 协议、且模型开启「视频输入」时可用，仅 MP4 ≤ 30MB。
- **音频**：仅 WAV / MP3；Anthropic 协议不支持音频 / 视频。
- **PDF**：仅当模型开启「PDF 文档」能力时发送；Agnes 2.5 / 3.0 默认关闭（可手动打开尝试）。
- **Agnes 图像**：应用发送 base64 data URL；若某网关不接受，可在模型设置中关闭「图片输入」。
- 一个提供商条目同一时间使用一种协议。
- 工具调用依赖模型本身支持 Function Calling / Tool Use；不支持的工具调用协议兼容网关可能返回错误。`view-assets` 只在当前模型开启「图片输入」时提供。
- `run_js` 是精简沙箱（Rhino 解释模式 + ES6）：无网络、文件、Java 访问，无定时器/事件循环；单次最长 10 秒（等待 `aict.askUser` 用户回答期间不计时）、输出上限 8000 字符。`aict` SDK 覆盖绘图、草稿工作流与提问工具，`websearch` 与 `view-assets` 需直接调用（前者为异步网络请求，后者的图片反馈无法在 JS 内被模型查看）——因此「仅 JS 调用」模式下这两项不可用。
- 工具调用轮次上限在「设置 → 工具调用」中调整（1–100，默认 20）；上限作用范围是单次提问内的工具循环。
- `draw-chart` / `draw-flow` 由应用生成 SVG（固定浅色画布），模型自定义 `draw-svg` 的背景由模型自行决定；建议在 SVG 中写明背景。
- 联网搜索按需模式由模型决定是否搜索；强制模式使用最新用户消息（最多 380 字符）作为检索词。
- 「分支」是独立的新会话，不会改动原会话。
- 回复文本选择使用 Compose `SelectionContainer`，工具栏文案跟随系统语言。
- 会话列表 token 统计只统计接口返回 usage 的回复。
- 插件声明 `"*"` 或开启 `java` 权限时，JS 拥有与应用同等的 Java/Android 能力（可读写应用私有数据、任意文件、网络与 UI），等同任意代码执行；只安装可信插件。其他权限/功能开关是明确的授权边界，关闭后相关宿主能力会立即拒绝。
- 插件提供商预设除内置三种协议外，可用 `plugin:<协议id>` 使用插件自定义协议适配器。JS 插件使用常驻作用域：顶层变量跨调用保留，但超时/异常后会重建作用域丢失顶层状态，需要可靠持久化请用 `ctx.storage` / `state` / 外部服务；同一插件的调用按单线程串行执行。DEX 插件不支持 `.so` 原生库与 Android 资源系统，在应用进程内运行无沙箱隔离，仅有超时保护（卡死的本地线程无法强制终止）。
- 插件钩子与观察事件同步、串行、按加载顺序执行，没有并行/优先级/依赖调度；一个慢插件会推迟后续插件与请求。`minHostVersion` / `dependencies` 仅做基础校验，不自动安装依赖或求解版本冲突；无插件签名验证（仅展示 zip SHA-256 指纹供核对）。
- `tools.call` 供插件调用的内置工具使用临时草稿/素材状态，不会写回当前会话；真正改变对话请通过 `sessions.update` 或让模型正常调用工具。

---

## 许可证

本项目基于 [Apache License 2.0](../LICENSE) 开源。

