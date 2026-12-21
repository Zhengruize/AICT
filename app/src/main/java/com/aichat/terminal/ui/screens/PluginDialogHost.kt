package com.aichat.terminal.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.aichat.terminal.tools.plugin.PluginDialogAnswer
import com.aichat.terminal.tools.plugin.PluginDialogRequest
import com.aichat.terminal.tools.plugin.PluginDialogType

/**
 * 插件对话框宿主（挂在根节点）：按 ui.dialog / ui.ask 的 spec 渲染原生 Material 3 对话框。
 * 支持 info / confirm / input / select / multiSelect / ask（预设选项 + 自定义文本）。
 */
@Composable
fun PluginDialogHost(req: PluginDialogRequest, onRespond: (PluginDialogAnswer) -> Unit) {
    val spec = req.spec
    val single = spec.type == PluginDialogType.SELECT || spec.type == PluginDialogType.ASK
    val multi = spec.type == PluginDialogType.MULTI_SELECT
    var selected by remember(req.id) { mutableStateOf(emptySet<String>()) }
    var input by remember(req.id) { mutableStateOf(spec.defaultValue) }
    var custom by remember(req.id) { mutableStateOf("") }

    fun confirmedAnswer(): PluginDialogAnswer? {
        val customTrim = custom.trim()
        return when (spec.type) {
            PluginDialogType.INFO, PluginDialogType.CONFIRM ->
                PluginDialogAnswer(confirmed = true)
            PluginDialogType.INPUT ->
                PluginDialogAnswer(confirmed = true, input = input)
            PluginDialogType.SELECT, PluginDialogType.ASK -> {
                if (selected.isEmpty() && customTrim.isEmpty()) return null
                PluginDialogAnswer(
                    confirmed = true,
                    selected = if (customTrim.isEmpty()) selected.toList() else emptyList(),
                    customText = customTrim,
                )
            }
            PluginDialogType.MULTI_SELECT -> {
                if (selected.isEmpty() && customTrim.isEmpty()) return null
                val ordered = spec.options.map { it.id }.filter { it in selected }
                PluginDialogAnswer(confirmed = true, selected = ordered, customText = customTrim)
            }
        }
    }

    val canConfirm = when (spec.type) {
        PluginDialogType.SELECT, PluginDialogType.MULTI_SELECT, PluginDialogType.ASK ->
            selected.isNotEmpty() || custom.trim().isNotEmpty()
        else -> true
    }

    AlertDialog(
        onDismissRequest = { onRespond(PluginDialogAnswer(confirmed = false, cancelled = true)) },
        title = {
            Column {
                Text(spec.title)
                if (spec.pluginName.isNotBlank()) {
                    Text(
                        "来自插件：${spec.pluginName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (spec.message.isNotBlank()) {
                    Text(spec.message, style = MaterialTheme.typography.bodyMedium)
                }
                if (spec.type == PluginDialogType.INPUT) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { if (it.length <= 4000) input = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { if (spec.placeholder.isNotBlank()) Text(spec.placeholder) },
                        singleLine = !spec.multiline,
                        minLines = if (spec.multiline) 3 else 1,
                        maxLines = if (spec.multiline) 8 else 1,
                    )
                }
                if (spec.options.isNotEmpty()) {
                    spec.options.forEach { opt ->
                        val checked = opt.id in selected
                        val toggle = {
                            selected = when {
                                single -> {
                                    custom = ""
                                    setOf(opt.id)
                                }
                                multi -> if (checked) selected - opt.id else selected + opt.id
                                else -> selected
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(value = checked, role = if (multi) Role.Checkbox else Role.RadioButton) { toggle() }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (multi) {
                                Checkbox(checked = checked, onCheckedChange = null)
                            } else {
                                RadioButton(selected = checked, onClick = null)
                            }
                            Column(modifier = Modifier.padding(start = 10.dp).weight(1f)) {
                                Text(opt.label, style = MaterialTheme.typography.bodyMedium)
                                if (opt.description.isNotBlank()) {
                                    Text(
                                        opt.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                if (spec.allowCustom) {
                    Text(
                        spec.customLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = custom,
                        onValueChange = {
                            if (it.length <= 2000) {
                                custom = it
                                if (single && it.trim().isNotEmpty()) selected = emptySet()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(spec.placeholder.ifBlank { if (spec.type == PluginDialogType.ASK) "输入自定义回答" else "输入自定义内容" })
                        },
                        singleLine = !spec.multiline,
                        minLines = if (spec.multiline) 3 else 1,
                        maxLines = if (spec.multiline) 8 else 1,
                    )
                }
                if (spec.type == PluginDialogType.ASK) {
                    Text(
                        "插件正在等待你的回答（最长等待 ${spec.timeoutMs / 1000} 秒，超时自动取消）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (single && spec.allowCustom && selected.isNotEmpty() && custom.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canConfirm,
                onClick = { confirmedAnswer()?.let(onRespond) },
            ) {
                Text(spec.confirmText)
            }
        },
        dismissButton = if (spec.type == PluginDialogType.INFO) null else {
            {
                TextButton(onClick = { onRespond(PluginDialogAnswer(confirmed = false, cancelled = true)) }) {
                    Text(spec.cancelText)
                }
            }
        },
    )
}
