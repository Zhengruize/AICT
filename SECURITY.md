# 安全策略（Linux 桌面版）

## 支持的版本

本分支（`AICT_Linux`）当前接收安全修复的版本：**Linux 6.0.0-linux 及后续版本**。旧版本请先升级再验证问题。Android 版本的安全策略以 `main` 分支为准。

## 报告漏洞

请**不要**在公开 Issue、讨论区或社交平台披露漏洞细节。

优先使用 GitHub 的私密安全报告：

1. 打开本仓库的 **Security → Advisories → Report a vulnerability**（[直达链接](https://github.com/Zhengruize/AICT/security/advisories/new)）；
2. 描述影响范围、复现步骤、受影响的版本与概念验证（PoC，如适用）。

如果无法使用上述入口，可在 Issue 中只说明「发现安全问题，希望私下联系」，不要包含技术细节。请在报告中避免附带真实的 API Key；如涉及，请使用已吊销的测试 Key。

## 重点关注范围

- **密钥存储**：`secret-tool` 密钥环调用、主密码加密文件（PBKDF2-HMAC-SHA256 + AES-256-GCM，0600）、GTK 主密码弹窗与 `AICT_MASTER_PASSWORD` 处理、导出文件中的密钥泄露风险；
- **本地 Web 服务与面板桥**：`127.0.0.1` 随机端口 + token 鉴权、路径穿越、CSP 绕过、插件 HTML 面板直接外联或 `AictPanel` 桥权限绕过；
- **插件沙箱与权限**：Rhino 沙箱逃逸、权限/功能开关绕过、插件 zip 路径穿越或资源限制绕过、安装确认/SHA-256 展示欺骗、`plugins.install` 路径限制绕过、`java` 权限边界；
- **渲染与 WebView**：聊天/文档/面板在 WebKitGTK 中渲染 Markdown、KaTeX、SVG 或插件 HTML 导致的注入/越权（XSS、恶意 SVG、外链/协议处理）；
- **网络**：请求地址校验、明文 HTTP 风险提示、重定向/证书处理、搜索服务端点；
- **数据与导入导出**：恶意导出 JSON 导致的崩溃、注入或越权读写；
- **工具**：工具参数越权、`run_js` 沙箱逃逸、媒体解析（ImageIO/JavaCV/FFmpeg）畸形文件处理。

## 不在范围内

- 需要本地物理接触、已提权（root）桌面会话或能篡改用户本机文件才能实施的攻击；
- 模型输出内容本身（幻觉、不当内容等）；
- 用户自行安装的第三方插件中声明 `java` 权限的脚本行为（等同应用进程内任意代码执行，安装时已明确提示）；
- 用户主动设置 `WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1` 后的 WebKit 沙箱风险；
- 依赖库上游的已公开漏洞（请同时反馈给上游，若影响 AICT 欢迎告知）。

## 处理方式

维护者会尽快确认收到报告并评估影响，修复后在 Linux Release 说明中致谢（如你愿意）。由于这是个人维护项目，响应时间可能不是即时的，请谅解。
