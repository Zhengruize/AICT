package com.aichat.terminal.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.CapabilityInference
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.capabilityFlags
import com.aichat.terminal.ui.components.CapabilityBadges
import com.aichat.terminal.ui.components.ConfirmDialog
import com.aichat.terminal.ui.components.MiniBadge
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val prettyJson = Json { prettyPrint = true; ignoreUnknownKeys = true; isLenient = true }

private fun headersToText(headers: Map<String, String>): String {
    if (headers.isEmpty()) return ""
    return runCatching {
        prettyJson.encodeToString(
            JsonObject.serializer(),
            JsonObject(headers.mapValues { JsonPrimitive(it.value) }),
        )
    }.getOrDefault("")
}

/** 返回 null 表示 JSON 非法 */
private fun parseHeaders(text: String): Map<String, String>? {
    if (text.isBlank()) return emptyMap()
    return runCatching {
        val obj = Json.parseToJsonElement(text) as? JsonObject ?: return null
        obj.mapValues { (_, v) -> (v as? JsonPrimitive)?.content ?: return null }
    }.getOrNull()
}

private fun protocolHint(p: ApiProtocol): String = when (p) {
    ApiProtocol.OPENAI_CHAT -> "/chat/completions · 最通用，兼容多数服务"
    ApiProtocol.OPENAI_RESPONSES -> "/responses · OpenAI 新版接口"
    ApiProtocol.ANTHROPIC -> "/messages · Claude 原生接口"
}

private data class ModelEditTarget(val index: Int, val model: ModelConfig)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProviderEditScreen(
    vm: AppViewModel,
    state: AppUiState,
    providerId: String,
    snackbarHostState: SnackbarHostState,
) {
    val scope = rememberCoroutineScope()
    val original = state.providers.firstOrNull { it.id == providerId }
    if (original == null) {
        LaunchedEffect(providerId) { vm.back() }
        return
    }

    val savedKey = vm.apiKey(providerId)
    var name by remember(providerId) { mutableStateOf(original.name) }
    var protocol by remember(providerId) { mutableStateOf(original.protocol) }
    var baseUrl by remember(providerId) { mutableStateOf(original.baseUrl) }
    var apiKey by remember(providerId) { mutableStateOf(savedKey) }
    var showKey by remember { mutableStateOf(false) }
    var headersText by remember(providerId) { mutableStateOf(headersToText(original.headers)) }
    val models = remember(providerId) { mutableStateListOf<ModelConfig>().apply { addAll(original.models) } }

    var editingModel by remember { mutableStateOf<ModelEditTarget?>(null) }
    var pendingDeleteModel by remember { mutableStateOf<ModelConfig?>(null) }
    var deleteProviderConfirm by remember { mutableStateOf(false) }
    var discardConfirm by remember { mutableStateOf(false) }
    var pulling by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var pullResult by remember { mutableStateOf<List<String>?>(null) }

    val headersMap: Map<String, String>? = remember(headersText) { parseHeaders(headersText) }
    val dirty = name != original.name || protocol != original.protocol || baseUrl != original.baseUrl ||
        apiKey != savedKey || headersText != headersToText(original.headers) || models.toList() != original.models

    fun save() {
        if (name.isBlank()) {
            vm.toast("请填写提供商名称")
            return
        }
        if (baseUrl.isBlank()) {
            vm.toast("请填写 Base URL")
            return
        }
        val h = headersMap
        if (h == null) {
            vm.toast("自定义请求头必须是合法的 JSON 对象（值为字符串）")
            return
        }
        vm.saveProvider(
            original.copy(
                name = name.trim(),
                protocol = protocol,
                baseUrl = baseUrl.trim(),
                headers = h,
                models = models.toList(),
            ),
            apiKey,
        )
        vm.toast("提供商已保存")
        vm.back()
    }

    fun requestBack() {
        if (dirty) discardConfirm = true else vm.back()
    }

    fun runTest() {
        val h = headersMap
        if (h == null) {
            vm.toast("自定义请求头 JSON 格式错误")
            return
        }
        if (baseUrl.isBlank()) {
            vm.toast("请填写 Base URL")
            return
        }
        testing = true
        scope.launch {
            val res = vm.fetchRemoteModels(protocol, baseUrl.trim(), apiKey, h)
            testing = false
            res.onSuccess { vm.toast("连接成功：获取到 ${it.size} 个模型") }
                .onFailure { vm.toast("连接失败：${it.message ?: "未知错误"}") }
        }
    }

    fun runPull() {
        val h = headersMap
        if (h == null) {
            vm.toast("自定义请求头 JSON 格式错误")
            return
        }
        if (baseUrl.isBlank()) {
            vm.toast("请填写 Base URL")
            return
        }
        pulling = true
        scope.launch {
            val res = vm.fetchRemoteModels(protocol, baseUrl.trim(), apiKey, h)
            pulling = false
            res.onSuccess { list ->
                if (list.isEmpty()) vm.toast("接口返回了空的模型列表，可手动添加模型") else pullResult = list
            }.onFailure { vm.toast("拉取失败：${it.message ?: "未知错误"}") }
        }
    }

    BackHandler { requestBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("编辑提供商") },
                navigationIcon = {
                    IconButton(onClick = { requestBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { save() }) { Text("保存") }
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
                .padding(top = 6.dp, bottom = 40.dp),
        ) {
            // ---------------- 基本信息 ----------------
            SectionTitle("基本信息", Modifier.padding(bottom = 8.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // ---------------- 协议 ----------------
            SectionTitle("协议", Modifier.padding(top = 22.dp, bottom = 8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ApiProtocol.entries.forEach { p ->
                    ProtocolOption(
                        protocol = p,
                        selected = protocol == p,
                        onClick = { protocol = p },
                    )
                }
            }

            // ---------------- 连接 ----------------
            SectionTitle("连接", Modifier.padding(top = 22.dp, bottom = 8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it.trim() },
                    label = { Text("Base URL") },
                    placeholder = { Text("https://api.openai.com/v1") },
                    supportingText = {
                        SupportText("填到 /v1 即可，自动拼接 ${protocol.endpoint}\n也可直接粘贴完整端点")
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key") },
                    supportingText = { SupportText("仅加密保存在本机（Android Keystore），不会上传到服务器") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showKey) "隐藏 API Key" else "显示 API Key",
                            )
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = headersText,
                    onValueChange = { headersText = it },
                    label = { Text("自定义请求头（JSON，可留空）") },
                    placeholder = { Text("{\"HTTP-Referer\": \"https://example.com\"}") },
                    isError = headersMap == null,
                    supportingText = {
                        SupportText(
                            if (headersMap == null) "JSON 格式错误：需要是对象，例如 {\"X-Custom\": \"value\"}"
                            else "附加到每次请求；可设置 HTTP-Referer、X-Title 等",
                            isError = headersMap == null,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { runTest() },
                    enabled = !testing && !pulling,
                    modifier = Modifier.weight(1f),
                ) {
                    if (testing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Bolt, null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("测试连接")
                }
                OutlinedButton(
                    onClick = { runPull() },
                    enabled = !pulling && !testing,
                    modifier = Modifier.weight(1f),
                ) {
                    if (pulling) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("拉取模型")
                }
            }

            // ---------------- 模型 ----------------
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionTitle("模型（${models.size}）", Modifier.weight(1f))
                TextButton(
                    onClick = { editingModel = ModelEditTarget(-1, ModelConfig(id = "")) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("手动添加")
                }
            }
            if (models.isEmpty()) {
                Text(
                    "还没有模型。可点击上方「拉取模型」自动获取，或点右上角「手动添加」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                models.forEachIndexed { index, m ->
                    ModelCard(
                        model = m,
                        protocol = protocol,
                        onClick = { editingModel = ModelEditTarget(index, m) },
                        onDelete = { pendingDeleteModel = m },
                    )
                }
            }

            // ---------------- 危险操作 ----------------
            SectionTitle("危险操作", Modifier.padding(top = 26.dp, bottom = 8.dp))
            OutlinedButton(
                onClick = { deleteProviderConfirm = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Delete, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("删除提供商")
            }
            Text(
                "删除提供商会同时删除其 API Key 与模型配置；不会删除已有会话。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }

    // ---------------- 对话框 ----------------
    editingModel?.let { target ->
        ModelEditDialog(
            initial = target.model,
            isNew = target.index < 0,
            protocol = protocol,
            onDismiss = { editingModel = null },
            onConfirm = { m ->
                if (target.index < 0) {
                    if (models.any { it.id == m.id }) {
                        vm.toast("已存在同 ID 的模型")
                    } else {
                        models.add(m)
                    }
                } else {
                    models[target.index] = m
                }
                editingModel = null
            },
        )
    }
    pendingDeleteModel?.let { m ->
        ConfirmDialog(
            title = "移除模型",
            text = "从该提供商移除模型「${m.displayName}」？点击右上角「保存」后生效。",
            confirmLabel = "移除",
            danger = true,
            onDismiss = { pendingDeleteModel = null },
            onConfirm = { models.removeAll { it.id == m.id } },
        )
    }
    if (deleteProviderConfirm) {
        ConfirmDialog(
            title = "删除提供商",
            text = "确定删除「${original.name}」吗？其 API Key 与模型配置将一并删除，且无法恢复。",
            confirmLabel = "删除",
            danger = true,
            onDismiss = { deleteProviderConfirm = false },
            onConfirm = { vm.deleteProvider(providerId) },
        )
    }
    if (discardConfirm) {
        ConfirmDialog(
            title = "放弃修改？",
            text = "当前页面有尚未保存的修改，离开后将丢失。",
            confirmLabel = "放弃",
            danger = true,
            onDismiss = { discardConfirm = false },
            onConfirm = { vm.back() },
        )
    }
    pullResult?.let { ids ->
        PullModelsDialog(
            ids = ids,
            existing = models.map { it.id }.toSet(),
            onDismiss = { pullResult = null },
            onAdd = { selected ->
                var added = 0
                selected.forEach { id ->
                    if (models.none { it.id == id }) {
                        models.add(CapabilityInference.infer(id, protocol))
                        added++
                    }
                }
                pullResult = null
                vm.toast("已添加 $added 个模型，能力可点击模型修改")
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier,
    )
}

@Composable
private fun SupportText(text: String, isError: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ProtocolOption(
    protocol: ApiProtocol,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Spacer(Modifier.width(4.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = protocol.fullName,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = protocolHint(protocol),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ModelCard(
    model: ModelConfig,
    protocol: ApiProtocol,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(model.displayName, style = MaterialTheme.typography.titleSmall)
                if (model.displayName != model.id) {
                    Text(
                        model.id,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                val flags = model.capabilityFlags(protocol)
                if (flags.any { it.second }) {
                    CapabilityBadges(flags, modifier = Modifier.padding(top = 6.dp))
                } else {
                    MiniBadge("纯文本", active = false, modifier = Modifier.padding(top = 6.dp))
                }
                val p = model.params.trim()
                if (p.isNotEmpty() && p != "{}") {
                    Text(
                        "参数：$p",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "移除模型", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PullModelsDialog(
    ids: List<String>,
    existing: Set<String>,
    onDismiss: () -> Unit,
    onAdd: (List<String>) -> Unit,
) {
    val selected = remember(ids) { mutableStateListOf<String>() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("拉取到 ${ids.size} 个模型") },
        text = {
            Column {
                Text(
                    "勾选要添加的模型（能力会按模型 ID 自动推断，添加后可手动修改）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(ids, key = { it }) { id ->
                        val added = id in existing
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !added) {
                                    if (selected.contains(id)) selected.remove(id) else selected.add(id)
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = added || selected.contains(id),
                                onCheckedChange = { checked ->
                                    if (!added) {
                                        if (checked) selected.add(id) else selected.remove(id)
                                    }
                                },
                                enabled = !added,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = id,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = if (added) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (added) MiniBadge("已添加", active = false)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAdd(selected.toList()) },
                enabled = selected.isNotEmpty(),
            ) { Text(if (selected.isEmpty()) "添加" else "添加 ${selected.size} 个模型") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun ModelEditDialog(
    initial: ModelConfig,
    isNew: Boolean,
    protocol: ApiProtocol,
    onDismiss: () -> Unit,
    onConfirm: (ModelConfig) -> Unit,
) {
    var id by remember { mutableStateOf(initial.id) }
    var name by remember { mutableStateOf(initial.name) }
    var vision by remember { mutableStateOf(initial.vision) }
    var pdf by remember { mutableStateOf(initial.pdf) }
    var audio by remember { mutableStateOf(initial.audio) }
    var video by remember { mutableStateOf(initial.video) }
    var reasoning by remember { mutableStateOf(initial.reasoning) }
    var ctxText by remember { mutableStateOf(initial.contextWindow?.toString() ?: "") }
    var maxOutText by remember { mutableStateOf(initial.maxOutput?.toString() ?: "") }
    var params by remember { mutableStateOf(initial.params.ifBlank { "{}" }) }

    val paramsOk = remember(params) {
        runCatching { Json.parseToJsonElement(params.ifBlank { "{}" }) is JsonObject }.getOrDefault(false)
    }
    val audioAvailable = protocol != ApiProtocol.ANTHROPIC
    val videoAvailable = protocol == ApiProtocol.OPENAI_CHAT

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "添加模型" else "编辑模型") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = id,
                    onValueChange = { id = it.filterNot { c -> c.isWhitespace() } },
                    label = { Text("模型 ID（请求中的 model 字段）") },
                    placeholder = { Text("例如 agnes-3.0-flash") },
                    enabled = isNew,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("显示名称（可留空）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("输入能力（决定输入栏可用的附件类型）", style = MaterialTheme.typography.titleSmall)
                SwitchRow(
                    title = "图片输入",
                    desc = "image_url / input_image / image 内容块",
                    checked = vision,
                    onChange = { vision = it },
                )
                SwitchRow(
                    title = "PDF 文档",
                    desc = "file / input_file / document 内容块",
                    checked = pdf,
                    onChange = { pdf = it },
                )
                SwitchRow(
                    title = "音频输入",
                    desc = if (audioAvailable) "input_audio（WAV / MP3）" else "Anthropic Messages 协议不支持音频输入",
                    checked = audio && audioAvailable,
                    enabled = audioAvailable,
                    onChange = { audio = it },
                )
                SwitchRow(
                    title = "视频输入",
                    desc = if (videoAvailable) "video_url 原始视频（MP4，≤30MB）" else "仅 OpenAI Chat Completions 协议支持 video_url",
                    checked = video && videoAvailable,
                    enabled = videoAvailable,
                    onChange = { video = it },
                )
                SwitchRow(
                    title = "推理模型",
                    desc = "可能返回 reasoning / thinking 思考内容",
                    checked = reasoning,
                    onChange = { reasoning = it },
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = ctxText,
                        onValueChange = { ctxText = it.filter { c -> c.isDigit() }.take(9) },
                        label = { Text("上下文窗口") },
                        placeholder = { Text("可留空") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = maxOutText,
                        onValueChange = { maxOutText = it.filter { c -> c.isDigit() }.take(9) },
                        label = { Text("最大输出") },
                        placeholder = { Text("可留空") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }

                OutlinedTextField(
                    value = params,
                    onValueChange = { params = it },
                    label = { Text("默认参数 JSON") },
                    isError = !paramsOk,
                    supportingText = {
                        Text(if (paramsOk) "与「模型参数」面板同一份数据，可填任意字段" else "JSON 格式错误：必须是 JSON 对象")
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = id.isNotBlank() && paramsOk,
                onClick = {
                    onConfirm(
                        ModelConfig(
                            id = id.trim(),
                            name = name.trim(),
                            vision = vision,
                            pdf = pdf,
                            audio = audio && audioAvailable,
                            video = video && videoAvailable,
                            reasoning = reasoning,
                            contextWindow = ctxText.toIntOrNull(),
                            maxOutput = maxOutText.toIntOrNull(),
                            params = params.trim().ifBlank { "{}" },
                        ),
                    )
                },
            ) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun SwitchRow(
    title: String,
    desc: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked && enabled, onCheckedChange = { onChange(it) }, enabled = enabled)
    }
}
