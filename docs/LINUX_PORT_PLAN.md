# AICT Linux 桌面端移植方案

> 状态：P0（纯 JVM 核心抽离）已落地并验证；本文件说明目标架构、剩余平台适配项与分阶段实施计划。
> 相关：Android 工程见仓库根目录，Linux 工程见 [`linux/`](../linux/)。

## 1. 目标与边界

**目标**：把 Android 客户端 AICT 迁移为可在 Linux 桌面（x86_64 / arm64）原生运行的 JVM 应用，保留本地优先、多协议 API、工具循环、上下文管理、插件体系等核心能力，并兼容现有会话导出/导入格式（format v2）。

**非目标**：账号体系、云同步、遥测；iOS / Windows / macOS（架构留出扩展空间，但不在本期范围）。

**总体策略**：*核心复用 + 平台适配层 + 新桌面外壳*，不做 Android 代码逐行搬运；Android 工程保持不变、可继续独立构建。

## 2. 现状与已搬运成果（P0 完成）

新增独立 Gradle 工程 `linux/`（不改动根 `settings.gradle.kts` 的 Android 构建）：

```
linux/
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── core/                 Kotlin/JVM 17 · Kotlin 2.5.0 · kotlinx.serialization
│   ├── src/main/kotlin/com/aichat/terminal/…
│   └── src/test/kotlin/com/aichat/terminal/…（8 个纯 JVM 测试类）
└── plugin-sdk/           纯 Java 17 的插件 SDK 接口（java-library）
```

- 构建/测试（使用仓库现有 wrapper，Gradle 9.8.2，JDK 17+）：

```bash
./gradlew -p linux test
```

- 验证结果：**55 个测试全部通过，0 失败**（ApiClient 13、ContextEngine 11、JsRunner 12、PluginJsEngine 1、PluginTooling 3、SearchClient 6、SummaryModel 4、Tooling 5）。
- 搬运源码 **6,505 行** + 测试 1,757 行，依赖全部为 JVM 库：OkHttp 5.5.1、kotlinx-serialization-json 1.13.0、kotlinx-coroutines-core 1.11.0（替换 Android artifact）、Rhino 1.7.15.1、JUnit 4.13.2。

### 2.1 已搬运文件

| 文件（`linux/core/src/main/kotlin/com/aichat/terminal/`） | 行数 | 职责 |
|---|---:|---|
| `net/ApiClient.kt` | 1508 | 三协议请求构建、SSE 流解析、工具调用解析、模型列表 |
| `context/ContextEngine.kt` | 715 | token 估算、窗口预算、轮次切分、瘦身/摘要/裁剪规划 |
| `tools/plugin/PluginJsRuntime.kt` | 674 | Rhino JS 沙箱引擎（常驻作用域、串行、超时） |
| `tools/Diagrams.kt` | 562 | 图表/流程图 SVG 生成器 |
| `tools/Tooling.kt` | 524 | 工具定义（JSON Schema）、系统提示与参数解析 |
| `data/Models.kt` | 466 | 会话/消息/附件/提供商/设置等数据模型 |
| `tools/plugin/PluginRuntime.kt` | 448 | 插件运行时接口、DiscoveryCollector、JS 运行时实例（已剥离 DEX 部分） |
| `tools/plugin/PluginModels.kt` | 390 | 插件清单、权限、配置、面板等模型 |
| `tools/JsRunner.kt` | 369 | `run_js` 执行器与 aict SDK 桥 |
| `data/Presets.kt` | 332 | 预置提供商与能力推断 |
| `net/SearchClient.kt` | 235 | DeepSeek 搜索 / Tavily 客户端 |
| `tools/plugin/PluginDialogModels.kt` | 70 | 插件对话框请求/回答模型 |
| `tools/plugin/PluginProtocol.kt` | 35 | 自定义协议适配器、钩子结果、宿主接口 |
| `tools/AssetRefs.kt` | 20 | 工具素材编号 |
| `data/Formatters.kt` | 18 | 从 `Repository.kt` 抽出的纯函数（`attachmentLabel` / `formatBytes`） |
| `linux/plugin-sdk/src/main/java/…` | 139 | `AictDexPlugin` / `DexPluginHost` 纯 Java 接口 |

### 2.2 搬运时做的唯一两处裁剪

1. `tools/plugin/PluginRuntime.kt`（原 643 行）：只保留运行时接口、`RuntimeHost`、`PluginRuntime`、`DiscoveryCollector`、`PluginJsRuntimeInstance`；**删除依赖 `dalvik.system.DexClassLoader` 的 `PluginDexRuntimeInstance`**（ART 专属，JVM 无法加载 DEX）。
2. 原 `Repository.kt` 依赖 `android.content.Context`，未整体搬运；其中两个顶层纯函数 `attachmentLabel` / `formatBytes` 被抽到 `data/Formatters.kt`。

### 2.3 暂未搬运的部分及原因

- `ui/`（~10,300 行）与 `MainActivity.kt`：Jetpack Compose / Android View 体系，桌面需要 Compose Multiplatform 重建。
- `AppViewModel.kt`（3,729 行）：业务逻辑大部分平台无关，但类签名绑定 `AndroidViewModel`/`Application`/`Uri`/`Looper`/`Build.VERSION`，需在 P1/P2 解耦。
- `data/Repository.kt`、`data/SecretStore.kt`、`tools/plugin/PluginManager.kt`、`util/Media.kt`、`tools/SvgRenderer.kt`：平台 I/O / 图形 / 密钥 / 媒体 API 耦合，按第 4 节适配。
- 测试 `LogicTest.kt`：虽然无 Robolectric，但依赖 Compose `Color` 与 `ui/components/Markdown.kt` 的解析函数，暂未搬运（后续可拆分纯数据断言）。

## 3. 目标架构

```
linux/
├── core/                 [已落地] 纯 JVM 领域核心：模型、协议、上下文、工具、JS 沙箱、插件运行时接口
├── plugin-sdk/           [已落地] 插件 SDK 接口（DEX 加载路径另议，见 §6）
├── platform-linux/       [待建] 平台适配层：路径、密钥、媒体、SVG 渲染、剪贴板、文件选择、通知
├── app-desktop/          [待建] Compose Multiplatform 桌面外壳 + 去 Android 化的 AppViewModel
└── cli/                  [可选] 无 UI 命令行/本地服务，用于快速验证核心闭环与 CI 冒烟
```

依赖方向：`app-desktop` → `platform-linux` → `core` → `plugin-sdk`；`core` 不反向依赖任何平台模块。

## 4. Android → Linux 平台适配清单

| 能力 | Android 现状 | Linux 方案 | 备注 |
|---|---|---|---|
| 数据目录 | `Repository` 用 `Context.filesDir`（`data/`、`attachments/`） | XDG 目录：`$XDG_DATA_HOME/aict`（默认 `~/.local/share/aict`），保持 `data/sessions`、`attachments`、`plugins` 子结构 | 保持 JSON 结构与导出格式 v2 不变 |
| API Key 加密 | `SecretStore`：Android Keystore AES-256-GCM + SharedPreferences | 优先桌面密钥环（libsecret / `secret-tool`），降级 JVM PKCS12 KeyStore 或加密文件；保留 `enc:` / `plain:` 读取兼容 | 需处理无 Keyring 环境（无头/服务器） |
| 媒体导入与录音 | `Media.kt`：`Bitmap`/`BitmapFactory`/`ExifInterface`/`MediaMetadataRetriever`/`AudioRecord`/`MediaRecorder`、`contentResolver`、`Uri` | `java.nio.file.Path`；图片用 ImageIO/AWT（EXIF 用 metadata-extractor）；录音用 `javax.sound.sampled` 写 16k WAV；视频时长用 FFmpeg/JavaCV | 文件选择换 AWT/GTK 对话框或 Compose 文件选择器 |
| SVG 离屏渲染 | `SvgRenderer`：`android.graphics.Bitmap/Canvas` + `androidsvg-aar` | Batik / JSVG / Skiko 渲染为 BufferedImage 再编码 PNG；`sanitize` 与裁边逻辑可保留 | `trimUniformBackground` 改为对 BufferedImage 操作 |
| 剪贴板/分享/外链 | `ClipboardManager`、`FileProvider`、`Intent` | AWT `Toolkit` 剪贴板、`Desktop.open` / `xdg-open` | 导出文件直接给路径 |
| 插件私有存储 | `PluginManager` 使用 `SharedPreferences("aict_plugin_storage_<id>")` | `plugins/<id>/storage.json` 或 `.properties` | 替换 `ctx.storage` 读写实现 |
| 插件 ZIP 安装 | `Uri` + `contentResolver` + `ZipInputStream` | `Path` + `ZipInputStream`，主体安装/校验/依赖/权限逻辑沿用 | `PluginManager` 去 `Context` 化后可大部分复用 |
| DEX 插件 | `dalvik.system.DexClassLoader` 加载 `classes.dex` | Linux JVM 不支持 DEX：仅保留 JS 插件；如需原生插件改 JAR + `URLClassLoader`（新格式）或明确桌面端不支持 | 涉及插件文档、签名/沙箱、权限模型 |
| 插件 HTML 面板 | `AndroidView` + `WebView` + `window.AictPanel` | JCEF 内嵌（包体大）或系统浏览器 + 本地 HTTP 桥接；短期可降级为只读/外部打开 | 网络仍须走 `AictPanel → 插件处理器 → ctx.http` 白名单 |
| Markdown / LaTeX | Compose 组件 + `io.github.huarangmeng:latex-renderer` | Compose Multiplatform 下验证 `latex-renderer` 兼容性；不兼容则换 CMP 兼容库或预渲染为图片/SVG | 需要先做技术 Spike |
| 协程主调度 | `kotlinx-coroutines-android`（`Dispatchers.Main`） | `kotlinx-coroutines-swing`（`Dispatchers.Swing`） | 仅换依赖与 import |
| 主题/窗口 | Material You 动态取色、`enableEdgeToEdge`、`WindowCompat`、`BackHandler` | 保留亮/暗/自定义主色；移除动态取色与系统栏适配；返回改为导航栈/快捷键 | `Theme.kt` 需重写 |
| ViewModel / 生命周期 | `AndroidViewModel(Application)`、`Looper`、`contentResolver`、`Build.VERSION` | 纯 Kotlin 协程作用域 + 状态容器；`Uri`→`Path`；`Looper` 判断删除；平台信息换 `os.name/os.version` | `AppViewModel` 3.7k 行业务状态机/工具循环基本可复用 |

## 5. 分阶段实施计划

### P0 · 核心抽离（已完成）
- 建立 `linux/` 独立 Gradle 工程与 `core`/`plugin-sdk` 模块。
- 搬运无 Android 依赖的源码与 8 个纯 JVM 测试类，剔除 DEX 运行时。
- 达成：`./gradlew -p linux test` 55 项通过。

### P1 · 平台适配层 + 最小可运行闭环
- 定义平台接口：`AppPaths`、`AppStorage`、`SecretStore`、`MediaGateway`、`SvgRenderer`、`Clipboard`、`FilePicker`、`Notifier`。
- 迁移 `Repository`（构造函数接收数据根目录）、`PluginManager`（去 `Context`/`SharedPreferences`，保留安装校验、权限矩阵、钩子/IPC 分发逻辑）、`SvgRenderer`、`Media`、`SecretStore`。
- 新增轻量 `cli` 入口：配置提供商 → 流式对话 → 工具循环（`run_js`/`draw-*`/`draft`/`reply`）→ 导出/导入 → 插件 zip 安装与工具调用。
- 验收：CLI 全链路跑通；原有 55 个核心测试 + 新增平台适配测试全部通过。

### P2 · 桌面 UI（Compose Multiplatform）
- 迁移主题 → `Markdown.kt`（含公式渲染 Spike）→ 聊天页 → 提供商/设置/上下文面板 → 插件管理页。
- 解耦 `AppViewModel`：移除 Android 入口类型，保留状态机、工具循环、上下文压缩、插件宿主 API（`PluginAppHost`）。
- 桌面交互：文件选择/拖放、快捷键、多窗口或标签页、通知。
- 验收：覆盖 Android 现有页面功能的主体（聊天、提供商、设置、上下文、插件管理、导出导入），UI 冒烟通过。

### P3 · 插件与扩展能力补齐
- JS 插件全量回归：钩子（before/after request/tool、onContextBuild、onError）、IPC、自定义协议、动作/主题、权限开关。
- HTML 面板容器选型落地（JCEF 或系统浏览器桥）。
- 明确 DEX 插件去留：桌面端不支持，或新增 JAR 插件格式并重新设计加载/隔离。
- 重新评估 Rhino `allowJava` 权限语义（见 §6）。

### P4 · 打包、发布与兼容
- 产物：`tar.gz` / AppImage / deb（可选 jlink 裁剪运行时），附带桌面启动器与图标。
- 数据迁移：直接读取 Android 端导出的 JSON（含旧附件 base64），验证附件还原与路径重写。
- CI：GitHub Actions（Linux）执行 `core` 测试、构建、CLI 冒烟与 UI 冒烟。

## 6. 关键风险与待决策项

1. **UI 技术路线**：推荐 Compose Multiplatform（与现有 Jetpack Compose 代码/心智最接近）；备选“本地服务 + Web 前端（Tauri/浏览器）”。需在 P2 前完成 **LaTeX 渲染库兼容性 Spike**。
2. **DEX 插件二进制兼容**：DEX 是 ART 专属，桌面无法直接加载。建议明确为 Android-only 特性，桌面仅支持 JS 插件；若必须支持原生插件，需另立 JAR 插件格式与安全模型。
3. **Rhino `allowJava` 安全语义**：Android 上等同“应用内任意代码执行”，桌面端将等同访问任意 JVM 类与宿主机文件；需重新定义默认值、权限提示与沙箱边界（默认关闭、显式授权）。
4. **密钥存储**：桌面无 Android Keystore；无密钥环环境需降级方案与明确提示，避免静默明文存储。
5. **媒体能力缺口**：视频时长/缩略图、音频转码需引入 FFmpeg 等原生依赖，影响包体与分发。
6. **文件系统差异**：Linux 大小写敏感/权限位/路径分隔符，需统一使用 `java.nio.file.Path`，避免沿用字符串拼接。
7. **仓库现状**：当前为浅克隆（仅一个 grafted 提交），后续迁移以当前 HEAD 为准；Android 侧更新需同步评估是否回填 `core`。

## 7. 验证与验收总览

| 阶段 | 验证方式 | 通过标准 |
|---|---|---|
| P0（已完成） | `./gradlew -p linux test` | 55/55 通过 |
| P1 | 单测 + CLI 端到端脚本 | 对话/工具/导出导入/插件安装全链路成功 |
| P2 | Compose UI 测试 + 手工 checklist | 核心页面功能对齐 Android 版 |
| P3 | 插件回归测试 | JS 插件钩子/IPC/协议/权限矩阵全部通过 |
| P4 | 安装包冒烟（干净环境） | 可安装启动、数据导入、离线可运行 |
