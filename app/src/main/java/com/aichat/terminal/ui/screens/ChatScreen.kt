package com.aichat.terminal.ui.screens

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.StreamPhase
import com.aichat.terminal.Tab
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.ChatSession
import com.aichat.terminal.data.Presets
import com.aichat.terminal.data.SearchMode
import com.aichat.terminal.tools.plugin.featureEnabled
import com.aichat.terminal.tools.plugin.permissionGranted
import com.aichat.terminal.data.ToolCallMode
import com.aichat.terminal.data.attachmentLabel
import com.aichat.terminal.data.supports
import com.aichat.terminal.ui.components.AttachmentStrip
import com.aichat.terminal.ui.components.ConfirmDialog
import com.aichat.terminal.ui.components.ContextDialog
import com.aichat.terminal.ui.components.EditMessageDialog
import com.aichat.terminal.ui.components.AssistantTurnItem
import com.aichat.terminal.ui.components.MessageItem
import com.aichat.terminal.ui.components.MiniBadge
import com.aichat.terminal.ui.components.ModelPickerSheet
import com.aichat.terminal.ui.components.ParamSheet
import com.aichat.terminal.ui.components.SessionPromptDialog
import com.aichat.terminal.ui.components.TextInputDialog
import com.aichat.terminal.ui.components.formatDateTime
import com.aichat.terminal.util.WavRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(vm: AppViewModel, state: AppUiState, snackbarHostState: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = state.session

    if (session == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val messages = session.messages
    val rows = remember(messages) { buildChatRows(messages) }
    val allAssets = remember(messages) {
        messages.flatMap { it.toolRuns }.mapNotNull { it.asset }.associateBy { it.id }
    }
    val provider = state.providers.firstOrNull { it.id == state.settings.currentProviderId }
    val model = provider?.models?.firstOrNull { it.id == state.settings.currentModelId }
    val isStreaming = state.streamingSessionId == session.id
    val searchMode = session.searchMode

    fun canAttach(type: AttachmentType): Boolean {
        if (type == AttachmentType.TEXT) return true
        val p = provider ?: return false
        val m = model ?: return false
        return m.supports(type, p.protocol)
    }

    fun unsupportedHint(type: AttachmentType): String {
        val p = provider
        val m = model
        return when {
            p == null || m == null -> "请先选择模型"
            type == AttachmentType.VIDEO && m.video && p.protocol != ApiProtocol.OPENAI_CHAT -> "仅 Chat Completions 协议支持 video_url"
            else -> "当前模型未开启该能力（可在模型设置中修改）"
        }
    }

    // ---------------- 界面状态 ----------------
    var input by rememberSaveable(session.id) { mutableStateOf("") }
    val attachments = remember(session.id) { mutableStateListOf<Attachment>() }
    var importing by remember { mutableStateOf(false) }
    var attachExpanded by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showSearchModeMenu by remember { mutableStateOf(false) }
    var showToolsMenu by remember { mutableStateOf(false) }
    var showCallModeMenu by remember { mutableStateOf(false) }
    var showParams by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showPrompt by remember { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var showClear by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var showContext by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<String?>(null) }

    // ---------------- 录音 ----------------
    var recorder by remember { mutableStateOf<WavRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recordStartAt by remember { mutableLongStateOf(0L) }

    fun finishRecording(cancel: Boolean) {
        val rec = recorder ?: return
        val file = recordingFile
        recorder = null
        recordingFile = null
        scope.launch {
            val dur = withContext(Dispatchers.IO) { runCatching { rec.stop() }.getOrDefault(0L) }
            if (cancel || file == null) {
                file?.delete()
                return@launch
            }
            vm.importRecording(file, dur)
                .onSuccess { attachments.add(it) }
                .onFailure { vm.toast(it.message ?: "录音保存失败") }
        }
    }

    fun beginRecording() {
        val file = File(context.cacheDir, "rec_${System.currentTimeMillis()}.wav")
        scope.launch {
            val rec = withContext(Dispatchers.IO) {
                val r = WavRecorder(file)
                if (r.start()) r else null
            }
            if (rec == null) {
                vm.toast("无法启动录音，请检查麦克风权限或是否被占用")
                return@launch
            }
            recorder = rec
            recordingFile = file
            recordStartAt = System.currentTimeMillis()
        }
    }

    val recordPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) beginRecording() else vm.toast("需要麦克风权限才能录音")
    }

    fun startRecordingFlow() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) beginRecording() else recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    // ---------------- 附件导入 ----------------
    fun addAttachment(type: AttachmentType, uri: Uri) {
        if (!canAttach(type)) {
            vm.toast(unsupportedHint(type))
            return
        }
        scope.launch {
            importing = true
            val res = vm.importAttachment(type, uri)
            importing = false
            res.onSuccess { attachments.add(it) }
                .onFailure { vm.toast(it.message ?: "导入失败") }
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) addAttachment(AttachmentType.IMAGE, uri)
    }
    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addAttachment(AttachmentType.PDF, uri)
    }
    val pickText = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addAttachment(AttachmentType.TEXT, uri)
    }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addAttachment(AttachmentType.AUDIO, uri)
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addAttachment(AttachmentType.VIDEO, uri)
    }

    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        cameraUri = null
        if (ok && uri != null) addAttachment(AttachmentType.IMAGE, uri)
    }

    fun launchCamera() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "photo_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        cameraUri = uri
        takePicture.launch(uri)
    }

    fun pasteImage() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val item = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        val uri = item?.uri ?: item?.intent?.data
        if (uri == null) {
            vm.toast("剪贴板里没有图片")
            return
        }
        val mime = context.contentResolver.getType(uri) ?: ""
        if (!mime.startsWith("image/")) {
            vm.toast("剪贴板里没有图片")
            return
        }
        addAttachment(AttachmentType.IMAGE, uri)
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

    fun exportCurrent() {
        val sid = session.id
        scope.launch {
            val data = runCatching { vm.exportJson(sid) }.getOrNull() ?: return@launch
            pendingExport = data
            val safeTitle = session.title.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(20).ifBlank { "chat" }
            exportLauncher.launch("chat-$safeTitle.json")
        }
    }

    BackHandler { vm.back() }

    // ---------------- 布局 ----------------
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = session.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showModelPicker = true }
                                .padding(end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${provider?.name ?: "未选择提供商"} · ${model?.displayName ?: "无模型"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                Icons.Default.ExpandMore,
                                contentDescription = "切换模型",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { vm.back() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showParams = true }, enabled = provider != null && model != null) {
                        Icon(Icons.Default.Tune, contentDescription = "模型参数")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "更多")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("重命名会话") },
                                onClick = {
                                    menuOpen = false
                                    showRename = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("系统提示词") },
                                onClick = {
                                    menuOpen = false
                                    showPrompt = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("上下文与压缩") },
                                onClick = {
                                    menuOpen = false
                                    showContext = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("会话信息与统计") },
                                onClick = {
                                    menuOpen = false
                                    showInfo = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("导出会话（JSON）") },
                                onClick = {
                                    menuOpen = false
                                    exportCurrent()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("清空消息") },
                                onClick = {
                                    menuOpen = false
                                    showClear = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("删除会话", color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    menuOpen = false
                                    showDelete = true
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 2.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    if (attachments.isNotEmpty() || importing) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (attachments.isNotEmpty()) {
                                AttachmentStrip(
                                    attachments = attachments.toList(),
                                    modifier = Modifier.weight(1f, fill = false).padding(start = 4.dp, bottom = 6.dp),
                                    thumbSize = 76.dp,
                                    onRemove = { attachments.remove(it) },
                                )
                            }
                            if (importing) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp).padding(start = 8.dp), strokeWidth = 2.dp)
                            }
                        }
                    }
                    // 会话级搜索模式与工具开关（搜索服务统一在「提供商 → 搜索」管理）
                    val enabledToolCount = listOf(
                        session.toolRunJs, session.toolAskUser, session.toolRecallContext,
                        session.toolDrawSvg, session.toolDrawChart, session.toolDrawFlow, session.toolViewAssets,
                    ).count { it }
                    val toolSummary = when (enabledToolCount) {
                        0 -> "关闭"
                        7 -> "全部"
                        else -> "$enabledToolCount/7"
                    }
                    val callMode = session.toolCallMode
                    // 插件注册的聊天栏动作按钮（仅显示已授权 ui 且功能项开启的 chat 动作）
                    val chatActions = state.plugins.flatMap { info ->
                        if (!info.enabled || info.error != null || !info.permissionGranted("ui")) emptyList()
                        else info.actions
                            .filter { it.placement == "chat" && info.featureEnabled("action", it.id) }
                            .map { info to it }
                    }
                    if (chatActions.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(start = 4.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            chatActions.forEach { (info, action) ->
                                FilterChip(
                                    selected = false,
                                    enabled = !isStreaming,
                                    onClick = { vm.runPluginAction(info.id, action.id) },
                                    label = { Text("插件：${action.title}") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Extension,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 4.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box {
                            FilterChip(
                                selected = searchMode != SearchMode.OFF,
                                onClick = { showSearchModeMenu = true },
                                enabled = !isStreaming,
                                label = { Text("搜索：${searchMode.label}") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Public,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                            DropdownMenu(
                                expanded = showSearchModeMenu,
                                onDismissRequest = { showSearchModeMenu = false },
                            ) {
                                SearchMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = {
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(mode.label)
                                                Text(
                                                    text = when (mode) {
                                                        SearchMode.OFF -> "不提供联网搜索工具，也不自动搜索"
                                                        SearchMode.AUTO -> "模型需要时自行调用 websearch 工具"
                                                        SearchMode.FORCE -> "每次提问先按消息内容搜索，再让模型回答"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        },
                                        leadingIcon = {
                                            if (mode == searchMode) {
                                                Icon(
                                                    Icons.Default.Check,
                                                    contentDescription = "当前模式",
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            } else {
                                                Spacer(Modifier.size(18.dp))
                                            }
                                        },
                                        onClick = {
                                            vm.updateCurrentSession { it.copy(searchMode = mode) }
                                            showSearchModeMenu = false
                                        },
                                    )
                                }
                            }
                        }
                        // 本会话启用哪些工具：下拉框内复选
                        Box {
                            FilterChip(
                                selected = enabledToolCount > 0,
                                onClick = { showToolsMenu = true },
                                enabled = !isStreaming,
                                label = { Text("工具：$toolSummary") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Tune,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                            DropdownMenu(
                                expanded = showToolsMenu,
                                onDismissRequest = { showToolsMenu = false },
                            ) {
                                ToolMenuOption(
                                    title = "绘制 SVG（draw-svg）",
                                    subtitle = "允许模型生成 SVG 矢量图并显示在对话里",
                                    checked = session.toolDrawSvg,
                                    onToggle = { vm.updateCurrentSession { s -> s.copy(toolDrawSvg = !s.toolDrawSvg) } },
                                )
                                ToolMenuOption(
                                    title = "绘制图表（draw-chart）",
                                    subtitle = "允许模型用结构化数据绘制柱状图、折线图、饼图等",
                                    checked = session.toolDrawChart,
                                    onToggle = { vm.updateCurrentSession { s -> s.copy(toolDrawChart = !s.toolDrawChart) } },
                                )
                                ToolMenuOption(
                                    title = "绘制流程图（draw-flow）",
                                    subtitle = "允许模型用节点与连线绘制流程图、框图、架构图",
                                    checked = session.toolDrawFlow,
                                    onToggle = { vm.updateCurrentSession { s -> s.copy(toolDrawFlow = !s.toolDrawFlow) } },
                                )
                                ToolMenuOption(
                                    title = "查看图像（view-assets）",
                                    subtitle = "允许模型回看生成的图片（需当前模型支持视觉）",
                                    checked = session.toolViewAssets,
                                    onToggle = { vm.updateCurrentSession { s -> s.copy(toolViewAssets = !s.toolViewAssets) } },
                                )
                                ToolMenuOption(
                                    title = "询问用户（ask_user）",
                                    subtitle = "需要时弹出原生对话框向用户提问并等待回答（预设选项 + 自定义输入）",
                                    checked = session.toolAskUser,
                                    onToggle = { vm.updateCurrentSession { s -> s.copy(toolAskUser = !s.toolAskUser) } },
                                )
                                ToolMenuOption(
                                    title = "历史上下文回看（recall_context）",
                                    subtitle = "摘要压缩后仍可按关键词检索本地历史原文片段，核对早先细节",
                                    checked = session.toolRecallContext,
                                    onToggle = { vm.updateCurrentSession { s -> s.copy(toolRecallContext = !s.toolRecallContext) } },
                                )
                                ToolMenuOption(
                                    title = "运行 JS 计算（run_js）",
                                    subtitle = "计算器：让模型执行 JavaScript 做复杂数值计算、统计与验证",
                                    checked = session.toolRunJs,
                                    onToggle = { vm.updateCurrentSession { s -> s.copy(toolRunJs = !s.toolRunJs) } },
                                )
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                Text(
                                    text = "每次提问最多 ${state.settings.maxToolRounds.coerceIn(1, 100)} 轮工具调用；" +
                                        "达到上限会停止并在消息中提示，可在「设置 → 工具调用」中调整上限。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.widthIn(max = 280.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                        // 工具调用方式：两者皆允许 / 仅 JS 调用（run_js + aict SDK）/ 仅一般调用
                        Box {
                            FilterChip(
                                selected = callMode != ToolCallMode.BOTH,
                                onClick = { showCallModeMenu = true },
                                enabled = !isStreaming,
                                label = { Text("调用：${callMode.label}") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Tune,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                            DropdownMenu(
                                expanded = showCallModeMenu,
                                onDismissRequest = { showCallModeMenu = false },
                            ) {
                                ToolCallMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = {
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(mode.title)
                                                Text(
                                                    text = mode.desc,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        },
                                        leadingIcon = {
                                            if (mode == callMode) {
                                                Icon(
                                                    Icons.Default.Check,
                                                    contentDescription = "当前模式",
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            } else {
                                                Spacer(Modifier.size(18.dp))
                                            }
                                        },
                                        onClick = {
                                            vm.updateCurrentSession { it.copy(toolCallMode = mode) }
                                            showCallModeMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Box {
                            IconButton(onClick = { attachExpanded = true }, enabled = !isStreaming) {
                                Icon(Icons.Default.Add, contentDescription = "添加附件")
                            }
                            DropdownMenu(expanded = attachExpanded, onDismissRequest = { attachExpanded = false }) {
                                AttachMenuItem("图片（相册）", Icons.Default.Image, canAttach(AttachmentType.IMAGE), if (!canAttach(AttachmentType.IMAGE)) unsupportedHint(AttachmentType.IMAGE) else null) {
                                    attachExpanded = false
                                    pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                }
                                AttachMenuItem("拍照", Icons.Default.PhotoCamera, canAttach(AttachmentType.IMAGE), if (!canAttach(AttachmentType.IMAGE)) unsupportedHint(AttachmentType.IMAGE) else null) {
                                    attachExpanded = false
                                    launchCamera()
                                }
                                AttachMenuItem("粘贴剪贴板图片", Icons.Default.ContentPaste, canAttach(AttachmentType.IMAGE), if (!canAttach(AttachmentType.IMAGE)) unsupportedHint(AttachmentType.IMAGE) else null) {
                                    attachExpanded = false
                                    pasteImage()
                                }
                                AttachMenuItem("PDF 文件", Icons.Default.PictureAsPdf, canAttach(AttachmentType.PDF), if (!canAttach(AttachmentType.PDF)) unsupportedHint(AttachmentType.PDF) else "以 PDF 文档块发送") {
                                    attachExpanded = false
                                    pickPdf.launch(arrayOf("application/pdf"))
                                }
                                AttachMenuItem("文本文件（txt / md / json…）", Icons.Default.Description, true, "内容会作为文本附加到消息中") {
                                    attachExpanded = false
                                    pickText.launch(arrayOf("text/*", "application/json", "application/xml", "application/x-yaml"))
                                }
                                AttachMenuItem("音频文件（WAV / MP3）", Icons.Default.GraphicEq, canAttach(AttachmentType.AUDIO), if (!canAttach(AttachmentType.AUDIO)) unsupportedHint(AttachmentType.AUDIO) else "以 input_audio 发送") {
                                    attachExpanded = false
                                    pickAudio.launch(arrayOf("audio/*"))
                                }
                                AttachMenuItem("录音", Icons.Default.Mic, canAttach(AttachmentType.AUDIO), if (!canAttach(AttachmentType.AUDIO)) unsupportedHint(AttachmentType.AUDIO) else "录制 16kHz 单声道 WAV") {
                                    attachExpanded = false
                                    startRecordingFlow()
                                }
                                AttachMenuItem("视频文件（MP4）", Icons.Default.Videocam, canAttach(AttachmentType.VIDEO), if (!canAttach(AttachmentType.VIDEO)) unsupportedHint(AttachmentType.VIDEO) else "以 video_url 原生发送（≤30MB）") {
                                    attachExpanded = false
                                    pickVideo.launch(arrayOf("video/*"))
                                }
                            }
                        }
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("输入消息…") },
                            maxLines = 5,
                            shape = RoundedCornerShape(24.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        if (isStreaming) {
                            FilledIconButton(
                                onClick = { vm.stopGeneration() },
                                modifier = Modifier.size(48.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                ),
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = "停止生成")
                            }
                        } else {
                            FilledIconButton(
                                onClick = {
                                    if (vm.send(input, attachments.toList())) {
                                        input = ""
                                        attachments.clear()
                                    }
                                },
                                enabled = input.isNotBlank() || attachments.isNotEmpty(),
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                            }
                        }
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (messages.isEmpty()) {
                WelcomeContent(
                    providerName = provider?.name,
                    modelName = model?.displayName,
                    hasKey = provider != null && vm.keyConfigured(provider.id),
                    hasProvider = provider != null && model != null,
                    onPickModel = { showModelPicker = true },
                    onConfigure = { if (provider != null) vm.openProviderEditFromChat(provider.id) },
                    onManage = { vm.openTabFromChat(Tab.PROVIDERS) },
                )
            } else {
                val listState = rememberLazyListState()
                val atBottom by remember {
                    derivedStateOf {
                        val info = listState.layoutInfo
                        val lastVis = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                        info.totalItemsCount == 0 || lastVis >= info.totalItemsCount - 2
                    }
                }
                LaunchedEffect(session.id) {
                    if (rows.isNotEmpty()) listState.scrollToItem(rows.size)
                }
                LaunchedEffect(rows.size) {
                    if (rows.isNotEmpty()) listState.scrollToItem(rows.size)
                }
                val last = messages.lastOrNull()
                LaunchedEffect(last?.content?.length, last?.reasoning?.length, last?.processText?.length, last?.error, last?.search) {
                    if (rows.isNotEmpty() && (atBottom || isStreaming)) {
                        listState.scrollToItem(rows.size)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(rows, key = { it.key }) { row ->
                        when (row) {
                            is ChatRow.User -> MessageItem(
                                msg = row.msg,
                                streaming = false,
                                phase = state.phase,
                                isLast = false,
                                onRegenerate = { vm.regenerate() },
                                onEditUserMessage = { editingMessage = it },
                                assets = allAssets,
                            )
                            is ChatRow.Assistant -> AssistantTurnItem(
                                messages = row.messages,
                                streamingMessageId = if (isStreaming) state.streamingMessageId else null,
                                phase = state.phase,
                                isLastTurn = row.messages.lastOrNull()?.id == messages.lastOrNull()?.id,
                                onRegenerate = { vm.regenerate() },
                                assets = allAssets,
                            )
                        }
                    }
                    item(key = "bottom-spacer") {
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
    }

    // ---------------- 弹层 ----------------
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
                vm.openTabFromChat(Tab.PROVIDERS)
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
    if (showRename) {
        TextInputDialog(
            title = "重命名会话",
            initial = session.title,
            label = "会话标题",
            onDismiss = { showRename = false },
            onConfirm = {
                vm.renameSession(session.id, it)
                showRename = false
            },
            onAiGenerate = { vm.generateSessionTitle(session.id) },
        )
    }
    if (showPrompt) {
        SessionPromptDialog(
            sessionPrompt = session.systemPrompt,
            globalPrompt = state.settings.globalSystemPrompt,
            requireDraftMode = session.requireDraftMode,
            onDismiss = { showPrompt = false },
            onSave = { sp, gp, rd ->
                vm.savePrompts(session.id, sp, gp, rd)
                showPrompt = false
            },
        )
    }
    editingMessage?.let { msg ->
        EditMessageDialog(
            message = msg,
            onDismiss = { editingMessage = null },
            onConfirm = { newText ->
                if (vm.editAndBranch(session.id, msg.id, newText)) editingMessage = null
            },
        )
    }
    if (showClear) {
        ConfirmDialog(
            title = "清空消息",
            text = "将删除当前会话的全部消息（保留系统提示词和会话本身），且无法恢复。",
            confirmLabel = "清空",
            danger = true,
            onDismiss = { showClear = false },
            onConfirm = { vm.clearMessages() },
        )
    }
    if (showDelete) {
        ConfirmDialog(
            title = "删除会话",
            text = "将永久删除「${session.title}」及其全部消息，且无法恢复。",
            confirmLabel = "删除",
            danger = true,
            onDismiss = { showDelete = false },
            onConfirm = { vm.deleteSession(session.id) },
        )
    }
    if (showContext) {
        ContextDialog(vm = vm, state = state, onDismiss = { showContext = false })
    }
    if (showInfo) {
        val total = messages.sumOf { it.usage?.totalTokens ?: 0 }
        val inputTotal = messages.sumOf { it.usage?.inputTokens ?: 0 }
        val outputTotal = messages.sumOf { it.usage?.outputTokens ?: 0 }
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("会话信息") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("消息数：${messages.size}")
                    Text("累计 tokens：$total（输入 $inputTotal / 输出 $outputTotal）")
                    Text("创建时间：${formatDateTime(session.createdAt)}")
                    Text("更新时间：${formatDateTime(session.updatedAt)}")
                    Text("当前模型：${provider?.name ?: "-"} · ${model?.displayName ?: "-"}")
                }
            },
            confirmButton = { TextButton(onClick = { showInfo = false }) { Text("关闭") } },
        )
    }

    // ---------------- 录音对话框 ----------------
    val recFile = recordingFile
    if (recFile != null) {
        var elapsed by remember { mutableLongStateOf(0L) }
        LaunchedEffect(recFile) {
            while (recordingFile != null) {
                elapsed = System.currentTimeMillis() - recordStartAt
                if (elapsed >= 300_000) {
                    finishRecording(false)
                    break
                }
                delay(200)
            }
        }
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在录音") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = MaterialTheme.colorScheme.error, shape = CircleShape, modifier = Modifier.size(10.dp)) {}
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${formatDuration(elapsed)} · WAV 16kHz 单声道（最长 5 分钟）",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { finishRecording(false) }) { Text("停止并添加") } },
            dismissButton = { TextButton(onClick = { finishRecording(true) }) { Text("取消") } },
        )
    }
}

private fun formatDuration(ms: Long): String {
    val total = (ms / 1000).toInt()
    return String.format("%02d:%02d", total / 60, total % 60)
}

@Composable
private fun AttachMenuItem(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    sub: String?,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Column {
                Text(label)
                if (sub != null) {
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        leadingIcon = { Icon(icon, contentDescription = null) },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun WelcomeContent(
    providerName: String?,
    modelName: String?,
    hasKey: Boolean,
    hasProvider: Boolean,
    onPickModel: () -> Unit,
    onConfigure: () -> Unit,
    onManage: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.verticalScroll(rememberScrollState()),
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(68.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Terminal,
                        contentDescription = null,
                        modifier = Modifier.size(34.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("AI Chat Terminal", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "输入消息开始对话",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            if (hasProvider) {
                AssistChip(
                    onClick = onPickModel,
                    label = { Text("${providerName ?: "-"} · ${modelName ?: "-"}") },
                )
            }
            if (!hasProvider) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "还没有可用的模型，请先添加提供商与模型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(onClick = onManage) { Text("管理提供商") }
            } else if (!hasKey) {
                Spacer(Modifier.height(16.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "「$providerName」尚未设置 API Key",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "API Key 只保存在本机，并使用 Android Keystore 加密。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        FilledTonalButton(onClick = onConfigure) { Text("去配置") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolMenuOption(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        leadingIcon = {
            Checkbox(checked = checked, onCheckedChange = null)
        },
        onClick = onToggle,
    )
}

/** 对话行分组：连续的多条助手消息（同一轮问答的多个工具循环）合并为一行展示。 */
private sealed interface ChatRow {
    val key: String
    data class User(val msg: ChatMessage) : ChatRow {
        override val key: String get() = "user_${msg.id}"
    }
    data class Assistant(val messages: List<ChatMessage>) : ChatRow {
        override val key: String get() = "turn_${messages.first().id}"
    }
}

private fun buildChatRows(messages: List<ChatMessage>): List<ChatRow> {
    val out = ArrayList<ChatRow>()
    var i = 0
    while (i < messages.size) {
        val m = messages[i]
        if (m.role == Role.USER) {
            out.add(ChatRow.User(m))
            i++
        } else {
            val group = ArrayList<ChatMessage>()
            while (i < messages.size && messages[i].role == Role.ASSISTANT) {
                group.add(messages[i])
                i++
            }
            out.add(ChatRow.Assistant(group))
        }
    }
    return out
}
