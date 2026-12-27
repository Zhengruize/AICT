# 更新记录（Changelog）

本项目遵循语义化版本（主版本.次版本.修订号）与 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 风格。发布包见 [GitHub Releases](https://github.com/Zhengruize/AICT/releases)。

> **分支说明**：`AICT_Linux` 分支维护 **Linux 桌面版（GTK4）**，自 `6.0.0-linux` 起发布 `.deb` 与 tar.gz 包；下方 `6.0.0` 及更早条目为 Android 版（`main` 分支）历史记录，保留用于对照。

## [6.0.0-linux] - 2026-12-27

### Added
- **Linux 桌面版（GTK4 + libadwaita + WebKitGTK）**：新增独立 `linux/` Gradle 工程，包含 `core`（纯 JVM 核心）、`platform-linux`（平台适配）、`app-gtk`（桌面外壳）与 `plugin-sdk` 模块。
- **完整桌面界面**：`AdwNavigationSplitView` 侧栏 + `AdwNavigationView` 路由栈；对话列表（搜索、多选批量导出/删除、重命名、AI 标题、系统提示词/草稿模式）、聊天页（WebView 渲染 Markdown/KaTeX、思考过程、工具卡片、附件/录音、工具与调用设置、模型切换与参数编辑、上下文面板）、提供商/搜索服务管理、设置、上下文与压缩、插件管理/详情/权限/文档/HTML 面板、关于。
- **渲染与工具**：离线打包 `marked` + `KaTeX`（含字体）全量渲染；本地 HTTP 服务（127.0.0.1 随机端口 + token）提供聊天/文档/插件面板与 `AictPanel` 同步桥，响应带 CSP 限制外联。
- **平台适配**：`SecretStoreLinux`（`secret-tool` 优先，主密码 PBKDF2 + AES-256-GCM 加密文件降级，新增 GTK 主密码弹窗与后台 Key 预加载）；`MediaLinux`（ImageIO/AWT + JavaCV/FFmpeg linux-x86_64/arm64 + javax.sound 录音）；`SvgRendererBatik`（Batik 渲染）。
- **插件**：Linux 端支持 JS 插件与完整插件 API（工具/钩子/提供商预设/自定义协议/动作/主题/分类/IPC/HTML 面板/权限矩阵）；DEX 插件明确拒绝。
- **发布打包**：`:app-gtk:packageLinux` 产出 jlink 运行时 + 便携 `aict-linux-6.0.0.tar.gz` + `aict_6.0.0_amd64.deb`（含 `.desktop`、SVG 图标、LICENSE 与 `SHA256SUMS`）。

### Changed
- README、FAQ、技术参考、开发与测试、贡献指南、安全策略、路线图、Issue/PR 模板与 Release 说明全部改为 Linux 桌面版视角；Android 版文档与代码保留在 `main` 分支。
- **桌面界面采用 libadwaita 原生组件重构**：设置、上下文与压缩、关于、提供商编辑、搜索服务编辑改用 `AdwPreferencesPage` / `PreferencesGroup` / `ActionRow` / `SwitchRow` / `EntryRow` / `SpinButton`；列表改用 `GtkListBox.boxed-list`；页面内容经 `AdwClamp` 限宽居中；侧栏改为带图标的 `navigation-sidebar` 列表。
- 修复主题模式使用独立复选框（可同时勾选/取消后无选中）的问题，改为 `AdwComboRow` 单选；自定义主题色即时生效并自动计算前景对比色；修复推入页面出现两个返回按钮的问题，并让自带返回按钮与 ViewModel 路由栈保持同步；移除提供商页的分类圆点与重复「新对话」按钮。

### Tests
- 迁移核心逻辑与插件/上下文/草稿/提问测试到 `linux/core` 与 `linux/platform-linux`，新增 Linux 平台行为、`secret-tool` 桥、MP4 时长、本地 Web 服务/token 鉴权/路径穿越等测试，共 **115 项**（core 85 + platform-linux 28 + app-gtk 2）。
- 新增 Xvfb `--smoke` 端到端验证：插件安装、插件详情/权限/文档/面板、聊天 WebView（Markdown + KaTeX）、`AictPanel` 同步桥、文档渲染；打包后的 tar.gz 与 `.deb` 内运行时均通过同一冒烟。

## [6.0.0] - 2026-12-27

### Added
- **插件间通信（V6）**：新增 `ipc` 权限、清单 `provides` / `consumes` 白名单、`AICT.expose` 导出具名通道、`ctx.emit` + `AICT.on(自定义事件)` 有序事件广播、`ctx.callPlugin` 点对点调用；DEX SDK 新增 `registerIpcChannel` / `registerIpcEvent` / `emit` / `callPlugin` 默认方法并兼容旧插件。
- 限制与防护：单次消息 ≤ 64KB、事件队列上限 512、调用链深度 ≤ 8 并检测循环调用、宿主保留 `on*` 事件名禁止插件伪造；权限矩阵新增 `ipc` 开关与逐事件/逐通道开关，插件详情与安装确认展示通信白名单。
- 新增 `PluginIpcTest`（5 项）覆盖事件有序投递、点对点调用、白名单与权限开关、载荷上限、循环调用与非法清单。

## [5.1.1] - 2026-12-27

### Added
- 新增独立「上下文与压缩」设置页：当前模型预算概览、压缩策略（自动压缩 / 保留最近轮数 / 软阈值 / 硬阈值滑块，自动保证硬阈值大于软阈值）、预算规则说明与「恢复默认设置」。
- 摘要模型选择器：列出所有提供商的模型并支持搜索，可跨提供商指定摘要模型（新增 `contextSummaryProviderId`），显示模型窗口、可用输入预算与未配置 Key 提示；保留「跟随当前模型」，旧配置仅模型 id 仍按当前提供商解析，指定项失效或未配 Key 时自动回退当前模型。

## [5.1.0] - 2026-12-26

### Added
- 插件运行时：`onContextBuild`、`onError` 观察钩子；清单 `minHostVersion` / `dependencies` 校验与卸载保护；DEX 插件独立执行器与超时保护；安装确认展示 zip SHA-256 指纹、依赖与 `java` 权限高风险提示。
- 上下文：`recall_context` 工具（本地历史原文关键词检索片段，支持会话级关闭与 `aict.recallContext`）；自定义协议统一使用宿主预算/摘要/瘦身后的历史。
- 文档：新增「已知限制」章节，纠正 `networkDomains` 空值语义、`beforeRequest` 替换/参数合并、钩子作用范围等旧表述。

### Changed
- JS 插件运行时改为 **单插件常驻 Rhino 作用域 + 独占单线程串行队列**：入口脚本只初始化一次，顶层变量跨调用保留；超时/异常后重建；同一插件的调用串行、不同插件互不阻塞；重入自身时使用临时作用域。
- 观察事件改由宿主单线程有序队列派发，保证顺序。

### Tests
- 新增 `PluginJsEngineTest`、`PluginHooksTest`，扩展 `PluginManagerTest`、`ContextEngineTest`、`ToolingTest` 等，共 109 项单元测试。

## [5.0.1] - 2026-12-26

### Fixed
- 会话多选顶栏与搜索顶栏改用 `TopAppBar`，修复与系统状态栏重叠、按钮被挤出可点区域的问题。
- 搜索框增加搜索图标，进入搜索自动聚焦并唤起键盘；空查询时展示全部对话而非空白页。

## [5.0.0] - 2026-12-26

### Added
- **上下文管理**：token 估算、窗口预算（预留输出 + 安全余量 + 软/硬阈值）、发送前分层瘦身（旧附件/图像占位、历史工具结果截断）、超硬阈值滚动摘要与降级、整轮裁剪、无法容纳时拦截提示。
- 对话页「上下文与压缩」面板：预算条、分区用量、上次真实 token、摘要查看/编辑/清空、手动压缩；设置新增「上下文」卡片。
- `contextSummary` / `contextMeta` 持久化；导出格式升级为 version 2 并兼容旧版。
- **会话全文搜索**：按标题、正文、过程文字、工具结果/素材检索，防抖 250ms、片段高亮。

## [4.3.3] - 2026-12-26

### Added
- 系统提示词对话框新增会话级复选「要求遵从 draft 模式」（默认勾选），勾选时自动注入强引导；设置新增「draft 模式未回复重试次数」（0–10，默认 3）。
- 未调用 `reply` 时自动带校验提示重试，次数耗尽后把文字降级为正式答复并显示告警。
- 上下文管理规划文档 `docs/CONTEXT_MANAGEMENT_PLAN.md`。
- 导出/导入补充 `error` 字段；工作过程用时扣除 `ask_user` 与插件对话框等待时间。

## [4.3.2] - 2026-12-24

### Changed
- 会话列表预览剥离 Markdown / 公式 / 图片链接格式符。
- 长按会话卡片直接进入多选（全选 / 批量导出 / 批量删除，返回键退出）。
- 移除「恢复预置提供商」按钮、插件页「示例插件」入口与随 APK 分发的示例 zip。

## [4.3.1] - 2026-12-24

### Changed
- 空对话欢迎页文案精简为一行；未发送消息的新对话不再落盘与显示，`onSessionCreate` 改为首条消息触发。

## [4.3.0] - 2026-12-24

### Added
- 插件 `AICT.registerCategory` 可在「提供商」页注册自定义分类。
- 提供商页顶部改为「模型 / 搜索」切换，搜索服务可自行添加/删除。
- 设置 / 关于 / 首页 / 插件页界面精简。

## [4.2.0] - 2026-12-24

### Added
- 原生 `ask_user` 工具：全局 Material 3 提问对话框阻塞等待（预设选项 + 自定义文本，可配超时）。
- `run_js` 内 `aict.askUser` 阻塞等待回答并按分支继续执行；等待期间暂停 JS 超时计时。

### Changed
- 单元测试按测试类独立 JVM、2 worker 并行。

## [4.1.0] - 2026-12-23

### Added
- 插件对话框与阻塞式提问：`ui.dialog`（info/confirm/input/select/multiSelect/ask）与 `ui.ask`，原生对话框任意页面弹出，等待期间不计 JS 超时。

## [4.0.0] - 2026-12-23

### Added
- 新增 `plugins` 权限与宿主 API `plugins.list` / `plugins.install`（安装确认对话框）。
- JS 全局对象统一为 `AICT`（兼容别名 `Aict`）。

## [3.2.0] - 2026-12-23

### Added
- 插件权限矩阵与逐功能开关（14 项权限）；Java 互操作；宿主 API；自定义协议适配器；`beforeTool` / `generateTitle` 钩子；界面动作与主题；DEX SDK 完善。

## [3.1.0] - 2026-12-22

### Added
- 工作过程整体折叠与用时展示。
- 插件系统首个版本：zip 安装、JS Rhino 沙箱、DEX 插件 SDK、提供商预设、钩子、HTML 面板、内置开发文档。

## [3.0.0] - 2026-12-21

### Added
- `run_js` 计算器与 `aict` SDK、会话级调用方式（两者 / 仅 JS / 仅一般）、可调工具调用上限、关于子页面。

## [2.0.1] - 2026-12-21

### Fixed
- 自动裁剪 SVG 画布四周空白边距。

## [2.0.0] - 2026-12-21

### Added
- 草稿工作流（`draft` / `read_draft` / `edit_draft` / `add_assets` / `reply`）、素材编号、默认折叠卡片与整轮合并展示。

## [1.4.0] - 2026-12-20

### Added
- 工具调用（`websearch` / `draw-svg` / `draw-chart` / `draw-flow` / `view-assets`）、KaTeX 公式渲染、自定义主题色。
