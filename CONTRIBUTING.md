# 贡献指南

感谢你愿意改进 AICT！这是一个个人主导的开源项目，欢迎 Issue、反馈、文档修正与经过讨论的 PR。

## 开始之前

- **先提 Issue 再写大改动**：新功能、权限模型、插件 API、数据格式等改动请先在 Issue 描述场景与方案，达成一致后再动手，避免 PR 做废。
- **小修复可以直接 PR**：文档错字、测试补充、明确的 Bug 修复可直接提交。
- **遵守行为准则**：保持友善、对事不对人；不发送广告、泄露他人隐私或 API Key。

## 开发环境

- JDK 17+ 用于编译（目标 Java 17）；**运行单元测试需要 JDK 21**（LaTeX 渲染库以 Java 21 字节码发布）。
- Android SDK：Platform `android-37.2`、Build-Tools `37.0.0`；设置 `ANDROID_HOME` 或 `local.properties` 的 `sdk.dir`。
- Gradle Wrapper 9.8.2 / AGP 9.5.3 / Kotlin 2.5.0。

```bash
# 构建 Release APK（未配置 keystore 时回退 debug 签名）
./gradlew :app:assembleRelease

# 运行全部单元测试
./gradlew :app:testDebugUnitTest

# 只跑某个测试类
./gradlew :app:testDebugUnitTest --tests "com.aichat.terminal.ContextEngineTest"
```

更多工程结构与测试清单见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

CI：仓库预留了单元测试工作流模板 [docs/ci/android-ci.yml.example](docs/ci/android-ci.yml.example)，由维护者启用（添加 `.github/workflows/android-ci.yml` 需要带 `workflow` 权限的令牌或网页操作）。

## 代码约定

- Kotlin + Jetpack Compose Material 3；新界面沿用现有组件（`ui/components`）与主题变量，避免硬编码颜色/字号。
- 修改数据模型（`data/Models.kt`）时，考虑 JSON 导出/导入的向后兼容与默认值。
- 修改 `AppViewModel.kt` 的生成、工具循环或上下文逻辑时，务必补充或更新对应测试。
- 插件运行时/清单/权限变更必须同步 [docs/PLUGINS.md](docs/PLUGINS.md)（并同步内置 `app/src/main/assets/plugin-docs.md`）。
- 用户可见变更在 [CHANGELOG.md](CHANGELOG.md) 的 `Unreleased` 或新版本段落记录。

## 提交 PR

1. Fork 并基于 `main` 新建分支（如 `fix/session-search`、`feat/plugin-bus`）。
2. 保持提交聚焦，写清动机；避免把无关格式化混入同一 PR。
3. 附上验证方式：跑过的测试、手动测试的界面/模型/协议。
4. 确认不包含 API Key、keystore、个人数据。
5. 维护者可能会请求修改；较大改动可能需要迭代几轮，请耐心。

## 不符合预期的 PR

- 直接引入遥测、账号体系、云端同步或闭源 SDK。
- 大范围重构但无 Issue 讨论、无测试、无说明。
- 含密钥/隐私数据或恶意代码。

## 安全漏洞

请**不要**公开提 Issue。按 [SECURITY.md](SECURITY.md) 通过 GitHub 私密安全报告披露。
