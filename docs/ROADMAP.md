# 路线图（Roadmap · Linux 桌面版）

> 返回 [主 README](../README.md) · 更新记录见 [CHANGELOG](../CHANGELOG.md) · 移植现状见 [Linux 移植方案](LINUX_PORT_PLAN.md)

AICT Linux 桌面版是个人主导的开源项目，路线图代表当前优先级而非交付承诺；实际发布以 [GitHub Releases](https://github.com/Zhengruize/AICT/releases)（Linux 版本标签形如 `v6.0.0-linux`）为准。欢迎在 [Issues](https://github.com/Zhengruize/AICT/issues) 讨论优先级。

## 近期（下一个 Linux 版本方向）

- **发布与打包**：在 CI 中自动构建 `.deb` / tar.gz 并附加到 Linux Release；评估补充 arm64 包与 AppImage（需要 `appimagetool`）。
- **交互补齐**：会话列表快捷键与右键菜单、聊天页 Ctrl+Enter 发送、图片/附件预览与拖拽导入、插件分类页内嵌面板（与 Android 行为对齐）。
- **安装体验**：自动检测/提示 GTK4、libadwaita、WebKitGTK 版本；首次启动引导（选择密钥环或主密码、配置提供商）。
- **健壮性**：WebKitGTK 进程异常/崩溃后的页面重建、本地 Web 服务端口冲突恢复、长会话渲染性能优化。

## 评估中

- **多窗口 / 托盘**：独立会话窗口、最小化到托盘与新消息通知。
- **插件签名校验与来源信任**（当前仅展示 SHA-256 指纹）。
- **摘要质量评估**与离线抽样对比（有/无摘要一致性）。
- **自定义协议工具上下文估算/截断声明**。
- **导出精简版**：选择不包含旧图片/大附件，减小迁移体积。
- 更完善的界面截图/演示素材与新手引导。

## 明确不做 / 暂不考虑

- 托管账号体系、代充 API 或后端代理（坚持本地优先、自备 Key）。
- 遥测、埋点、云端会话同步。
- 在应用内集成无法审计的第三方闭源 SDK。
- Linux 端的 DEX 原生插件运行时（继续明确拒绝，只运行 JS 插件）。
- 恢复 Android Material You 动态取色（Linux 采用自定义主色方案）。
