# 开发与测试

> 返回 [主 README](../README.md) · 技术实现见 [技术参考](TECHNICAL.md) · 插件开发见 [插件开发文档](PLUGINS.md)

本文件包含仓库结构、工具链、构建命令与测试清单。运行单元测试需要 **JDK 21**（LaTeX 渲染库以 Java 21 字节码发布）；请在本地配置 `ANDROID_HOME` / `ANDROID_SDK_ROOT` 指向 Android SDK（Platform 37.2、Build-Tools 37.0.0）。

## 工程结构与构建

```
AIChatTerminal/
├── app/src/main/java/com/aichat/terminal/
│   ├── MainActivity.kt          入口 + 根路由 + 底部导航
│   ├── AppViewModel.kt          应用状态、会话、生成与工具循环、工具执行、导出导入
│   ├── context/ContextEngine.kt  上下文 token 估算、窗口预算、轮次切分、瘦身/摘要/裁剪规划（纯计算）
│   ├── data/                    Models、Presets、SecretStore（Keystore）、Repository（JSON 存储/导出导入/会话搜索）
│   ├── net/ApiClient.kt         三协议请求构建 + SSE 流解析 + 工具调用解析 + 模型列表
│   ├── net/SearchClient.kt      DeepSeek 搜索 / Tavily
│   ├── tools/SvgRenderer.kt     AndroidSVG 校验 / 渲染 PNG
│   ├── tools/Diagrams.kt        图表与流程图 SVG 生成器
│   ├── tools/JsRunner.kt        run_js 的 Rhino 沙箱执行器 + aict SDK 桥
│   ├── tools/Tooling.kt         工具定义（JSON Schema）、系统提示与参数解析
│   ├── tools/plugin/            插件清单/运行时（JS Rhino 沙箱、DEX DexClassLoader）、PluginManager、存储与安装校验
│   ├── util/Media.kt            图片压缩、文件导入、WAV 录音、缩略图
│   └── ui/                      theme、components（Markdown/公式/表格/消息/工具卡片/参数面板/模型选择）、screens
├── plugin-sdk/                  DEX 插件 SDK（AictDexPlugin / DexPluginHost 纯 Java 接口）
├── docs/PLUGINS.md              插件开发文档
├── docs/CONTEXT_MANAGEMENT_PLAN.md  上下文管理规划（预算 / 瘦身 / 摘要 / 路线）
├── app/src/test/                119 个测试
├── gradlew / gradle/wrapper     Gradle 9.8.2 Wrapper
└── settings.gradle.kts / build.gradle.kts / app/build.gradle.kts
```

- 工具链：JDK 17+（编译目标 Java 17）；**运行单元测试需 JDK 21**（LaTeX 渲染库以 Java 21 字节码发布）；Android SDK Platform 37.2、Build-Tools 37.0.0、Gradle 9.8.2、AGP 9.5.3、Kotlin 2.5.0
- 主要依赖：Compose BOM 2026.12.00、OkHttp 5.5.1、kotlinx-serialization 1.13.0、`io.github.huarangmeng:latex-renderer:1.9.0` + `latex-fonts-katex:1.9.0`、`com.caverock:androidsvg-aar:1.4`、`org.mozilla:rhino:1.7.15.1`（run_js）

```bash
# 构建 Release APK（仓库不含签名密钥，默认回退 debug 签名；配置 keystore/aichat-terminal.jks 后使用发布签名）
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk

# 运行测试（需要 JDK 21）
./gradlew :app:testDebugUnitTest
```

- 发布签名：把 keystore 放到 `keystore/aichat-terminal.jks`，通过环境变量 `AICHAT_KEYSTORE_PASSWORD`、`AICHAT_KEY_ALIAS`、`AICHAT_KEY_PASSWORD` 提供密码（未设置时自动回退到 debug 签名）。**注意：密钥文件与密码均不提交到仓库。**
- 未开启 R8（`isMinifyEnabled = false`）。

### 测试（119 个）

| 测试类 | 数量 | 覆盖内容 |
|---|---|---|
| `ApiClientTest` | 13 | Base URL 归一化；三协议请求体构建（system、历史合并、多模态、params 保护字段）；三协议 SSE（文本 / reasoning / usage / 错误 / fallback）；**工具定义与工具历史三协议构建**；**三协议流式工具调用解析** |
| `LogicTest` | 7 | 能力推断；预置提供商与搜索服务；附件能力随协议变化；Markdown 解析（表格、块级公式、引用递归、行内公式与货币符号区分、代码块不解析 `$`）；导出 roundtrip；配置迁移 |
| `ToolingTest` | 5 | 工具列表随搜索模式 / 模型视觉能力 / 用户开关变化（含 `run_js` 与草稿工作流工具）；**三种调用方式下的工具下发、SDK 工具集合与提示词**；素材编号格式；图表 SVG（5 种类型 + 校验失败）；流程图 SVG（TD / LR、形状、错误引用校验） |
| `JsRunnerTest` | 12 | Rhino 执行器：算术 / 数组 / 对象 / BigInt、最后一个表达式返回、语法与运行时错误行号、死循环超时、Java 类访问被沙箱拦截、输出截断、空代码/超长代码；aict SDK 桥参数与返回值一致性、错误抛出/捕获、非白名单工具拒绝 |
| `SearchClientTest` | 6 | 搜索端点归一化；DeepSeek / Tavily 请求体与结果解析；本地 HTTP 往返；错误信息；上下文块生成 |
| `RepositoryTest`（Robolectric） | 3 | 导出 / 导入往返（附件、usage、思考过程、error、上下文摘要与诊断、格式版本 2）、ID 冲突、非法输入；会话元数据（空会话过滤、Markdown 预览纯文本化）；**会话搜索**（标题/正文/过程文字/工具素材、大小写不敏感、片段、按更新时间排序） |
| `PluginIpcTest` | 5 | 插件间通信：emit/on 有序事件广播与 from 载荷、expose/callPlugin 点对点调用、provides/consumes 白名单与 ipc 权限及逐事件/通道开关、保留事件名与 64KB 载荷上限、循环调用检测与非法清单拒绝 |
| `SummaryModelTest` | 4 | 摘要模型解析：跟随当前模型、跨提供商指定、旧配置仅模型 id 在当前提供商内解析、配置失效/提供商缺失回退当前模型 |
| `ContextEngineTest` | 11 | 上下文引擎纯计算：文本/附件/图片/工具估算；预算与软硬阈值（默认 32K、自定义窗口、`maxOutput` 预留、比例配置）；轮次切分与摘要覆盖边界对齐/id 回退；瘦身规则（最近 2 轮图像保留、6 轮外附件降级与工具结果截断、占位与省略标记）；超硬阈值触发摘要、摘要覆盖后历史替换与 system 纪要；关闭自动压缩整轮裁剪与 `allowDrop` 降级；系统提示超预算拦截；当前轮强制截断；摘要输入渲染/提示词/清理；**recall_context 本地历史检索（命中片段、limit、工具结果、无结果）** |
| `ContextManagementTest`（Robolectric） | 3 | 端到端：手动压缩 8 轮会话（调用摘要模型、摘要落盘且原文保留、后续请求只发摘要+最近 2 轮、编辑/清空摘要后恢复完整历史）；小窗口 8 轮长会话自动压缩（1 次摘要 + 1 次聊天，注入摘要、覆盖前 7 轮、真实/估算 token 写回、摘要落盘）；关闭自动压缩时只发 1 次聊天、整轮裁剪最旧轮次并记录丢弃消息 id |
| `ContextUiTest`（Robolectric + Compose UI） | 3 | 会话列表放大镜搜索（输入关键词 → 命中说明 → 点击结果打开会话）；对话页菜单「上下文与压缩」面板（预算与分区、自动压缩、摘要区、可压缩条数）；设置 → 上下文与压缩页（预算/策略/摘要模型选择器搜索并跨提供商选择 DeepSeek V4 Pro、恢复默认） |
| `MarkdownRenderTest`（Robolectric + Compose UI） | 2 | Markdown 表格 / 引用 / 行内公式 / 块级公式渲染（不显示原始管道符与定界符）；生成的图表 / 流程图 / 自定义 SVG 经 AndroidSVG 渲染为位图与 PNG base64 |
| `AppSmokeTest`（Robolectric + Compose UI） | 1 | 端到端：新会话 → 配置 → 设置（CRT 已移除、存在自定义主题色）→ 模型选择 → 参数保存 → 本地 SSE 流式对话（`draft → reply`）→ 思考过程折叠 → 长按编辑并创建分支 |
| `WebSearchSmokeTest`（Robolectric + Compose UI） | 1 | 提供商 → 搜索中配置搜索端点 → 切回模型填 DeepSeek → 聊天页仅有搜索模式 chip（无搜索服务切换）→ 切换「强制」→ 搜索并回答 → 校验搜索请求、system 搜索上下文、请求包含全部工具定义、界面显示来源数量 |
| `ToolLoopSmokeTest`（Robolectric + Compose UI） | 1 | 端到端四轮工作流：`draw-chart` 生成 `chart_001_01` → `draft` 打草稿 → `add_assets` 按上下文插入素材 → `reply` 发布答复并结束循环；校验请求历史中的工具结果与素材编号 |
| `CollapsibleCardsTest`（Robolectric + Compose UI） | 3 | 工作过程总卡片整体折叠、点击展开后内部卡片默认折叠与手动展开；多轮助手消息合并展示（单一总结、合计 token、执行顺序 思考 → 过程文字 → 工具 → 答复）；执行中自动展开、结束后自动折叠并显示用时 |
| `RunJsSdkSmokeTest`（Robolectric + Compose UI） | 1 | 端到端：`run_js` 内用 JS 计算坐标并调用 `aict.drawSvg` / `aict.drawChart`（同轮素材编号 `svg_001_01`、`chart_001_02`）→ `draft` → `add_assets` 引用 SDK 素材 → `reply`；校验请求历史中的 run_js 结果与 SDK 汇总、界面卡片与素材图 |
| `JsOnlyModeSmokeTest`（Robolectric + Compose UI） | 1 | 端到端：聊天页「调用：两者」下拉切换为「仅 JS 调用」→ 请求中 `tools` 只有 `run_js` → 一次 `run_js` 内通过 `aict.drawSvg → aict.draft → aict.addAssets → aict.reply` 完成工作流并发布，不再请求模型；校验提示词与最终素材图 |
| `PluginManagerTest`（Robolectric） | 9 | 插件 zip 安装/升级保留配置、工具执行（对象返回/config 类型/storage）、beforeRequest 与 afterTool 钩子、提供商预设（含 params 对象归一化）、面板文件与处理器、网络白名单拒绝、JS 报错、启停/卸载清理、zip-slip 与非法清单拒绝、嵌套顶层目录剥离；**minHostVersion / dependencies 校验与卸载保护**；**常驻 JS 顶层状态跨调用保留与并发串行** |
| `PluginToolingTest` | 3 | 插件工具在「两者 / 仅 JS / 仅一般」三种调用方式下的直接下发与 SDK 集合、`aict.call` 提示词 |
| `PluginSmokeTest`（Robolectric + Compose UI） | 1 | 设置 → 插件管理 → 安装测试用文字工具箱 zip（`app/src/test/resources/sample-plugins`）→ 列表展示 → 详情页（配置、工具、钩子、面板、日志） |
| `PluginChatSmokeTest`（Robolectric + Compose UI） | 1 | 端到端：安装测试用文字工具箱 zip → 模型调用 `plugin_com_aict_sample_toolbox_word_count` → `draft → reply`；校验系统提示词含 beforeRequest 追加前缀、插件工具结果经 afterTool 改写 |
| `SessionMultiSelectTest`（Robolectric + Compose UI） | 1 | 会话列表预览剥离 Markdown 格式符；长按卡片进入多选 → 全选 → 批量删除并确认 → 列表空态且磁盘无残留 |
| `DraftModeTest`（Robolectric） | 5 | 取消勾选 draft 模式后不下发工作流、普通文字直接作为答复；勾选时未 reply 自动重试（提示历史）并在耗尽后降级为正式答复、累计 token；重试后 draft→reply 恢复发布；`ask_user` 等待时间不计入工作过程用时；默认值 / 强引导注入 / 提示词对话框保存 draft 开关 |
| `PluginV4Test`（Robolectric） | 7 | 权限矩阵与功能开关（14 权限、单工具/钩子/动作关闭、恢复默认）、无域名限制网络与 filesystem 读写及关闭权限拒绝、Java 互操作开关、宿主 API 委派与权限拦截、beforeTool skip/参数改写 + beforeRequest 替换提示词/合并 params + generateTitle + 事件钩子 + 动作/主题/协议注册、自定义协议经 ApiClient 流式解析与工具事件；插件工具经 tools.call 嵌套调用另一插件工具无死锁 |
| `PluginHostInstallTest`（Robolectric） | 1 | `plugins` 权限默认规则（未声明不授予、声明后授予、权限矩阵关闭立即拒绝）、`plugins.install` 仅允许插件私有目录内的 zip、文件不存在/越权路径报错且不触达宿主、合法 zip 经宿主信封返回 |
| `ProviderHubTest`（Robolectric + Compose UI） | 1 | 提供商页：模型/搜索顶部切换 → 搜索页新增自定义 Tavily 搜索服务并保存 → 删除 → 安装注册 `registerCategory` 的插件后出现新分类、点击条目回调并提示 → 关闭分类功能开关后分类从顶部消失 |
| `AskUserToolTest`（Robolectric） | 3 | 原生 `ask_user` 工具：工具清单与提示词（一般模式下发、仅 JS 模式不下发、关闭开关不下发）；经宿主 `tools.call` 阻塞调用 → 预设选项 / 自定义文本优先 / `allowCustom=false` / 取消，校验返回 JSON 与 `answered` 语义；`run_js` 内 `aict.askUser` 阻塞后在同一脚本里按回答走分支 |
| `PluginJsEngineTest` | 1 | 常驻 Rhino 引擎：顶层状态跨调用保留、串行执行、死循环超时后重建作用域、关闭后拒绝调用 |
| `PluginHooksTest`（Robolectric） | 1 | 端到端 `onContextBuild`（预算/分区/模型字段）与 `onError`（工具失败 stage=tool、模型 HTTP 500 stage=model）观察钩子触发与插件存储落盘 |
| `PluginDialogTest`（Robolectric） | 3 | 插件 `ctx.ui.ask` 阻塞等待：预设选项 / 自定义文本优先 / 取消三种回答并校验返回 JSON；`ctx.ui.dialog` 的 info / confirm / input / select / multiSelect 解析与回答、选项顺序与多选拼接；对话框超时自动取消、`ui` 权限关闭拒绝、非法类型报错 |

