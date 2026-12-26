# 插件工坊（com.aict.forge）v1.0.1

让 AICT 自己给自己开发 JS 插件：在应用内初始化项目、读写源码、校验清单与脚本、打包 zip，并通过 `plugins.install` 唤起安装确认对话框完成自举闭环。

## 安装

- 下载本目录的 [`com.aict.forge-1.0.1.zip`](com.aict.forge-1.0.1.zip)，在 AICT「设置 → 插件管理」中导入即可（同 id 覆盖安装会保留配置）。
- 或在 AICT 内让模型调用工坊的 `forge_init` / `forge_write` / `forge_validate` / `forge_pack` / `forge_install` 工具（工具对外名 `plugin_com_aict_forge_<id>`）。

GitHub Release 附件同步提供：`v5.1.0` → `aict-forge-plugin-v1.0.1.zip`。

## 提供的能力

- 工具：`forge_reference`（SDK/清单参考）、`forge_init`（初始化项目）、`forge_write` / `forge_read` / `forge_list`（读写与列目录）、`forge_validate`（校验清单、脚本语法、权限声明、`minHostVersion` 与 `dependencies`）、`forge_pack`（纯 JS 打包 zip）、`forge_install`（调 `plugins.install` 走安装确认）、`forge_delete`。
- 钩子：`beforeRequest` 在用户提到开发/修改插件时追加使用流程（可在插件设置关闭 `autoHint`）。
- 动作：`guide` 可在插件详情页查看当前已安装插件与使用方式。

## 文件

- `plugin.json` — 插件清单（权限：`tools`、`filesystem`、`hooks`、`ui`、`plugins`）
- `main.js` — 插件脚本（纯 JS，无原生代码）
- `com.aict.forge-1.0.1.zip` — 可直接导入 AICT 的安装包

## v1.0.1 变更

- 速查文档与引导提示同步到 V5.1 运行时：常驻作用域（顶层状态跨调用保留、超时/异常重建、重入使用临时作用域）、各入口超时（describe 8s / 钩子 15s / 工具 25s / 面板 25s / 协议 45s / 动作与分类 60s，等待宿主调用期间暂停计时）、`onContextBuild` / `onError` 观察钩子、`minHostVersion` / `dependencies` 清单字段、`java` 权限高风险与网络域名收紧说明。
- `forge_validate` 新增 `minHostVersion`（格式与当前宿主版本比较）和 `dependencies`（类型、数量 ≤30、格式、自依赖警告）校验。

## 常见问题

- 旧版本插件包若在脚本里调用不存在的宿主方法（如 `ui.prompt`），请按下文「开发文档」给出的 `ctx.ui.dialog / ctx.ui.ask` 重新生成并打包；AICT 的插件开发文档见仓库 [`docs/PLUGINS.md`](../../docs/PLUGINS.md)。
