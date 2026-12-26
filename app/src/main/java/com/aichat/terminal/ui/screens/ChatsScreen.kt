package com.aichat.terminal.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.data.SessionMeta
import com.aichat.terminal.data.SessionSearchHit
import com.aichat.terminal.ui.components.ConfirmDialog
import com.aichat.terminal.ui.components.ModelPickerSheet
import com.aichat.terminal.ui.components.ParamSheet
import com.aichat.terminal.ui.components.SessionPromptDialog
import com.aichat.terminal.ui.components.TextInputDialog
import com.aichat.terminal.ui.components.formatRelativeTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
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
    var promptDraftMode by remember { mutableStateOf(true) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var batchDeleteIds by remember { mutableStateOf<Set<String>?>(null) }
    var searchActive by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SessionSearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val selecting = selectedIds.isNotEmpty()
    val allSelected = state.sessions.isNotEmpty() && state.sessions.all { it.id in selectedIds }

    LaunchedEffect(state.sessions) {
        val ids = state.sessions.mapTo(HashSet()) { it.id }
        if (selectedIds.any { it !in ids }) selectedIds = selectedIds.filter { it in ids }.toSet()
    }
    LaunchedEffect(searchActive, query) {
        if (!searchActive || query.isBlank()) {
            hits = emptyList()
            searching = false
            return@LaunchedEffect
        }
        searching = true
        hits = emptyList()
        delay(250)
        val q = query
        hits = withContext(Dispatchers.IO) { vm.searchSessions(q) }
        searching = false
    }
    // 进入搜索时自动聚焦输入框并唤起键盘，退出时收起键盘
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(searchActive) {
        if (searchActive) {
            delay(150)
            runCatching { searchFocus.requestFocus() }
            keyboard?.show()
        } else {
            keyboard?.hide()
        }
    }
    BackHandler(enabled = selecting) { selectedIds = emptySet() }
    BackHandler(enabled = !selecting && searchActive) {
        searchActive = false
        query = ""
    }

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

    fun exportSelected(list: List<SessionMeta>) {
        if (list.isEmpty()) return
        scope.launch {
            val data = runCatching { vm.exportSelectedJson(list.map { it.id }.toSet()) }.getOrNull()
            if (data == null) {
                vm.toast("导出失败")
                return@launch
            }
            pendingExport = data
            exportLauncher.launch("aict-sessions-${list.size}.json")
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (selecting) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { selectedIds = emptySet() }) {
                        Icon(Icons.Default.Close, contentDescription = "退出多选")
                    }
                },
                title = {
                    Text(
                        text = "已选 ${selectedIds.size} 项",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    TextButton(
                        onClick = { selectedIds = if (allSelected) emptySet() else state.sessions.map { it.id }.toSet() },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text(if (allSelected) "取消全选" else "全选") }
                    TextButton(
                        onClick = { exportSelected(state.sessions.filter { it.id in selectedIds }) },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("导出") }
                    TextButton(
                        onClick = { batchDeleteIds = selectedIds },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                },
            )
        } else if (searchActive) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = {
                        searchActive = false
                        query = ""
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "退出搜索")
                    }
                },
                title = {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("搜索对话标题与内容", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        leadingIcon = {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "清空搜索")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 4.dp)
                            .focusRequester(searchFocus),
                    )
                },
            )
        } else {
            TopAppBar(
                title = { Text("AI Chat Terminal", style = MaterialTheme.typography.titleLarge) },
                actions = {
                    IconButton(onClick = {
                        selectedIds = emptySet()
                        searchActive = true
                    }) {
                        Icon(Icons.Default.Search, contentDescription = "搜索对话")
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
            }
        }
        if (searchActive && query.isNotBlank()) {
            when {
                hits.isEmpty() && searching -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                hits.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("没有匹配的对话", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "试试更换关键词，或检查是否输入了完整词语。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(hits, key = { it.id }) { hit ->
                            SearchHitCard(
                                hit = hit,
                                query = query,
                                onClick = {
                                    searchActive = false
                                    query = ""
                                    vm.openSession(hit.id)
                                },
                            )
                        }
                    }
                }
            }
        } else if (state.sessions.isEmpty()) {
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
                if (searchActive) {
                    item(key = "search_hint") {
                        Text(
                            "全部对话 · 继续输入关键词搜索标题与消息内容",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
                items(state.sessions, key = { it.id }) { meta ->
                    SessionCard(
                        meta = meta,
                        selecting = selecting,
                        selected = meta.id in selectedIds,
                        menuOpen = menuFor == meta.id,
                        onOpen = { vm.openSession(meta.id) },
                        onLongPress = { selectedIds = selectedIds + meta.id },
                        onToggleSelect = {
                            selectedIds = if (meta.id in selectedIds) selectedIds - meta.id else selectedIds + meta.id
                        },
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
                                promptDraftMode = withContext(Dispatchers.IO) { vm.loadSessionRequireDraftMode(meta.id) }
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

        if (!selecting && !searchActive) {
            ExtendedFloatingActionButton(
                onClick = { vm.newSession() },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("新对话") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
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
            requireDraftMode = promptDraftMode,
            onDismiss = { promptTarget = null },
            onSave = { sp, gp, rd ->
                vm.savePrompts(meta.id, sp, gp, rd)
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
    batchDeleteIds?.let { ids ->
        ConfirmDialog(
            title = "删除会话",
            text = "将永久删除选中的 ${ids.size} 个会话及其全部消息，且无法恢复。",
            confirmLabel = "删除",
            danger = true,
            onDismiss = { batchDeleteIds = null },
            onConfirm = {
                vm.deleteSessions(ids)
                selectedIds = emptySet()
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionCard(
    meta: SessionMeta,
    selecting: Boolean,
    selected: Boolean,
    menuOpen: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onToggleSelect: () -> Unit,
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
            .combinedClickable(
                onClick = { if (selecting) onToggleSelect() else onOpen() },
                onLongClick = { if (selecting) onToggleSelect() else onLongPress() },
            ),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selecting) {
                    Checkbox(checked = selected, onCheckedChange = null)
                    Spacer(Modifier.width(4.dp))
                }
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
                if (!selecting) {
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
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 10.dp)) {
                Text(
                    text = "${meta.messageCount} 条消息",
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


@Composable
private fun SearchHitCard(hit: SessionSearchHit, query: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = hit.title.ifBlank { "未命名对话" },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatRelativeTime(hit.updatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (hit.snippet.isNotBlank()) {
                HighlightedText(
                    text = hit.snippet,
                    query = query,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                )
            }
            Text(
                text = buildString {
                    if (hit.titleMatched) append("标题命中")
                    if (hit.matchCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("命中 ${hit.matchCount} 条消息")
                    }
                    append(" · 共 ${hit.messageCount} 条消息")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HighlightedText(
    text: String,
    query: String,
    style: androidx.compose.ui.text.TextStyle,
    maxLines: Int = Int.MAX_VALUE,
) {
    val q = query.trim()
    if (q.isEmpty()) {
        Text(text, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        return
    }
    val lower = text.lowercase()
    val lowerQ = q.lowercase()
    val annotated = buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val at = lower.indexOf(lowerQ, i)
            if (at < 0) {
                append(text.substring(i))
                break
            }
            if (at > i) append(text.substring(i, at))
            val end = (at + lowerQ.length).coerceAtMost(text.length)
            withStyle(
                SpanStyle(
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                ),
            ) { append(text.substring(at, end)) }
            i = end
        }
    }
    Text(annotated, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}
