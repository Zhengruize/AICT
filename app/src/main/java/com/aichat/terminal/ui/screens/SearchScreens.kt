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
    var deleteConfirm by remember { mutableStateOf(false) }
    var advanced by remember(searchId) {
        mutableStateOf(original.params.trim().ifBlank { "{}" } != "{}")
    }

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
                                SearchProviderKind.DEEPSEEK -> "默认 ${Presets.DEEPSEEK_SEARCH_BASE}"
                                SearchProviderKind.TAVILY -> "默认 ${Presets.TAVILY_SEARCH_BASE}"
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
                                SearchProviderKind.DEEPSEEK -> "留空则复用 DeepSeek 提供商的 Key"
                                SearchProviderKind.TAVILY -> "在 tavily.com 获取；仅加密保存在本机"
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
                        "1–20 条，默认 5",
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

                TextButton(onClick = { advanced = !advanced }) {
                    Text(if (advanced) "收起高级参数" else "高级参数（其他请求参数 JSON）")
                }
                if (advanced) {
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
                                if (paramsOk) "合并进搜索请求体（query 自动填写）" else "JSON 格式错误：必须是 JSON 对象",
                                isError = !paramsOk,
                            )
                        },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        minLines = 2,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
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
                "测试会实际发起一次搜索，可能产生费用。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (state.searchProviders.size > 1) {
                Spacer(Modifier.height(20.dp))
                TextButton(
                    onClick = { deleteConfirm = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("删除此搜索服务", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (deleteConfirm) {
        ConfirmDialog(
            title = "删除搜索服务",
            text = "将删除「${original.name}」及其保存的 API Key，不可恢复。",
            confirmLabel = "删除",
            danger = true,
            onDismiss = { deleteConfirm = false },
            onConfirm = {
                deleteConfirm = false
                if (vm.deleteSearchProvider(original.id)) vm.back()
            },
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
