# 贡献指南（Linux 桌面版）

感谢你愿意改进 AICT！这是一个个人主导的开源项目，欢迎 Issue、反馈、文档修正与经过讨论的 PR。

> 本仓库的 `AICT_Linux` 分支维护 **Linux 桌面版（GTK4 + libadwaita + WebKitGTK）**；Android 版在 `main` 分支。提交 Linux 相关改动请**以 `AICT_Linux` 为基线**。

## 开始之前

- **先提 Issue 再写大改动**：新功能、权限模型、插件 API、数据格式、打包方案等改动请先在 Issue 描述场景与方案，达成一致后再动手，避免 PR 做废。
- **小修复可以直接 PR**：文档错字、测试补充、明确的 Bug 修复可直接提交。
- **遵守行为准则**：保持友善、对事不对人；不发送广告、泄露他人隐私或 API Key。

## 开发环境

- **JDK 22+**（开发验证使用 JDK 25；`core` / `platform-linux` 目标 Java 17，`app-gtk` 为 Java 22 字节码）
- Gradle Wrapper 9.8.2（仓库自带 `gradlew`）
- 运行/冒烟需要 GTK 4.10+、libadwaita 1.4+、WebKitGTK 6.0；Debian/Ubuntu 可安装：

```bash
sudo apt-get install -y libgtk-4-1 libadwaita-1-0 libwebkitgtk-6.0-4 libgl1 libegl1 libx11-6 xvfb libsecret-tools
```

- 可选：`secret-tool`（系统密钥环）；无密钥环时可使用 `AICT_MASTER_PASSWORD`。
- 不需要 Android SDK；`linux/` 是独立 Gradle 工程。

```bash
# 运行全部单元测试（115 项）
./gradlew -p linux test

# 构建并启动桌面应用
./gradlew -p linux :app-gtk:installDist
./linux/app-gtk/build/install/app-gtk/bin/app-gtk

# 构建 Linux 发布包（tar.gz + .deb）
./gradlew -p linux :app-gtk:packageLinux

# 无显示环境冒烟
XDG_DATA_HOME=/tmp/aict/data XDG_CONFIG_HOME=/tmp/aict/config \
  WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1 \
  xvfb-run -a ./linux/app-gtk/build/install/app-gtk/bin/app-gtk --smoke
```

更多工程结构与测试清单见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

## 代码约定

- 工程分为 `core`（纯 JVM 业务，禁止引入 GTK/Android 依赖）、`platform-linux`（密钥/媒体/SVG）与 `app-gtk`（GTK4 界面）；新逻辑优先放入 `core` 并补单元测试。
- GTK 界面使用 Java-GI + libadwaita；所有 UI 更新必须在主线程（使用 `Ui.onMain` / 状态流 `observe`），不要在 GTK 主线程阻塞等待 I/O 或弹窗结果。
- 数据模型（`linux/core/.../data/Models.kt`）变更需考虑 JSON 导出/导入向后兼容与默认值。
- 修改 `AppViewModel.kt` 的生成、工具循环或上下文逻辑时，务必补充或更新对应测试。
- 插件运行时/清单/权限变更必须同步 [docs/PLUGINS.md](docs/PLUGINS.md) 与内置文档 `linux/app-gtk/src/main/resources/plugin-docs.md`（`docs/PLUGINS.md` 的 Linux 副本）。
- Web 前端资源（`linux/app-gtk/src/main/resources/web/`）保持离线可用，不引入远程 CDN 依赖；改动 `chat.js` / `md.js` / `panel-bridge.js` 后跑一次 `node --check` 与 `--smoke`。
- 用户可见变更在 [CHANGELOG.md](CHANGELOG.md) 的 `Unreleased` 或新版本段落记录。
- 提交身份遵循仓库维护者约定（当前本地配置 `AICT <AICT@local>`）。

## 提交 PR

1. Fork 并基于 `AICT_Linux` 新建分支（如 `fix/chat-scroll`、`feat/linux-tray`）。
2. 保持提交聚焦，写清动机；避免把无关格式化混入同一 PR。
3. 附上验证方式：跑过的测试、`--smoke` 结果、手动测试的界面/模型/协议。
4. 确认不包含 API Key、`secrets.enc`、`~/.local/share/aict` 个人数据或构建产物。
5. 维护者可能会请求修改；较大改动可能需要迭代几轮，请耐心。

## 不符合预期的 PR

- 直接引入遥测、账号体系、云端同步或闭源 SDK。
- 在 `core` 中引入 Android/GTK 依赖，或在 GTK 主线程执行阻塞操作。
- 大范围重构但无 Issue 讨论、无测试、无说明。
- 含密钥/隐私数据或恶意代码。

## 安全漏洞

请**不要**公开提 Issue。按 [SECURITY.md](SECURITY.md) 通过 GitHub 私密安全报告披露。
