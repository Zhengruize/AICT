## 改动说明

<!-- 这个 PR 做了什么？解决了哪个 Issue（如 Closes #123）？ -->

> 本仓库 `AICT_Linux` 分支维护 Linux 桌面版（GTK4 + libadwaita + WebKitGTK）；请以 `AICT_Linux` 为基线提交。

## 实现要点

<!-- 关键设计、取舍或需要注意的边界（可选） -->

## 验证

- [ ] 本地运行 `./gradlew -p linux test` 全部通过（115 项）
- [ ] 涉及界面/WebView/插件面板：已运行 `--smoke` 或在桌面环境手动验证（附截图/日志）
- [ ] 涉及打包：已运行 `./gradlew -p linux :app-gtk:packageLinux` 并验证产物可启动
- [ ] 涉及协议/工具/插件：已说明测试方式与使用的外部模型/协议
- [ ] 已补充或更新相关测试（如需要）

## 自查

- [ ] 没有提交 API Key、主密码、`secrets.enc`、个人数据目录或构建产物
- [ ] 已更新相关文档 / `CHANGELOG.md`（如用户可见变更）
- [ ] 没有引入未经说明的新增第三方依赖（如引入请在此说明原因与许可证）
- [ ] `core` 未引入 GTK/Android 依赖；GTK 主线程未执行阻塞操作
