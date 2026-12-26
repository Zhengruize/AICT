package com.aichat.terminal.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.context.ContextEngine
import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.resolveSummaryModel
import java.util.Locale
import kotlin.math.roundToInt

private fun fmtTokens(n: Int): String = String.format(Locale.US, "%,d", n)

private fun fmtWindow(n: Int?): String = when {
    n == null || n <= 0 -> "未设置（按 32K）"
    n >= 1_000_000 -> String.format(Locale.US, "%.0fM", n / 1_000_000f)
    n >= 1_000 -> "${n / 1_000}K"
    else -> n.toString()
}

/**
 * 「上下文与压缩」设置页：
 * 当前模型预算概览、压缩策略（自动压缩 / 保留轮数 / 软硬阈值）、摘要模型选择（可跨提供商）、预算规则与恢复默认。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextSettingsScreen(vm: AppViewModel, state: AppUiState, snackbarHostState: SnackbarHostState) {
    BackHandler { vm.back() }
    val settings = state.settings

    var showPicker by remember { mutableStateOf(false) }
    var pickerQuery by remember { mutableStateOf("") }

    val currentProvider = state.providers.firstOrNull { it.id == settings.currentProviderId }
    val currentModel = currentProvider?.models?.firstOrNull { it.id == settings.currentModelId }
        ?: currentProvider?.models?.firstOrNull()


    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("上下文与压缩", style = MaterialTheme.typography.titleLarge) },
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
            val budget = currentModel?.let { ContextEngine.budgetFor(it, settings) }
            ContextSectionCard("当前模型预算") {
                if (currentProvider != null && currentModel != null && budget != null) {
                    Text(
                        "${currentProvider.name} · ${currentModel.displayName}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        "窗口 ${fmtWindow(currentModel.contextWindow)} · 预留输出 ${fmtTokens(budget.reservedOutput)} · 安全余量 ${fmtTokens(budget.safetyMargin)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    BudgetBar(budget, settings)
                    Text(
                        "可用输入预算约 ${fmtTokens(budget.inputBudget)} tokens；软阈值 ${fmtTokens(budget.softLimit)}，硬阈值 ${fmtTokens(budget.hardLimit)}。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        "尚未选择模型。请先在「提供商」页添加提供商并选择模型。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            ContextSectionCard("压缩策略") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("自动压缩上下文", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "超过硬阈值时自动把更早对话压缩成摘要；关闭后超限时直接整轮裁剪最旧对话",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.contextAutoCompact,
                        onCheckedChange = { vm.updateSettings { s -> s.copy(contextAutoCompact = it) } },
                    )
                }

                val keepRounds = settings.contextKeepRecentRounds.coerceIn(2, 12)
                var keepDraft by remember(keepRounds) { mutableFloatStateOf(keepRounds.toFloat()) }
                SliderSetting(
                    title = "保留最近轮数",
                    valueText = "${keepDraft.roundToInt().coerceIn(2, 12)} 轮",
                    description = "最近这些轮完整保留原文（含当前轮），更早的轮次才参与瘦身/摘要/裁剪",
                    value = keepDraft,
                    valueRange = 2f..12f,
                    steps = 9,
                    onValueChange = { keepDraft = it },
                    onValueChangeFinished = {
                        val n = keepDraft.roundToInt().coerceIn(2, 12)
                        vm.updateSettings { s -> s.copy(contextKeepRecentRounds = n) }
                    },
                )

                val softPercent = (settings.contextSoftRatio * 100).roundToInt().coerceIn(30, 95)
                val hardPercent = (settings.contextHardRatio * 100).roundToInt().coerceIn(35, 99)
                val softMax = (hardPercent - 1).coerceAtLeast(30)
                var softDraft by remember(softPercent, hardPercent) {
                    mutableFloatStateOf(softPercent.coerceIn(30, softMax).toFloat())
                }
                SliderSetting(
                    title = "软阈值",
                    valueText = "${softDraft.roundToInt()}%",
                    description = "超过后瘦身旧附件、旧图像与历史工具结果（预算 × 比例）",
                    value = softDraft.coerceIn(30f, softMax.toFloat()),
                    valueRange = 30f..softMax.toFloat(),
                    steps = 0,
                    onValueChange = { softDraft = it },
                    onValueChangeFinished = {
                        val n = softDraft.roundToInt().coerceIn(30, softMax)
                        vm.updateSettings { s ->
                            val hard = (s.contextHardRatio.coerceAtLeast((n + 1) / 100f)).coerceAtMost(0.99f)
                            s.copy(contextSoftRatio = n / 100f, contextHardRatio = hard)
                        }
                    },
                )

                val hardMin = (softPercent + 1).coerceAtLeast(35)
                var hardDraft by remember(hardPercent, softPercent) {
                    mutableFloatStateOf(hardPercent.coerceIn(hardMin, 99).toFloat())
                }
                SliderSetting(
                    title = "硬阈值",
                    valueText = "${hardDraft.roundToInt()}%",
                    description = "超过后触发滚动摘要，仍超限则整轮裁剪最旧轮次（必须大于软阈值）",
                    value = hardDraft.coerceIn(hardMin.toFloat(), 99f),
                    valueRange = hardMin.toFloat()..99f,
                    steps = 0,
                    onValueChange = { hardDraft = it },
                    onValueChangeFinished = {
                        val n = hardDraft.roundToInt().coerceIn(hardMin, 99)
                        vm.updateSettings { s ->
                            val soft = (s.contextSoftRatio.coerceAtMost((n - 1) / 100f)).coerceAtLeast(0.30f)
                            s.copy(contextHardRatio = n / 100f, contextSoftRatio = soft)
                        }
                    },
                )
            }

            val summaryTarget = resolveSummaryModel(state.providers, settings)
            val summaryConfiguredMissing = settings.contextSummaryModel.isNotBlank() && summaryTarget?.explicit != true
            val summaryBudget = summaryTarget?.let { ContextEngine.budgetFor(it.model, settings) }
            ContextSectionCard("摘要模型") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showPicker = true },
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Psychology,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (summaryTarget != null && summaryTarget.explicit) {
                                    "${summaryTarget.provider.name} · ${summaryTarget.model.displayName}"
                                } else {
                                    "跟随当前模型"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                when {
                                    summaryConfiguredMissing ->
                                        "配置的摘要模型「${settings.contextSummaryModel}」不可用，已回退到当前模型"
                                    summaryTarget != null && summaryTarget.explicit ->
                                        "模型 id：${summaryTarget.model.id} · 窗口 ${fmtWindow(summaryTarget.model.contextWindow)}"
                                    summaryTarget != null ->
                                        "使用当前会话模型：${summaryTarget.model.displayName}（窗口 ${fmtWindow(summaryTarget.model.contextWindow)}）"
                                    else -> "选择用于生成滚动摘要的模型"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (summaryConfiguredMissing) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "选择",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Text(
                    "超过硬阈值时调用该模型把更早轮次压缩成摘要；摘要模型的窗口越小，每次能处理的原文越少（输入会按摘要模型窗口自动截取）。可以跨提供商另选一个更便宜/窗口更大的模型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (summaryTarget != null && summaryBudget != null) {
                    val targetKey = summaryTarget.provider
                    Text(
                        "该模型可用输入约 ${fmtTokens(summaryBudget.inputBudget)} tokens" +
                            if (!vm.keyConfigured(targetKey.id)) " · 警告：未配置「${targetKey.name}」的 API Key，自动压缩时会回退当前模型" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (!vm.keyConfigured(targetKey.id)) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            ContextSectionCard("预算规则") {
                Text(
                    "可用输入预算 = 模型上下文窗口 − 预留输出 − 安全余量\n" +
                        "· 安全余量取 max(窗口 8%, 2048)；未填窗口按 32K，预留输出至少 1024；\n" +
                        "· 软阈值先瘦身旧附件/旧图像/历史工具结果，硬阈值再摘要或整轮裁剪，始终保留最近若干轮与当前轮；\n" +
                        "· 压缩只影响发送给模型的请求副本，不改动本地原文；摘要可在对话页菜单「上下文与压缩」里查看、编辑、清空或手动压缩。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = {
                        vm.updateSettings { s ->
                            s.copy(
                                contextAutoCompact = true,
                                contextKeepRecentRounds = 6,
                                contextSoftRatio = 0.75f,
                                contextHardRatio = 0.90f,
                                contextSummaryModel = "",
                                contextSummaryProviderId = "",
                            )
                        }
                        vm.toast("已恢复默认上下文设置")
                    },
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text("恢复默认设置")
                }
            }
        }
    }

    if (showPicker) {
        SummaryModelPicker(
            providers = state.providers,
            settings = settings,
            currentProvider = currentProvider,
            currentModel = currentModel,
            keyConfigured = { vm.keyConfigured(it) },
            query = pickerQuery,
            onQueryChange = { pickerQuery = it },
            onDismiss = { showPicker = false },
            onPickCurrent = {
                vm.updateSettings { it.copy(contextSummaryModel = "", contextSummaryProviderId = "") }
                showPicker = false
                vm.toast("摘要模型已设为跟随当前模型")
            },
            onPick = { provider, model ->
                vm.updateSettings {
                    it.copy(contextSummaryModel = model.id, contextSummaryProviderId = provider.id)
                }
                showPicker = false
                val suffix = if (!vm.keyConfigured(provider.id)) "（请先配置该提供商的 API Key）" else ""
                vm.toast("摘要模型：${provider.name} · ${model.displayName}$suffix")
            },
        )
    }
}

@Composable
private fun ContextSectionCard(title: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
        )
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun BudgetBar(budget: ContextEngine.ContextBudget, settings: AppSettings) {
    val soft = settings.contextSoftRatio.coerceIn(0.30f, 0.95f)
    val hard = settings.contextHardRatio.coerceIn(soft, 0.99f)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp)),
        ) {
            Box(
                Modifier
                    .weight(budget.softLimit.coerceAtLeast(1).toFloat())
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primaryContainer),
            )
            Box(
                Modifier
                    .weight((budget.hardLimit - budget.softLimit).coerceAtLeast(1).toFloat())
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.tertiaryContainer),
            )
            Box(
                Modifier
                    .weight((budget.inputBudget - budget.hardLimit).coerceAtLeast(1).toFloat())
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.errorContainer),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LegendDot("软阈值 ${(soft * 100).roundToInt()}%", MaterialTheme.colorScheme.primary)
            LegendDot("硬阈值 ${(hard * 100).roundToInt()}%", MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun LegendDot(label: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(4.dp), color = color, modifier = Modifier.size(8.dp)) {}
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SliderSetting(
    title: String,
    valueText: String,
    description: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps,
        )
        Text(
            description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SummaryModelPicker(
    providers: List<ProviderConfig>,
    settings: AppSettings,
    currentProvider: ProviderConfig?,
    currentModel: ModelConfig?,
    keyConfigured: (String) -> Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onPickCurrent: () -> Unit,
    onPick: (ProviderConfig, ModelConfig) -> Unit,
) {
    val q = query.trim().lowercase()
    val filtered = providers.mapNotNull { p ->
        if (q.isNotEmpty() && !p.name.lowercase().contains(q) && p.models.none {
                it.id.lowercase().contains(q) || it.name.lowercase().contains(q)
            }
        ) null
        else {
            val models = if (q.isEmpty()) p.models else p.models.filter {
                p.name.lowercase().contains(q) || it.id.lowercase().contains(q) || it.name.lowercase().contains(q)
            }
            p to models
        }
    }.filter { it.second.isNotEmpty() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "选择摘要模型",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "关闭")
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("搜索提供商 / 模型") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    shape = RoundedCornerShape(12.dp),
                )
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    item(key = "__current__") {
                        val selected = settings.contextSummaryModel.isBlank()
                        PickerRow(
                            title = "跟随当前模型",
                            subtitle = if (currentProvider != null && currentModel != null) {
                                "${currentProvider.name} · ${currentModel.displayName}"
                            } else "使用当前会话模型",
                            selected = selected,
                            onClick = onPickCurrent,
                        )
                    }
                    filtered.forEach { (provider, models) ->
                        item(key = "hdr_${provider.id}") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    provider.name,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!keyConfigured(provider.id)) {
                                    Text(
                                        "未配置 Key",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        items(models, key = { "${provider.id}_${it.id}" }) { model ->
                            val selected = settings.contextSummaryModel.isNotBlank() &&
                                settings.contextSummaryProviderId == provider.id &&
                                (settings.contextSummaryModel == model.id || settings.contextSummaryModel == model.name)
                            PickerRow(
                                title = model.displayName,
                                subtitle = "${model.id} · 窗口 ${fmtWindow(model.contextWindow)}",
                                selected = selected,
                                onClick = { onPick(provider, model) },
                            )
                        }
                    }
                    if (filtered.isEmpty()) {
                        item(key = "__empty__") {
                            Text(
                                "没有匹配的模型",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(
                Icons.Default.Check,
                contentDescription = "已选择",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
