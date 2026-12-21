package com.aichat.terminal.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(vm: AppViewModel, @Suppress("UNUSED_PARAMETER") state: AppUiState, snackbarHostState: SnackbarHostState) {
    BackHandler { vm.back() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("关于", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = { vm.back() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.padding(10.dp).size(24.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("AI Chat Terminal", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "版本 4.2.0 · 包名 com.aichat.terminal",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AboutCard("协议与模型") {
                AboutLine("OpenAI Chat Completions、OpenAI Responses、Anthropic Messages 三种原生协议")
                AboutLine("多提供商、多模型；任意请求参数可调（表单 + 原始 JSON）")
                AboutLine("多模态输入：图片、PDF、音频、视频（由模型能力决定，可在模型设置中覆盖）")
                AboutLine("输出：流式文本 + 思考过程 + Markdown / 表格 / LaTeX 公式")
            }

            AboutCard("联网搜索") {
                AboutLine("预置 DeepSeek 搜索与 Tavily，在「设置 → 联网搜索」中切换服务与配置 Key")
                AboutLine("搜索模式（禁止 / 按需 / 强制）按会话设置，在对话输入栏切换")
            }

            AboutCard("工具与工作流") {
                AboutLine("绘图工具：draw-svg、draw-chart、draw-flow；视觉模型可用 view-assets 查看渲染效果")
                AboutLine("计算工具：run_js —— 内置 JavaScript 引擎（Rhino），让模型执行代码做复杂数值计算、统计与验证；单次最长 10 秒，不能访问网络、文件或 Java 类")
                AboutLine("run_js 内提供 aict SDK：aict.drawSvg / drawChart / drawFlow / draft / readDraft / editDraft / addAssets / reply / askUser，参数和返回值与直接调用对应工具一致，可直接把计算出的坐标/数据拼进 SVG 或图表，也可在脚本内提问并按用户回答走不同分支")
                AboutLine("调用方式（会话级，输入栏下拉框）：两者皆允许（默认）/ 仅 JS 调用（只下发 run_js，工具只能经 aict SDK 调用）/ 仅一般调用（run_js 仅作计算器，关闭 aict SDK）")
                AboutLine("草稿工作流：draft、read_draft、edit_draft、add_assets、reply")
                AboutLine("原生问用户：ask_user —— 模型直接调用，或在 run_js 内用 aict.askUser 调用，弹出应用内 Material 3 对话框并阻塞等待用户回答，支持预设选项 + 自定义文本，返回 answered / answer / choice / cancelled / timedOut（超时默认 120 秒；在 run_js 内等待回答不计入 10 秒执行超时）")
                AboutLine("工具调用上限：每次提问最多 20 轮（可在「设置 → 工具调用」中调整为 1–100 轮）")
                AboutLine("素材编号：前缀_轮数_本轮第几个（如 svg_001_01），同一会话内唯一")
                AboutLine("启用的工具按会话设置，在对话输入栏的「工具」下拉框中复选")
            }

            AboutCard("插件系统") {
                AboutLine("设置 → 插件管理：导入 .zip 插件包（plugin.json + JS 或 classes.dex + 可选 HTML 面板），安装前展示声明权限并要求确认")
                AboutLine("JS 插件运行在 Rhino 沙箱：可注册工具、提供商预设、beforeRequest / afterTool 工作流钩子、声明式配置表单与 HTML 面板；网络请求仅限 networkDomains 白名单")
                AboutLine("DEX 插件（实验/高风险）：DexClassLoader 加载 classes.dex，实现 AictDexPlugin 接口，在应用进程内运行原生代码、无沙箱隔离")
                AboutLine("V4.1：插件交互对话框与阻塞式提问——ui.dialog 支持 info / confirm / input / select / multiSelect，ui.ask 支持预设选项与自定义文本并阻塞等待用户回答；新增 plugins 权限与 plugins.list / plugins.install 宿主 API；JS 全局对象统一为 AICT（兼容别名 Aict）")
                AboutLine("插件开发文档：设置 → 插件管理 → 开发文档；仓库 docs/PLUGINS.md 与 plugin-sdk 模块；内置文字工具箱 / 提供商 / DEX 示例插件可一键安装")
                AboutLine("V4 全权限与全组件接口：权限矩阵逐项开关（网络 / 文件系统 / Java 互操作 / 工具 / 提供商与协议 / 钩子 / 会话 / 设置 / 搜索 / 界面 / 存储 / 核心覆盖 / DEX）与每个工具/钩子/面板/提供商/协议/动作/主题独立开关")
                AboutLine("JS 可声明 * 或 java 权限启用 Rhino Java/Android 完整互操作；AICT.host / DEX host.call 提供设置、提供商、搜索、会话、工具、文件读写等宿主 API；支持自定义协议适配器、beforeTool 拦截/替换内置工具、generateTitle 标题接管、聊天栏动作与主题预设")
            }

            AboutCard("存储与隐私") {
                AboutLine("会话与配置保存在应用私有目录")
                AboutLine("API Key 使用 Android Keystore（AES-256-GCM）加密存储，allowBackup=false")
                AboutLine("无任何遥测或云端同步，请求直接从本机发往你配置的 API 地址")
                AboutLine("允许明文 HTTP 以便连接 Ollama / 内网服务，公网请使用 HTTPS")
            }

            AboutCard("开源许可") {
                AboutLine("本项目基于 Apache License 2.0 开源")
                AboutLine("https://github.com/Zhengruize/AICT")
            }
        }
    }
}

@Composable
private fun AboutCard(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun AboutLine(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text("•", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
