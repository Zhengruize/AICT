package com.aichat.terminal.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.context.ContextEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun fmtTokens(n: Int): String = String.format(Locale.US, "%,d", n)

private fun fmtTime(ms: Long): String =
    if (ms <= 0) "" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

/**
 * 上下文诊断与手动压缩面板：
 * 展示 token 预算分区、模型窗口、软/硬阈值、上次请求的瘦身/取舍情况；查看/编辑/清空摘要；立即压缩上下文。
 */
@Composable
fun ContextDialog(vm: AppViewModel, state: AppUiState, onDismiss: () -> Unit) {
    val session = state.session ?: return
    val report = remember(
        session.id,
        session.messages.size,
        session.contextSummary,
        session.contextMeta,
        state.settings,
        state.providers,
        state.searchProviders,
        state.plugins,
    ) { vm.contextReport() }
    var editing by remember { mutableStateOf(false) }
    var editText by remember { mutableStateOf("") }

    val stats = report?.stats
    val streaming = state.streamingSessionId == session.id

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 28.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "上下文管理",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "关闭")
                    }
                }

                if (report == null || stats == null) {
                    Text(
                        "尚未选择模型，无法估算上下文预算。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    return@Column
                }

                // 预算条
                val sum = (stats.systemTokens + stats.toolsTokens + stats.summaryTokens + stats.historyTokens).coerceAtLeast(1)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    val sysPart = stats.systemTokens + stats.toolsTokens
                    if (sysPart > 0) {
                        Box(
                            Modifier
                                .weight(sysPart.toFloat())
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                    if (stats.summaryTokens > 0) {
                        Box(
                            Modifier
                                .weight(stats.summaryTokens.toFloat())
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.tertiary),
                        )
                    }
                    if (stats.historyTokens > 0) {
                        Box(
                            Modifier
                                .weight(stats.historyTokens.toFloat())
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.secondary),
                        )
                    }
                }
                val percent = if (stats.inputBudget > 0) stats.totalTokens * 100 / stats.inputBudget else 0
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "预计输入 ${fmtTokens(stats.totalTokens)} / 可用 ${fmtTokens(stats.inputBudget)} tokens（$percent%）",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (stats.totalTokens > stats.hardLimit) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LegendDot("系统与工具", MaterialTheme.colorScheme.primary)
                    LegendDot("摘要", MaterialTheme.colorScheme.tertiary)
                    LegendDot("历史", MaterialTheme.colorScheme.secondary)
                }

                ContextStatsRow("模型窗口", "${fmtTokens(stats.contextWindow)} tokens（预留输出 ${fmtTokens(stats.reservedOutput)} · 安全余量 ${fmtTokens(stats.safetyMargin)}）")
                ContextStatsRow("系统提示词", "${fmtTokens(stats.systemTokens)} tokens")
                ContextStatsRow("工具定义", "${fmtTokens(stats.toolsTokens)} tokens")
                ContextStatsRow("对话摘要", "${fmtTokens(stats.summaryTokens)} tokens")
                ContextStatsRow("对话历史", "${fmtTokens(stats.historyTokens)} tokens · 发送 ${stats.sentRounds}/${stats.totalRounds} 轮")
                ContextStatsRow("阈值", "软 ${(stats.softLimit * 100 / stats.inputBudget.coerceAtLeast(1))}%（${fmtTokens(stats.softLimit)}）· 硬 ${(stats.hardLimit * 100 / stats.inputBudget.coerceAtLeast(1))}%（${fmtTokens(stats.hardLimit)}）")
                ContextStatsRow(
                    "上次实际输入",
                    if (report.lastInputTokens > 0) "${fmtTokens(report.lastInputTokens)} tokens（API usage 校准）" else "暂无记录",
                )
                ContextStatsRow(
                    "自动压缩",
                    if (report.autoCompact) "已开启 · 保留最近 ${report.keepRounds} 轮原文"
                    else "已关闭 · 超限时直接裁剪最旧轮次（保留最近 ${report.keepRounds} 轮）",
                )

                if (stats.slimmed) {
                    HintLine(
                        "本次请求将瘦身：历史附件降级 ${stats.degradedAttachments} 个、图像省略 ${stats.removedImages} 张、工具结果截断 ${stats.truncatedToolRuns} 处（原文不受影响）",
                    )
                }
                if (stats.droppedMessages > 0) {
                    HintLine("上次请求因超限省略了 ${stats.droppedRounds} 轮更早对话（${stats.droppedMessages} 条消息，原文仍保存在本地）")
                }
                if (stats.summaryFailed) {
                    HintLine("摘要未能生成（模型无输出或失败），本次已降级为瘦身 + 裁剪")
                }
                if (report.needsSummary) {
                    HintLine(
                        if (report.autoCompact) "已超过硬阈值：下次发送前会自动把更早对话压缩为摘要"
                        else "已超过硬阈值：下次发送前会整轮裁剪最旧对话（可在 设置 → 上下文 开启自动压缩）",
                    )
                }
                stats.blocked?.let { blocked ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            blocked,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))
                Text("上下文摘要", style = MaterialTheme.typography.titleSmall)
                val summary = report.summary
                if (summary == null || summary.text.isBlank()) {
                    Text(
                        "尚未生成摘要。压缩会保留最近 ${report.keepRounds} 轮完整原文，把更早的消息整理成可追溯纪要；需要细节时原文仍保存在本地。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        "已覆盖前 ${stats.summarizedMessages} 条消息 · 约 ${fmtTokens(summary.tokens)} tokens · 模型 ${summary.model.ifBlank { "-" }} · ${fmtTime(summary.updatedAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            summary.text,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            editText = summary.text
                            editing = true
                        }) { Text("编辑摘要") }
                        TextButton(onClick = { vm.updateContextSummary(null) }) {
                            Text("清空摘要", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                FilledTonalButton(
                    onClick = { vm.compactContext() },
                    enabled = report.canCompact && !state.contextCompacting && !streaming,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.contextCompacting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在压缩…")
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (report.canCompact) "立即压缩上下文（${report.compactableMessages} 条历史）"
                            else "当前没有可压缩的更早对话",
                        )
                    }
                }
                Text(
                    "压缩只改变发送给模型的上下文，不删除本地消息；可在 设置 → 上下文 调整保留轮数、阈值与自动压缩。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("编辑上下文摘要") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "可修正摘要中的遗漏或偏差；保存为空白将清空摘要。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = editText,
                        onValueChange = { editText = it },
                        minLines = 6,
                        maxLines = 12,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.updateContextSummary(editText)
                    editing = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(color),
        )
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ContextStatsRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(88.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun HintLine(text: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}
