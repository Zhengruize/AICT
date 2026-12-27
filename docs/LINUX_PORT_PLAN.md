# AICT Linux 桌面端移植方案

> 状态：**P0 纯 JVM 核心抽离、P1 平台适配层、P2 GTK4 桌面外壳（初版）均已落地并验证**。
> 相关：Android 工程见仓库根目录，Linux 工程见 [`linux/`](../linux/)。

## 1. 目标与边界

**目标**：把 Android 客户端 AICT 迁移为可在 Linux 桌面（x86_64 / arm64）原生运行的 JVM 应用，保留本地优先、多协议 API、工具循环、上下文管理、插件体系，并兼容现有会话导出/导入格式（format v2）。

**非目标**：账号体系、云同步、遥测；Windows / macOS / iOS（架构留出扩展空间）。

**总体策略**：*核心复用 + 平台适配层 + 新 GTK4 外壳*；Android 工程保持不变、可继续独立构建；Linux 侧在独立工程 `linux/` 中演进。

## 2. 模块结构与现状

```
linux/
├── core/              Kotlin/JVM 17：模型、协议、上下文、工具、AppViewModel、Repository、PluginManager
├── platform-linux/    Kotlin/JVM 17：SecretStoreLinux、MediaLinux、SvgRendererBatik
├── app-gtk/           Kotlin/JVM 22 + Java-GI 0.12.2：GTK4 / libadwaita / WebKitGTK 桌面外壳
├── plugin-sdk/        纯 Java 17：插件 SDK 接口（DEX 加载器暂不支持）
└── settings.gradle.kts / build.gradle.kts（Gradle 9.8.2 Wrapper）
```

| 模块 | 状态 | 说明 |
|---|---|---|
| `core` | ✅ 12,264 行 | 搬运 8 个纯 JVM 源文件 + 迁移 Repository / PluginManager / AppViewModel，并新增平台接口（SecretStore / MediaGateway / SvgRenderer）与 AppPaths |
| `platform-linux` | ✅ 850 行 | secret-tool + 主密码加密降级、ImageIO + JavaCV/FFmpeg 媒体、javax.sound 录音、Apache Batik SVG 渲染 |
| `app-gtk` | ✅ 3,893 行 Kotlin + 前端资源 | libadwaita 侧栏外壳 + 各页面 + 本地 HTTP 资源/桥接服务 + WebKitGTK 聊天/文档/插件面板 |
| `plugin-sdk` | ✅ 原样保留 | Linux 端拒绝 DEX 插件，接口仅为兼容保留 |

### 构建与验证

```bash
# 全部单元测试（core 85 + platform-linux 28 + app-gtk 2 = 115 项）
./gradlew -p linux test
# 构建可执行发行目录
./gradlew -p linux :app-gtk:installDist
# 启动桌面应用
./linux/app-gtk/build/install/app-gtk/bin/app-gtk
# 构建 Linux 发布包（jlink 运行时 + 便携 tar.gz + .deb）
./gradlew -p linux :app-gtk:packageLinux
# 产物：linux/app-gtk/build/dist/aict-linux-6.0.0.tar.gz
#       linux/app-gtk/build/dist/aict_6.0.0_amd64.deb
# 无显示环境冒烟（Xvfb）；容器内若禁用 user namespace 需关闭 WebKit 沙箱
XDG_DATA_HOME=/tmp/aict/data XDG_CONFIG_HOME=/tmp/aict/config \
  WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1 \
  xvfb-run -a ./linux/app-gtk/build/install/app-gtk/bin/app-gtk --smoke
```

当前测试结果：**115 tests, 0 failures**。`packageLinux` 会同时生成 `SHA256SUMS`；GitHub Release 标签为 `v6.0.0-linux`，CI 工作流 `.github/workflows/linux-ci.yml` 自动执行测试、冒烟与打包。冒烟测试会依次安装示例插件并打开插件管理/详情/权限/开发文档/HTML 面板、聊天页、关于页：
- `SMOKE_WEB_CHECK`：验证 WebView 实际渲染 Markdown + KaTeX（`katex:1`、`AictMd`/`aictPush` 可用）；
- `SMOKE_PANEL_CHECK`：在 WebKit 内真实执行 `AictPanel.getConfig()`、`storageSet/Get`、`call('echo')`，验证同步 XHR 桥与 token 鉴权；
- `SMOKE_DOCS_CHECK`：验证插件开发文档 Markdown 渲染。
打包后的 tar.gz 与 .deb 内的 jlink 运行时均用同一 `--smoke` 验证通过。

## 3. 已落地的关键决策

| 项 | 决策 |
|---|---|
| 分支/工程关系 | `linux/` 独立演进；Android 工程不动 |
| JDK 目标 | core / platform-linux 保持 **Java 17**；仅 `app-gtk` 使用 **Java 22 字节码**（本机 JDK 25 编译运行，因 Java-GI 最低要求 Java 22） |
| 数据/配置目录 | XDG：数据 `~/.local/share/aict`（sessions/attachments/plugins/plugin-files/plugin-storage）；配置 `~/.config/aict`（config.json、secrets.enc）；支持 `XDG_DATA_HOME` / `XDG_CONFIG_HOME` 覆盖 |
| API Key 存储 | 优先 `secret-tool` 系统密钥环；不可用时降级主密码加密文件（PBKDF2-HMAC-SHA256 + AES-256-GCM，0600 权限）；主密码来自 `AICT_MASTER_PASSWORD`，缺失时明确报错不落明文；`MasterPasswordProvider` 接口留给 GTK 弹窗实现 |
| 插件管理 | 迁入 core；私有存储改 `plugin-storage/<id>.json`；支持 `installFromPath(Path)`；**DEX 插件安装/加载时明确拒绝**（仅支持 JS 插件） |
| 媒体 | 图片解码/缩放/透明压平/JPEG 用 ImageIO + AWT，EXIF/旋转元数据用 JavaCV；音频/视频时长用 JavaCV/FFmpeg（仅引 `linux-x86_64` 与 `linux-arm64` native 包）；录音用 `javax.sound.sampled` 写 16kHz WAV |
| SVG | Apache Batik 1.20 渲染为 PNG / BufferedImage；`SvgRenderer` 在 core 为接口，Linux 实现放 platform-linux |
| ViewModel | `AppViewModel` 原类名与 `AppUiState`/`Route`/`StreamPhase` 结构保留，迁入 core；改为构造函数注入 `CoroutineScope/Repository/SecretStore/PluginManager/MediaGateway/SvgRenderer/AppPaths/isUiThread`，实现 `AutoCloseable`，原 `Uri` 参数改为 `Path` |
| 插件 `app.info` | 兼容旧字段：`packageName=com.aichat.terminal`、`sdkInt=0`、`filesDir`/`pluginsDir` 为 XDG 实际路径，新增 `platform="linux"` |
| 界面技术路线 | GTK4 + libadwaita（Java-GI `gtk`/`adw`/`webkit` 0.12.2）；`AdwNavigationSplitView` 侧栏 + `AdwNavigationView` 路由栈 |
| Markdown / LaTeX | WebKitGTK 全量渲染：本地打包 `marked 15` + `KaTeX 0.16.22`（含字体，完全离线），`md.js` 处理 `$...$`/`$$...$$`/`\(...\)`/`\[...\]` |
| 插件 HTML 面板 | WebKitGTK 内嵌 WebView；本地 HTTP 服务（127.0.0.1 随机端口）提供静态资源 + AictPanel 同步桥（`web/panel-bridge.js` 同步 XHR）；面板路径与桥接请求强制携带随机 `token`，面板响应带 CSP `default-src 'self' ...; connect-src 'self'` 限制外联 |
| 主密码交互 | `GtkMasterPasswordProvider`：环境变量优先，否则在后台线程触发 GTK 主密码弹窗并缓存；API Key 读取改为后台异步预加载，避免阻塞主线程 |
| 对话多选 | 对话列表支持多选模式：全选/取消全选、批量导出 JSON、批量删除 |
| 打包 | `:app-gtk:packageLinux`：jlink 运行时（75MB）+ 便携 tar.gz + `.deb`（含 `.desktop` 与 SVG 图标）；启动脚本带 `--enable-native-access=ALL-UNNAMED` |
| 聊天页交互 | 消息内容/思考过程/工具卡片/素材 SVG/附件图片由 WebView 渲染；复制、编辑并分支、重新生成、外链通过 `window.webkit.messageHandlers.aict` 异步回传宿主 |

## 4. P1/P2 已完成的功能页

- **主窗口**：AdwNavigationSplitView 侧栏（对话 / 提供商 / 设置）+ 右侧 NavigationView 路由栈；Toast 提示；全局插件弹窗（ask/confirm/input/select/multiSelect/info）与插件安装确认（SHA-256、权限与高风险提示）由状态流驱动。
- **对话列表**：会话搜索（标题/内容/工具素材）、新建、打开、重命名、AI 生成标题、系统提示词与草稿模式、导出 JSON、删除、模型切换；**多选模式**（全选/取消全选、批量导出、批量删除）。
- **聊天页**：WebView 会话流（Markdown/LaTeX/思考折叠/工具卡片/素材/搜索来源/错误/用量），流式状态，附件添加（图片/PDF/文本/音频/视频自动识别）、录音（WavRecorder）、发送/停止、编辑并分支、重新生成、重命名/提示词/上下文与压缩/会话信息/导出/清空/删除/当前模型参数、工具与调用设置（搜索模式、调用方式、7 个工具开关、draft 开关）。
- **提供商**：模型提供商列表（启用开关/编辑/删除/从模板新增）、联网搜索列表（当前切换/编辑/删除/新增 DeepSeek 与 Tavily）、插件自定义分类页；提供商编辑（名称/BaseURL/协议/API Key/请求头 JSON/启用/测试连接/拉取模型/模型增删改与能力、窗口、参数）；搜索服务编辑（名称/端点/Key/条数/参数/测试搜索/删除）。
- **设置**：主题（跟随系统/浅色/深色 + 自定义主色 CSS）、全局系统提示词、AI 生成标题、最大工具轮次、draft 重试次数、上下文策略入口、导出全部/导入会话/清空全部会话、插件管理/权限/文档/关于入口。
- **上下文与压缩**：自动压缩开关、保留轮数、软/硬阈值、预算计算展示、摘要模型选择（跟随当前模型或跨提供商指定）；会话内上下文面板（分区用量、编辑/清空摘要、立即压缩）。
- **插件**：安装 zip（FileDialog → 确认框）、启用/停用、卸载、详情（配置表单 text/textarea/password/switch/number/select、工具/钩子/面板/动作/主题/提供商/协议/分类/IPC/日志）、权限矩阵与逐功能开关、恢复默认权限、插件开发文档（markdown 渲染）、HTML 面板（WebKitGTK + AictPanel 桥 + token 鉴权）。
- **关于**：版本、技术栈、开源地址、许可证、隐私说明。
- **打包**：`packageLinux` 产出 tar.gz 与 `.deb`（jlink 运行时、桌面文件、SVG 图标、LICENSE）。

## 5. 已知差异与后续（P3+）

1. **DEX 插件**：Linux 端不支持，安装时明确报错（按既定决策拒绝）。
2. **AppImage**：本机无 `appimagetool`，当前只产出 tar.gz 与 `.deb`；如需 AppImage 可后续在装有工具链的环境补充 Gradle 任务。
3. **WebKit 沙箱**：普通桌面可正常工作；在禁用 user namespace 的容器/受限环境需设置 `WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1`（未默认关闭沙箱）。
4. **插件面板安全边界**：外部网络由 CSP 限制而非网络命名空间；AictPanel 为同源本地 HTTP 同步桥（127.0.0.1 随机端口 + 随机 token）。
5. **未迁移的 Android 测试**：原仓库 20 个依赖 Compose UI 的 Robolectric/UI 测试未迁移（不适用于 GTK4），核心逻辑测试已迁移并新增平台/服务/桥接测试（core 85 + platform-linux 28 + app-gtk 2）。
6. **交互覆盖**：GTK 页面通过 Xvfb 冒烟顺序打开验证（聊天 WebView、插件详情/权限/文档/面板、关于），但文件选择器/弹窗点击/主密码弹窗/真实麦克风录音仍缺少自动化点击测试，需要在桌面环境人工走查。
7. **系统依赖**：运行需要 GTK 4.14+、libadwaita 1.5+、WebKitGTK 6.0、可选 `secret-tool`（libsecret）；运行时由包内 jlink（Java 25 模块）提供。
