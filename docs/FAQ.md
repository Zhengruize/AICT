# 常见问题（FAQ · Linux 桌面版）

> 返回 [主 README](../README.md) · 完整功能见 [技术参考](TECHNICAL.md) · 打包/构建见 [开发与测试](DEVELOPMENT.md)

## 安装与运行

**支持哪些系统？**
Linux x86_64 桌面（当前发布 `amd64` `.deb` 与 tar.gz；arm64 可从源码构建）。需要 GTK 4.10+、libadwaita 1.4+、WebKitGTK 6.0。Android 版在 `main` 分支。

**在哪里下载？怎么校验？**
在 [Releases](https://github.com/Zhengruize/AICT/releases/tag/v6.0.0-linux) 下载 `aict_6.0.0_amd64.deb` 或 `aict-linux-6.0.0.tar.gz`，同页附 `SHA256SUMS`；下载后可用 `sha256sum -c SHA256SUMS` 校验。

**建议怎么安装？**
Debian / Ubuntu 推荐 `sudo apt install ./aict_6.0.0_amd64.deb`（自动补齐依赖）；或解压 tar.gz 后运行 `./aict-linux-6.0.0/bin/aict`。安装包已内置 jlink Java 运行时，无需系统 Java。

**.deb 提示缺少依赖怎么办？**
确认已启用 universe 仓库并安装：`sudo apt-get install libgtk-4-1 libadwaita-1-0 libwebkitgtk-6.0-4 libgl1 libegl1 libx11-6`；也可用 `sudo apt -f install` 自动修复。

**启动时报 WebKit 沙箱错误（例如在容器 / 沙箱环境）？**
设置 `WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1` 后再启动；普通桌面无需该变量。

**数据存在哪里？卸载会删数据吗？**
数据在 `~/.local/share/aict/`（会话、附件、插件、插件存储），配置在 `~/.config/aict/`（config.json、secrets.enc）。`.deb` 卸载不会主动删除用户数据；需要备份请导出会话 JSON 或直接备份这两个目录。可用 `XDG_DATA_HOME` / `XDG_CONFIG_HOME` 重定向。

**有 Android 版吗？**
有，仍在 `main` 分支维护；本分支（`AICT_Linux`）只维护 Linux 桌面版，仓库中的 `app/` 是上游 Android 源码对照。

## 密钥与安全

**API Key 存在哪？会被上传吗？**
优先通过 `secret-tool` 存入系统密钥环（libsecret）；系统密钥环不可用时降级为 `~/.config/aict/secrets.enc`，使用主密码派生密钥（PBKDF2-HMAC-SHA256 + AES-256-GCM，文件权限 0600）。应用无遥测、无云同步；只有请求你配置的 API 地址时才会发送 Key。

**一直弹主密码 / 怎么免输入？**
密钥环不可用且已有加密 Key 时需要主密码。可安装 `libsecret-tools` 并确保桌面会话有 Secret Service（GNOME Keyring / KWallet 等），或设置环境变量 `AICT_MASTER_PASSWORD`。弹窗中取消或输错会导致 Key 无法解密。

**支持明文 HTTP 吗？**
支持，便于连接局域网 Ollama 或内网网关；公网地址请使用 HTTPS。

## 模型与协议

**AICT 免费吗？**
应用本身开源免费（Apache-2.0），无账号和订阅；模型调用费用由你的 API 提供商收取。

**支持哪些协议？如何添加自建端点？**
原生支持 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages；「提供商 → 新增提供商」可选模板，也可选择协议手动填写 Base URL、API Key 与自定义请求头 JSON。还可用插件注册自定义协议。

**模型能力与上下文窗口怎么设置？**
在提供商编辑页的模型列表里编辑模型：显示名、请求 id、图片/PDF/音频/视频/推理能力、上下文窗口、最大输出与默认参数 JSON。聊天页「⋯ → 当前模型参数」可快速改当前模型原始参数。

**为什么开启了搜索但没有结果？**
检查「提供商 → 搜索」是否配置好搜索服务（DeepSeek / Tavily / 自定义）并设为当前；再检查会话「工具」里的搜索模式：`禁止` 不下发、`按需` 由模型决定、`强制` 每次都先搜索。

**工具调用不生效？**
确认模型支持 Function Calling / Tool Use；检查聊天页「工具」中对应工具开关与调用方式（两者 / 仅 JS / 仅一般）。`run_js` 单次最长 10 秒、输出上限 8000 字符。

**模型一直不调用 `reply`？**
默认要求遵从 draft 工作流。可在「⋯ → 系统提示词与草稿模式」取消勾选，或在「设置 → 工具调用」调高「draft 未回复重试次数」；耗尽后会把普通文字降级为正式答复并提示。

## 上下文与对话

**提示上下文超限 / 请求被拦截？**
打开聊天页「上下文」查看预算与分区用量；在设置 →「上下文与压缩」调整自动压缩、保留轮数、软/硬阈值，或跨提供商选择更大的摘要模型；也可以在模型编辑里填写正确的上下文窗口或换更大窗口模型。被摘要原文仍完整保留，可通过导出或 `recall_context` 查看。

**怎么备份或迁移？**
对话列表支持单会话导出、多选批量导出，设置支持导出全部/导入；导出格式 version 2，包含摘要、诊断与工具记录。附件按路径引用，迁移大附件建议同时复制数据目录。

**支持从 Android 版导入吗？**
同一导出格式（version 2）可互相导入；Android 的 `content://` 附件在本机找不到原文件时会降级显示占位。

## 插件

**Linux 端支持 DEX 插件吗？**
不支持。Linux 版只运行 JS 插件，安装或加载 DEX 插件会被明确拒绝；权限矩阵中的 `dex` 开关不会启用 DEX 运行时。

**插件安全吗？**
插件须声明权限，安装确认会展示 SHA-256、权限与高风险提示；权限矩阵与功能开关可逐项关闭。`java` 权限等同应用进程内任意代码执行，**只安装可信来源**。

**HTML 面板能联网吗？**
面板由本地 `127.0.0.1` 随机端口 + token 提供，CSP 限制只能访问同源本地资源；需要网络时须在面板 JS 中调用 `AictPanel.call`，由插件处理器经 `ctx.http`（受 `network` 权限与 `networkDomains` 白名单控制）发出。

**为什么插件没有触发钩子或工具不可见？**
检查清单是否声明对应权限且权限矩阵/功能开关已开启；`minHostVersion` 不能高于当前版本 6.0.0；`dependencies` 依赖插件需已安装、启用且版本满足。DEX 插件在 Linux 永远不可用。

**怎么开发插件？**
见 [插件开发文档](PLUGINS.md) 与应用内「设置 → 插件管理 → 插件开发文档」。

## 反馈与贡献

- 遇到 Bug：使用 [Issue 模板](https://github.com/Zhengruize/AICT/issues/new/choose)，附上 AICT 版本（6.0.0-linux）、发行版与桌面环境、安装方式（deb/tar/源码）、GTK/WebKitGTK 版本、所用协议/模型和复现步骤（**不要贴 API Key**）。
- 开发与测试：先读 [CONTRIBUTING.md](../CONTRIBUTING.md) 与 [DEVELOPMENT.md](DEVELOPMENT.md)。
- 安全问题：请按 [SECURITY.md](../SECURITY.md) 私下报告。
