# 开发与测试（Linux 桌面版）

> 返回 [主 README](../README.md) · 功能与机制见 [技术参考](TECHNICAL.md) · 移植决策见 [Linux 移植方案](LINUX_PORT_PLAN.md)

本文件说明 Linux 桌面版（`AICT_Linux` 分支）的工程结构、系统依赖、构建/测试/打包与冒烟验证方式。Android 版源码位于本仓库的 `main` 分支；本分支保留 `app/` 等 Android 目录仅作上游对照，Linux 构建不依赖 Android SDK。

## 环境要求

- **JDK 22+**（开发验证使用 JDK 25；`core` / `platform-linux` 字节码目标为 Java 17，`app-gtk` 使用 Java 22 字节码以运行 Java-GI）
- Gradle Wrapper 9.8.2（仓库自带 `gradlew`，无需单独安装 Gradle）
- 运行/冒烟所需 Linux 原生库（Debian / Ubuntu）：

```bash
sudo apt-get install -y \
  libgtk-4-1 libadwaita-1-0 libwebkitgtk-6.0-4 \
  libgl1 libegl1 libx11-6 xvfb libsecret-tools
```

- 编译本身只需要 JDK 与 Gradle（Java-GI 的 jar 由 Maven Central 解析）；运行 GTK 应用与 `--smoke` 需要上述 GTK4 / libadwaita / WebKitGTK 6.0 运行库。
- `secret-tool` 为可选依赖：不可用时自动降级为主密码加密文件；CI/无头环境可设置 `AICT_MASTER_PASSWORD`。
- 在禁用 user namespace 的容器中运行 WebKitGTK 需设置 `WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1`。

## 工程结构

```
linux/
├── core/                  Kotlin/JVM 17：模型、协议、上下文引擎、工具、AppViewModel、Repository、PluginManager
│   ├── src/main/kotlin/com/aichat/terminal/
│   │   ├── AppViewModel.kt        应用状态、会话、生成与工具循环、插件宿主桥接、导入导出
│   │   ├── data/                  Models、Presets、Repository（XDG 存储）、AppPaths、SecretStore 接口
│   │   ├── net/                   ApiClient（三协议 + SSE + 工具调用）、SearchClient
│   │   ├── context/               ContextEngine（估算/预算/瘦身/摘要/裁剪，纯计算）
│   │   ├── tools/                 Tooling、Diagrams、JsRunner、SvgRenderer 接口、plugin/（清单、JS 运行时、IPC）
│   │   └── util/MediaGateway.kt   媒体接口
│   └── src/test/                  85 项单元测试
├── platform-linux/        Kotlin/JVM 17：SecretStoreLinux、MediaLinux、SvgRendererBatik
│   └── src/test/                  28 项测试
├── app-gtk/               Kotlin/JVM 22 + Java-GI 0.12.2：GTK4 / libadwaita / WebKitGTK 桌面外壳
│   ├── src/main/kotlin/com/aichat/terminal/gtk/
│   │   ├── Main.kt / MainWindow.kt   应用入口、侧栏 + 路由栈、全局弹窗
│   │   ├── ChatsPage.kt / ChatPage.kt  对话列表（搜索/多选）与聊天页（WebView + 输入区）
│   │   ├── ProvidersPage.kt          提供商/搜索服务/插件分类列表与编辑
│   │   ├── SettingsPage.kt           设置、上下文与压缩、关于
│   │   ├── PluginsPage.kt            插件管理/详情/权限/文档/HTML 面板
│   │   ├── Dialogs.kt / MasterPassword.kt  对话框、模型选择、插件弹窗、主密码输入
│   │   ├── LocalWebServer.kt         本地 Web 资源 + AictPanel 桥（127.0.0.1 + token）
│   │   ├── Web.kt / Ui.kt            WebKit 封装、GTK 线程调度与控件辅助
│   ├── src/main/resources/web/       聊天/文档前端（marked、KaTeX 与字体、chat.js/docs.js/panel-bridge.js）
│   ├── src/main/resources/plugin-docs.md  内置插件开发文档
│   └── src/test/                      LocalWebServerTest（2 项）
├── plugin-sdk/            纯 Java 17 插件 SDK 接口（DEX 加载在 Linux 端禁用，仅保留兼容）
├── packaging/             aict.desktop、aict.svg、launch.sh、build-deb.sh
└── settings.gradle.kts / build.gradle.kts
```

## 构建、运行与打包

```bash
# 运行全部单元测试（115 项）
./gradlew -p linux test

# 只跑某个测试类
./gradlew -p linux :core:test --tests "com.aichat.terminal.ContextEngineTest"

# 构建可执行发行目录
./gradlew -p linux :app-gtk:installDist
./linux/app-gtk/build/install/app-gtk/bin/app-gtk

# 构建 Linux 发布包（jlink 运行时 + 便携 tar.gz + .deb）
./gradlew -p linux :app-gtk:packageLinux
# 产物：
#   linux/app-gtk/build/dist/aict-linux-6.0.0.tar.gz
#   linux/app-gtk/build/dist/aict_6.0.0_amd64.deb
#   linux/app-gtk/build/linux-dist/aict-linux-6.0.0/   （打包暂存目录）
```

打包说明：

- `:app-gtk:jlinkRuntime` 使用当前 JDK 的 `jlink` 生成裁剪运行时（`java.se`、`jdk.unsupported`、`jdk.httpserver`、`jdk.crypto.ec`、`jdk.zipfs`、`jdk.localedata`）。
- 便携包与 `.deb` 都内置 jlink 运行时，最终用户无需安装 Java。
- `.deb` 元数据由 `linux/packaging/build-deb.sh` 生成（`dpkg-deb --root-owner-group --build`），依赖 GTK4 / libadwaita / WebKitGTK 6.0，推荐 `libsecret-tools`。
- AppImage 暂未提供（构建环境没有 `appimagetool`）。

## 无显示环境冒烟

`--smoke` 会在窗口显示后按顺序执行一组端到端检查并退出（约 8 秒）：

1. 安装示例插件 `com.aict.smoke`（含配置项、HTML 面板与 `echo` 面板处理器）；
2. 依次打开插件管理、插件详情、权限与功能、插件开发文档、HTML 面板、新建对话页、关于页；
3. 在聊天 WebView 内校验 `AictMd` / `aictPush` / KaTeX 公式渲染；
4. 在插件面板 WebView 内真实执行 `AictPanel.getConfig()`、`storageSet/Get/Remove`、`call('echo', ...)`（同步 XHR + token）；
5. 校验插件开发文档 Markdown 渲染。

```bash
XDG_DATA_HOME=/tmp/aict-smoke/data XDG_CONFIG_HOME=/tmp/aict-smoke/config \
  WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1 \
  xvfb-run -a ./linux/app-gtk/build/install/app-gtk/bin/app-gtk --smoke
```

预期在标准输出看到：

- `SMOKE_WEB_CHECK={... "md":"object","push":"function","katex":1 ...}`
- `SMOKE_PANEL_CHECK={"ok":true,"cfg":"{\"foo\":\"bar\"}","v":"smoke_v","r":"{\"ok\":true,..."}` 
- `SMOKE_DOCS_CHECK={"len":36409,"hasSet":"function"}`

打好的 tar.gz / `.deb` 内运行时可用同一命令验证。

## 测试清单（115 项）

| 模块 | 测试类 | 数量 | 覆盖内容 |
|---|---|---:|---|
| core | `ApiClientTest` | 13 | Base URL 归一化；三协议请求构建；SSE 文本/reasoning/usage/错误解析；工具定义与工具历史；流式工具调用解析 |
| core | `AppPathsTest` | 2 | XDG 数据/配置目录解析与目录创建 |
| core | `ContextEngineTest` | 11 | 文本/附件/图片/工具估算、预算与软硬阈值、轮次切分、瘦身、摘要、裁剪、拦截、`recall_context` |
| core | `JsRunnerTest` | 12 | Rhino 执行器算术/数组/对象/BigInt、错误行号、超时、Java 访问拦截、输出截断；`aict` SDK 桥 |
| core | `PluginHostInstallTest` | 1 | `plugins` 权限默认规则与 `plugins.install` 路径限制 |
| core | `PluginIpcTest` | 5 | 插件间事件总线/点对点调用、白名单与权限开关、载荷上限与循环检测 |
| core | `PluginJsEngineTest` | 1 | 常驻作用域、串行执行、超时重建 |
| core | `PluginLinuxBehaviorTest` | 3 | Linux 平台差异：DEX 拒绝、`app.info` 平台字段、路径/存储行为 |
| core | `PluginManagerTest` | 9 | 插件安装/升级、工具、钩子、提供商预设、面板处理器、网络白名单、启停/卸载、zip-slip 与非法清单 |
| core | `PluginToolingTest` | 3 | 插件工具在三种调用方式下的下发与 SDK 集合 |
| core | `PluginV4Test` | 7 | 权限矩阵与功能开关、Java 互操作、宿主 API、自定义协议、嵌套工具调用 |
| core | `RepositoryTest` | 3 | 导出/导入往返（格式 v2）、ID 冲突、非法输入、元数据与会话搜索 |
| core | `SearchClientTest` | 6 | DeepSeek / Tavily 请求与解析、本地 HTTP 往返、错误信息 |
| core | `SummaryModelTest` | 4 | 摘要模型解析与回退 |
| core | `ToolingTest` | 5 | 工具清单、调用方式、素材编号、图表/流程图 SVG 生成校验 |
| platform-linux | `AskUserToolTest` | 3 | `ask_user` 工具与阻塞式提问 |
| platform-linux | `ContextManagementTest` | 3 | 手动/自动压缩端到端、摘要落盘、裁剪记录 |
| platform-linux | `DraftModeTest` | 5 | draft 工作流开关、未 reply 重试与降级、等待时间统计 |
| platform-linux | `MediaLinuxTest` | 6 | 图片导入/缩放/EXIF、文本/PDF/音频/视频导入、MP4 时长（JavaCV 真实编码） |
| platform-linux | `PluginHooksTest` | 1 | 生命周期/观察钩子 |
| platform-linux | `SecretStoreLinuxTest` | 6 | 密钥环优先、主密码加密降级、`secret-tool` 脚本集成测试、错误路径与文件权限 |
| platform-linux | `SvgRendererBatikTest` | 4 | Batik 渲染 PNG / BufferedImage、非法 SVG |
| app-gtk | `LocalWebServerTest` | 2 | 本地 Web 资源、KaTeX/marked 静态文件、面板 HTML 注入与 CSP、token 鉴权、存储/调用桥、路径穿越防护 |

## 调试与环境变量

| 变量 | 用途 |
|---|---|
| `XDG_DATA_HOME` / `XDG_CONFIG_HOME` | 覆盖数据/配置根目录（默认 `~/.local/share/aict`、`~/.config/aict`） |
| `AICT_MASTER_PASSWORD` | 非密钥环环境下直接提供主密码，避免 GTK 密码框 |
| `WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1` | 在禁用 user namespace 的容器/沙箱中启动 WebKitGTK |
| `AICT_SMOKE=1` | 由 `--smoke` 自动设置，用于打印 WebView/面板/文档自检结果 |

更多开发约定见 [CONTRIBUTING.md](../CONTRIBUTING.md)。
