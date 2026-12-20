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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.data.Presets
import com.aichat.terminal.data.SearchProviderConfig
import com.aichat.terminal.data.SearchProviderKind
import com.aichat.terminal.data.SearchResult
import com.aichat.terminal.net.SearchClient
import com.aichat.terminal.ui.components.ConfirmDialog
import com.aichat.terminal.ui.components.MiniBadge
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchProvidersScreen(
    vm: AppViewModel,
    state: AppUiState,
    snackbarHostState: SnackbarHostState,
) {
    BackHandler { vm.back() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("联网搜索", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "DeepSeek 搜索 · Tavily",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "intro") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "工作原理",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "在会话输入栏打开「联网搜索」后，发送问题时会先检索网页，再把搜索结果与来源编号作为上下文交给当前模型回答；模型仍然只输出文本。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(state.searchProviders, key = { it.id }) { sp ->
                SearchProviderCard(
                    sp = sp,
                    ownKey = vm.hasOwnSearchKey(sp.id),
                    configured = vm.searchKeyConfigured(sp),
                    deepSeekChatKeyConfigured = vm.keyConfigured(Presets.DEEPSEEK_ID),
                    isCurrent = state.settings.searchProviderId == sp.id,
                    onClick = { vm.openSearchProviderEdit(sp.id) },
                    onSelect = { vm.selectSearchProvider(sp.id) },
                )
            }
            item(key = "footnote") {
                Text(
                    "DeepSeek 搜索按成功请求次数计费（每千次 ¥5），可直接复用 DeepSeek 提供商的 API Key；" +
                        "Tavily 在 tavily.com 注册后可获取 API Key，免费额度有限。所有 Key 均使用 Android Keystore 加密保存在本机。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp, start = 2.dp, end = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchProviderCard(
    sp: SearchProviderConfig,
    ownKey: Boolean,
    configured: Boolean,
    deepSeekChatKeyConfigured: Boolean,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onSelect: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (sp.kind == SearchProviderKind.TAVILY) Icons.Default.TravelExplore else Icons.Default.Public,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(sp.name, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(6.dp))
                        MiniBadge(sp.kind.label, active = false)
                    }
                    Text(
                        text = sp.baseUrl,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val statusText = when {
                    ownKey -> "Key 已设置"
                    sp.kind == SearchProviderKind.DEEPSEEK && deepSeekChatKeyConfigured -> "复用 DeepSeek Key"
                    else -> "未设置 Key"
                }
                MiniBadge(statusText, active = configured)
                if (isCurrent) {
                    Spacer(Modifier.width(6.dp))
                    MiniBadge("当前使用", active = true)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "每次 ${sp.maxResults} 条结果",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(
                    onClick = onSelect,
                    enabled = !isCurrent,
                    modifier = Modifier.weight(1f),
                ) {
                    if (isCurrent) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(if (isCurrent) "当前使用中" else "设为当前搜索")
                }
                OutlinedButton(
                    onClick = onClick,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("编辑参数")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchProviderEditScreen(
    vm: AppViewModel,
    state: AppUiState,
    searchId: String,
    snackbarHostState: SnackbarHostState,
) {
    val original = state.searchProviders.firstOrNull { it.id == searchId }
    if (original == null) {
        LaunchedEffect(searchId) { vm.back() }
        return
    }
    val scope = rememberCoroutineScope()
    val savedKey = remember(searchId) { vm.ownSearchKey(searchId) }
    var name by remember(searchId) { mutableStateOf(original.name) }
    var baseUrl by remember(searchId) { mutableStateOf(original.baseUrl) }
    var apiKey by remember(searchId) { mutableStateOf(savedKey) }
    var showKey by remember { mutableStateOf(false) }
    var maxResults by remember(searchId) { mutableIntStateOf(original.maxResults.coerceIn(1, 20)) }
    var paramsText by remember(searchId) { mutableStateOf(original.params.ifBlank { "{}" }) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<List<SearchResult>?>(null) }
    var discardConfirm by remember { mutableStateOf(false) }

    val paramsOk = remember(paramsText) {
        runCatching { Json.parseToJsonElement(paramsText.ifBlank { "{}" }) is JsonObject }.getOrDefault(false)
    }
    val dirty = name != original.name || baseUrl != original.baseUrl || apiKey != savedKey ||
        maxResults != original.maxResults || paramsText.trim().ifBlank { "{}" } != original.params.ifBlank { "{}" }

    fun effectiveKey(): String {
        val own = apiKey.trim()
        if (own.isNotBlank()) return own
        return if (original.kind == SearchProviderKind.DEEPSEEK) vm.apiKey(Presets.DEEPSEEK_ID) else ""
    }

    fun save() {
        if (name.isBlank()) {
            vm.toast("请填写名称")
            return
        }
        if (baseUrl.isBlank()) {
            vm.toast("请填写搜索端点 URL")
            return
        }
        if (!paramsOk) {
            vm.toast("其他请求参数必须是合法的 JSON 对象")
            return
        }
        vm.saveSearchProvider(
            original.copy(
                name = name.trim(),
                baseUrl = baseUrl.trim(),
                maxResults = maxResults.coerceIn(1, 20),
                params = paramsText.trim().ifBlank { "{}" },
            ),
            apiKey,
        )
        vm.toast("搜索服务已保存")
        vm.back()
    }

    fun requestBack() {
        if (dirty) discardConfirm = true else vm.back()
    }

    fun runTest() {
        if (!paramsOk) {
            vm.toast("其他请求参数必须是合法的 JSON 对象")
            return
        }
        val key = effectiveKey()
        if (key.isBlank()) {
            vm.toast("请先填写 API Key")
            return
        }
        testing = true
        scope.launch {
            val draft = original.copy(
                name = name.trim().ifBlank { original.name },
                baseUrl = baseUrl.trim(),
                maxResults = maxResults.coerceIn(1, 20),
                params = paramsText.trim().ifBlank { "{}" },
            )
            val res = vm.testSearch(draft, key, "今天的科技新闻")
            testing = false
            res.onSuccess { testResult = it }
                .onFailure { vm.toast("搜索失败：${it.message ?: "未知错误"}") }
        }
    }

    BackHandler { requestBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("编辑搜索服务", style = MaterialTheme.typography.titleMedium)
                        Text(
                            original.kind.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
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
            SearchGroupTitle("基本信息", Modifier.padding(bottom = 8.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            SearchGroupTitle("接入", Modifier.padding(top = 22.dp, bottom = 8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it.trim() },
                    label = { Text("搜索端点 URL") },
                    supportingText = {
                        SearchSupportText(
                            when (original.kind) {
                                SearchProviderKind.DEEPSEEK ->
                                    "完整端点，默认 ${Presets.DEEPSEEK_SEARCH_BASE}（自动补全 /v1/tools/search）"
                                SearchProviderKind.TAVILY ->
                                    "完整端点，默认 ${Presets.TAVILY_SEARCH_BASE}"
                            },
                        )
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key") },
                    placeholder = {
                        if (original.kind == SearchProviderKind.DEEPSEEK && vm.keyConfigured(Presets.DEEPSEEK_ID)) {
                            Text("留空则复用 DeepSeek 提供商的 Key")
                        }
                    },
                    supportingText = {
                        SearchSupportText(
                            when (original.kind) {
                                SearchProviderKind.DEEPSEEK ->
                                    "留空则复用 DeepSeek 提供商的 API Key；也可单独填写。仅加密保存在本机。"
                                SearchProviderKind.TAVILY ->
                                    "在 tavily.com 注册后获取（tvly-…）。仅加密保存在本机，不会上传到其它服务器。"
                            },
                        )
                    },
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

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("每次搜索返回条数", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "1–20 条，默认 5。条数越多，发送给模型的上下文越长。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalIconButton(
                            onClick = { if (maxResults > 1) maxResults-- },
                            enabled = maxResults > 1,
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "减少条数")
                        }
                        Text(
                            text = "$maxResults",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.width(56.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        FilledTonalIconButton(
                            onClick = { if (maxResults < 20) maxResults++ },
                            enabled = maxResults < 20,
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "增加条数")
                        }
                    }
                }

                OutlinedTextField(
                    value = paramsText,
                    onValueChange = { paramsText = it },
                    label = { Text("其他请求参数（JSON，可留空）") },
                    placeholder = {
                        Text(
                            when (original.kind) {
                                SearchProviderKind.DEEPSEEK -> "{\"localization\": \"cn\"}"
                                SearchProviderKind.TAVILY -> "{\"topic\": \"news\", \"search_depth\": \"advanced\"}"
                            },
                        )
                    },
                    isError = !paramsOk,
                    supportingText = {
                        SearchSupportText(
                            if (paramsOk) {
                                when (original.kind) {
                                    SearchProviderKind.DEEPSEEK ->
                                        "合并进搜索请求体（query 自动填写）：如 count、need_content、localization、ori_question"
                                    SearchProviderKind.TAVILY ->
                                        "合并进搜索请求体（query 自动填写）：如 search_depth、topic、include_answer、include_domains"
                                }
                            } else {
                                "JSON 格式错误：必须是 JSON 对象"
                            },
                            isError = !paramsOk,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(16.dp))
            OutlinedButton(
                onClick = { runTest() },
                enabled = !testing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (testing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Bolt, null, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(if (testing) "正在搜索…" else "测试搜索")
            }
            Text(
                "会用「今天的科技新闻」实际发起一次搜索；成功返回结果会计费（DeepSeek 搜索 / Tavily 均按请求计费）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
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
    testResult?.let { list ->
        AlertDialog(
            onDismissRequest = { testResult = null },
            title = { Text(if (list.isEmpty()) "搜索完成，但没有结果" else "搜索成功 · ${list.size} 条结果") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (list.isEmpty()) {
                        Text(
                            "接口返回了空的 results，请检查请求参数或稍后重试。",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    list.take(5).forEachIndexed { i, r ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${i + 1}. ${r.title}", style = MaterialTheme.typography.bodyMedium)
                            val meta = listOf(r.siteName, r.publishedDate.take(10))
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(
                                    meta,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (r.snippet.isNotBlank()) {
                                Text(
                                    r.snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { testResult = null }) { Text("关闭") } },
        )
    }
}

@Composable
private fun SearchGroupTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier,
    )
}

@Composable
private fun SearchSupportText(text: String, isError: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
