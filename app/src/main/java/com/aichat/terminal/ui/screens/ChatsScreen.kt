package com.aichat.terminal.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.data.SessionMeta
import com.aichat.terminal.ui.components.ConfirmDialog
import com.aichat.terminal.ui.components.ModelPickerSheet
import com.aichat.terminal.ui.components.ParamSheet
import com.aichat.terminal.ui.components.SessionPromptDialog
import com.aichat.terminal.ui.components.TextInputDialog
import com.aichat.terminal.ui.components.formatRelativeTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsScreen(vm: AppViewModel, state: AppUiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = state.providers.firstOrNull { it.id == state.settings.currentProviderId }
    val model = provider?.models?.firstOrNull { it.id == state.settings.currentModelId }

    var showModelPicker by remember { mutableStateOf(false) }
    var showParams by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<SessionMeta?>(null) }
    var deleteTarget by remember { mutableStateOf<SessionMeta?>(null) }
    var promptTarget by remember { mutableStateOf<SessionMeta?>(null) }
    var promptSessionValue by remember { mutableStateOf("") }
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
                vm.toast(if (ok) "会话已导出" else "导出失败")
            }
        }
    }

    fun exportSession(meta: SessionMeta) {
        scope.launch {
            val data = runCatching { vm.exportJson(meta.id) }.getOrNull()
            if (data == null) {
                vm.toast("导出失败")
                return@launch
            }
            pendingExport = data
            val safeTitle = meta.title.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(20).ifBlank { "chat" }
            exportLauncher.launch("chat-$safeTitle.json")
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text("AI Chat Terminal", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "本地存储 · 多提供商 · 多模态",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssistChip(
                onClick = { showModelPicker = true },
                label = {
                    Text(
                        text = "${provider?.name ?: "未选择提供商"} · ${model?.displayName ?: "无模型"}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = { Icon(Icons.Default.Terminal, null, modifier = Modifier.size(16.dp)) },
                trailingIcon = { Icon(Icons.Default.ExpandMore, null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.weight(1f, fill = false),
            )
            if (provider != null && model != null) {
                Spacer(Modifier.width(6.dp))
                IconButton(onClick = { showParams = true }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Tune, contentDescription = "模型参数", modifier = Modifier.size(18.dp))
                }
            }
        }
        if (state.sessions.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(28.dp),
                ) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(64.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Terminal,
                                contentDescription = null,
                                modifier = Modifier.size(30.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("还没有会话", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "点击右下角「新对话」开始。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(onClick = { vm.newSession() }) { Text("开始新对话") }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 100.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.sessions, key = { it.id }) { meta ->
                    SessionCard(
                        meta = meta,
                        menuOpen = menuFor == meta.id,
                        onOpen = { vm.openSession(meta.id) },
                        onMenuOpen = { menuFor = meta.id },
                        onMenuDismiss = { menuFor = null },
                        onRename = {
                            menuFor = null
                            renameTarget = meta
                        },
                        onPrompt = {
                            menuFor = null
                            scope.launch {
                                val sp = withContext(Dispatchers.IO) { vm.loadSessionPrompt(meta.id) }
                                promptSessionValue = sp
                                promptTarget = meta
                            }
                        },
                        onExport = {
                            menuFor = null
                            exportSession(meta)
                        },
                        onDelete = {
                            menuFor = null
                            deleteTarget = meta
                        },
                    )
                }
            }
        }
    }

        ExtendedFloatingActionButton(
            onClick = { vm.newSession() },
            icon = { Icon(Icons.Default.Add, contentDescription = null) },
            text = { Text("新对话") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    if (showModelPicker) {
        ModelPickerSheet(
            state = state,
            keyConfigured = { vm.keyConfigured(it) },
            onSelect = { pid, mid ->
                vm.selectModel(pid, mid)
                showModelPicker = false
            },
            onManageProviders = {
                showModelPicker = false
                vm.selectTab(com.aichat.terminal.Tab.PROVIDERS)
            },
            onEditParams = {
                showModelPicker = false
                if (provider != null && model != null) showParams = true else vm.toast("该提供商暂无模型")
            },
            onDismiss = { showModelPicker = false },
        )
    }
    if (showParams && provider != null && model != null) {
        ParamSheet(
            provider = provider,
            model = model,
            onSave = { params ->
                vm.updateModelParams(provider.id, model.id, params)
                showParams = false
            },
            onDismiss = { showParams = false },
        )
    }
    renameTarget?.let { meta ->
        TextInputDialog(
            title = "重命名会话",
            initial = meta.title,
            label = "会话标题",
            onDismiss = { renameTarget = null },
            onConfirm = {
                vm.renameSession(meta.id, it)
                renameTarget = null
            },
            onAiGenerate = { vm.generateSessionTitle(meta.id) },
        )
    }
    promptTarget?.let { meta ->
        SessionPromptDialog(
            sessionPrompt = promptSessionValue,
            globalPrompt = state.settings.globalSystemPrompt,
            onDismiss = { promptTarget = null },
            onSave = { sp, gp ->
                vm.savePrompts(meta.id, sp, gp)
                promptTarget = null
            },
        )
    }
    deleteTarget?.let { meta ->
        ConfirmDialog(
            title = "删除会话",
            text = "将永久删除「${meta.title}」及其全部消息，且无法恢复。",
            confirmLabel = "删除",
            danger = true,
            onDismiss = { deleteTarget = null },
            onConfirm = { vm.deleteSession(meta.id) },
        )
    }
}

@Composable
private fun SessionCard(
    meta: SessionMeta,
    menuOpen: Boolean,
    onOpen: () -> Unit,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onRename: () -> Unit,
    onPrompt: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = meta.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = meta.preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box {
                    IconButton(onClick = onMenuOpen) {
                        Icon(Icons.Default.MoreVert, contentDescription = "会话操作")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = onMenuDismiss) {
                        DropdownMenuItem(text = { Text("重命名") }, onClick = onRename)
                        DropdownMenuItem(text = { Text("系统提示词") }, onClick = onPrompt)
                        DropdownMenuItem(text = { Text("导出会话（JSON）") }, onClick = onExport)
                        DropdownMenuItem(
                            text = { Text("删除会话", color = MaterialTheme.colorScheme.error) },
                            onClick = onDelete,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 10.dp)) {
                Text(
                    text = buildString {
                        append("${meta.messageCount} 条消息")
                        if (meta.tokens > 0) append(" · ${meta.tokens} tokens")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = formatRelativeTime(meta.updatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
