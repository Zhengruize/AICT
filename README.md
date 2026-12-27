# AICT · AI Chat Terminal（Linux 桌面版）

**📖 实现细节与完整功能清单 → [技术参考 docs/TECHNICAL.md](docs/TECHNICAL.md)**

> **把插件系统、上下文管理和多协议 API 接入塞进一个原生 Linux 桌面客户端的开源 AI 终端。**
> 自备 API Key，直接连接你的模型服务：OpenAI Chat / Responses / Anthropic 协议、多模态输入、工具调用工作流（draft → reply）、可编程插件平台。

[![Release](https://img.shields.io/github/v/release/Zhengruize/AICT?style=flat-square&label=release)](https://github.com/Zhengruize/AICT/releases/latest)
[![License](https://img.shields.io/github/license/Zhengruize/AICT?style=flat-square)](LICENSE)
![Platform](https://img.shields.io/badge/Linux-GTK4%20%2F%20libadwaita-3FAEE8?style=flat-square&logo=linux&logoColor=white)
![Format](https://img.shields.io/badge/package-.deb%20%2F%20tar.gz-A81D33?style=flat-square&logo=debian&logoColor=white)

**[⬇️ 下载 .deb 安装包](https://github.com/Zhengruize/AICT/releases/download/v6.0.0-linux/aict_6.0.0_amd64.deb)** · **[下载便携 tar.gz](https://github.com/Zhengruize/AICT/releases/download/v6.0.0-linux/aict-linux-6.0.0.tar.gz)** · 当前版本 **v6.0.0-linux** · [English README](README.en.md)

> .deb SHA-256：`b581eb2235017c071396526ce5e61b1cc5ddf14974afad4883eccce325d00953`  
> tar.gz SHA-256：`8dfcf9f93cac52d29041549b800816af929a3bebf063c89866aa9969e45cb4b3`  
> 校验文件：[SHA256SUMS](https://github.com/Zhengruize/AICT/releases/download/v6.0.0-linux/SHA256SUMS) · 版本说明：[v6.0.0-linux](https://github.com/Zhengruize/AICT/releases/tag/v6.0.0-linux)

> 本分支（`AICT_Linux`）专注 **Linux 桌面版（GTK4 + libadwaita + WebKitGTK）**。Android 版本继续维护在 `main` 分支；仓库内 `app/` 等 Android 源码仅作为上游对照保留，Linux 构建/开发请看 [`linux/`](linux/)。

---

## AICT 是什么

一个**本地优先、可深度定制**的 Linux 桌面 AI 聊天终端。不是又一个只能选模型和发消息的聊天壳：

- **自己掌控数据**：会话、附件、配置全部保存在本机 XDG 目录（`~/.local/share/aict`、`~/.config/aict`）；API Key 优先用系统密钥环（`secret-tool`）存储，不可用时降级主密码加密文件（PBKDF2 + AES-256-GCM）；无账号、无遥测、无云同步。
- **协议和参数全开放**：OpenAI Chat Completions、OpenAI Responses、Anthropic Messages；兼容任意自建/中转端点（OpenRouter、Ollama 等），模型参数可用表单或原始 JSON 自由覆盖。
- **不止聊天，能干活**：模型可调用联网搜索、绘图、图表/流程图、看图（view-assets）、JS 计算器（run_js）、向用户提问（ask_user）、历史回看（recall_context），并走 `draft → add_assets → reply` 草稿工作流与「工作过程」折叠展示。
- **上下文真管理**：按模型窗口做 token 预算，分层瘦身、滚动摘要、硬阈值裁剪与拦截、用量诊断面板、手动压缩。
- **插件平台**：JS 沙箱（常驻作用域 + 单线程串行 + 超时）、权限矩阵与逐功能开关、钩子、插件间通信（事件总线 + 点对点调用）、自定义协议、HTML 面板（WebKitGTK + `AictPanel` 桥）、提供商预设、主题与动作。Linux 版**仅支持 JS 插件**，DEX 插件会明确拒绝。
- **原生桌面体验**：GTK4 + libadwaita 侧栏与路由栈、亮/暗/跟随系统主题与自定义主色、WebKitGTK 离线 Markdown + KaTeX 渲染、本地文件对话框、系统剪贴板与外链打开。

## 适合谁

| 适合你，如果…… | 可能不适合，如果…… |
|---|---|
| 你使用 Linux 桌面，已经有 API Key（或自建/中转服务） | 你期待开箱即用、内置账号和额度的 SaaS 服务 |
| 你在意**本地数据、隐私**和可审计的请求行为 | 你只需要极简聊天窗口，不想看参数与工具设置 |
| 你想让模型**用工具完成任务**，而不只是输出文字 | 你使用 Android 手机（请访问 `main` 分支） |
| 你想折腾**插件、上下文策略、系统提示词与工作流** | 你需要开箱即用的多端云同步 |

## 安装与运行

### 系统要求

- x86_64 Linux 桌面（当前发布包为 `amd64`；arm64 可从源码构建）
- GTK 4.10+、libadwaita 1.4+、WebKitGTK 6.0（Debian/Ubuntu 包名：`libgtk-4-1`、`libadwaita-1-0`、`libwebkitgtk-6.0-4`）
- 可选：`libsecret-tools`（提供 `secret-tool`，用于系统密钥环；没有时可使用主密码加密文件或设置 `AICT_MASTER_PASSWORD`）
- 安装包内置 jlink Java 运行时，**无需系统预装 Java**

> 在禁用 user namespace 的容器/沙箱环境里，WebKitGTK 可能启动失败；此时请设置 `WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1` 再运行（普通桌面不需要）。

### 方式一：.deb（推荐）

```bash
sudo apt install ./aict_6.0.0_amd64.deb
aict
```

### 方式二：便携 tar.gz

```bash
tar -xzf aict-linux-6.0.0.tar.gz
./aict-linux-6.0.0/bin/aict
```

目录内含 `lib/runtime`（jlink 运行时）、`lib/app`（应用 jar）、`.desktop` 文件与 SVG 图标，可自行安装到 `~/.local` 或系统目录。

## 快速开始（3 步）

1. **下载安装**：安装上面的 `.deb` 或解压 tar.gz 运行 `aict`。
2. **配置模型**：打开 AICT → 左侧「提供商」→ 点击「新增提供商」选择预置模板（Agnes CN / DeepSeek 等）填入 API Key，或添加任意 OpenAI Chat / Responses / Anthropic 兼容端点；模型能力（图片/PDF/音频/视频/思考）与参数都可在模型编辑里调整。
3. **开始对话**：左侧「对话」→ 新建对话；输入框上方可添加附件、录音、切换本会话的搜索模式、启用工具与调用方式（两者 / 仅 JS / 仅一般）。详细用法见 [技术参考](docs/TECHNICAL.md#快速上手)。

## 和常见方案的区别

| | 官方/商业聊天应用 | 常见多协议客户端 | AICT Linux |
|---|---|---|---|
| 账号与数据 | 账号体系，会话在服务端 | 多为本地保存，部分带同步 | **纯本地、无账号、无遥测**，Key 用密钥环/主密码 AES-256-GCM 加密 |
| 协议与参数 | 仅自家模型/接口 | 主流协议，覆盖程度不一 | **三协议原生实现 + 任意兼容端点 + 任意参数 JSON** |
| 工具工作流 | 平台内置、固定行为 | 以函数调用/联网为主 | **工具循环 + `run_js` SDK + `draft → reply` 草稿工作流** |
| 上下文控制 | 不可见、由平台管理 | 通常只有自动截断 | **预算/瘦身/滚动摘要/手动压缩/诊断面板/历史回看** |
| 扩展能力 | 封闭 | 少量主题/预设 | **可编程 JS 插件平台、钩子、自定义协议、HTML 面板、权限矩阵** |

> AICT 是个人主导的开源项目，更新快、偏重度用户和可定制场景；如果你更喜欢成熟商业产品的开箱体验，官方应用可能是更省心的选择。

## 隐私与安全

- 会话、配置、附件保存在本机 XDG 目录；导出/导入为本地 JSON；**不收集遥测、不上传云端**。
- API Key 优先存入系统密钥环（`secret-tool`）；不可用时使用主密码加密文件（PBKDF2-HMAC-SHA256 + AES-256-GCM，权限 0600），主密码可通过环境变量 `AICT_MASTER_PASSWORD` 提供或首次使用时在 GTK 弹窗输入。
- 允许明文 HTTP（便于连接局域网 Ollama / 内网服务）；公网使用请务必填 HTTPS 地址。
- 插件具备权限才能访问网络/文件/宿主 API；`java` 权限等同应用进程内任意代码执行，**只安装可信来源的插件**，安装前请核对 SHA-256 指纹与权限列表。
- 插件 HTML 面板由本地 `127.0.0.1` 随机端口与随机 token 提供，响应带 CSP 限制外联；需要网络时必须经 `AictPanel.call` → 插件处理器 → `ctx.http` 白名单。

## 文档

| 文档 | 内容 |
|---|---|
| **[技术参考（完整功能与机制）](docs/TECHNICAL.md)** | Linux 架构、全部功能、协议/工具/插件/上下文机制、已知限制 |
| [常见问题 FAQ](docs/FAQ.md) | 安装、依赖、主密码/密钥环、工具调用、上下文、插件安全 |
| [Linux 移植方案](docs/LINUX_PORT_PLAN.md) | 模块结构、平台适配决策、打包与验证状态 |
| [插件开发文档](docs/PLUGINS.md) | 清单字段、JS API、钩子、HTML 面板、自定义协议（Linux 仅 JS） |
| [开发与测试](docs/DEVELOPMENT.md) | 工程结构、系统依赖、构建/测试/打包/冒烟命令 |
| [更新记录 CHANGELOG](CHANGELOG.md) | Linux 版本与历史 Android 版本记录 |
| [路线图 ROADMAP](docs/ROADMAP.md) | Linux 桌面版后续计划 |
| [贡献指南](CONTRIBUTING.md) · [安全问题报告](SECURITY.md) | 参与开发与漏洞披露 |
| [上下文管理规划](docs/CONTEXT_MANAGEMENT_PLAN.md) · [插件间通信规划](docs/PLUGIN_COMMUNICATION_PLAN.md) | 设计文档 |
| [插件工坊（独立仓库）](https://github.com/Zhengruize/AICT-Forge-Plugin) | 让 AI 在应用内自己写并打包安装插件 |

## 常见问题

**需要付费吗？** AICT 本身开源免费（Apache-2.0）；调用模型产生的费用由你的 API 提供商收取。

**Key 会被上传吗？** 不会。Key 只保存在本机密钥环或主密码加密文件中，仅在请求你配置的 API 地址时使用。

**为什么提示上下文超限？** 可在对话页「上下文」查看分区用量，调低保留轮数、开启自动压缩/指定摘要模型，或换更大窗口的模型。详见 [FAQ](docs/FAQ.md)。

**支持 DEX 插件吗？** 不支持。Linux 版仅运行 JS 插件，安装 DEX 插件时会明确拒绝。

## 从源码构建

```bash
# 需要 JDK 22+（GTK 模块使用 Java 22 字节码；开发环境验证于 JDK 25）
./gradlew -p linux test            # 115 项单元测试
./gradlew -p linux :app-gtk:installDist
./linux/app-gtk/build/install/app-gtk/bin/app-gtk
./gradlew -p linux :app-gtk:packageLinux   # 生成 tar.gz 与 .deb
```

完整依赖与测试说明见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

## 许可证

[Apache License 2.0](LICENSE) · 欢迎 Star、提 Issue、分享给用得上的朋友。
