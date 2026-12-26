package com.aichat.terminal.ui.screens

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.text.KeyboardOptions
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.tools.plugin.PendingPluginInstall
import com.aichat.terminal.tools.plugin.PLUGIN_PERMISSION_KEYS
import com.aichat.terminal.tools.plugin.PluginInfo
import com.aichat.terminal.tools.plugin.featureEnabled
import com.aichat.terminal.tools.plugin.permissionGranted
import com.aichat.terminal.tools.plugin.pluginPermissionDesc
import com.aichat.terminal.tools.plugin.pluginPermissionLabel
import com.aichat.terminal.tools.plugin.pluginPermissionTitle
import com.aichat.terminal.ui.components.MarkdownText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginsScreen(vm: AppViewModel, state: AppUiState, snackbarHostState: SnackbarHostState) {
    BackHandler { vm.back() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.inspectPluginUri(uri)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("插件", style = MaterialTheme.typography.titleLarge) },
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
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    modifier = Modifier.height(38.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("导入插件 (.zip)")
                }
                OutlinedButton(
                    onClick = { vm.openPluginDocs() },
                    modifier = Modifier.height(38.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("开发文档")
                }
                OutlinedButton(
                    onClick = { vm.openPluginPermissions() },
                    modifier = Modifier.height(38.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("权限与功能")
                }
            }

            Text(
                "已安装（${state.plugins.size}）",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
            if (state.plugins.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "尚未安装插件。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                state.plugins.forEach { info -> PluginSummaryCard(info, vm) }
            }
        }
    }
}

@Composable
private fun PluginSectionCard(title: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 8.dp),
        )
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = { content() },
            )
        }
    }
}

@Composable
private fun PluginSummaryCard(info: PluginInfo, vm: AppViewModel) {
    val m = info.manifest
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().clickable { vm.openPluginDetail(info.id) },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        Icons.Default.Extension,
                        contentDescription = null,
                        modifier = Modifier.padding(8.dp).size(18.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${m.name}  v${m.version}",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${info.id} · ${if (m.runtime == "dex") "DEX" else "JS"}${if (m.author.isNotBlank()) " · ${m.author}" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = info.enabled,
                    onCheckedChange = { vm.setPluginEnabled(info.id, it) },
                )
            }
            if (m.description.isNotBlank()) {
                Text(
                    m.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val summary = buildList {
                if (info.tools.isNotEmpty()) add("${info.tools.size} 个工具")
                if (info.providers.isNotEmpty()) add("${info.providers.size} 个提供商预设")
                if (info.hooks.isNotEmpty()) add("${info.hooks.size} 个工作流钩子")
                if (m.panels.isNotEmpty()) add("${m.panels.size} 个面板")
                if (info.protocols.isNotEmpty()) add("${info.protocols.size} 个自定义协议")
                if (info.actions.isNotEmpty()) add("${info.actions.size} 个动作")
                if (info.themes.isNotEmpty()) add("${info.themes.size} 个主题")
                if (info.categories.isNotEmpty()) add("${info.categories.size} 个分类")
                if (m.settings.isNotEmpty()) add("${m.settings.size} 项配置")
            }.joinToString(" · ")
            if (summary.isNotEmpty()) {
                Text(summary, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            if (info.error != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "初始化失败：${info.error}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text(
                    "查看详情与配置 →",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable { vm.openPluginDetail(info.id) }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
fun PluginInstallConfirmDialog(pending: PendingPluginInstall, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val m = pending.manifest
    val dex = m.runtime == "dex"
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("确认安装插件") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("${m.name} v${m.version}", style = MaterialTheme.typography.titleMedium)
                Text(
                    "id：${m.id}${if (m.author.isNotBlank()) " · 作者：${m.author}" else ""} · 运行方式：${if (dex) "DEX（原生代码）" else "JS（沙箱）"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "包指纹 SHA-256：${pending.sha256.chunked(16).joinToString(" ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (m.minHostVersion.isNotBlank()) {
                    Text("最低宿主版本：≥ ${m.minHostVersion}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (m.dependencies.isNotEmpty()) {
                    Text("依赖插件：${m.dependencies.joinToString("、")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (m.provides.isNotEmpty() || m.consumes.events.isNotEmpty() || m.consumes.calls.isNotEmpty()) {
                    Text(
                        buildString {
                            if (m.provides.isNotEmpty()) append("导出通道：${m.provides.joinToString("、")}\n")
                            if (m.consumes.events.isNotEmpty()) append("可订阅事件：${m.consumes.events.joinToString("、")}\n")
                            if (m.consumes.calls.isNotEmpty()) append("可调用目标：${m.consumes.calls.joinToString("、")}")
                        }.trimEnd(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (m.description.isNotBlank()) {
                    Text(m.description, style = MaterialTheme.typography.bodySmall)
                }
                if (m.permissions.isEmpty()) {
                    Text("该插件未声明任何权限。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("该插件声明以下权限：", style = MaterialTheme.typography.titleSmall)
                    m.permissions.forEach { p ->
                        Text("• ${pluginPermissionLabel(p)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (m.networkDomains.isNotEmpty()) {
                    Text(
                        "网络白名单：${m.networkDomains.joinToString("、")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (m.settings.isNotEmpty()) {
                    Text("配置项：${m.settings.joinToString("、") { it.label }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (m.panels.isNotEmpty()) {
                    Text("面板：${m.panels.joinToString("、") { it.title }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val javaRisk = m.permissions.any {
                    val k = it.substringBefore(':').trim().lowercase()
                    k == "java" || k == "*"
                }
                if (dex) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "高风险：DEX 插件会在应用进程内运行原生 Dalvik 代码，可能读取或修改应用私有数据、绕过网络白名单并导致崩溃。仅安装你完全信任的 DEX 插件。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                } else if (javaRisk) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "高风险：该插件声明了 Java 互操作权限。开启后 JavaScript 可调用应用进程内任意 Java / Android 类与宿主对象，等同任意代码执行，可绕过沙箱、网络白名单与权限矩阵。仅安装你完全信任的插件。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                } else {
                    Text(
                        "JS 插件在无 Java 访问的 Rhino 沙箱内执行：网络请求受 network 权限与 networkDomains 约束（networkDomains 为空表示不限制域名，未授予 network 权限则禁止联网）；插件仍可能读取你配置给它的信息和插件自己的存储。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(if (dex) "我信任并安装" else "同意并安装") }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("取消") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginDetailScreen(vm: AppViewModel, state: AppUiState, pluginId: String, snackbarHostState: SnackbarHostState) {
    BackHandler { vm.back() }
    val info = state.plugins.firstOrNull { it.id == pluginId }
    var showUninstall by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        info?.manifest?.name ?: "插件详情",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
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
        if (info == null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("插件不存在或已卸载", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Scaffold
        }
        val m = info.manifest
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${m.name}  v${m.version}", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${m.id} · ${if (m.runtime == "dex") "DEX 原生" else "JS 沙箱"}${if (m.author.isNotBlank()) " · ${m.author}" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = info.enabled, onCheckedChange = { vm.setPluginEnabled(pluginId, it) })
                    }
                    if (m.description.isNotBlank()) {
                        Text(m.description, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (m.minHostVersion.isNotBlank()) {
                        Text(
                            "最低宿主版本：≥ ${m.minHostVersion}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (m.dependencies.isNotEmpty()) {
                        Text(
                            "依赖插件：${m.dependencies.joinToString("、")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (info.error != null) {
                        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(10.dp)) {
                            Text(
                                "初始化/加载失败：${info.error}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                            )
                        }
                    }
                }
            }

            PluginSectionCard("权限与功能") {
                if (m.permissions.isEmpty()) {
                    Text("清单未声明权限；当前生效权限：", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(
                        "清单声明：${m.permissions.joinToString("、") { pluginPermissionLabel(it) }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val granted = PLUGIN_PERMISSION_KEYS.filter { info.permissionGranted(it) }.map { pluginPermissionTitle(it) }
                val denied = PLUGIN_PERMISSION_KEYS.filterNot { info.permissionGranted(it) }.map { pluginPermissionTitle(it) }
                Text("已授予：${granted.joinToString("、").ifBlank { "无" }}", style = MaterialTheme.typography.bodySmall)
                if (denied.isNotEmpty()) {
                    Text("已关闭：${denied.joinToString("、")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (m.networkDomains.isNotEmpty()) {
                    Text(
                        "网络白名单：${m.networkDomains.joinToString("、")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = { vm.openPluginPermissions() },
                    modifier = Modifier.fillMaxWidth().height(38.dp),
                ) { Text("逐项开关权限与功能") }
            }

            if (m.settings.isNotEmpty()) {
                PluginConfigCard(vm, info)
            }

            if (info.tools.isNotEmpty()) {
                PluginSectionCard("注册的工具") {
                    info.tools.forEach { t ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${t.title}（${t.exposedName}）", style = MaterialTheme.typography.titleSmall)
                            if (t.description.isNotBlank()) {
                                Text(t.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (info.providers.isNotEmpty()) {
                PluginSectionCard("提供商预设") {
                    info.providers.forEach { p ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${p.name}（${p.protocol.label} · ${p.id}）", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${p.baseUrl} · ${p.models.size} 个模型：${p.models.joinToString("、") { it.displayName }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (info.protocols.isNotEmpty()) {
                PluginSectionCard("自定义协议") {
                    info.protocols.forEach { proto ->
                        val on = info.permissionGranted("providers") && info.featureEnabled("protocol", proto.id)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${proto.name}（${proto.id}）${if (on) "" else " · 已关闭"}", style = MaterialTheme.typography.titleSmall)
                            if (proto.description.isNotBlank()) {
                                Text(proto.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            val detailActions = info.actions
            if (detailActions.isNotEmpty()) {
                PluginSectionCard("插件动作") {
                    detailActions.forEach { action ->
                        val on = info.permissionGranted("ui") && info.featureEnabled("action", action.id)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    action.title + (if (action.placement == "chat") "（聊天栏）" else "") + if (on) "" else "（已关闭）",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                if (action.description.isNotBlank()) {
                                    Text(action.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            TextButton(onClick = { vm.runPluginAction(pluginId, action.id) }, enabled = on) { Text("运行") }
                        }
                    }
                }
            }

            if (info.themes.isNotEmpty()) {
                PluginSectionCard("主题预设") {
                    info.themes.forEach { theme ->
                        val on = info.permissionGranted("ui") && info.featureEnabled("theme", theme.id)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val swatch = runCatching {
                                Color(0xFF000000L or theme.primary.removePrefix("#").toLong(16))
                            }.getOrNull()
                            if (swatch != null) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = swatch,
                                    modifier = Modifier.size(28.dp),
                                ) {}
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(theme.name + if (on) "" else "（已关闭）", style = MaterialTheme.typography.titleSmall)
                                Text(theme.primary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { vm.applyPluginTheme(theme.primary) }, enabled = on) { Text("应用为主色") }
                        }
                    }
                }
            }

            if (info.categories.isNotEmpty()) {
                PluginSectionCard("提供商页分类") {
                    info.categories.forEach { cat ->
                        val on = info.permissionGranted("ui") && info.featureEnabled("category", cat.id)
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(cat.title + if (on) "" else "（已关闭）", style = MaterialTheme.typography.titleSmall)
                            Text(
                                buildString {
                                    append("显示在「提供商」页顶部切换条")
                                    if (cat.panel.isNotBlank()) append(" · 嵌入面板 ${cat.panel}")
                                    if (cat.entries.isNotEmpty()) append(" · ${cat.entries.size} 个条目")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (info.hooks.isNotEmpty()) {
                PluginSectionCard("工作流钩子") {
                    info.hooks.forEach { h ->
                        Text("${h.name} — ${h.description}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            if (m.provides.isNotEmpty() || m.consumes.events.isNotEmpty() || m.consumes.calls.isNotEmpty() ||
                info.ipcChannels.isNotEmpty() || info.ipcEvents.isNotEmpty()
            ) {
                PluginSectionCard("插件间通信") {
                    if (m.provides.isNotEmpty()) {
                        Text("清单导出：${m.provides.joinToString("、")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (m.consumes.events.isNotEmpty()) {
                        Text("可订阅事件：${m.consumes.events.joinToString("、")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (m.consumes.calls.isNotEmpty()) {
                        Text("可调用目标：${m.consumes.calls.joinToString("、")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (info.ipcChannels.isNotEmpty()) {
                        Text("已注册通道：${info.ipcChannels.joinToString("、")}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (info.ipcEvents.isNotEmpty()) {
                        Text("已注册订阅：${info.ipcEvents.joinToString("、")}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (!info.permissionGranted("ipc")) {
                        Text("插件间通信权限未授予，可在下方逐项开关中开启。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            if (m.panels.isNotEmpty()) {
                PluginSectionCard("界面面板") {
                    m.panels.forEach { panel ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { vm.openPluginPanel(pluginId, panel.id) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(panel.title, style = MaterialTheme.typography.titleSmall)
                                Text(panel.entry, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("打开", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            PluginSectionCard("插件日志（最近 ${info.logs.size} 条）") {
                if (info.logs.isEmpty()) {
                    Text("暂无日志。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    SelectionContainer {
                        Text(
                            text = info.logs.takeLast(25).joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = { showUninstall = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("卸载插件", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (showUninstall) {
        AlertDialog(
            onDismissRequest = { showUninstall = false },
            title = { Text("卸载插件") },
            text = {
                Text("确定卸载「${info?.manifest?.name ?: pluginId}」？它的配置、私有存储与注册的工具/提供商/钩子都会一并移除。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showUninstall = false
                    vm.uninstallPlugin(pluginId)
                }) { Text("卸载", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showUninstall = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun PluginConfigCard(vm: AppViewModel, info: PluginInfo) {
    val m = info.manifest
    var values by remember(info.id, m.version) {
        mutableStateOf(m.settings.associate { it.key to (info.config[it.key] ?: it.default) })
    }
    PluginSectionCard("插件配置") {
        m.settings.forEach { field ->
            val current = values[field.key] ?: field.default
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (field.type) {
                    "switch" -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(field.label, style = MaterialTheme.typography.titleSmall)
                                if (field.description.isNotBlank()) {
                                    Text(field.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Switch(
                                checked = current.equals("true", ignoreCase = true),
                                onCheckedChange = { checked -> values = values + (field.key to if (checked) "true" else "false") },
                            )
                        }
                    }
                    "select" -> {
                        Text(field.label, style = MaterialTheme.typography.titleSmall)
                        if (field.description.isNotBlank()) {
                            Text(field.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            field.options.forEach { opt ->
                                FilterChip(
                                    selected = current == opt,
                                    onClick = { values = values + (field.key to opt) },
                                    label = { Text(opt) },
                                )
                            }
                        }
                    }
                    else -> {
                        OutlinedTextField(
                            value = current,
                            onValueChange = { v -> values = values + (field.key to v) },
                            label = { Text(field.label) },
                            placeholder = field.placeholder.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                            supportingText = field.description.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                            singleLine = field.type != "textarea",
                            visualTransformation = if (field.type == "password") PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                            keyboardOptions = if (field.type == "number") KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        Button(
            onClick = { vm.savePluginConfig(info.id, values) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("保存配置") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginPanelScreen(
    vm: AppViewModel,
    state: AppUiState,
    pluginId: String,
    panelId: String,
    snackbarHostState: SnackbarHostState,
) {
    BackHandler { vm.back() }
    val context = LocalContext.current
    val info = state.plugins.firstOrNull { it.id == pluginId }
    val panel = info?.manifest?.panels?.firstOrNull { it.id == panelId }
    val file = remember(pluginId, panelId, state.plugins) { vm.pluginPanelFile(pluginId, panelId) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        panel?.title ?: "插件面板",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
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
        if (file == null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("找不到插件面板文件，或插件已被停用/卸载", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Scaffold
        }
        val webView = remember(file.absolutePath) {
            createPluginWebView(context, vm, pluginId, panelId, file.absolutePath)
        }
        DisposableEffect(webView) {
            onDispose {
                runCatching { webView.destroy() }
            }
        }
        AndroidView(
            factory = { webView },
            modifier = Modifier.fillMaxSize().padding(padding),
        )
    }
}

/** 可嵌入任意页面的插件 HTML 面板（例如「提供商」页的插件自定义分类）。 */
@Composable
internal fun PluginPanelView(
    vm: AppViewModel,
    pluginId: String,
    panelId: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val file = remember(pluginId, panelId, vm.state.value.plugins) { vm.pluginPanelFile(pluginId, panelId) }
    if (file == null) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                "找不到插件面板文件，或插件已被停用/卸载",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val webView = remember(file.absolutePath) {
        createPluginWebView(context, vm, pluginId, panelId, file.absolutePath)
    }
    DisposableEffect(webView) {
        onDispose { runCatching { webView.destroy() } }
    }
    AndroidView(factory = { webView }, modifier = modifier)
}

@SuppressLint("SetJavaScriptEnabled")
private fun createPluginWebView(
    context: android.content.Context,
    vm: AppViewModel,
    pluginId: String,
    panelId: String,
    path: String,
): WebView {
    val webView = WebView(context)
    webView.settings.javaScriptEnabled = true
    webView.settings.domStorageEnabled = true
    webView.settings.allowFileAccess = true
    webView.settings.allowContentAccess = false
    // 面板 HTML 不允许直接访问互联网：所有网络请求必须经 AictPanel.call -> 插件 JS 处理器 -> 宿主白名单
    runCatching { webView.settings.blockNetworkLoads = true }
    webView.addJavascriptInterface(PluginPanelBridge(vm, pluginId, panelId), "AictPanel")
    webView.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            return request?.url?.scheme != "file"
        }
    }
    webView.loadUrl(Uri.fromFile(java.io.File(path)).toString())
    return webView
}

/** 注入到插件 HTML 面板中的桥：配置/存储/调用插件面板处理器。 */
private class PluginPanelBridge(
    private val vm: AppViewModel,
    private val pluginId: String,
    private val panelId: String,
) {
    @JavascriptInterface
    fun getConfig(): String = vm.pluginPanelConfigJson(pluginId)

    @JavascriptInterface
    fun storageGet(key: String?): String? = if (key == null) null else vm.pluginPanelStorageGet(pluginId, key)

    @JavascriptInterface
    fun storageSet(key: String?, value: String?) {
        if (key != null) vm.pluginPanelStorageSet(pluginId, key, value ?: "")
    }

    @JavascriptInterface
    fun storageRemove(key: String?) {
        if (key != null) vm.pluginPanelStorageRemove(pluginId, key)
    }

    @JavascriptInterface
    fun call(action: String?, dataJson: String?): String =
        vm.pluginPanelInvoke(pluginId, panelId, action ?: "", dataJson ?: "{}")

    @JavascriptInterface
    fun log(message: String?) {
        if (message != null) vm.pluginPanelLog(pluginId, message)
    }

    @JavascriptInterface
    fun notify(message: String?) {
        if (message != null) vm.pluginPanelNotify(message)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginDocsScreen(vm: AppViewModel, snackbarHostState: SnackbarHostState) {
    BackHandler { vm.back() }
    val context = LocalContext.current
    val docs = remember {
        runCatching { context.assets.open("plugin-docs.md").bufferedReader(Charsets.UTF_8).use { it.readText() } }
            .getOrDefault("# 插件开发文档\n\n文档资源缺失，请查看仓库 docs/PLUGINS.md。")
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("插件开发文档", style = MaterialTheme.typography.titleLarge) },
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
                .padding(bottom = 32.dp),
        ) {
            SelectionContainer {
                MarkdownText(docs)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PluginPermissionsScreen(vm: AppViewModel, state: AppUiState, snackbarHostState: SnackbarHostState) {
    BackHandler { vm.back() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("插件权限与功能", style = MaterialTheme.typography.titleLarge) },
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
            Text(
                "按插件逐项开关权限与功能：标签高亮表示已开启，点击切换。关闭某项后相关调用会立即返回“未授权/已关闭”。未在清单中声明的权限默认关闭，也可以在这里手动授予；修改 java / dex 等权限会重新加载插件运行时。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.plugins.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("尚未安装插件。", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            state.plugins.forEach { info ->
                PluginPermissionMatrixCard(vm, info)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginPermissionMatrixCard(vm: AppViewModel, info: PluginInfo) {
    var showHelp by remember(info.id) { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${info.manifest.name}  v${info.manifest.version}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${info.id} · ${if (info.manifest.runtime == "dex") "DEX" else "JS"}${if (info.error != null) " · 加载失败：${info.error}" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (info.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = info.enabled, onCheckedChange = { vm.setPluginEnabled(info.id, it) })
            }
            if (!info.enabled) {
                Text("插件已停用；下方开关仍可预先配置，启用后生效。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Text("权限", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PLUGIN_PERMISSION_KEYS.forEach { key ->
                    val on = info.permissionGranted(key)
                    FilterChip(
                        selected = on,
                        onClick = { vm.setPluginPermission(info.id, key, !on) },
                        label = { Text(pluginPermissionTitle(key)) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showHelp = !showHelp }) { Text(if (showHelp) "收起权限说明" else "查看权限说明") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { vm.resetPluginGrants(info.id) }) { Text("恢复清单默认") }
            }
            if (showHelp) {
                PLUGIN_PERMISSION_KEYS.forEach { key ->
                    Text(
                        "• ${pluginPermissionTitle(key)}：${pluginPermissionDesc(key)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Text("功能开关", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            val anyFeature = info.tools.isNotEmpty() || info.hooks.isNotEmpty() || info.manifest.panels.isNotEmpty() ||
                info.providers.isNotEmpty() || info.protocols.isNotEmpty() || info.actions.isNotEmpty() ||
                info.themes.isNotEmpty() || info.categories.isNotEmpty() || info.ipcChannels.isNotEmpty() ||
                info.ipcEvents.isNotEmpty()
            if (!anyFeature) {
                Text("该插件没有注册可单独开关的工具/钩子/面板/提供商/协议/动作/主题/分类/通信通道。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (info.tools.isNotEmpty()) {
                FeatureChipGroup(vm, info, "tool", "工具", info.tools.map { it.id to it.title })
            }
            if (info.hooks.isNotEmpty()) {
                FeatureChipGroup(vm, info, "hook", "工作流钩子", info.hooks.map { it.name to it.name })
            }
            if (info.manifest.panels.isNotEmpty()) {
                FeatureChipGroup(vm, info, "panel", "面板", info.manifest.panels.map { it.id to it.title })
            }
            if (info.providers.isNotEmpty()) {
                val prefix = "plugin_" + com.aichat.terminal.tools.plugin.PluginManager.sanitizeName(info.id) + "_"
                FeatureChipGroup(vm, info, "provider", "提供商预设", info.providers.map { it.id.removePrefix(prefix) to it.name })
            }
            if (info.protocols.isNotEmpty()) {
                FeatureChipGroup(vm, info, "protocol", "自定义协议", info.protocols.map { it.id to it.name })
            }
            if (info.actions.isNotEmpty()) {
                FeatureChipGroup(vm, info, "action", "界面动作", info.actions.map { it.id to it.title })
            }
            if (info.themes.isNotEmpty()) {
                FeatureChipGroup(vm, info, "theme", "主题预设", info.themes.map { it.id to it.name })
            }
            if (info.categories.isNotEmpty()) {
                FeatureChipGroup(vm, info, "category", "提供商页分类", info.categories.map { it.id to it.title })
            }
            if (info.ipcEvents.isNotEmpty()) {
                FeatureChipGroup(vm, info, "ipcEvent", "订阅事件（插件间通信）", info.ipcEvents.map { it to it })
            }
            if (info.ipcChannels.isNotEmpty()) {
                FeatureChipGroup(vm, info, "ipcChannel", "导出通道（插件间通信）", info.ipcChannels.map { it to it })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeatureChipGroup(
    vm: AppViewModel,
    info: PluginInfo,
    kind: String,
    title: String,
    items: List<Pair<String, String>>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items.forEach { (id, label) ->
                val on = info.featureEnabled(kind, id)
                FilterChip(
                    selected = on,
                    onClick = { vm.setPluginFeatureEnabled(info.id, kind, id, !on) },
                    label = { Text(label) },
                )
            }
        }
    }
}
