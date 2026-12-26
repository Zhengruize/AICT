# AICT · AI Chat Terminal

**📖 想看实现细节/完整功能清单？→ [技术文档 docs/TECHNICAL.md](docs/TECHNICAL.md)**

> **把插件系统、上下文管理和多协议 API 接入塞进一个原生 Android 客户端的开源 AI 终端。**
> 自备 API Key，直接连接你的模型服务：OpenAI Chat / Responses / Anthropic 协议、多模态输入、工具调用工作流（draft → reply）、可编程插件平台。

[![Release](https://img.shields.io/github/v/release/Zhengruize/AICT?style=flat-square&label=release)](https://github.com/Zhengruize/AICT/releases/latest)
[![License](https://img.shields.io/github/license/Zhengruize/AICT?style=flat-square)](LICENSE)
![Platform](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Compose%20%2F%20Material%203-7F52FF?style=flat-square&logo=kotlin&logoColor=white)

**[⬇️ 下载最新 APK](https://github.com/Zhengruize/AICT/releases/latest)** · 当前版本 **v6.0.0** · Android 8.0+ · [English README](README.en.md)

> 当前 APK：[AI-Chat-Terminal-v6.0.0.apk](https://github.com/Zhengruize/AICT/releases/download/v6.0.0/AI-Chat-Terminal-v6.0.0.apk) · SHA-256 `df29505a9d52e0afbe350cc3932d3e97e5393344c72ede75069fc9f48e41a2ec`

---

## AICT 是什么

一个**本地优先、可深度定制**的 Android AI 聊天客户端。不是又一个只能选模型和发消息的聊天壳：

- **自己掌控数据**：会话、附件、配置全部保存在手机本地；**API Key 用 Android Keystore（AES-256-GCM）加密**；无账号、无遥测、无云同步，请求直接从手机发往你配置的服务地址。
- **协议和参数全开放**：OpenAI Chat Completions、OpenAI Responses、Anthropic Messages；兼容任意自建/中转端点（OpenRouter、Ollama 等），模型参数可用表单或原始 JSON 自由覆盖。
- **不止聊天，能干活**：模型可调用联网搜索、绘图、图表/流程图、看图（view-assets）、JS 计算器（run_js）、向用户提问（ask_user），并走 `draft → add_assets → reply` 草稿工作流与「工作过程」折叠展示。
- **上下文真管理**：按模型窗口做 token 预算，分层瘦身、滚动摘要、硬阈值裁剪与拦截、用量诊断面板、手动压缩、`recall_context` 历史原文回看。
- **插件平台**：JS 沙箱（常驻作用域 + 单线程串行 + 超时）、实验性 DEX 插件、15 项权限与逐功能开关、钩子（before/after request/tool、title、onContextBuild/onError）、插件间通信（emit/on 事件总线 + expose/callPlugin 点对点调用）、自定义协议、HTML 面板、提供商预设、主题与动作。

## 适合谁

| 适合你，如果…… | 可能不适合，如果…… |
|---|---|
| 你已经有 API Key（或自建/中转服务），想在自己的手机上用得顺手 | 你期待开箱即用、内置账号和额度的 SaaS 服务 |
| 你在意**本地数据、隐私**和可审计的请求行为 | 你只需要极简聊天窗口，不想看参数与工具设置 |
| 你想让模型**用工具完成任务**，而不只是输出文字 | 你不使用 Android 手机 |
| 你想折腾**插件、上下文策略、系统提示词与工作流** | 你需要开箱即用的多端云同步 |

## 快速开始（3 步）

1. **下载安装**：前往 [Releases](https://github.com/Zhengruize/AICT/releases/latest) 下载 APK 并安装（Android 8.0+；首次安装需允许「安装未知来源应用」）。
2. **配置模型**：打开 AICT →「提供商」→ 选择预置 **Agnes CN / DeepSeek** 填入 API Key，或添加任意 OpenAI Chat / Responses / Anthropic 兼容端点；模型能力（图片/PDF/音频/视频/思考）与参数都可在模型编辑里调整。
3. **开始对话**：返回「对话」→ 新建对话；输入框左侧 `+` 添加附件，上方菜单可切换本会话的搜索模式、启用工具与调用方式（两者 / 仅 JS / 仅一般）。详细用法见 [技术文档](docs/TECHNICAL.md#快速上手)。

## 和常见方案的区别

| | 官方/商业聊天 App | 常见多协议客户端 | AICT |
|---|---|---|---|
| 账号与数据 | 账号体系，会话在服务端 | 多为本地保存，部分带同步 | **纯本地、无账号、无遥测**，Key 用 Keystore 加密 |
| 协议与参数 | 仅自家模型/接口 | 主流协议，覆盖程度不一 | **三协议原生实现 + 任意兼容端点 + 任意参数 JSON** |
| 工具工作流 | 平台内置、固定行为 | 以函数调用/联网为主 | **工具循环 + `run_js` SDK + `draft → reply` 草稿工作流** |
| 上下文控制 | 不可见、由平台管理 | 通常只有自动截断 | **预算/瘦身/滚动摘要/手动压缩/诊断面板/历史回看** |
| 扩展能力 | 封闭 | 少量主题/预设 | **可编程插件平台、钩子、自定义协议、权限矩阵** |

> AICT 是个人主导的开源项目，更新快、偏重度用户和可定制场景；如果你更喜欢成熟商业产品的开箱体验，官方 App 可能是更省心的选择。

## 隐私与安全

- 会话、配置、附件保存在应用私有目录；导出/导入为本地 JSON；**不收集遥测、不上传云端**。
- API Key 经 Android Keystore 主密钥 **AES-256-GCM** 加密后存储，`allowBackup=false`。
- 允许明文 HTTP（便于连接局域网 Ollama / 内网服务）；公网使用请务必填 HTTPS 地址。
- 插件具备权限才能访问网络/文件/宿主 API；`java` 权限等同应用内任意代码执行，**只安装可信来源的插件**，安装前请核对 SHA-256 指纹与权限列表。

## 文档

| 文档 | 内容 |
|---|---|
| **[技术文档（完整功能与机制）](docs/TECHNICAL.md)** | 全部功能清单、协议/工具/插件/上下文机制、已知限制 |
| [常见问题 FAQ](docs/FAQ.md) | 安装、API Key、工具调用、上下文、插件安全 |
| [插件开发文档](docs/PLUGINS.md) | 清单字段、JS/DEX API、钩子、面板、自定义协议与已知限制 |
| [上下文管理规划](docs/CONTEXT_MANAGEMENT_PLAN.md) | 预算模型、分层瘦身、滚动摘要与路线 |
| [插件间通信规划](docs/PLUGIN_COMMUNICATION_PLAN.md) | 事件总线、点对点调用、权限与防环设计（阶段 1–3 已实现） |
| [开发与测试](docs/DEVELOPMENT.md) | 工程结构、构建命令、119 项单元测试清单 |
| [更新记录 CHANGELOG](CHANGELOG.md) | 各版本变更 |
| [路线图 ROADMAP](docs/ROADMAP.md) | 接下来准备做什么 |
| [贡献指南](CONTRIBUTING.md) · [安全问题报告](SECURITY.md) | 参与开发与漏洞披露 |
| [插件工坊（独立仓库）](https://github.com/Zhengruize/AICT-Forge-Plugin) | 让 AI 在应用内自己写并打包安装 AICT 插件 |

## 常见问题

**需要付费吗？** AICT 本身开源免费（Apache-2.0）；调用模型产生的费用由你的 API 提供商收取。

**Key 会被上传吗？** 不会。Key 只保存在本机 Keystore 加密存储中，仅在请求你配置的 API 地址时使用。

**为什么模型不调用工具？** 工具调用依赖模型自身支持 Function Calling；另请检查会话输入栏上方「工具」下拉是否开启对应工具，以及「调用」方式是否匹配。

**为什么提示上下文超限？** 可在对话页菜单「上下文与压缩」查看分区用量，调低保留轮数、开启自动压缩/指定摘要模型，或换更大窗口的模型。详见 [FAQ](docs/FAQ.md)。

## 许可证

[Apache License 2.0](LICENSE) · 欢迎 Star、提 Issue、分享给用得上的朋友。
