# AI Chat Terminal（Aict）

Android 原生 AI 对话终端：**直接接入你自己的 API**，支持多个提供商、三种协议、任意模型与任意参数；流式文本输出（含思考过程）、Markdown / 表格 / **LaTeX 公式（KaTeX 字体与度量）**、多模态输入，以及模型可调用的 **websearch / draw-svg / draw-chart / draw-flow / view-assets** 工具。

- 技术栈：Kotlin 2.5.0 · Jetpack Compose（BOM 2026.12.00）· Material 3 · OkHttp 5.5.1 · kotlinx.serialization 1.13.0
- 包名 / 应用 ID：`com.aichat.terminal` · 版本 **1.4.0** · minSdk 26（Android 8.0+）· targetSdk 36 · compileSdk 37.2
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
- Token 统计：每条回复显示 `↑ 输入 · ↓ 输出 · 思考 · 缓存命中 · 共 N tokens`；会话与设置页累计统计
- 多会话管理、重命名、清空、删除；全局 + 会话级系统提示词
- 导出 / 导入 JSON（含思考过程、Token、附件、搜索来源、工具调用记录与生成的图表资产）
- 错误处理：HTTP 错误、网络错误、协议不支持等显示在消息气泡并可重试
- **长按用户消息 → 编辑并创建分支**：弹出底部编辑面板，确认后新建「分支 · …」会话，复制该消息之前的全部历史与系统提示词，用修改后的消息重新提问；原会话不变
- **长按回复消息 → 选择 / 全选复制**：回复正文处于可选中状态（系统选择手柄 / 工具栏），下方也有一键复制按钮

### 联网搜索（作为工具，不再强制）
- 输入栏上方只有一个 **搜索模式** 选择框（`搜索：禁止 / 按需 / 强制`），点击可切换：
  - **禁止**：不提供 `websearch` 工具，也不自动搜索
  - **按需（默认）**：把 `websearch` 作为工具提供给模型，模型在需要最新信息时自行调用（工具调用循环自动执行并回传结果）
  - **强制**：每次提问先按最新用户消息搜索，把结果注入 system prompt 再让模型回答
- **聊天页不再切换搜索服务**；搜索服务在「设置 → 联网搜索」中切换与配置
- 搜索服务（预置 DeepSeek 搜索 / Tavily）：
  - **DeepSeek 搜索**：`POST https://api.deepseek.com/v1/tools/search`（Bearer；默认 5 条、`need_content=true`）；Key 留空时自动复用 DeepSeek 提供商 Key
  - **Tavily**：`POST https://api.tavily.com/search`（Bearer；默认 5 条、`basic` 深度）
  - 可改名称、端点 URL、API Key（Keystore 独立加密）、返回条数（1–20）、额外请求参数 JSON；带「测试搜索」
- 搜索结果显示为可折叠来源卡片（标题 / 站点 / 日期 / 摘要，点击用浏览器打开）

### 工具调用（Function Calling / Tool Use）
三种协议均支持工具调用（Chat：`tools` + `tool_calls` + `role=tool`；Responses：`function_call` / `function_call_output`；Anthropic：`tool_use` / `tool_result`），并带多轮自动循环（最多 8 轮，可停止）。

| 工具 | 说明 |
|---|---|
| `websearch` | 联网搜索（受搜索模式与 Key 配置控制） |
| `draw-svg` | 模型传入完整 SVG 源码，应用解析校验、用 AndroidSVG 离屏渲染并展示为图片卡片（点击可全屏查看） |
| `draw-chart` | 结构化数据绘制 `bar` / `line` / `area` / `pie` / `doughnut` 图表（自动生成 SVG：坐标轴、网格、图例、数值刻度、中文字体） |
| `draw-flow` | 节点 + 连线自动分层布局绘制流程图 / 框图 / 架构图（TD / LR，支持 box / round / diamond / circle / start / end 与连线标签） |
| `view-assets` | 将已生成的图片渲染为 PNG，作为视觉输入回传给**支持视觉的模型**，用于检查排版与改进；非视觉模型不会获得该工具 |

- 在「设置 → 工具」中可单独开关 `draw-svg` / `draw-chart` / `draw-flow` / `view-assets`，不开启的工具不会发送给模型
- 工具执行记录随消息持久化：来源卡片、图表 / 流程图 / SVG 预览卡片、view-assets 缩略图；导出 / 导入会一并保留
- `view-assets` 图像回传：Chat / Responses 在工具结果后追加一条图片 user 消息；Anthropic 直接放入 `tool_result` 的 content 数组

### 界面
- **Material You**：动态取色（Android 12+）、亮 / 暗 / 跟随系统；行高针对中文阅读放宽
- **自定义主题色**：「设置 → 外观」开启后可选择预设色板或输入 `#RRGGBB`，根据所选主色派生整套 Material 3 配色（主色 / 容器 / 次级 / 第三色）
- 已移除旧「终端 CRT」主题
- 中文界面，边到边显示，底部导航：对话 / 提供商 / 设置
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
4. 输入框左侧 `+` 添加附件；上方 `搜索：禁止 / 按需 / 强制` 切换联网搜索模式。
5. 「设置」：
   - 外观：主题模式、动态取色、自定义主题色
   - 联网搜索：管理并切换当前搜索服务、搜索模式说明
   - 工具：开关 `draw-svg` / `draw-chart` / `draw-flow` / `view-assets`

---

## 工程结构与构建

```
AIChatTerminal/
├── app/src/main/java/com/aichat/terminal/
│   ├── MainActivity.kt          入口 + 根路由 + 底部导航
│   ├── AppViewModel.kt          应用状态、会话、生成与工具循环、工具执行、导出导入
│   ├── data/                    Models、Presets、SecretStore（Keystore）、Repository（JSON 存储/导出导入）
│   ├── net/ApiClient.kt         三协议请求构建 + SSE 流解析 + 工具调用解析 + 模型列表
│   ├── net/SearchClient.kt      DeepSeek 搜索 / Tavily
│   ├── tools/SvgRenderer.kt     AndroidSVG 校验 / 渲染 PNG
│   ├── tools/Diagrams.kt        图表与流程图 SVG 生成器
│   ├── tools/Tooling.kt         工具定义（JSON Schema）、系统提示与参数解析
│   ├── util/Media.kt            图片压缩、文件导入、WAV 录音、缩略图
│   └── ui/                      theme、components（Markdown/公式/表格/消息/工具卡片/参数面板/模型选择）、screens
├── app/src/test/                36 个测试
├── gradlew / gradle/wrapper     Gradle 9.8.2 Wrapper
└── settings.gradle.kts / build.gradle.kts / app/build.gradle.kts
```

- 工具链：JDK 17+（编译目标 Java 17）；**运行单元测试需 JDK 21**（LaTeX 渲染库以 Java 21 字节码发布）；Android SDK Platform 37.2、Build-Tools 37.0.0、Gradle 9.8.2、AGP 9.5.3、Kotlin 2.5.0
- 主要依赖：Compose BOM 2026.12.00、OkHttp 5.5.1、kotlinx-serialization 1.13.0、`io.github.huarangmeng:latex-renderer:1.9.0` + `latex-fonts-katex:1.9.0`、`com.caverock:androidsvg-aar:1.4`

```bash
# 构建 Release APK（仓库不含签名密钥，默认回退 debug 签名；配置 keystore/aichat-terminal.jks 后使用发布签名）
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk

# 运行测试（需要 JDK 21）
./gradlew :app:testDebugUnitTest
```

- 发布签名：把 keystore 放到 `keystore/aichat-terminal.jks`，通过环境变量 `AICHAT_KEYSTORE_PASSWORD`、`AICHAT_KEY_ALIAS`、`AICHAT_KEY_PASSWORD` 提供密码（未设置时自动回退到 debug 签名）。**注意：密钥文件与密码均不提交到仓库。**
- 未开启 R8（`isMinifyEnabled = false`）。

### 测试（36 个）

| 测试类 | 数量 | 覆盖内容 |
|---|---|---|
| `ApiClientTest` | 13 | Base URL 归一化；三协议请求体构建（system、历史合并、多模态、params 保护字段）；三协议 SSE（文本 / reasoning / usage / 错误 / fallback）；**工具定义与工具历史三协议构建**；**三协议流式工具调用解析** |
| `LogicTest` | 7 | 能力推断；预置提供商与搜索服务；附件能力随协议变化；Markdown 解析（表格、块级公式、引用递归、行内公式与货币符号区分、代码块不解析 `$`）；导出 roundtrip；配置迁移 |
| `ToolingTest` | 3 | 工具列表随搜索模式 / 模型视觉能力 / 用户开关变化；图表 SVG（5 种类型 + 校验失败）；流程图 SVG（TD / LR、形状、错误引用校验） |
| `SearchClientTest` | 6 | 搜索端点归一化；DeepSeek / Tavily 请求体与结果解析；本地 HTTP 往返；错误信息；上下文块生成 |
| `RepositoryTest`（Robolectric） | 2 | 导出 / 导入往返（附件、usage、思考过程、工具记录）、ID 冲突、非法输入；会话元数据 |
| `MarkdownRenderTest`（Robolectric + Compose UI） | 2 | Markdown 表格 / 引用 / 行内公式 / 块级公式渲染（不显示原始管道符与定界符）；生成的图表 / 流程图 / 自定义 SVG 经 AndroidSVG 渲染为位图与 PNG base64 |
| `AppSmokeTest`（Robolectric + Compose UI） | 1 | 端到端：新会话 → 配置 → 设置（CRT 已移除、存在自定义主题色）→ 模型选择 → 参数保存 → 本地 SSE 流式对话 → 思考过程折叠 → 长按编辑并创建分支 |
| `WebSearchSmokeTest`（Robolectric + Compose UI） | 1 | 设置中配置搜索端点 → 聊天页仅有搜索模式 chip（无搜索服务切换）→ 切换「强制」→ 搜索并回答 → 校验搜索请求、system 搜索上下文、请求包含全部工具定义、界面显示来源数量 |
| `ToolLoopSmokeTest`（Robolectric + Compose UI） | 1 | 模型第一轮返回 `draw-chart` 工具调用 → 应用本地生成图表资产 → 第二轮请求携带 `tool_calls` + `role=tool` 结果 → 界面收到最终回答 |

---

## 已知限制与说明

- **视频**：仅 OpenAI Chat Completions 协议、且模型开启「视频输入」时可用，仅 MP4 ≤ 30MB。
- **音频**：仅 WAV / MP3；Anthropic 协议不支持音频 / 视频。
- **PDF**：仅当模型开启「PDF 文档」能力时发送；Agnes 2.5 / 3.0 默认关闭（可手动打开尝试）。
- **Agnes 图像**：应用发送 base64 data URL；若某网关不接受，可在模型设置中关闭「图片输入」。
- 一个提供商条目同一时间使用一种协议。
- 工具调用依赖模型本身支持 Function Calling / Tool Use；不支持的工具调用协议兼容网关可能返回错误。`view-assets` 只在当前模型开启「图片输入」时提供。
- `draw-chart` / `draw-flow` 由应用生成 SVG（固定浅色画布），模型自定义 `draw-svg` 的背景由模型自行决定；建议在 SVG 中写明背景。
- 联网搜索按需模式由模型决定是否搜索；强制模式使用最新用户消息（最多 380 字符）作为检索词。
- 「分支」是独立的新会话，不会改动原会话。
- 回复文本选择使用 Compose `SelectionContainer`，工具栏文案跟随系统语言。
- 会话列表 token 统计只统计接口返回 usage 的回复。

---

## 许可证

本项目基于 [Apache License 2.0](LICENSE) 开源。
