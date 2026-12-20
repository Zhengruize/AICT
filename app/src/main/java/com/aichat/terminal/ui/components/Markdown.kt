package com.aichat.terminal.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hrm.latex.renderer.Latex
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.hrm.latex.renderer.model.LatexConfig
import com.aichat.terminal.data.ToolAsset
import com.aichat.terminal.tools.AssetRefs
import com.aichat.terminal.tools.SvgRenderer
import com.hrm.latex.renderer.model.LatexTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class Quote(val blocks: List<MdBlock>) : MdBlock
    data class ListItem(val marker: String, val text: String, val indent: Int) : MdBlock
    data class Table(
        val headers: List<String>,
        val aligns: List<TableAlign>,
        val rows: List<List<String>>,
    ) : MdBlock
    data class Math(val latex: String) : MdBlock
    data object Divider : MdBlock
}

enum class TableAlign { LEFT, CENTER, RIGHT }

private val HEADING_RE = Regex("^(#{1,6})\\s+(.*)$")
private val UL_RE = Regex("^([-*+])\\s+(.*)$")
private val OL_RE = Regex("^(\\d+[.)])\\s+(.*)$")
private val TASK_RE = Regex("^\\[([ xX])]\\s+(.*)$")
private val DELIM_CELL_RE = Regex("^:?-+:?$")

/** 解析后的富文本：AnnotatedString + 按 id 索引的行内公式 */
class InlineBuild(
    val text: AnnotatedString,
    val math: List<Pair<String, String>>,
)

// ---------------- 表格辅助 ----------------

private fun splitTableRow(line: String): List<String> {
    val s = line.trim()
    val inner = s.removePrefix("|").let {
        if (it.endsWith("|") && !it.endsWith("\\|")) it.dropLast(1) else it
    }
    val cells = ArrayList<String>()
    val cur = StringBuilder()
    var i = 0
    while (i < inner.length) {
        val c = inner[i]
        if (c == '\\' && i + 1 < inner.length && inner[i + 1] == '|') {
            cur.append('|')
            i += 2
            continue
        }
        if (c == '|') {
            cells.add(cur.toString().trim())
            cur.clear()
            i++
            continue
        }
        cur.append(c)
        i++
    }
    cells.add(cur.toString().trim())
    return cells
}

private fun isTableDelimiter(line: String, expected: Int): Boolean {
    if (!line.contains('|')) return false
    val cells = splitTableRow(line)
    if (cells.size != expected || cells.isEmpty()) return false
    return cells.all { DELIM_CELL_RE.matches(it) }
}

private fun parseTableAlign(cell: String): TableAlign {
    val t = cell.trim()
    val left = t.startsWith(":")
    val right = t.endsWith(":")
    return when {
        left && right -> TableAlign.CENTER
        right -> TableAlign.RIGHT
        else -> TableAlign.LEFT
    }
}

// ---------------- 块级解析 ----------------

fun parseMarkdown(source: String): List<MdBlock> {
    val blocks = ArrayList<MdBlock>()
    val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val para = StringBuilder()
    fun flushPara() {
        if (para.isNotBlank()) {
            blocks.add(MdBlock.Paragraph(para.toString().trim()))
            para.clear()
        }
    }
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()
        val indent = ((line.length - trimmed.length) / 2)

        // 1. 围栏代码块
        val fence = when {
            trimmed.startsWith("```") -> "```"
            trimmed.startsWith("~~~") -> "~~~"
            else -> null
        }
        if (fence != null) {
            flushPara()
            val lang = trimmed.removePrefix(fence).trim()
            val code = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith(fence)) {
                if (code.isNotEmpty()) code.append('\n')
                code.append(lines[i])
                i++
            }
            if (i < lines.size) i++
            blocks.add(MdBlock.Code(lang, code.toString()))
            continue
        }

        if (line.isBlank()) {
            flushPara()
            i++
            continue
        }

        // 2. 块级公式：$$ ... $$ 或 \[ ... \]
        if (trimmed.startsWith("$$")) {
            flushPara()
            val rest = trimmed.removePrefix("$$")
            val sameLineEnd = rest.indexOf("$$")
            if (sameLineEnd >= 0) {
                val latex = rest.substring(0, sameLineEnd).trim()
                if (latex.isNotEmpty()) blocks.add(MdBlock.Math(latex))
                val after = rest.substring(sameLineEnd + 2).trim()
                i++
                if (after.isNotEmpty()) {
                    // 极少数情况：同一行公式后面还有文字，作为独立段落保留
                    blocks.add(MdBlock.Paragraph(after))
                }
                continue
            }
            val sb = StringBuilder(rest.trim())
            i++
            while (i < lines.size) {
                val l = lines[i]
                val close = l.indexOf("$$")
                if (close >= 0) {
                    val before = l.substring(0, close)
                    if (sb.isNotEmpty() && before.isNotEmpty()) sb.append('\n')
                    sb.append(before)
                    i++
                    break
                }
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(l)
                i++
            }
            val latex = sb.toString().trim()
            if (latex.isNotEmpty()) blocks.add(MdBlock.Math(latex))
            continue
        }
        if (trimmed.startsWith("\\[")) {
            flushPara()
            val rest = trimmed.removePrefix("\\[")
            val sameLineEnd = rest.indexOf("\\]")
            if (sameLineEnd >= 0) {
                val latex = rest.substring(0, sameLineEnd).trim()
                if (latex.isNotEmpty()) blocks.add(MdBlock.Math(latex))
                i++
                continue
            }
            val sb = StringBuilder(rest.trim())
            i++
            while (i < lines.size) {
                val l = lines[i]
                val close = l.indexOf("\\]")
                if (close >= 0) {
                    val before = l.substring(0, close)
                    if (sb.isNotEmpty() && before.isNotEmpty()) sb.append('\n')
                    sb.append(before)
                    i++
                    break
                }
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(l)
                i++
            }
            val latex = sb.toString().trim()
            if (latex.isNotEmpty()) blocks.add(MdBlock.Math(latex))
            continue
        }

        // 3. 标题
        val heading = HEADING_RE.find(trimmed)
        if (heading != null) {
            flushPara()
            blocks.add(MdBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim()))
            i++
            continue
        }

        // 4. 表格（必须紧跟在分隔行之前）
        if (line.contains('|') && i + 1 < lines.size) {
            val headers = splitTableRow(line)
            if (headers.isNotEmpty() && isTableDelimiter(lines[i + 1], headers.size)) {
                flushPara()
                val delimCells = splitTableRow(lines[i + 1])
                val aligns = delimCells.map { parseTableAlign(it) }
                val rows = ArrayList<List<String>>()
                i += 2
                while (i < lines.size) {
                    val rowLine = lines[i]
                    val rowTrim = rowLine.trimStart()
                    if (rowLine.isBlank() || !rowLine.contains('|')) break
                    if (rowTrim.startsWith("```") || rowTrim.startsWith("~~~") || rowTrim.startsWith(">")) break
                    val cells = splitTableRow(rowLine)
                    rows.add(List(headers.size) { idx -> cells.getOrElse(idx) { "" } })
                    i++
                }
                blocks.add(MdBlock.Table(headers, aligns, rows))
                continue
            }
        }

        // 5. 分割线
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            flushPara()
            blocks.add(MdBlock.Divider)
            i++
            continue
        }

        // 6. 引用（内部递归解析，支持引用中的列表、公式、表格等）
        if (trimmed.startsWith(">")) {
            flushPara()
            val sb = StringBuilder()
            while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(lines[i].trimStart().removePrefix(">").let { if (it.startsWith(" ")) it.drop(1) else it })
                i++
            }
            blocks.add(MdBlock.Quote(parseMarkdown(sb.toString().trim())))
            continue
        }

        // 7. 无序列表（含任务列表）
        val ul = UL_RE.find(trimmed)
        if (ul != null) {
            flushPara()
            val task = TASK_RE.find(ul.groupValues[2])
            val marker = when {
                task == null -> "•"
                task.groupValues[1] == " " -> "☐"
                else -> "☑"
            }
            val text = task?.groupValues?.get(2) ?: ul.groupValues[2]
            val sb = StringBuilder(text)
            i++
            // 缩进的续行并入同一列表项
            while (i < lines.size) {
                val next = lines[i]
                val nextTrim = next.trimStart()
                val nextIndent = (next.length - nextTrim.length) / 2
                if (next.isBlank() || nextIndent <= indent) break
                if (HEADING_RE.containsMatchIn(nextTrim) || nextTrim.startsWith("```") || nextTrim.startsWith("~~~") ||
                    nextTrim.startsWith(">") || UL_RE.containsMatchIn(nextTrim) || OL_RE.containsMatchIn(nextTrim)
                ) break
                sb.append('\n').append(nextTrim)
                i++
            }
            blocks.add(MdBlock.ListItem(marker, sb.toString(), indent))
            continue
        }

        // 8. 有序列表
        val ol = OL_RE.find(trimmed)
        if (ol != null) {
            flushPara()
            val sb = StringBuilder(ol.groupValues[2])
            i++
            while (i < lines.size) {
                val next = lines[i]
                val nextTrim = next.trimStart()
                val nextIndent = (next.length - nextTrim.length) / 2
                if (next.isBlank() || nextIndent <= indent) break
                if (HEADING_RE.containsMatchIn(nextTrim) || nextTrim.startsWith("```") || nextTrim.startsWith("~~~") ||
                    nextTrim.startsWith(">") || UL_RE.containsMatchIn(nextTrim) || OL_RE.containsMatchIn(nextTrim)
                ) break
                sb.append('\n').append(nextTrim)
                i++
            }
            blocks.add(MdBlock.ListItem(ol.groupValues[1], sb.toString(), indent))
            continue
        }

        if (para.isNotEmpty()) para.append('\n')
        para.append(line)
        i++
    }
    flushPara()
    return blocks
}

// ---------------- 行内解析 ----------------

private fun indexOfSpecial(src: String, start: Int): Int {
    for (j in start until src.length) {
        when (src[j]) {
            '`', '*', '_', '~', '[', '\\', '$' -> return j
        }
    }
    return src.length
}

/** 在同一行内寻找未转义的结束定界符，不跨行 */
private fun findMathClose(src: String, from: Int, delim: String): Int {
    var j = from
    while (j <= src.length - delim.length) {
        val ch = src[j]
        if (ch == '\n') return -1
        if (ch == '\\') {
            j += 2
            continue
        }
        if (src.startsWith(delim, j)) return j
        j++
    }
    return -1
}

private fun appendMath(
    builder: AnnotatedString.Builder,
    latex: String,
    math: MutableList<Pair<String, String>>,
) {
    val id = "math${math.size}"
    math.add(id to latex)
    builder.appendInlineContent(id, latex)
}

private fun AnnotatedString.Builder.appendInline(
    src: String,
    linkColor: Color,
    codeBg: Color,
    codeColor: Color,
    base: SpanStyle,
    math: MutableList<Pair<String, String>>,
) {
    var i = 0
    val n = src.length
    while (i < n) {
        val c = src[i]

        // 转义 + 行内公式 \( ... \)
        if (c == '\\' && i + 1 < n) {
            val next = src[i + 1]
            if (next == '(' || next == '[') {
                val closeToken = if (next == '(') "\\)" else "\\]"
                val close = src.indexOf(closeToken, i + 2)
                if (close > i + 2) {
                    val latex = src.substring(i + 2, close)
                    if (latex.isNotBlank()) {
                        appendMath(this, latex, math)
                        i = close + 2
                        continue
                    }
                }
            }
            append(next)
            i += 2
            continue
        }

        // 行内公式 $ ... $ / $$ ... $$
        if (c == '$') {
            val delim = if (i + 1 < n && src[i + 1] == '$') "$$" else "$"
            val close = findMathClose(src, i + delim.length, delim)
            if (close > i + delim.length) {
                val latex = src.substring(i + delim.length, close)
                val ok = latex.isNotBlank() &&
                    (delim == "$$" || (!latex.first().isWhitespace() && !latex.last().isWhitespace())) &&
                    (delim == "$$" || close + 1 >= n || !src[close + 1].isDigit())
                if (ok) {
                    appendMath(this, latex, math)
                    i = close + delim.length
                    continue
                }
            }
            append(delim)
            i += delim.length
            continue
        }

        if (c == '`') {
            val j = src.indexOf('`', i + 1)
            if (j > i + 1) {
                withStyle(base.merge(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, color = codeColor))) {
                    append(src.substring(i + 1, j))
                }
                i = j + 1
                continue
            }
        }
        if (c == '*' && i + 1 < n && src[i + 1] == '*') {
            val j = src.indexOf("**", i + 2)
            if (j > i + 2) {
                val inner = base.merge(SpanStyle(fontWeight = FontWeight.Bold))
                withStyle(inner) {
                    appendInline(src.substring(i + 2, j), linkColor, codeBg, codeColor, inner, math)
                }
                i = j + 2
                continue
            }
        }
        if (c == '~' && i + 1 < n && src[i + 1] == '~') {
            val j = src.indexOf("~~", i + 2)
            if (j > i + 2) {
                val inner = base.merge(SpanStyle(textDecoration = TextDecoration.LineThrough))
                withStyle(inner) {
                    appendInline(src.substring(i + 2, j), linkColor, codeBg, codeColor, inner, math)
                }
                i = j + 2
                continue
            }
        }
        if (c == '*' || c == '_') {
            val prevOk = i == 0 || src[i - 1].isWhitespace() || src[i - 1] == '(' || src[i - 1] == '（'
            val j = src.indexOf(c, i + 1)
            if (prevOk && j > i + 1 && !src[i + 1].isWhitespace() && !src[j - 1].isWhitespace()) {
                val inner = base.merge(SpanStyle(fontStyle = FontStyle.Italic))
                withStyle(inner) {
                    appendInline(src.substring(i + 1, j), linkColor, codeBg, codeColor, inner, math)
                }
                i = j + 1
                continue
            }
        }
        if (c == '[') {
            val close = src.indexOf(']', i + 1)
            if (close > i + 1 && close + 1 < n && src[close + 1] == '(') {
                val end = src.indexOf(')', close + 2)
                if (end > close + 2) {
                    val label = src.substring(i + 1, close)
                    val url = src.substring(close + 2, end).trim()
                    if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("mailto:")) {
                        val linkStyles = TextLinkStyles(
                            style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                        )
                        withLink(LinkAnnotation.Url(url, linkStyles)) {
                            withStyle(base.merge(SpanStyle(color = linkColor))) {
                                appendInline(
                                    label, linkColor, codeBg, codeColor,
                                    base.merge(SpanStyle(color = linkColor)), math,
                                )
                            }
                        }
                        i = end + 1
                        continue
                    }
                }
            }
        }
        val next = indexOfSpecial(src, i)
        if (next > i) {
            append(src.substring(i, next))
            i = next
        } else {
            append(c.toString())
            i++
        }
    }
}

fun buildInlineContent(src: String, linkColor: Color, codeBg: Color, codeColor: Color): InlineBuild {
    val math = ArrayList<Pair<String, String>>()
    val text = buildAnnotatedString {
        appendInline(src, linkColor, codeBg, codeColor, SpanStyle(), math)
    }
    return InlineBuild(text, math)
}

fun buildInlineString(src: String, linkColor: Color, codeBg: Color, codeColor: Color): AnnotatedString =
    buildInlineContent(src, linkColor, codeBg, codeColor).text

// ---------------- 渲染 ----------------

/** 公式测量失败或未完成时的兜底占位，避免 Text 缺少 inlineContent 而崩溃 */
private fun fallbackMathInline(latex: String, style: TextStyle, color: Color): InlineTextContent {
    val fs = style.fontSize.value
    val height = (if (fs.isFinite() && fs > 0f) style.fontSize else 15.sp) * 1.25f
    val width = (latex.length.coerceAtLeast(2) * 7.5f).sp
    return InlineTextContent(
        Placeholder(
            width = width,
            height = height,
            placeholderVerticalAlign = PlaceholderVerticalAlign.Center,
        ),
    ) {
        Text(
            text = latex,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun MarkdownInlineText(
    source: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    fontWeight: FontWeight? = null,
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val build = remember(source, linkColor, codeBg, color) {
        buildInlineContent(source, linkColor, codeBg, color)
    }
    val effectiveStyle = if (fontWeight != null) style.copy(fontWeight = fontWeight) else style

    if (build.math.isEmpty()) {
        Text(
            text = build.text,
            modifier = modifier,
            color = color,
            style = effectiveStyle,
            textAlign = textAlign ?: TextAlign.Start,
        )
        return
    }

    val baseSize = style.fontSize.let { if (it.value.isFinite() && it.value > 0f) it else 16.sp }
    val mathSize = baseSize * 1.05f
    val mathConfig = remember(color, mathSize) {
        LatexConfig(
            fontSize = mathSize,
            theme = LatexTheme.light(color = color),
            accessibilityEnabled = true,
        )
    }
    val measurer = rememberLatexMeasurer(mathConfig)
    val inlineContent = remember(build.math, measurer, mathConfig, color) {
        build.math.associate { (id, latex) ->
            id to (measurer.inlineContent(latex, mathConfig) ?: fallbackMathInline(latex, style, color))
        }
    }
    Text(
        text = build.text,
        modifier = modifier,
        color = color,
        style = effectiveStyle,
        inlineContent = inlineContent,
        textAlign = textAlign ?: TextAlign.Start,
    )
}

/** 块级公式：页面上居中的独立公式卡片，过宽时横向滚动 */
@Composable
fun MathBlock(
    latex: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    val config = remember(color) {
        LatexConfig(
            fontSize = 18.sp,
            theme = LatexTheme.light(color = color),
            accessibilityEnabled = true,
        )
    }
    val measurer = rememberLatexMeasurer(config)
    val density = LocalDensity.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            val availablePx = with(density) { maxWidth.toPx() }
            val dims = remember(latex, config, measurer) { measurer.measure(latex, config) }
            when {
                dims == null -> {
                    Text(
                        text = latex,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                dims.widthPx <= availablePx -> {
                    Latex(latex = latex, config = config)
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        Latex(latex = latex, config = config)
                    }
                }
            }
        }
    }
}

@Composable
fun CodeBlock(lang: String, code: String, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = lang.ifBlank { "code" }.lowercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                        contentDescription = "复制代码",
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            ) {
                Text(
                    text = code,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    softWrap = false,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    assets: Map<String, ToolAsset> = emptyMap(),
) {
    val hasAssetRefs = remember(text, assets) { assets.isNotEmpty() && AssetRefs.MARKER_RE.containsMatchIn(text) }
    if (!hasAssetRefs) {
        val blocks = remember(text) { parseMarkdown(text) }
        MarkdownBlocks(
            blocks = blocks,
            color = color,
            modifier = modifier,
        )
        return
    }
    val segments = remember(text) { splitAssetSegments(text) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        segments.forEach { seg ->
            when (seg) {
                is MdSegment.Text -> if (seg.text.isNotBlank()) {
                    MarkdownBlocks(blocks = parseMarkdown(seg.text), color = color)
                }
                is MdSegment.Asset -> {
                    val asset = assets[seg.id]
                    if (asset != null) {
                        MarkdownAssetBlock(asset)
                    } else {
                        Text(
                            text = "〔素材 ${seg.id} 未找到〕",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

private sealed interface MdSegment {
    data class Text(val text: String) : MdSegment
    data class Asset(val id: String) : MdSegment
}

private fun splitAssetSegments(text: String): List<MdSegment> {
    val out = ArrayList<MdSegment>()
    var last = 0
    for (m in AssetRefs.MARKER_RE.findAll(text)) {
        if (m.range.first > last) out.add(MdSegment.Text(text.substring(last, m.range.first)))
        out.add(MdSegment.Asset(m.groupValues[1]))
        last = m.range.last + 1
    }
    if (last < text.length) out.add(MdSegment.Text(text.substring(last)))
    return out
}

/** 最终答复里按素材编号渲染的图片块，点击可全屏查看。 */
@Composable
private fun MarkdownAssetBlock(asset: ToolAsset) {
    var bitmap by remember(asset.id, asset.svg) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(asset.id, asset.svg) { mutableStateOf<String?>(null) }
    var showFull by remember(asset.id) { mutableStateOf(false) }
    LaunchedEffect(asset.id, asset.svg) {
        val res = withContext(Dispatchers.Default) { SvgRenderer.render(asset.svg, 1200) }
        res.onSuccess { bitmap = it }.onFailure { failed = it.message ?: "渲染失败" }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val bmp = bitmap
            when {
                bmp != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                            .background(Color.White)
                            .clickable { showFull = true }
                            .padding(6.dp),
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = asset.title,
                            modifier = Modifier.fillMaxWidth(),
                            contentScale = ContentScale.FillWidth,
                        )
                    }
                }
                failed != null -> {
                    Text(
                        "图片渲染失败：$failed",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(12.dp),
                    )
                }
                else -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = asset.title.ifBlank { asset.id },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = asset.id,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (showFull && bitmap != null) {
        AlertDialog(
            onDismissRequest = { showFull = false },
            title = { Text(asset.title.ifBlank { asset.id }, style = MaterialTheme.typography.titleLarge) },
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
private fun MarkdownBlocks(
    blocks: List<MdBlock>,
    color: Color,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val baseStyle = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }
                    MarkdownInlineText(
                        source = block.text,
                        style = baseStyle.copy(fontWeight = FontWeight.Bold),
                        color = color,
                    )
                }
                is MdBlock.Paragraph -> MarkdownInlineText(
                    source = block.text,
                    style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                    color = color,
                )
                is MdBlock.Quote -> {
                    val quoteColor = MaterialTheme.colorScheme.onSurfaceVariant
                    Row(modifier = Modifier.height(IntrinsicSize.Min).padding(vertical = 2.dp)) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                    RoundedCornerShape(2.dp),
                                ),
                        )
                        Spacer(Modifier.width(12.dp))
                        MarkdownBlocks(
                            blocks = block.blocks,
                            color = quoteColor,
                            compact = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is MdBlock.ListItem -> {
                    val itemStyle = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
                    Row(
                        modifier = Modifier.padding(start = (block.indent.coerceIn(0, 4) * 12).dp),
                    ) {
                        Text(
                            text = block.marker,
                            style = itemStyle,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.width(if (block.marker == "•") 18.dp else 26.dp),
                        )
                        MarkdownInlineText(
                            source = block.text,
                            style = itemStyle,
                            color = color,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is MdBlock.Code -> CodeBlock(block.lang, block.code)
                is MdBlock.Divider -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                is MdBlock.Table -> MarkdownTable(table = block, color = color)
                is MdBlock.Math -> MathBlock(latex = block.latex, color = color)
            }
        }
    }
}

@Composable
private fun TableCell(
    text: String,
    header: Boolean,
    align: TableAlign,
    headerBg: Color,
    lastRow: Boolean,
    lastCol: Boolean,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val border = MaterialTheme.colorScheme.outlineVariant
    val alignment = when (align) {
        TableAlign.LEFT -> Alignment.TopStart
        TableAlign.CENTER -> Alignment.TopCenter
        TableAlign.RIGHT -> Alignment.TopEnd
    }
    Box(
        modifier = modifier
            .background(if (header) headerBg else Color.Transparent)
            .drawBehind {
                val sw = 1.dp.toPx()
                if (!lastCol) {
                    drawLine(
                        color = border,
                        start = Offset(size.width - sw / 2f, 0f),
                        end = Offset(size.width - sw / 2f, size.height),
                        strokeWidth = sw,
                    )
                }
                if (!lastRow) {
                    drawLine(
                        color = border,
                        start = Offset(0f, size.height - sw / 2f),
                        end = Offset(size.width, size.height - sw / 2f),
                        strokeWidth = sw,
                    )
                }
            }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = alignment,
    ) {
        MarkdownInlineText(
            source = text,
            style = style,
            color = color,
            fontWeight = if (header) FontWeight.SemiBold else null,
            textAlign = when (align) {
                TableAlign.LEFT -> TextAlign.Start
                TableAlign.CENTER -> TextAlign.Center
                TableAlign.RIGHT -> TextAlign.End
            },
        )
    }
}

private fun estimateTextWidthPx(text: String, fontPx: Float): Float {
    var w = 0f
    var i = 0
    while (i < text.length) {
        val c = text[i]
        // 跳过 Markdown 标记符号 ≈ 不占宽度
        if (c == '*' || c == '_' || c == '`' || c == '~') {
            i++
            continue
        }
        if (c == '$' || c == '\\' || c == '^' || c == '{' || c == '}') {
            i++
            continue
        }
        w += if (c.code > 0x2E80) fontPx else fontPx * 0.56f
        i++
    }
    return w
}

@Composable
private fun MarkdownTable(table: MdBlock.Table, color: Color) {
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val headerBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val bodyBg = MaterialTheme.colorScheme.surfaceContainerLowest
    val density = LocalDensity.current
    val rows = remember(table) { listOf(table.headers) + table.rows }
    val cols = table.headers.size
    val cellStyle = MaterialTheme.typography.bodyMedium
    val fontPx = with(density) { cellStyle.fontSize.value.takeIf { it.isFinite() && it > 0f }?.let { cellStyle.fontSize } ?: 14.sp }
        .let { with(density) { it.toPx() } }
    val padPx = with(density) { 26.dp.toPx() }
    val minColPx = with(density) { 76.dp.toPx() }
    val maxColPx = with(density) { 220.dp.toPx() }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val viewportPx = with(density) { maxWidth.toPx() }
        val widths = FloatArray(cols) { minColPx }
        for (r in rows.indices) {
            for (c in 0 until cols) {
                val text = rows[r].getOrElse(c) { "" }
                val est = (estimateTextWidthPx(text, fontPx) + padPx).coerceIn(minColPx, maxColPx)
                if (est > widths[c]) widths[c] = est
            }
        }
        val naturalTotal = widths.sum()
        val target = maxOf(naturalTotal, viewportPx)
        if (target > naturalTotal && naturalTotal > 0f) {
            val extra = target - naturalTotal
            var used = 0f
            for (c in 0 until cols) {
                val add = extra * widths[c] / naturalTotal
                val rounded = (add * 100).toInt() / 100f
                widths[c] += rounded
                used += rounded
            }
            widths[cols - 1] += extra - used
        }
        val totalDp = with(density) { target.toDp() }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = bodyBg,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                Column(modifier = Modifier.width(totalDp)) {
                    for (r in rows.indices) {
                        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                            for (c in 0 until cols) {
                                val align = table.aligns.getOrElse(c) { TableAlign.LEFT }
                                TableCell(
                                    text = rows[r].getOrElse(c) { "" },
                                    header = r == 0,
                                    align = align,
                                    headerBg = headerBg,
                                    lastRow = r == rows.lastIndex,
                                    lastCol = c == cols - 1,
                                    color = color,
                                    style = cellStyle,
                                    modifier = Modifier
                                        .width(with(density) { widths[c].toDp() })
                                        .fillMaxHeight(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
