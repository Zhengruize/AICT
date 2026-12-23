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
                    Text("AICT", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "AI Chat Terminal · 版本 4.3.1 · Apache-2.0",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AboutCard("对话与模型") {
                AboutLine("OpenAI Chat Completions / Responses、Anthropic Messages 三种原生协议，多提供商、多模型、任意参数可调")
                AboutLine("流式输出（含思考过程）、Markdown / 表格 / LaTeX 公式，支持图片、PDF、音频、视频输入")
            }

            AboutCard("工具") {
                AboutLine("websearch、draw-svg / draw-chart / draw-flow、view-assets、run_js、ask_user，以及 draft → add_assets → reply 草稿工作流")
                AboutLine("run_js 内置 aict SDK（含 aict.askUser）：可在脚本里向用户提问并直接按回答分支")
                AboutLine("工具开关、搜索模式与调用方式（两者皆允许 / 仅 JS / 仅一般）按会话在输入栏切换")
            }

            AboutCard("提供商与搜索") {
                AboutLine("「提供商」页顶部切换 模型 / 搜索，搜索服务可自行添加与删除，不再分散在设置里")
                AboutLine("插件可通过 AICT.registerCategory 在此页注册任意自定义分类（条目列表或嵌入 HTML 面板）")
            }

            AboutCard("插件") {
                AboutLine("zip 插件包：plugin.json + JS（Rhino 沙箱）或 DEX（classes.dex）+ 可选 HTML 面板；权限矩阵逐项开关")
                AboutLine("可扩展工具、提供商预设、自定义协议、工作流钩子、对话框、动作、主题、宿主 API 与提供商页分类")
                AboutLine("开发文档：设置 → 插件管理 → 开发文档（仓库 docs/PLUGINS.md）")
            }

            AboutCard("存储与隐私") {
                AboutLine("会话与配置仅保存在本机，无遥测、无云端同步；API Key 使用 Android Keystore（AES-256-GCM）加密存储")
                AboutLine("允许明文 HTTP 以便连接 Ollama / 内网服务，公网请使用 HTTPS")
            }

            AboutCard("开源") {
                AboutLine("Apache License 2.0 · https://github.com/Zhengruize/AICT")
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
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
