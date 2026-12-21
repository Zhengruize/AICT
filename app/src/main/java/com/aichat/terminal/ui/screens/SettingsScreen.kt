package com.aichat.terminal.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.data.SearchMode
import com.aichat.terminal.data.ThemeMode
import com.aichat.terminal.ui.components.ConfirmDialog
import com.aichat.terminal.ui.components.SessionPromptDialog
import com.aichat.terminal.ui.components.TextInputDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel, state: AppUiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = state.settings
    val currentModel = state.providers.firstOrNull { it.id == settings.currentProviderId }
        ?.models?.firstOrNull { it.id == settings.currentModelId }
    val modelHasVision = currentModel?.vision == true

    var showGlobalPrompt by remember { mutableStateOf(false) }
    var showClearAll by remember { mutableStateOf(false) }
    var showMaxRounds by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val data = pendingExport
        pendingExport = null
        if (uri != null && data != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(data.toByteArray(Charsets.UTF_8)) }
                    }.isSuccess
                }
                vm.toast(if (ok) "全部会话已导出" else "导出失败")
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }.getOrNull()
                }
                if (text.isNullOrBlank()) {
                    vm.toast("读取文件失败")
                    return@launch
                }
                vm.importJson(text)
                    .onSuccess { vm.toast("已导入 $it 个会话") }
                    .onFailure { vm.toast("导入失败：${it.message ?: "文件格式不正确"}") }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("设置", style = MaterialTheme.typography.titleLarge) })
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
        ) {
            SettingsCard("外观") {
                Text("主题模式", style = MaterialTheme.typography.titleSmall)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = settings.themeMode == m,
                            onClick = { vm.updateSettings { it.copy(themeMode = m) } },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = ThemeMode.entries.size),
                        ) {
                            Text(
                                when (m) {
                                    ThemeMode.SYSTEM -> "跟随系统"
                                    ThemeMode.LIGHT -> "浅色"
                                    ThemeMode.DARK -> "深色"
                                },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("动态取色（Material You）", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "从系统壁纸提取配色（开启自定义主题色时不生效）"
                            else "需要 Android 12 及以上系统",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !settings.customColorEnabled,
                        onCheckedChange = { vm.updateSettings { s -> s.copy(dynamicColor = it) } },
                        enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !settings.customColorEnabled,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("自定义主题色", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "用你选择的颜色生成整套 Material 3 配色（主色、按钮、选中态等）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.customColorEnabled,
                        onCheckedChange = { vm.updateSettings { s -> s.copy(customColorEnabled = it) } },
                    )
                }

                if (settings.customColorEnabled) {
                    val presets = listOf(
                        0xFF6750A4L, 0xFF1E88E5L, 0xFF00897BL, 0xFF2E7D32L, 0xFFF9A825L,
                        0xFFEF6C00L, 0xFFD81B60L, 0xFF5C6BC0L, 0xFF00838FL, 0xFF7B1FA2L,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        presets.forEach { argb ->
                            val selected = settings.customColor == argb
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb.toInt()))
                                    .then(
                                        if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                        else Modifier,
                                    )
                                    .clickable { vm.updateSettings { s -> s.copy(customColor = argb) } },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = "当前主题色",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                    var hexText by remember(settings.customColor) {
                        mutableStateOf(String.format("#%06X", (settings.customColor and 0xFFFFFF).toInt()))
                    }
                    val parsedHex: Long? = remember(hexText) {
                        val h = hexText.trim().removePrefix("#")
                        if (h.length == 6) h.toLongOrNull(16)?.let { 0xFF000000L or it } else null
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = hexText,
                            onValueChange = { hexText = it },
                            label = { Text("自定义 HEX") },
                            placeholder = { Text("#1E88E5") },
                            singleLine = true,
                            isError = parsedHex == null,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = {
                                parsedHex?.let { v ->
                                    vm.updateSettings { s -> s.copy(customColor = v, customColorEnabled = true) }
                                }
                            },
                            enabled = parsedHex != null,
                        ) { Text("应用") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "当前配色预览：主色 / 容器色",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            SettingsCard("对话") {
                SettingRow(
                    icon = Icons.Default.Edit,
                    title = "全局系统提示词",
                    subtitle = settings.globalSystemPrompt.trim().ifBlank { "未设置（会话级提示词可在会话菜单中单独设置）" }.replace('\n', ' ').take(70),
                    onClick = { showGlobalPrompt = true },
                    showChevron = false,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("要求 AI 生成会话标题", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "首次提问结束后由 AI 总结一个简短标题；重命名会话时也可手动点「AI 生成」",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.aiGenerateTitle,
                        onCheckedChange = { vm.updateSettings { s -> s.copy(aiGenerateTitle = it) } },
                    )
                }
            }

            SettingsCard("工具调用") {
                val maxRounds = settings.maxToolRounds.coerceIn(1, 100)
                SettingRow(
                    icon = Icons.Default.Tune,
                    title = "最大工具调用轮次",
                    subtitle = "当前：$maxRounds 轮（可调范围 1–100，默认 20）。单次提问内模型最多连续调用工具的轮数；" +
                        "达到上限会停止调用并在消息中提示，可随时在此调大。",
                    onClick = { showMaxRounds = true },
                )
                Text(
                    "像「搜资料 → 画图表 → 打草稿 → 插图 → 发布」这类任务需要多轮工具调用；如果模型经常撞到上限，把它调到 30–50 即可。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SettingsCard("联网搜索") {
                val curSearch = state.searchProviders.firstOrNull { it.id == settings.searchProviderId }
                    ?: state.searchProviders.firstOrNull()
                SettingRow(
                    icon = Icons.Default.Public,
                    title = "搜索服务",
                    subtitle = buildString {
                        append("DeepSeek 搜索 / Tavily")
                        curSearch?.let { append(" · 当前：${it.name}") }
                        val configured = listOfNotNull(curSearch).any { vm.searchKeyConfigured(it) }
                        append(if (configured) " · Key 可用" else " · 尚未设置 Key")
                        append("（在此切换当前搜索服务）")
                    },
                    onClick = { vm.openSearchProviders() },
                )
                Text(
                    "每个会话的搜索模式（禁止 / 按需 / 强制）与启用的工具已移到对话输入栏，可按会话单独切换；这里只统一管理搜索服务与 API Key。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SettingsCard("数据") {
                SettingRow(
                    icon = Icons.Default.Download,
                    title = "导出全部会话",
                    subtitle = "导出为 JSON（含思考过程、Token 统计与内嵌附件）",
                    onClick = {
                        scope.launch {
                            val data = runCatching { vm.exportJson(null) }.getOrNull()
                            if (data == null) {
                                vm.toast("导出失败")
                            } else {
                                pendingExport = data
                                exportLauncher.launch("ai-chat-terminal-export.json")
                            }
                        }
                    },
                    showChevron = false,
                )
                SettingRow(
                    icon = Icons.Default.Upload,
                    title = "导入会话",
                    subtitle = "从导出的 JSON 文件导入（会话冲突时自动分配新 ID）",
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    showChevron = false,
                )
                SettingRow(
                    icon = Icons.Default.Restore,
                    title = "清除全部会话",
                    subtitle = "永久删除本机所有会话与消息（不可恢复）",
                    danger = true,
                    onClick = { showClearAll = true },
                    showChevron = false,
                )
                val totalMessages = state.sessions.sumOf { it.messageCount }
                val totalTokens = state.sessions.sumOf { it.tokens }
                Text(
                    "本机统计：${state.sessions.size} 个会话 · $totalMessages 条消息 · $totalTokens tokens",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SettingsCard("提供商与模型") {
                SettingRow(
                    icon = Icons.Default.Restore,
                    title = "恢复预置提供商",
                    subtitle = "将 DeepSeek 与 Agnes CN 恢复为默认模型列表（API Key 保留）",
                    onClick = { vm.resetBuiltinProviders() },
                    showChevron = false,
                )
            }

            SettingsCard("插件") {
                SettingRow(
                    icon = Icons.Default.Extension,
                    title = "插件管理",
                    subtitle = if (state.plugins.isEmpty()) "导入 .zip 插件，扩展工具、提供商预设、工作流钩子与界面"
                    else "已安装 ${state.plugins.size} 个：${state.plugins.take(3).joinToString("、") { it.manifest.name }}${if (state.plugins.size > 3) " 等" else ""}",
                    onClick = { vm.openPlugins() },
                )
            }

            SettingsCard("关于") {
                SettingRow(
                    icon = Icons.Default.Info,
                    title = "AI Chat Terminal",
                    subtitle = "版本 3.2.0 · 协议、工具、插件、存储与隐私说明",
                    onClick = { vm.openAbout() },
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showMaxRounds) {
        TextInputDialog(
            title = "最大工具调用轮次",
            initial = settings.maxToolRounds.coerceIn(1, 100).toString(),
            label = "轮数（1–100）",
            placeholder = "20",
            confirmLabel = "保存",
            numeric = true,
            onDismiss = { showMaxRounds = false },
            onConfirm = { raw ->
                val n = raw.trim().toIntOrNull()
                if (n == null || n !in 1..100) {
                    vm.toast("请输入 1–100 之间的整数")
                } else {
                    vm.updateSettings { it.copy(maxToolRounds = n) }
                    vm.toast("最大工具调用轮次已设为 $n 轮")
                    showMaxRounds = false
                }
            },
        )
    }
    if (showGlobalPrompt) {
        SessionPromptDialog(
            sessionPrompt = "",
            globalPrompt = settings.globalSystemPrompt,
            isGlobalOnly = true,
            onDismiss = { showGlobalPrompt = false },
            onSave = { _, gp ->
                vm.savePrompts(null, "", gp)
                showGlobalPrompt = false
            },
        )
    }
    if (showClearAll) {
        ConfirmDialog(
            title = "清除全部会话",
            text = "将永久删除本机所有会话、消息及附件，且无法恢复。提供商配置与 API Key 不受影响。",
            confirmLabel = "全部清除",
            danger = true,
            onDismiss = { showClearAll = false },
            onConfirm = { vm.clearAllSessions() },
        )
    }
}

@Composable
private fun ToolToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
        )
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    danger: Boolean = false,
    showChevron: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showChevron) {
            Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
