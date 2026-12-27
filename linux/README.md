# AICT Linux（GTK4 桌面版）

这是 AICT 的 Linux 桌面版工程，独立于仓库根目录的 Android 工程。

- 主文档：[README.md](../README.md)
- 技术参考：[docs/TECHNICAL.md](../docs/TECHNICAL.md)
- 开发/测试/打包：[docs/DEVELOPMENT.md](../docs/DEVELOPMENT.md)
- 移植方案与决策：[docs/LINUX_PORT_PLAN.md](../docs/LINUX_PORT_PLAN.md)
- 插件开发：[docs/PLUGINS.md](../docs/PLUGINS.md)

## 快速命令

```bash
# 在仓库根目录执行
./gradlew -p linux test                    # 115 项单元测试
./gradlew -p linux :app-gtk:installDist    # 构建并生成可执行目录
./linux/app-gtk/build/install/app-gtk/bin/app-gtk

./gradlew -p linux :app-gtk:packageLinux   # 生成 tar.gz 与 .deb
# 产物：linux/app-gtk/build/dist/aict-linux-6.0.0.tar.gz
#       linux/app-gtk/build/dist/aict_6.0.0_amd64.deb
```

环境要求：JDK 22+、GTK 4.10+、libadwaita 1.4+、WebKitGTK 6.0；可选 `secret-tool`。发布包已内置 jlink 运行时。

## 模块

| 模块 | 说明 |
|---|---|
| `core/` | 纯 JVM 业务核心（模型、协议、上下文、工具、AppViewModel、Repository、插件管理） |
| `platform-linux/` | Linux 平台实现：SecretStoreLinux、MediaLinux、SvgRendererBatik |
| `app-gtk/` | GTK4 + libadwaita + WebKitGTK 桌面界面与本地 Web 桥 |
| `plugin-sdk/` | 纯 Java 插件 SDK 接口（Linux 端拒绝 DEX 运行时，仅 JS 插件可用） |
| `packaging/` | `.desktop`、SVG 图标、启动脚本与 `.deb` 构建脚本 |
