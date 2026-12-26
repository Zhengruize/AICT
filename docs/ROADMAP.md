# 路线图（Roadmap）

> 返回 [主 README](../README.md) · 更新记录见 [CHANGELOG](../CHANGELOG.md)

AICT 是个人主导的开源项目，路线图代表当前优先级而非交付承诺；实际发布以 [GitHub Releases](https://github.com/Zhengruize/AICT/releases) 为准。欢迎在 [Issues](https://github.com/Zhengruize/AICT/issues) 讨论优先级。

## 近期（下一个版本方向）

- **插件间通信（V6 已实现）**：`ctx.emit` / `AICT.on` 事件总线与 `AICT.expose` / `ctx.callPlugin` 点对点调用、ipc 权限与白名单、防环与限流已落地；生命周期/迁移钩子仍评估中。详见 [插件间通信规划](PLUGIN_COMMUNICATION_PLAN.md)。
- **插件健壮性**：补齐 `onRetry` 观察钩子（模型重试 / draft 重试），完善依赖提示与安装体验。
- **导出精简版**：会话导出增加「仅导出精简版」选项，不包含旧图片/大附件，减小迁移体积。
- **构建与发布**：CI 覆盖单元测试与 Release 构建；统一 APK 资产命名与发布说明。

## 评估中

- 插件签名校验与来源信任（当前仅展示 SHA-256 指纹）。
- 摘要质量评估与可调研磨（离线抽样对比有/无摘要的一致性）。
- 自定义协议工具的上下文估算/截断声明。
- 会话管理与使用体验细节（搜索、批量操作、导入校验等）。
- 更完善的界面截图/演示素材与新手引导。

## 明确不做 / 暂不考虑

- 托管账号体系、代充 API 或后端代理（坚持本地优先、自备 Key）。
- 遥测、埋点、云端会话同步。
- 在应用内集成无法审计的第三方闭源 SDK。
- iOS / 桌面端（当前专注原生 Android）。
