package com.aichat.terminal.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aichat.terminal.StreamPhase
import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.SearchResult
import com.aichat.terminal.data.ToolAsset
import com.aichat.terminal.data.ToolRun
import com.aichat.terminal.data.Usage
import com.aichat.terminal.data.WebSearchData
import com.aichat.terminal.data.attachmentLabel
import com.aichat.terminal.data.formatBytes
import com.aichat.terminal.tools.SvgRenderer
import com.aichat.terminal.util.Media
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// ---------------- 时间 / 文本辅助 ----------------

fun formatRelativeTime(ts: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - ts
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000L -> "${diff / 3_600_000} 小时前"
        else -> {
            val z = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())
            val today = LocalDate.now()
            if (z.year == today.year) String.format("%02d-%02d %02d:%02d", z.monthValue, z.dayOfMonth, z.hour, z.minute)
            else String.format("%04d-%02d-%02d", z.year, z.monthValue, z.dayOfMonth)
        }
    }
}

fun formatDateTime(ts: Long): String {
    val z = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())
    return String.format("%04d-%02d-%02d %02d:%02d", z.year, z.monthValue, z.dayOfMonth, z.hour, z.minute)
}

// ---------------- 徽章 ----------------

@Composable
fun MiniBadge(text: String, active: Boolean = true, modifier: Modifier = Modifier) {
    val bg = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = bg, shape = RoundedCornerShape(6.dp), modifier = modifier) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CapabilityBadges(flags: List<Pair<String, Boolean>>, showUnsupported: Boolean = false, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        flags.forEach { (name, ok) ->
            if (ok) MiniBadge(name, active = true) else if (showUnsupported) MiniBadge(name, active = false)
        }
    }
}

// ---------------- 附件 ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AttachmentStrip(
    attachments: List<Attachment>,
    modifier: Modifier = Modifier,
    thumbSize: Dp = 96.dp,
    onRemove: ((Attachment) -> Unit)? = null,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        attachments.forEach { a -> AttachmentCard(a, thumbSize, onRemove) }
    }
}

@Composable
private fun AttachmentCard(a: Attachment, thumbSize: Dp, onRemove: ((Attachment) -> Unit)?) {
    if (a.type == AttachmentType.IMAGE) {
        val bmp = remember(a.path) { runCatching { Media.loadThumbnail(a.path, 360)?.asImageBitmap() }.getOrNull() }
        Box(modifier = Modifier.size(thumbSize)) {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = "图片附件",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(12.dp)),
                )
            } else {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (onRemove != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f))
                        .clickable { onRemove(a) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Close, "移除附件", modifier = Modifier.size(14.dp), tint = Color.White)
                }
            }
        }
    } else {
        val icon = when (a.type) {
            AttachmentType.PDF -> Icons.Default.PictureAsPdf
            AttachmentType.AUDIO -> Icons.Default.GraphicEq
            AttachmentType.VIDEO -> Icons.Default.Videocam
            AttachmentType.TEXT -> Icons.Default.Description
            else -> Icons.Default.InsertDriveFile
        }
        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(
                modifier = Modifier.padding(
                    start = 8.dp,
                    end = if (onRemove != null) 4.dp else 8.dp,
                    top = 5.dp,
                    bottom = 5.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.widthIn(max = 150.dp)) {
                    Text(
                        text = a.name.ifBlank { attachmentLabel(a) },
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = buildString {
                        if (a.sizeBytes > 0) append(formatBytes(a.sizeBytes))
                        if (a.durationMs > 0) {
                            if (isNotEmpty()) append(" · ")
                            append(String.format("%.1fs", a.durationMs / 1000.0))
                        }
                    }
                    if (sub.isNotEmpty()) {
                        Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (onRemove != null) {
                    IconButton(onClick = { onRemove(a) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, "移除附件", modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

// ---------------- 联网搜索来源卡片 ----------------

@Composable
fun WebSearchCard(
    messageId: String,
    data: WebSearchData,
    searching: Boolean,
    modifier: Modifier = Modifier,
) {
    var manual by remember(messageId) { mutableStateOf<Boolean?>(null) }
    val expanded = manual ?: searching
    val expandable = searching || data.results.isNotEmpty() || data.error != null
    val statusText = when {
        searching && data.results.isEmpty() -> "正在联网搜索…"
        data.error != null && data.results.isEmpty() -> "联网搜索失败"
        data.results.isEmpty() -> "联网搜索 · 无结果"
        else -> "联网搜索 · ${data.results.size} 个来源"
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = expandable) { manual = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Public,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                if (searching) {
                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (expandable) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (expanded) "折叠搜索来源" else "展开搜索来源",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (data.query.isNotBlank()) {
                        Text(
                            text = "搜索词：${data.query}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (searching && data.results.isEmpty()) {
                        Text(
                            text = "正在检索网页，拿到结果后会连同来源一起交给模型回答。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    data.error?.let { err ->
                        Text(
                            text = "搜索失败：$err（已跳过搜索结果，直接由模型回答）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (!searching && data.error == null && data.results.isEmpty()) {
                        Text(
                            text = "没有搜索到相关结果，模型会直接回答。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (data.results.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        data.results.forEachIndexed { i, r ->
                            SearchResultRow(index = i + 1, result = r)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(index: Int, result: SearchResult) {
    val uriHandler = LocalUriHandler.current
    val openable = result.url.isNotBlank()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (openable) Modifier.clickable { runCatching { uriHandler.openUri(result.url) } } else Modifier)
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = "[$index]",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(24.dp).padding(top = 2.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = result.title.ifBlank { result.url },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (openable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOf(result.siteName, result.publishedDate.take(10))
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (result.snippet.isNotBlank()) {
            Text(
                text = result.snippet,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 24.dp, top = 2.dp),
            )
        }
    }
}

// ---------------- 思考过程（流式时展开，结束后自动折叠，可手动切换） ----------------

@Composable
fun ReasoningCard(messageId: String, reasoning: String, streaming: Boolean, modifier: Modifier = Modifier) {
    var manual by remember(messageId) { mutableStateOf<Boolean?>(null) }
    val expanded = manual ?: streaming
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.clickable { manual = !expanded }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Psychology,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.tertiary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (streaming) "思考中…" else "思考过程",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "折叠思考过程" else "展开思考过程",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Text(
                    text = reasoning.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                )
            }
        }
    }
}

// ---------------- Token 用量 ----------------

@Composable
fun UsageLine(usage: Usage?, stopped: Boolean) {
    if (usage == null && !stopped) return
    val parts = ArrayList<String>()
    if (usage != null && !usage.isEmpty) {
        parts.add("↑ ${usage.inputTokens}")
        parts.add("↓ ${usage.outputTokens}")
        if (usage.reasoningTokens > 0) parts.add("思考 ${usage.reasoningTokens}")
        if (usage.cachedTokens > 0) parts.add("缓存命中 ${usage.cachedTokens}")
        parts.add("共 ${usage.totalTokens} tokens")
    }
    if (stopped) parts.add("已停止")
    if (parts.isEmpty()) return
    Text(
        text = parts.joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// ---------------- 消息 ----------------

@Composable
fun MessageItem(
    msg: ChatMessage,
    streaming: Boolean,
    phase: StreamPhase,
    isLast: Boolean,
    onRegenerate: () -> Unit,
    onEditUserMessage: (ChatMessage) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    if (msg.role == Role.USER) {
        Column(modifier = modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 44.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .combinedClickable(onClick = {}, onLongClick = { onEditUserMessage(msg) }),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp)) {
                        if (msg.attachments.isNotEmpty()) {
                            AttachmentStrip(msg.attachments, thumbSize = 104.dp)
                            if (msg.content.isNotBlank()) Spacer(Modifier.height(6.dp))
                        }
                        if (msg.content.isNotBlank()) {
                            Text(
                                text = msg.content,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                IconButton(
                    onClick = { clipboard.setText(AnnotatedString(msg.content)) },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        "复制消息",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                }
            }
        }
        return
    }

    // 助手消息
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.size(26.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Terminal,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        AssistantBody(msg, streaming, phase, isLast, Modifier.weight(1f), onRegenerate)
    }
}

// ---------------- 工具结果卡片 ----------------

@Composable
private fun ToolRunCard(run: ToolRun, streaming: Boolean) {
    when (run.name) {
        "websearch" -> {
            val data = run.search
            if (data != null) {
                WebSearchCard(
                    messageId = run.id,
                    data = data,
                    searching = streaming && run.status == "running",
                )
            } else {
                ToolStatusCard(
                    icon = Icons.Default.Public,
                    title = "联网搜索",
                    subtitle = if (run.status == "error") (run.error ?: "搜索失败") else "已完成",
                    error = run.status == "error",
                )
            }
        }
        "draw-svg", "draw-chart", "draw-flow" -> {
            val asset = run.asset
            if (asset != null) {
                VisualAssetCard(asset = asset, status = run.status, error = run.error)
            } else {
                ToolStatusCard(
                    icon = toolIcon(run.name),
                    title = toolTitle(run.name),
                    subtitle = if (run.status == "error") (run.error ?: "生成失败") else "正在生成…",
                    error = run.status == "error",
                )
            }
        }
        "view-assets" -> ViewAssetCard(run)
        else -> ToolStatusCard(
            icon = Icons.Default.Description,
            title = run.name.ifBlank { "工具" },
            subtitle = if (run.status == "error") (run.error ?: "执行失败") else "已完成",
            error = run.status == "error",
        )
    }
}

private fun toolIcon(name: String) = when (name) {
    "draw-chart" -> Icons.Default.ShowChart
    "draw-flow" -> Icons.Default.AccountTree
    else -> Icons.Default.Image
}

private fun toolTitle(name: String) = when (name) {
    "draw-svg" -> "绘制 SVG"
    "draw-chart" -> "绘制图表"
    "draw-flow" -> "绘制流程图"
    else -> name
}

@Composable
private fun ToolStatusCard(icon: ImageVector, title: String, subtitle: String, error: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun VisualAssetCard(asset: ToolAsset, status: String, error: String?) {
    var bitmap by remember(asset.id, asset.svg) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(asset.id, asset.svg) { mutableStateOf<String?>(null) }
    var showFull by remember(asset.id) { mutableStateOf(false) }
    LaunchedEffect(asset.id, asset.svg) {
        val res = withContext(Dispatchers.Default) { SvgRenderer.render(asset.svg, 1200) }
        res.onSuccess { bitmap = it }.onFailure { failed = it.message ?: "渲染失败" }
    }
    val title = "${toolTitle(asset.kind)} · ${asset.title}"
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    toolIcon(if (asset.kind == "chart") "draw-chart" else if (asset.kind == "flow") "draw-flow" else "draw-svg"),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    if (asset.summary.isNotBlank()) {
                        Text(
                            asset.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            val current = bitmap
            when {
                current != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp)
                            .padding(bottom = 10.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White)
                            .clickable { showFull = true },
                    ) {
                        Image(
                            bitmap = current.asImageBitmap(),
                            contentDescription = asset.title,
                            modifier = Modifier.fillMaxWidth(),
                            contentScale = ContentScale.FillWidth,
                        )
                    }
                }
                failed != null -> {
                    Text(
                        "预览渲染失败：$failed",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    )
                }
                status == "error" -> {
                    Text(
                        error ?: "生成失败",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    )
                }
                else -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(110.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
    if (showFull && bitmap != null) {
        AlertDialog(
            onDismissRequest = { showFull = false },
            title = { Text(title, style = MaterialTheme.typography.titleLarge) },
            text = {
                Box(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Image(
                        bitmap = bitmap!!.asImageBitmap(),
                        contentDescription = asset.title,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.White),
                        contentScale = ContentScale.FillWidth,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showFull = false }) { Text("关闭") } },
        )
    }
}

@Composable
private fun ViewAssetCard(run: ToolRun) {
    val decoded = remember(run.imagePng) {
        run.imagePng?.let { b64 ->
            runCatching {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Visibility,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = if (run.status == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "查看图片" + (run.asset?.title?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        if (run.status == "error") (run.error ?: "查看失败") else "模型已查看渲染效果",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (run.status == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (decoded != null) {
                Spacer(Modifier.height(8.dp))
                Image(
                    bitmap = decoded.asImageBitmap(),
                    contentDescription = run.asset?.title ?: "view-assets 预览",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White),
                    contentScale = ContentScale.Fit,
                )
            }
        }
    }
}

@Composable
private fun AssistantBody(
    msg: ChatMessage,
    streaming: Boolean,
    phase: StreamPhase,
    isLast: Boolean,
    modifier: Modifier = Modifier,
    onRegenerate: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        msg.search?.let { search ->
            WebSearchCard(
                messageId = msg.id,
                data = search,
                searching = streaming && phase == StreamPhase.SEARCHING,
            )
        }
        msg.toolRuns.forEach { run ->
            ToolRunCard(run = run, streaming = streaming && run.status == "running")
        }
        if (streaming && msg.toolRuns.isEmpty() && msg.toolCalls.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    "正在调用工具…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (msg.reasoning.isNotBlank()) {
            ReasoningCard(msg.id, msg.reasoning, streaming)
        }
        if (msg.content.isNotBlank()) {
            // 长按可拖选部分文字，系统选择工具栏提供「复制 / 全选」；下方复制按钮可一键复制全文
            SelectionContainer {
                MarkdownText(msg.content)
            }
        }
        if (streaming && msg.content.isBlank() && msg.reasoning.isBlank() && msg.toolRuns.isEmpty() && msg.toolCalls.isEmpty() && phase != StreamPhase.SEARCHING) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    "正在连接模型…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (streaming && msg.content.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (phase == StreamPhase.THINKING) "思考中…" else "生成中…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (msg.error != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(
                            Icons.Default.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = msg.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    if (isLast && !streaming && msg.content.isBlank() && msg.reasoning.isBlank()) {
                        TextButton(
                            onClick = onRegenerate,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("重试")
                        }
                    }
                }
            }
        }
        if (!streaming) {
            UsageLine(msg.usage, msg.stopped)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (msg.content.isNotBlank()) {
                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString(msg.content)) },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            Icons.Default.ContentCopy,
                            "复制回复",
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (isLast) {
                    IconButton(onClick = onRegenerate, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Default.Refresh,
                            "重新生成",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (msg.modelId.isNotBlank()) {
                    Text(
                        text = msg.modelId,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    )
                }
            }
        }
    }
}

// ---------------- 对话框 ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditMessageDialog(
    message: ChatMessage,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var text by remember(message.id) { mutableStateOf(message.content) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("编辑并创建分支", style = MaterialTheme.typography.titleLarge)
            Text(
                "将基于这条消息之前的内容创建一个新会话，并用修改后的消息重新提问；原会话保持不变。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("消息内容") },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            if (message.attachments.isNotEmpty()) {
                Text(
                    "将保留原消息的 ${message.attachments.size} 个附件。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (message.webSearchRequested) {
                Text(
                    "原消息开启了联网搜索，分支提问时会重新搜索。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(
                    onClick = { onConfirm(text) },
                    enabled = text.isNotBlank() || message.attachments.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) { Text("创建分支") }
            }
        }
    }
}

@Composable
fun SessionPromptDialog(
    sessionPrompt: String,
    globalPrompt: String,
    isGlobalOnly: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (sessionPrompt: String, globalPrompt: String) -> Unit,
) {
    var sp by remember { mutableStateOf(sessionPrompt) }
    var gp by remember { mutableStateOf(globalPrompt) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isGlobalOnly) "全局系统提示词" else "系统提示词") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!isGlobalOnly) {
                    OutlinedTextField(
                        value = sp,
                        onValueChange = { sp = it },
                        label = { Text("当前会话") },
                        placeholder = { Text("留空则使用全局系统提示词") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = gp,
                    onValueChange = { gp = it },
                    label = { Text("全局默认") },
                    placeholder = { Text("所有会话默认使用的系统提示词") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    if (isGlobalOnly) "会应用于所有未设置会话级提示词的会话。"
                    else "会话级提示词非空时优先于全局提示词。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(sp, gp) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    label: String = "",
    placeholder: String = "",
    confirmLabel: String = "保存",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = if (label.isNotBlank()) ({ Text(label) }) else null,
                placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder) }) else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(value) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String = "确定",
    danger: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDismiss()
            }) {
                Text(confirmLabel, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
