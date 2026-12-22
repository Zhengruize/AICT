package com.aichat.terminal.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.data.Presets
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.SearchProviderConfig
import com.aichat.terminal.data.SearchProviderKind
import com.aichat.terminal.tools.plugin.PluginCategoryPreset
import com.aichat.terminal.tools.plugin.featureEnabled
import com.aichat.terminal.tools.plugin.permissionGranted
import com.aichat.terminal.ui.components.MiniBadge

private data class ProviderCategoryTab(
    val id: String,
    val label: String,
    val pluginId: String = "",
    val pluginName: String = "",
    val preset: PluginCategoryPreset? = null,
)

/**
 * 「提供商」统一管理页：
 * 顶部左右切换分类（内置：模型 / 搜索；插件可通过 AICT.registerCategory 注册任意自定义分类），
 * 每个分类下用紧凑列表展示条目，右下角 + 负责新增。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvidersScreen(vm: AppViewModel, state: AppUiState) {
    var showProviderTemplates by remember { mutableStateOf(false) }
    var showSearchTemplates by remember { mutableStateOf(false) }

    val pluginTabs = state.plugins
        .filter { it.enabled && it.error == null && it.permissionGranted("ui") }
        .flatMap { info ->
            info.categories
                .filter { info.featureEnabled("category", it.id) }
                .map { cat ->
                    ProviderCategoryTab(
                        id = "plugin:${info.id}:${cat.id}",
                        label = cat.title.ifBlank { cat.id },
                        pluginId = info.id,
                        pluginName = info.manifest.name,
                        preset = cat,
                    )
                }
        }
    val tabs = listOf(
        ProviderCategoryTab(id = "models", label = "模型"),
        ProviderCategoryTab(id = "search", label = "搜索"),
    ) + pluginTabs
    val selected = state.providersCategory.takeIf { id -> tabs.any { it.id == id } } ?: "models"
    val activeTab = tabs.first { it.id == selected }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text("提供商", style = MaterialTheme.typography.titleLarge) },
            )
            ProviderCategorySwitch(
                tabs = tabs.map { it.id to it.label },
                selected = selected,
                onSelect = { vm.selectProvidersCategory(it) },
            )
            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    activeTab.id == "models" -> ModelsTab(
                        vm = vm,
                        state = state,
                        onAdd = { showProviderTemplates = true },
                    )
                    activeTab.id == "search" -> SearchTab(
                        vm = vm,
                        state = state,
                        onAdd = { showSearchTemplates = true },
                    )
                    else -> PluginCategoryTab(
                        vm = vm,
                        state = state,
                        tab = activeTab,
                    )
                }
            }
        }

        if (selected == "models" || selected == "search") {
            FloatingActionButton(
                onClick = {
                    if (selected == "models") showProviderTemplates = true else showSearchTemplates = true
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = if (selected == "models") "添加提供商" else "添加搜索服务")
            }
        }
    }

    if (showProviderTemplates) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showProviderTemplates = false }, sheetState = sheetState) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
            ) {
                Text("添加提供商", style = MaterialTheme.typography.titleLarge)
                Text(
                    "选择模板快速开始，添加后可修改协议、地址与模型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(Presets.templates, key = { it.key }) { t ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp)),
                            onClick = {
                                val id = vm.addProviderFromTemplate(t)
                                showProviderTemplates = false
                                vm.openProviderEdit(id)
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(t.name, style = MaterialTheme.typography.titleSmall)
                                        Spacer(Modifier.width(6.dp))
                                        MiniBadge(t.protocol.label, active = false)
                                    }
                                    Text(
                                        t.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    Icons.Default.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSearchTemplates) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showSearchTemplates = false }, sheetState = sheetState) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("添加搜索服务", style = MaterialTheme.typography.titleLarge)
                Text(
                    "选择接口协议后填写名称、端点和 API Key；可对接自建或代理端点。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SearchTemplateCard(
                    title = "DeepSeek 搜索接口",
                    description = "兼容 DeepSeek /v1/tools/search 协议的端点",
                    icon = Icons.Default.Public,
                    onClick = {
                        showSearchTemplates = false
                        vm.addSearchProvider(SearchProviderKind.DEEPSEEK)
                    },
                )
                SearchTemplateCard(
                    title = "Tavily 接口",
                    description = "兼容 Tavily /search 协议的端点",
                    icon = Icons.Default.TravelExplore,
                    onClick = {
                        showSearchTemplates = false
                        vm.addSearchProvider(SearchProviderKind.TAVILY)
                    },
                )
            }
        }
    }
}

@Composable
private fun ProviderCategorySwitch(
    tabs: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val scrollable = tabs.size > 3
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(4.dp)
            .then(if (scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (id, label) ->
            val active = id == selected
            Surface(
                onClick = { onSelect(id) },
                shape = RoundedCornerShape(50),
                color = if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                contentColor = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (scrollable) Modifier else Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelsTab(vm: AppViewModel, state: AppUiState, onAdd: () -> Unit) {
    if (state.providers.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "还没有模型提供商，点击右下角 + 添加。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(state.providers, key = { it.id }) { p ->
            ProviderCard(
                provider = p,
                keyConfigured = vm.keyConfigured(p.id),
                isCurrent = state.settings.currentProviderId == p.id,
                onOpen = { vm.openProviderEdit(p.id) },
                onToggle = { enabled -> vm.saveProvider(p.copy(enabled = enabled), null) },
            )
        }
        item {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(onClick = { vm.resetBuiltinProviders() }) { Text("恢复预置提供商") }
            }
        }
    }
}

@Composable
private fun SearchTab(vm: AppViewModel, state: AppUiState, onAdd: () -> Unit) {
    if (state.searchProviders.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "还没有搜索服务，点击右下角 + 添加。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(state.searchProviders, key = { it.id }) { sp ->
            val ownKey = vm.hasOwnSearchKey(sp.id)
            val status = when {
                ownKey -> "Key 已设置"
                sp.kind == SearchProviderKind.DEEPSEEK && vm.keyConfigured(Presets.DEEPSEEK_ID) -> "复用 DeepSeek Key"
                else -> "未设置 Key"
            }
            SearchProviderRow(
                sp = sp,
                status = status,
                isCurrent = state.settings.searchProviderId == sp.id,
                onClick = { vm.openSearchProviderEdit(sp.id) },
                onSelect = { vm.selectSearchProvider(sp.id) },
            )
        }
        item {
            Text(
                "在对话输入栏切换搜索模式；这里只管理搜索服务与 Key。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun PluginCategoryTab(vm: AppViewModel, state: AppUiState, tab: ProviderCategoryTab) {
    val preset = tab.preset ?: return
    val info = state.plugins.firstOrNull { it.id == tab.pluginId }
    if (info == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("插件已停用", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    // 1) 插件提供了 HTML 面板：直接嵌入该面板作为分类内容（完全自定义界面）
    if (preset.panel.isNotBlank()) {
        val panelOk = info.manifest.panels.any { it.id == preset.panel } &&
            info.featureEnabled("panel", preset.panel) && vm.pluginPanelFile(tab.pluginId, preset.panel) != null
        if (panelOk) {
            PluginPanelView(
                vm = vm,
                pluginId = tab.pluginId,
                panelId = preset.panel,
                modifier = Modifier.fillMaxSize(),
            )
            return
        }
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "该分类使用的面板「${preset.panel}」不可用（可能已在权限矩阵中关闭或插件未声明）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        return
    }
    // 2) 插件提供了条目列表：点击条目调用插件 onEntry，支持返回提示文本或打开面板
    if (preset.entries.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "「${preset.title}」由 ${info.manifest.name} 提供，暂无可显示的内容。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (preset.subtitle.isNotBlank() || preset.description.isNotBlank()) {
            item {
                Text(
                    preset.description.ifBlank { preset.subtitle },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
        items(preset.entries, key = { it.id }) { entry ->
            Card(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)),
                onClick = { vm.runPluginCategoryEntry(tab.pluginId, preset.id, entry.id) },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                entry.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (entry.badge.isNotBlank()) {
                                Spacer(Modifier.width(8.dp))
                                MiniBadge(entry.badge, active = false)
                            }
                        }
                        if (entry.subtitle.isNotBlank()) {
                            Text(
                                entry.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (entry.description.isNotBlank()) {
                            Text(
                                entry.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Icon(
                        Icons.Default.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchTemplateCard(
    title: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)),
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(
                Icons.Default.ArrowForward,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProviderCard(
    provider: ProviderConfig,
    keyConfigured: Boolean,
    isCurrent: Boolean,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)),
        onClick = onOpen,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        provider.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    MiniBadge(provider.protocol.label, active = false)
                }
                Text(
                    buildString {
                        append("${provider.models.size} 个模型")
                        append(if (keyConfigured) " · Key 已设置" else " · 未设置 Key")
                        if (isCurrent) append(" · 当前使用")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = provider.enabled, onCheckedChange = onToggle)
        }
    }
}

@Composable
private fun SearchProviderRow(
    sp: SearchProviderConfig,
    status: String,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onSelect: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)),
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (sp.kind == SearchProviderKind.TAVILY) Icons.Default.TravelExplore else Icons.Default.Public,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    sp.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append("${sp.kind.label} · 每次 ${sp.maxResults} 条 · $status")
                        if (isCurrent) append(" · 当前使用")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            RadioButton(selected = isCurrent, onClick = onSelect, enabled = !isCurrent)
        }
    }
}
