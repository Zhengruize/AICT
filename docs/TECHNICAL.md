# AICT 技术参考（Linux 桌面版）

> 返回 [主 README](../README.md) · 开发与测试见 [DEVELOPMENT](DEVELOPMENT.md) · 移植方案见 [LINUX_PORT_PLAN](LINUX_PORT_PLAN.md)

AICT Linux 桌面版是一个本地优先的 AI 对话终端：**直接接入你自己的 API**，支持多个提供商、三种协议、任意模型与任意参数；流式文本输出（含思考过程）、Markdown / 表格 / **LaTeX 公式（KaTeX）**、多模态输入，以及模型可调用的 **websearch / draw-svg / draw-chart / draw-flow / view-assets / run_js / ask_user / recall_context** 与 **draft / read_draft / edit_draft / add_assets / reply** 草稿工作流工具。

- 技术栈：
  - 核心：Kotlin 2.5.0 · OkHttp 5.5.1 · kotlinx.serialization 1.13.0 · Rhino 1.7.15.1 · kotlinx-coroutines（JVM 17 字节码）
  - 桌面界面：GTK4 + libadwaita（Java-GI 0.12.2）· WebKitGTK 6.0 · Java 22 字节码
  - 渲染：WebView 内离线 `marked 15` + `KaTeX 0.16.22`（含字体）
  - 平台：Apache Batik 1.20（SVG）· JavaCV/FFmpeg（linux-x86_64 / linux-arm64）· javax.sound（录音）
- 应用标识：`com.aichat.terminal.gtk` · 版本 **6.0.0** · 数据格式与 Android 版兼容（导出格式 v2）
- 本分支仅维护 Linux 桌面版；Android 版源码与发布在 `main` 分支。

## 架构

```
app-gtk (UI 层 + 本地 Web 服务)
 ├─ MainWindow / 页面（Chats / Chat / Providers / Settings / Plugins / About）
 ├─ WebBridge + LocalWebServer（127.0.0.1 随机端口 + token）
 └─ GtkMasterPasswordProvider（主密码弹窗）
        │ 调用
core (纯 JVM 业务核心，无 GTK 依赖)
 ├─ AppViewModel（状态机、生成/工具循环、会话、导入导出、插件宿主桥接）
 ├─ data：Models / Presets / Repository（XDG JSON 存储）/ AppPaths / SecretStore 接口
 ├─ net：ApiClient（三协议 + SSE + 工具调用）/ SearchClient
 ├─ context：ContextEngine（估算/预算/瘦身/摘要/裁剪）
 ├─ tools：Tooling / Diagrams / JsRunner / SvgRenderer 接口 / plugin（清单、JS 运行时、IPC、管理）
 └─ util：MediaGateway 接口
        │ 平台实现
platform-linux
 ├─ SecretStoreLinux：secret-tool 密钥环 → 主密码加密文件（PBKDF2 + AES-256-GCM，0600）
 ├─ MediaLinux：ImageIO/AWT 图片处理、JavaCV 元数据/时长、javax.sound 写 WAV
 └─ SvgRendererBatik：Batik 渲染 PNG / BufferedImage
```

`core` 与 `platform-linux` 只依赖 JVM 库，可独立测试；`app-gtk` 通过 `AppViewModel` 的 `StateFlow` 驱动界面，所有 GTK 调用经 `Ui.onMain` 回到主线程。`linux/app-gtk` 使用独立 Gradle 工程（`-p linux`），Android 工程保持不变。

## 功能

### 提供商与协议

- 内置模板：Agnes CN、DeepSeek、OpenAI、Anthropic、OpenRouter、Ollama 等；可新增任意兼容端点。
- 三种原生协议：**OpenAI Chat Completions**、**OpenAI Responses**、**Anthropic Messages**；支持 `Base URL`、自定义请求头 JSON、API Key、启用/停用、测试连接、从接口拉取模型列表。
- 模型配置：显示名、请求 model id、图片/PDF/音频/视频/推理能力、上下文窗口、最大输出、默认参数 JSON。
- 模型选择器、会话级/全局参数覆盖；当前模型参数可在聊天页「⋯ → 当前模型参数」直接编辑。

### 多模态输入

- 通过「＋附件」导入图片（jpg/png/webp/gif/bmp）、PDF、文本、音频（wav/mp3）、视频（mp4），按扩展名自动识别类型；图片在 WebView 中以缩略预览显示。
- 录音按钮使用 `javax.sound.sampled` 录制 16 kHz 单声道 WAV（需要可用麦克风）。
- 是否允许发送取决于所选协议与模型能力；发送前会按模型配置进行能力校验与按需降级。

### 对话与 Markdown / 公式渲染

- 聊天页消息流由 WebKitGTK 渲染（`web/chat.html` + `chat.js`）：用户/助手消息、思考过程折叠、过程文字、工具卡片、素材、附件、联网搜索来源、错误与 token 用量。
- Markdown 由 `marked` 渲染（GFM 表格、代码块、引用、列表、链接）；公式在 `md.js` 中预处理后由 KaTeX 渲染：行内 `$...$`、`\(...\)`，块级 `$$...$$`、`\[...\]`；围栏代码块内不解析公式，货币符号 `$5` 等不误判。
- 流式更新通过 Kotlin 生成会话 JSON → `window.aictPush(...)` 推送；WebView 内点击「复制 / 编辑并分支 / 重新生成 / 打开外链」经 `window.webkit.messageHandlers.aict` 回传宿主。
- 外链由 `xdg-open` 在系统浏览器打开；复制走系统剪贴板。

### 联网搜索

- 搜索服务：DeepSeek 搜索、Tavily，可新增自定义搜索服务（名称、端点、API Key、返回条数 1–20、额外参数 JSON、测试搜索）；当前搜索服务可切换。
- 会话级搜索模式：`禁止 / 按需 / 强制`；搜索作为工具 `websearch` 提供，搜索结果作为上下文注入并在消息中显示来源。

### 工具调用（Function Calling / Tool Use）

| 工具 | 说明 |
|---|---|
| `websearch` | 按当前搜索模式/配置调用搜索服务 |
| `draw-svg` | 校验并保存 SVG 素材；聊天 WebView 直接内联渲染，导出/看图时用 Batik 转为 PNG |
| `draw-chart` | 生成 5 种数据图表 SVG（`Diagrams`） |
| `draw-flow` | 生成流程图 SVG（TD/LR、形状与引用校验） |
| `view-assets` | 回看本会话历史素材（需视觉模型） |
| `run_js` | Rhino 沙箱执行 JavaScript（超时 10s、输出上限 8000 字符），提供 `aict` SDK |
| `ask_user` | 向用户提问（预设选项 + 自定义输入） |
| `recall_context` | 在本地历史中检索旧消息片段 |

- 草稿工作流：`draft → read_draft / edit_draft → add_assets → reply`；可要求模型遵从 draft 模式（默认开启），未 `reply` 时带提示重试，耗尽后降级为正式答复。
- 调用方式：`两者 / 仅 JS / 仅一般`；7 个会话级工具开关；单次提问最大工具轮次、draft 重试次数可在设置中调整。

### 上下文管理

- `ContextEngine`：文本/附件/图片/工具结果 token 估算；按模型窗口计算输出预留、安全余量、输入预算与软/硬阈值。
- 软阈值以上：对旧轮次做瘦身（旧图片/附件降级占位、旧工具结果截断），保留最近 N 轮原文（默认 2–12 轮可调）。
- 硬阈值以上：滚动摘要（可跨提供商指定摘要模型）或整轮裁剪；无法容纳时拦截并给出诊断；摘要可查看、编辑、清空，不修改原始消息。
- 会话内「上下文」面板展示分区用量、上次真实 token、压缩次数与可压缩条数；支持立即压缩；设置中提供独立「上下文与压缩」页与预算说明。

### 插件系统

- **安装**：设置 → 插件管理 → 安装插件，选择 zip；安装确认展示名称/版本/作者/运行时/入口、SHA-256 指纹、权限列表与高风险提示。
- **运行时**：Linux 版仅支持 **JS 插件**（Rhino：常驻作用域 + 单插件串行队列 + 超时）；**DEX 插件会被明确拒绝**。
- **能力**：工具、提供商预设、自定义协议、工作流/观察钩子（beforeRequest / beforeTool / afterTool / generateTitle / onContextBuild / onError / 会话事件）、配置表单（text/textarea/password/switch/number/select）、HTML 面板、动作按钮、主题预设、提供商页分类、插件间通信（事件总线 + 点对点调用）。
- **权限与功能开关**：15 项权限（network / filesystem / java / tools / providers / hooks / sessions / settings / search / ui / storage / core / plugins / ipc / dex）+ 逐工具/钩子/面板/提供商/协议/动作/主题/分类/事件/通道开关；支持恢复清单默认。`dex` 开关在 Linux 上不会启用 DEX 加载。
- **HTML 面板**：由本地 HTTP 服务（`127.0.0.1` 随机端口）提供，路径携带随机 token；页面注入 `window.AictPanel`（`getConfig / storageGet / storageSet / storageRemove / call / log / notify`，同步 XHR）；响应带 CSP `default-src 'self' data: blob: 'unsafe-inline' 'unsafe-eval'; connect-src 'self'`，限制直接外联，网络必须经 `AictPanel.call → 插件处理器 → ctx.http` 白名单。
- **插件存储**：私有键值存于 `plugin-storage/<插件id>.json`；插件文件在 `plugin-files/<插件id>/`；卸载时清理配置、存储与文件。
- **安装校验**：zip ≤ 25 MB、解压 ≤ 40 MB、单文件 ≤ 16 MB、≤ 400 条目；拒绝 `..`/绝对路径/盘符逃逸；校验 id、入口、面板路径；`minHostVersion` 与 `dependencies` 校验及卸载保护。
- 详细 API 见 [PLUGINS.md](PLUGINS.md)。

### 界面（GTK4 / libadwaita）

- 主窗口 `AdwNavigationSplitView`：左侧导航（对话 / 提供商 / 设置），右侧 `AdwNavigationView` 路由栈；Toast 提示；全局插件对话框（ask / confirm / input / select / multiSelect / info）与安装确认由状态流驱动。
- 主题：跟随系统 / 浅色 / 深色（`Adw.StyleManager`）+ 自定义主色（CSS `accent_bg_color` 等）；无 Android Material You 动态取色。
- 页面：
  - **对话列表**：搜索（标题/内容/工具素材）、新建、重命名、AI 生成标题、系统提示词与草稿模式、导出、删除、**多选模式**（全选/批量导出/批量删除）。
  - **聊天页**：会话 WebView、流式状态、附件与录音、发送/停止、模型切换、工具设置、上下文面板、更多操作（重命名/提示词/上下文/模型参数/会话信息/导出/清空/删除）。
  - **提供商**：模型/搜索/插件分类切换；提供商与搜索服务编辑、测试、拉取模型；插件分类条目执行。
  - **设置**：主题与自定义色、全局系统提示词、AI 标题、最大工具轮次、draft 重试次数、上下文与压缩、导出全部/导入/清空全部、插件管理/权限/文档/关于。
  - **上下文与压缩**：自动压缩、保留轮数、软/硬阈值、预算计算、摘要模型选择。
  - **插件**：管理列表、详情（配置表单、工具/钩子/面板/动作/主题/提供商/协议/分类/IPC/日志）、权限与功能矩阵、开发文档（WebView 渲染）、HTML 面板。
  - **关于**：版本、技术栈、项目地址、许可证与隐私说明。
- 主密码：系统密钥环不可用且存在加密 Key 时，后台线程触发 GTK 主密码弹窗（`GtkMasterPasswordProvider`）并缓存；API Key 在启动后后台预加载，避免阻塞主线程。

### 隐私与存储

- 数据目录：`~/.local/share/aict/`（`sessions/`、`attachments/`、`plugins/`、`plugin-files/`、`plugin-storage/`）；配置：`~/.config/aict/`（`config.json`、`secrets.enc`）；支持 `XDG_DATA_HOME` / `XDG_CONFIG_HOME`。
- **API Key 存储**：优先系统密钥环（`secret-tool`，service=aict）；失败时降级为 `secrets.enc`（PBKDF2-HMAC-SHA256 派生密钥 + AES-256-GCM，文件权限 0600），主密码来自 `AICT_MASTER_PASSWORD` 或 GTK 弹窗。
- **本地 Web 服务**：仅绑定 `127.0.0.1` 随机端口；面板路径与 API 强制校验随机 token；聊天/文档页面与面板页面分别配置 CSP。
- 无账号、无遥测、无云同步；会话可导出/导入 JSON（格式 v2）。

## 快速上手

1. 安装 `.deb` 或解压 tar.gz 运行 `aict`（或从源码构建，见 [DEVELOPMENT](DEVELOPMENT.md)）。
2. 左侧「提供商」→「新增提供商」选择模板，填入 Base URL 与 API Key；或编辑已有提供商/模型能力与参数；「测试连接」「拉取模型」可验证配置。
3. 左侧「对话」→「新对话」；输入框上方添加附件/录音，点击「工具」设置搜索模式、调用方式与工具开关；「模型」切换当前模型；「上下文」查看预算与手动压缩。
4. 设置 → 插件管理可安装 JS 插件；权限与功能、开发文档在设置或插件页进入。

## 已知限制与说明

- **DEX 插件不支持**：Linux 端安装/加载 DEX 插件会明确拒绝；JS 插件与插件 API 兼容。
- **平台差异**：无 Android Keystore（使用 secret-tool 或主密码加密文件）、无 Material You 动态取色、无 Android WebView 网络阻断开关（由 CSP + token 约束面板）。
- **WebKitGTK 沙箱**：普通桌面可直接运行；容器/无 user namespace 环境需 `WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1`。
- **录音**：依赖系统音频输入设备（javax.sound）；无设备时会提示无法启动录音。
- **视频**：MP4 使用 JavaCV/FFmpeg 读取时长与元数据；仅随包提供 linux-x86_64 与 linux-arm64 原生库。
- **插件 `java` 权限**：开启后允许插件脚本直接使用 JVM/Java API（等同应用进程内任意代码执行）；只安装可信插件。Rhino 阻塞式调用无法被超时中断。
- **打包**：当前提供 `amd64` 的 `.deb` 与 tar.gz；AppImage 未提供（构建环境无 `appimagetool`），arm64 可从源码构建。
- **交互验证**：核心逻辑、Web 服务/桥接、WebView 渲染、打包产物均已自动化/冒烟验证；文件选择器、弹窗点击与真实麦克风录音需要在桌面环境人工走查。
- **Android 源码**：本分支保留 `app/` 等 Android 工程用于上游对照；Android 构建与文档以 `main` 分支为准。

## 许可证

Apache License 2.0。第三方组件：KaTeX（MIT）、marked（MIT）、Java-GI（LGPL-2.1）、JavaCV/FFmpeg、Apache Batik（Apache-2.0）、Rhino（MPL-2.0）、OkHttp（Apache-2.0）分别遵循其各自许可。
