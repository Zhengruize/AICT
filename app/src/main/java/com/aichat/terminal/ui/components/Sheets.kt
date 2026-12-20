package com.aichat.terminal.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aichat.terminal.AppUiState
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.capabilityFlags
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

// ---------------- 模型选择 ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    state: AppUiState,
    keyConfigured: (String) -> Boolean,
    onSelect: (providerId: String, modelId: String) -> Unit,
    onManageProviders: () -> Unit,
    onEditParams: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Text("选择模型", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                "支持多个提供商 · 模型参数可在「模型参数」中任意调节",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            val providers = state.providers.filter { it.enabled }
            if (providers.isEmpty()) {
                Text(
                    "没有启用的提供商，请先添加。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                providers.forEach { p ->
                    item(key = "h-${p.id}") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(p.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (!keyConfigured(p.id)) {
                                MiniBadge("未设置 Key", active = false)
                                Spacer(Modifier.width(6.dp))
                            }
                            MiniBadge(p.protocol.label, active = false)
                        }
                    }
                    if (p.models.isEmpty()) {
                        item(key = "e-${p.id}") {
                            Text(
                                "暂无模型，请在「管理提供商」中添加或拉取",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    }
                    items(p.models, key = { "${p.id}/${it.id}" }) { m ->
                        val selected = state.settings.currentProviderId == p.id && state.settings.currentModelId == m.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelect(p.id, m.id) }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = { onSelect(p.id, m.id) })
                            Spacer(Modifier.width(4.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(m.displayName, style = MaterialTheme.typography.bodyLarge)
                                if (m.displayName != m.id) {
                                    Text(
                                        m.id,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                val flags = m.capabilityFlags(p.protocol)
                                if (flags.any { it.second }) {
                                    CapabilityBadges(flags, modifier = Modifier.padding(top = 3.dp))
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onManageProviders, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Settings, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("管理提供商")
                }
                FilledTonalButton(onClick = onEditParams, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Tune, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("模型参数")
                }
            }
        }
    }
}

// ---------------- 参数编辑 ----------------

private fun getJsonPath(obj: JsonObject, path: String): JsonElement? {
    var cur: JsonElement = obj
    for (seg in path.split('.')) {
        cur = (cur as? JsonObject)?.get(seg) ?: return null
    }
    return cur
}

private fun jsonSetAt(
    obj: Map<String, JsonElement>,
    path: List<String>,
    value: JsonElement?,
): Map<String, JsonElement> {
    val key = path.first()
    val rest = path.drop(1)
    val out = obj.toMutableMap()
    if (rest.isEmpty()) {
        if (value == null) out.remove(key) else out[key] = value
    } else {
        val child = (obj[key] as? JsonObject) ?: JsonObject(emptyMap())
        val newChild = jsonSetAt(child, rest, value)
        if (newChild.isEmpty()) out.remove(key) else out[key] = JsonObject(newChild)
    }
    return out
}

private fun trimNumber(v: Double): String =
    if (v == v.toLong().toDouble()) v.toLong().toString() else String.format("%.2f", v).trimEnd('0').trimEnd('.')

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ParamSheet(
    provider: ProviderConfig,
    model: ModelConfig,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var text by remember(model.id, model.params) { mutableStateOf(model.params.ifBlank { "{}" }) }
    var mode by remember { mutableStateOf(0) }
    var formEpoch by remember { mutableIntStateOf(0) }
    val parsed: JsonObject? = remember(text) {
        runCatching {
            if (text.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(text) as? JsonObject
        }.getOrNull()
    }
    val protocol = provider.protocol

    fun setPath(path: String, value: JsonElement?) {
        val base = parsed ?: return
        text = JsonObject(jsonSetAt(base, path.split('.'), value)).toString()
    }

    fun getNum(path: String): Double? =
        (getJsonPath(parsed ?: JsonObject(emptyMap()), path) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

    fun getInt(path: String): Int? = getNum(path)?.roundToInt()

    fun getStr(path: String): String? =
        (getJsonPath(parsed ?: JsonObject(emptyMap()), path) as? JsonPrimitive)?.contentOrNull

    fun getList(path: String): List<String>? =
        (getJsonPath(parsed ?: JsonObject(emptyMap()), path) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("模型参数", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${provider.name} · ${model.displayName} · ${provider.protocol.fullName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = mode == 0,
                    onClick = { if (parsed != null) mode = 0 },
                    enabled = parsed != null,
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                ) { Text("常用参数") }
                SegmentedButton(
                    selected = mode == 1,
                    onClick = { mode = 1 },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                ) { Text("JSON（任意参数）") }
            }
            Spacer(Modifier.height(8.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (mode == 1) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("请求体参数 JSON（合并进每次请求）") },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        isError = parsed == null,
                        supportingText = {
                            if (parsed == null) {
                                Text("JSON 格式错误：必须是合法的 JSON 对象，例如 {\"temperature\": 0.7}")
                            } else {
                                Text("可填写任意字段：temperature、top_p、reasoning_effort、thinking、chat_template_kwargs、response_format、stream_options 等")
                            }
                        },
                        minLines = 9,
                        maxLines = 16,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (parsed == null) {
                    Text(
                        "当前 JSON 无法解析，请先切到「JSON」页修正。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    key(formEpoch) {
                        // temperature
                        ParamSliderRow(
                            title = "temperature",
                            desc = "采样温度，越高越发散（${if (protocol == ApiProtocol.ANTHROPIC) "0–1" else "0–2"}）",
                            value = getNum("temperature"),
                            range = if (protocol == ApiProtocol.ANTHROPIC) 0f..1f else 0f..2f,
                            defaultValue = 0.7f,
                            onChange = { v -> setPath("temperature", v?.let { JsonPrimitive(it) }) },
                        )
                        ParamSliderRow(
                            title = "top_p",
                            desc = "核采样概率阈值（0–1）",
                            value = getNum("top_p"),
                            range = 0f..1f,
                            defaultValue = 0.95f,
                            onChange = { v -> setPath("top_p", v?.let { JsonPrimitive(it) }) },
                        )

                        if (protocol == ApiProtocol.OPENAI_CHAT) {
                            ParamSliderRow(
                                title = "presence_penalty",
                                desc = "存在惩罚（-2–2）",
                                value = getNum("presence_penalty"),
                                range = -2f..2f,
                                defaultValue = 0f,
                                onChange = { v -> setPath("presence_penalty", v?.let { JsonPrimitive(it) }) },
                            )
                            ParamSliderRow(
                                title = "frequency_penalty",
                                desc = "频率惩罚（-2–2）",
                                value = getNum("frequency_penalty"),
                                range = -2f..2f,
                                defaultValue = 0f,
                                onChange = { v -> setPath("frequency_penalty", v?.let { JsonPrimitive(it) }) },
                            )
                        }

                        if (protocol == ApiProtocol.ANTHROPIC) {
                            ParamIntField(
                                title = "max_tokens",
                                desc = "Anthropic 必填；未设置时默认 4096",
                                value = getInt("max_tokens"),
                                placeholder = "默认 4096",
                                onCommit = { v -> setPath("max_tokens", v?.let { JsonPrimitive(it) }) },
                            )
                            ParamIntField(
                                title = "top_k",
                                desc = "每步仅从概率最高的 K 个 token 中采样（仅 Anthropic）",
                                value = getInt("top_k"),
                                placeholder = "例如 40",
                                onCommit = { v -> setPath("top_k", v?.let { JsonPrimitive(it) }) },
                            )
                            ParamIntField(
                                title = "thinking.budget_tokens",
                                desc = "开启扩展思考的思考预算（需 max_tokens > 预算，最小 1024）；留空关闭",
                                value = getInt("thinking.budget_tokens"),
                                placeholder = "例如 4096",
                                onCommit = { v ->
                                    if (v == null) {
                                        setPath("thinking", null)
                                    } else {
                                        setPath(
                                            "thinking",
                                            buildJsonObject {
                                                put("type", "enabled")
                                                put("budget_tokens", v)
                                            },
                                        )
                                    }
                                },
                            )
                            ParamStopField(
                                title = "stop_sequences（停止词）",
                                desc = "多个停止词用逗号分隔",
                                initial = getList("stop_sequences"),
                                onCommit = { list ->
                                    setPath("stop_sequences", list?.let { l -> JsonArray(l.map { JsonPrimitive(it) }) })
                                },
                            )
                        } else {
                            ParamIntField(
                                title = if (protocol == ApiProtocol.OPENAI_RESPONSES) "max_output_tokens" else "max_tokens",
                                desc = "最大输出 token 数；留空使用服务端默认",
                                value = getInt(if (protocol == ApiProtocol.OPENAI_RESPONSES) "max_output_tokens" else "max_tokens"),
                                placeholder = "例如 4096",
                                onCommit = { v ->
                                    val k = if (protocol == ApiProtocol.OPENAI_RESPONSES) "max_output_tokens" else "max_tokens"
                                    setPath(k, v?.let { JsonPrimitive(it) })
                                },
                            )
                        }

                        if (protocol == ApiProtocol.OPENAI_CHAT) {
                            ParamIntField(
                                title = "seed",
                                desc = "随机种子（部分模型支持）；留空不发送",
                                value = getInt("seed"),
                                placeholder = "例如 42",
                                onCommit = { v -> setPath("seed", v?.let { JsonPrimitive(it) }) },
                            )
                            ParamStopField(
                                title = "stop（停止词）",
                                desc = "多个停止词用逗号分隔；留空不发送",
                                initial = getList("stop"),
                                onCommit = { list ->
                                    setPath("stop", list?.let { l -> JsonArray(l.map { JsonPrimitive(it) }) })
                                },
                            )
                            ParamChipsRow(
                                title = "reasoning_effort",
                                desc = "推理强度（支持推理的模型，如 o 系列 / gpt-5）",
                                options = listOf("minimal", "low", "medium", "high"),
                                value = getStr("reasoning_effort"),
                                onSelect = { v -> setPath("reasoning_effort", v?.let { JsonPrimitive(it) }) },
                            )
                        }

                        if (protocol == ApiProtocol.OPENAI_RESPONSES) {
                            ParamChipsRow(
                                title = "reasoning.effort",
                                desc = "推理强度",
                                options = listOf("low", "medium", "high"),
                                value = getStr("reasoning.effort"),
                                onSelect = { v -> setPath("reasoning.effort", v?.let { JsonPrimitive(it) }) },
                            )
                            ParamChipsRow(
                                title = "reasoning.summary",
                                desc = "是否返回推理摘要（用于展示思考过程）",
                                options = listOf("auto", "concise", "detailed"),
                                value = getStr("reasoning.summary"),
                                onSelect = { v -> setPath("reasoning.summary", v?.let { JsonPrimitive(it) }) },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "以上参数只是常用快捷项。所有参数都会原样合并进请求体；完整、任意参数（如 chat_template_kwargs、response_format、stream_options、extra_body 等）可在「JSON」中直接添加。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    text = "{}"
                    formEpoch++
                }) { Text("重置为默认") }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onSave(text.trim().ifBlank { "{}" }) },
                    enabled = parsed != null,
                ) { Text("保存参数") }
            }
        }
    }
}

@Composable
private fun ParamSliderRow(
    title: String,
    desc: String?,
    value: Double?,
    range: ClosedFloatingPointRange<Float>,
    defaultValue: Float,
    onChange: (Double?) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (desc != null) {
                    Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (value == null) {
                TextButton(
                    onClick = { onChange(defaultValue.toDouble()) },
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.height(32.dp),
                ) { Text("启用") }
            } else {
                Text(trimNumber(value), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                IconButton(onClick = { onChange(null) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Close, "移除 $title", modifier = Modifier.size(14.dp))
                }
            }
        }
        if (value != null) {
            Slider(
                value = value.toFloat().coerceIn(range.start, range.endInclusive),
                onValueChange = { v -> onChange(((v * 100).roundToInt() / 100.0)) },
                valueRange = range,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ParamIntField(
    title: String,
    desc: String?,
    value: Int?,
    placeholder: String,
    onCommit: (Int?) -> Unit,
) {
    var local by remember { mutableStateOf(value?.toString() ?: "") }
    OutlinedTextField(
        value = local,
        onValueChange = { s ->
            val digits = s.filter { it.isDigit() }.take(9)
            local = digits
            onCommit(digits.toIntOrNull())
        },
        label = { Text(title) },
        placeholder = { Text(placeholder) },
        supportingText = desc?.let { d -> { Text(d) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        trailingIcon = {
            if (local.isNotEmpty()) {
                IconButton(onClick = {
                    local = ""
                    onCommit(null)
                }) {
                    Icon(Icons.Default.Close, "清除 $title", modifier = Modifier.size(16.dp))
                }
            }
        },
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    )
}

@Composable
private fun ParamStopField(
    title: String,
    desc: String?,
    initial: List<String>?,
    onCommit: (List<String>?) -> Unit,
) {
    var local by remember { mutableStateOf(initial?.joinToString(", ") ?: "") }
    OutlinedTextField(
        value = local,
        onValueChange = { s ->
            local = s
            val list = s.split(",", "，").map { it.trim() }.filter { it.isNotEmpty() }
            onCommit(list.ifEmpty { null })
        },
        label = { Text(title) },
        placeholder = { Text("例如：###, 结束语") },
        supportingText = desc?.let { d -> { Text(d) } },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParamChipsRow(
    title: String,
    desc: String?,
    options: List<String>,
    value: String?,
    onSelect: (String?) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (desc != null) {
            Spacer(Modifier.height(2.dp))
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { opt ->
                FilterChip(
                    selected = value == opt,
                    onClick = { onSelect(if (value == opt) null else opt) },
                    label = { Text(opt) },
                )
            }
        }
    }
}
