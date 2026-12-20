package com.aichat.terminal.tools

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ---------------- 公共 ----------------

data class ChartSeries(val name: String, val values: List<Double>)

data class ChartSpec(
    val type: String,          // bar / line / area / pie / doughnut
    val title: String,
    val labels: List<String>,
    val series: List<ChartSeries>,
    val xLabel: String = "",
    val yLabel: String = "",
    val stacked: Boolean = false,
)

data class FlowNode(val id: String, val label: String, val shape: String = "box")

data class FlowEdge(val from: String, val to: String, val label: String = "")

data class FlowSpec(
    val title: String,
    val direction: String,     // TD / LR
    val nodes: List<FlowNode>,
    val edges: List<FlowEdge>,
)

object Diagrams {
    private val PALETTE = listOf(
        "#4C8DFF", "#FF6B6B", "#4CC38A", "#F5A524", "#A78BFA",
        "#22D3EE", "#F472B6", "#94A3B8", "#FB923C", "#34D399",
    )
    private const val FONT = "sans-serif, 'Noto Sans CJK SC', 'PingFang SC', sans-serif"
    private const val TEXT = "#1F2937"
    private const val SUB = "#64748B"
    private const val GRID = "#E2E8F0"

    private fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun charWidth(c: Char, fontSize: Float): Float =
        if (c.code > 0x2E80) fontSize else fontSize * 0.56f

    private fun textWidth(s: String, fontSize: Float): Float =
        s.sumOf { charWidth(it, fontSize).toDouble() }.toFloat()

    private fun wrap(text: String, maxWidth: Float, fontSize: Float, maxLines: Int = 3): List<String> {
        if (text.isEmpty()) return listOf("")
        val lines = ArrayList<String>()
        val cur = StringBuilder()
        var curW = 0f
        for (c in text) {
            if (c == '\n') {
                lines.add(cur.toString())
                cur.clear()
                curW = 0f
                continue
            }
            val w = charWidth(c, fontSize)
            if (curW + w > maxWidth && cur.isNotEmpty()) {
                lines.add(cur.toString())
                cur.clear()
                curW = 0f
                if (lines.size >= maxLines) break
            }
            cur.append(c)
            curW += w
        }
        if (cur.isNotEmpty() && lines.size < maxLines) lines.add(cur.toString())
        if (lines.isEmpty()) lines.add("")
        if (lines.size == maxLines && text.isNotEmpty()) {
            // 省略号处理：简单判断是否还有剩余内容
            val used = lines.sumOf { it.length }
            if (used < text.length) {
                val last = lines.last()
                lines[lines.size - 1] = if (last.length > 1) last.dropLast(1) + "…" else last + "…"
            }
        }
        return lines
    }

    private fun fmt(v: Double): String {
        val a = abs(v)
        return when {
            a >= 1_000_000 -> String.format("%.1fM", v / 1_000_000)
            a >= 10_000 -> String.format("%.1fk", v / 1000)
            a >= 100 -> String.format("%.0f", v)
            a >= 1 -> {
                val r = Math.round(v * 10.0) / 10.0
                if (r == r.toLong().toDouble()) r.toLong().toString() else r.toString()
            }
            a == 0.0 -> "0"
            else -> String.format("%.2f", v)
        }
    }

    private fun textLines(cx: Float, cy: Float, lines: List<String>, fontSize: Float, fill: String = TEXT, weight: String = "400"): String {
        val lineH = fontSize * 1.25f
        val start = cy - (lines.size - 1) * lineH / 2f + fontSize * 0.35f
        return buildString {
            lines.forEachIndexed { i, line ->
                append("<text x=\"").append(cx).append("\" y=\"").append(start + i * lineH)
                    .append("\" font-family=\"").append(FONT).append("\" font-size=\"").append(fontSize)
                    .append("\" font-weight=\"").append(weight).append("\" fill=\"").append(fill)
                    .append("\" text-anchor=\"middle\">").append(esc(line)).append("</text>")
            }
        }
    }

    // ---------------- 图表 ----------------

    fun buildChartSvg(spec: ChartSpec): Result<String> = runCatching {
        val type = spec.type.lowercase().trim()
        require(type in setOf("bar", "line", "area", "pie", "doughnut", "donut")) { "不支持的图表类型：${spec.type}（可用 bar / line / area / pie / doughnut）" }
        require(spec.labels.isNotEmpty()) { "labels 不能为空" }
        require(spec.series.isNotEmpty()) { "series 不能为空" }
        require(spec.labels.size <= 30) { "labels 最多 30 个" }
        require(spec.series.size <= 8) { "series 最多 8 组" }
        val normalizedType = if (type == "donut") "doughnut" else type
        for (s in spec.series) {
            require(s.values.size == spec.labels.size) { "series「${s.name}」的 values 数量（${s.values.size}）与 labels 数量（${spec.labels.size}）不一致" }
            require(s.values.all { it.isFinite() }) { "series「${s.name}」包含无效数值" }
        }
        if (normalizedType == "pie" || normalizedType == "doughnut") {
            require(spec.series.first().values.all { it >= 0 }) { "饼图数据不能为负数" }
            require(spec.series.first().values.sum() > 0) { "饼图数据总和必须大于 0" }
            buildPieSvg(spec, normalizedType == "doughnut")
        } else {
            buildCartesianSvg(spec, normalizedType)
        }
    }

    private fun buildPieSvg(spec: ChartSpec, doughnut: Boolean): String {
        val W = 960f
        val H = 560f
        val sx = spec.series.first()
        val values = sx.values
        val total = values.sum()
        val cx = 320f
        val cy = 300f
        val r = 170f
        val inner = if (doughnut) r * 0.58f else 0f
        val sb = StringBuilder()
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${W.toInt()}\" height=\"${H.toInt()}\" viewBox=\"0 0 $W $H\">")
        sb.append("<rect width=\"$W\" height=\"$H\" rx=\"18\" fill=\"#FFFFFF\"/>")
        if (spec.title.isNotBlank()) {
            sb.append("<text x=\"${W / 2}\" y=\"44\" font-family=\"$FONT\" font-size=\"24\" font-weight=\"600\" fill=\"$TEXT\" text-anchor=\"middle\">${esc(spec.title)}</text>")
        }
        var angle = -90.0
        val multiple = values.count { it > 0 } > 1
        for ((i, v) in values.withIndex()) {
            val color = PALETTE[i % PALETTE.size]
            if (v <= 0) continue
            if (!multiple) {
                sb.append("<circle cx=\"$cx\" cy=\"$cy\" r=\"$r\" fill=\"$color\"/>")
                if (doughnut) sb.append("<circle cx=\"$cx\" cy=\"$cy\" r=\"$inner\" fill=\"#FFFFFF\"/>")
                continue
            }
            val sweep = v / total * 360.0
            val a1 = Math.toRadians(angle)
            val a2 = Math.toRadians(angle + sweep)
            val x1 = cx + r * cos(a1).toFloat()
            val y1 = cy + r * sin(a1).toFloat()
            val x2 = cx + r * cos(a2).toFloat()
            val y2 = cy + r * sin(a2).toFloat()
            val large = if (sweep > 180) 1 else 0
            if (doughnut) {
                val ix1 = cx + inner * cos(a2).toFloat()
                val iy1 = cy + inner * sin(a2).toFloat()
                val ix2 = cx + inner * cos(a1).toFloat()
                val iy2 = cy + inner * sin(a1).toFloat()
                sb.append("<path d=\"M $x1 $y1 A $r $r 0 $large 1 $x2 $y2 L $ix1 $iy1 A $inner $inner 0 $large 0 $ix2 $iy2 Z\" fill=\"$color\" stroke=\"#FFFFFF\" stroke-width=\"1.5\"/>")
            } else {
                sb.append("<path d=\"M $cx $cy L $x1 $y1 A $r $r 0 $large 1 $x2 $y2 Z\" fill=\"$color\" stroke=\"#FFFFFF\" stroke-width=\"1.5\"/>")
            }
            angle += sweep
        }
        // 图例
        val lx = 590f
        var ly = 150f
        val lineH = 38f
        val maxRows = ((H - 120) / lineH).toInt().coerceAtLeast(1)
        val shown = min(values.size, maxRows)
        for (i in 0 until shown) {
            val color = PALETTE[i % PALETTE.size]
            val pct = if (total > 0) values[i] / total * 100 else 0.0
            sb.append("<rect x=\"$lx\" y=\"${ly - 16}\" width=\"18\" height=\"18\" rx=\"4\" fill=\"$color\"/>")
            val label = spec.labels[i].let { if (it.length > 16) it.take(15) + "…" else it }
            sb.append("<text x=\"${lx + 28}\" y=\"$ly\" font-family=\"$FONT\" font-size=\"16\" fill=\"$TEXT\">${esc(label)}</text>")
            sb.append("<text x=\"${W - 60}\" y=\"$ly\" font-family=\"$FONT\" font-size=\"15\" fill=\"$SUB\" text-anchor=\"end\">${esc(fmt(values[i]))} · ${String.format("%.1f", pct)}%</text>")
            ly += lineH
        }
        if (shown < values.size) {
            sb.append("<text x=\"$lx\" y=\"$ly\" font-family=\"$FONT\" font-size=\"13\" fill=\"$SUB\">… 其余 ${values.size - shown} 项已省略</text>")
        }
        sb.append("</svg>")
        return sb.toString()
    }

    private fun buildCartesianSvg(spec: ChartSpec, type: String): String {
        val W = 960f
        val H = 560f
        val hasLegend = spec.series.size > 1 || spec.series.first().name.isNotBlank()
        val left = 76f
        val right = W - 36f
        val top = if (hasLegend) 96f else 68f
        val bottom = H - 78f
        val plotW = right - left
        val plotH = bottom - top

        val n = spec.labels.size
        val stacked = spec.stacked && type == "bar"
        var minV = 0.0
        var maxV = 0.0
        if (stacked) {
            for (i in 0 until n) {
                var pos = 0.0
                var neg = 0.0
                for (s in spec.series) {
                    val v = s.values[i]
                    if (v >= 0) pos += v else neg += v
                }
                maxV = max(maxV, pos)
                minV = min(minV, neg)
            }
        } else {
            for (s in spec.series) for (v in s.values) {
                maxV = max(maxV, v)
                minV = min(minV, v)
            }
        }
        if (maxV == minV) {
            if (maxV == 0.0) maxV = 1.0 else {
                maxV = maxV + abs(maxV) * 0.2
                minV = minV - abs(minV) * 0.2
            }
        }
        val pad = (maxV - minV) * 0.08
        minV -= pad
        maxV += pad
        if (minV > 0) minV = 0.0
        if (maxV < 0) maxV = 0.0
        val range = maxV - minV
        val tickCount = 5
        val ticks = (0..tickCount).map { minV + range * it / tickCount }

        fun xFor(i: Int): Float = left + plotW * (i + 0.5f) / n
        fun yFor(v: Double): Float = (bottom - ((v - minV) / range * plotH)).toFloat()

        val sb = StringBuilder()
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${W.toInt()}\" height=\"${H.toInt()}\" viewBox=\"0 0 $W $H\">")
        sb.append("<rect width=\"$W\" height=\"$H\" rx=\"18\" fill=\"#FFFFFF\"/>")
        if (spec.title.isNotBlank()) {
            sb.append("<text x=\"${W / 2}\" y=\"40\" font-family=\"$FONT\" font-size=\"24\" font-weight=\"600\" fill=\"$TEXT\" text-anchor=\"middle\">${esc(spec.title)}</text>")
        }
        // 图例
        if (hasLegend) {
            var lx = left
            for ((i, s) in spec.series.withIndex()) {
                val name = s.name.ifBlank { "系列 ${i + 1}" }
                val label = if (name.length > 10) name.take(9) + "…" else name
                val itemW = 30f + textWidth(label, 14f) + 22f
                if (lx + itemW > right + 20f) break
                sb.append("<rect x=\"$lx\" y=\"62\" width=\"14\" height=\"14\" rx=\"3\" fill=\"${PALETTE[i % PALETTE.size]}\"/>")
                sb.append("<text x=\"${lx + 20}\" y=\"74\" font-family=\"$FONT\" font-size=\"14\" fill=\"$TEXT\">${esc(label)}</text>")
                lx += itemW
            }
        }
        // 网格与 Y 轴刻度
        for (t in ticks) {
            val y = yFor(t)
            sb.append("<line x1=\"$left\" y1=\"$y\" x2=\"$right\" y2=\"$y\" stroke=\"$GRID\" stroke-width=\"1\"/>")
            sb.append("<text x=\"${left - 10}\" y=\"${y + 4.5f}\" font-family=\"$FONT\" font-size=\"13\" fill=\"$SUB\" text-anchor=\"end\">${esc(fmt(t))}</text>")
        }
        val zeroY = yFor(0.0)
        sb.append("<line x1=\"$left\" y1=\"$zeroY\" x2=\"$right\" y2=\"$zeroY\" stroke=\"#94A3B8\" stroke-width=\"1.5\"/>")
        sb.append("<line x1=\"$left\" y1=\"$top\" x2=\"$left\" y2=\"$bottom\" stroke=\"#94A3B8\" stroke-width=\"1.5\"/>")
        if (spec.yLabel.isNotBlank()) {
            sb.append("<text x=\"$left\" y=\"${top - 10}\" font-family=\"$FONT\" font-size=\"13\" fill=\"$SUB\">${esc(spec.yLabel)}</text>")
        }
        if (spec.xLabel.isNotBlank()) {
            sb.append("<text x=\"${W / 2}\" y=\"${H - 12}\" font-family=\"$FONT\" font-size=\"13\" fill=\"$SUB\" text-anchor=\"middle\">${esc(spec.xLabel)}</text>")
        }

        if (type == "bar") {
            val groupW = plotW / n
            val groupPad = groupW * 0.18f
            val innerW = groupW - groupPad * 2
            val barW = if (stacked) innerW.coerceAtMost(46f) else innerW / spec.series.size
            for (i in 0 until n) {
                val gx = left + groupW * i + groupPad
                if (stacked) {
                    var pos = 0.0
                    var neg = 0.0
                    val bx = xFor(i) - barW / 2f
                    for ((si, s) in spec.series.withIndex()) {
                        val v = s.values[i]
                        val from = if (v >= 0) pos else neg
                        val to = from + v
                        if (v >= 0) pos = to else neg = to
                        val y1 = yFor(max(from, to))
                        val y2 = yFor(min(from, to))
                        sb.append("<rect x=\"$bx\" y=\"$y1\" width=\"$barW\" height=\"${(y2 - y1).coerceAtLeast(1f)}\" fill=\"${PALETTE[si % PALETTE.size]}\"/>")
                    }
                } else {
                    for ((si, s) in spec.series.withIndex()) {
                        val v = s.values[i]
                        val bx = gx + si * barW
                        val y1 = yFor(max(0.0, v))
                        val y2 = yFor(min(0.0, v))
                        sb.append("<rect x=\"$bx\" y=\"$y1\" width=\"${(barW - 2f).coerceAtLeast(2f)}\" height=\"${(y2 - y1).coerceAtLeast(1f)}\" rx=\"3\" fill=\"${PALETTE[si % PALETTE.size]}\"/>")
                    }
                }
            }
        } else {
            // line / area
            for ((si, s) in spec.series.withIndex()) {
                val color = PALETTE[si % PALETTE.size]
                val pts = s.values.mapIndexed { i, v -> xFor(i) to yFor(v) }
                if (type == "area" && pts.isNotEmpty()) {
                    val path = StringBuilder()
                    path.append("M ${pts.first().first} $zeroY")
                    for ((x, y) in pts) path.append(" L $x $y")
                    path.append(" L ${pts.last().first} $zeroY Z")
                    sb.append("<path d=\"$path\" fill=\"$color\" fill-opacity=\"0.16\"/>")
                }
                val poly = pts.joinToString(" ") { "${it.first},${it.second}" }
                sb.append("<polyline points=\"$poly\" fill=\"none\" stroke=\"$color\" stroke-width=\"2.6\" stroke-linejoin=\"round\" stroke-linecap=\"round\"/>")
                for ((x, y) in pts) {
                    sb.append("<circle cx=\"$x\" cy=\"$y\" r=\"3.6\" fill=\"#FFFFFF\" stroke=\"$color\" stroke-width=\"2\"/>")
                }
            }
        }

        // X 轴标签
        for (i in 0 until n) {
            val lines = wrap(spec.labels[i], (plotW / n) - 6f, 13f, 2)
            val cx = xFor(i)
            val lineH = 16f
            val startY = bottom + 22f
            lines.forEachIndexed { li, line ->
                sb.append("<text x=\"$cx\" y=\"${startY + li * lineH}\" font-family=\"$FONT\" font-size=\"13\" fill=\"$SUB\" text-anchor=\"middle\">${esc(line)}</text>")
            }
        }
        sb.append("</svg>")
        return sb.toString()
    }

    // ---------------- 流程图 ----------------

    fun buildFlowSvg(spec: FlowSpec): Result<String> = runCatching {
        require(spec.nodes.isNotEmpty()) { "nodes 不能为空" }
        require(spec.nodes.size <= 40) { "节点数量最多 40 个" }
        val ids = spec.nodes.map { it.id }.toSet()
        require(ids.size == spec.nodes.size) { "节点 id 不能重复" }
        for (e in spec.edges) {
            require(e.from in ids) { "边 from 引用了不存在的节点：${e.from}" }
            require(e.to in ids) { "边 to 引用了不存在的节点：${e.to}" }
        }
        val dir = spec.direction.uppercase().trim().let { if (it == "LR") "LR" else "TD" }
        val layer = HashMap<String, Int>()
        spec.nodes.forEach { layer[it.id] = 0 }
        val maxIter = spec.nodes.size + 1
        repeat(maxIter) {
            var changed = false
            for (e in spec.edges) {
                if (e.from == e.to) continue
                val fromL = layer[e.from] ?: 0
                val toL = layer[e.to] ?: 0
                if (toL < fromL + 1 && fromL + 1 <= spec.nodes.size) {
                    layer[e.to] = fromL + 1
                    changed = true
                }
            }
            if (!changed) return@repeat
        }
        val maxLayer = layer.values.maxOrNull() ?: 0
        val byLayer = (0..maxLayer).map { l -> spec.nodes.filter { layer[it.id] == l } }

        data class NodeBox(val id: String, val label: String, val shape: String, val x: Float, val y: Float, val w: Float, val h: Float)
        val boxes = HashMap<String, NodeBox>()
        val gapMain = 54f
        val gapCross = 64f
        val fontSize = 15f
        val lineH = 19f

        // 计算节点尺寸
        fun nodeLabelLines(label: String, maxW: Float): List<String> = wrap(label, maxW, fontSize, 3)
        val sizeMap = HashMap<String, Pair<Float, Float>>()
        for (n in spec.nodes) {
            val shape = n.shape.lowercase()
            val textW = textWidth(n.label.take(18), fontSize)
            var w = (textW + 36f).coerceIn(112f, 240f)
            var h = 54f
            if (shape == "diamond") {
                w = (w * 1.35f).coerceIn(150f, 280f)
                h = 86f
            } else if (shape == "circle") {
                h = 64f
            }
            sizeMap[n.id] = w to h
        }

        var canvasW: Float
        var canvasH: Float

        if (dir == "TD") {
            val layerWidths = byLayer.map { layerNodes ->
                layerNodes.sumOf { sizeMap[it.id]!!.first.toDouble() }.toFloat() + gapCross * (layerNodes.size - 1).coerceAtLeast(0)
            }
            val contentW = layerWidths.maxOrNull() ?: 400f
            canvasW = (contentW + 80f).coerceIn(420f, 1600f)
            var y = 88f
            for ((li, layerNodes) in byLayer.withIndex()) {
                val layerH = layerNodes.maxOfOrNull { sizeMap[it.id]!!.second } ?: 54f
                val totalW = layerWidths[li]
                var x = (canvasW - totalW) / 2f
                for (n in layerNodes) {
                    val (w, h) = sizeMap[n.id]!!
                    boxes[n.id] = NodeBox(n.id, n.label, n.shape.lowercase(), x, y + (layerH - h) / 2f, w, h)
                    x += w + gapCross
                }
                y += layerH + gapMain
            }
            canvasH = y - gapMain + 50f
        } else {
            val layerHeights = byLayer.map { layerNodes ->
                layerNodes.maxOfOrNull { sizeMap[it.id]!!.second } ?: 54f
            }
            var h = 88f
            for ((li, layerNodes) in byLayer.withIndex()) {
                val layerH = if (layerNodes.isEmpty()) 54f else layerNodes.sumOf { sizeMap[it.id]!!.second.toDouble() }.toFloat() + 28f * (layerNodes.size - 1)
                var x = 60f
                for (n in layerNodes) {
                    val (w, hh) = sizeMap[n.id]!!
                    boxes[n.id] = NodeBox(n.id, n.label, n.shape.lowercase(), x, h + (layerH - hh) / 2f, w, hh)
                    h += hh + 28f
                }
                h = max(h, 88f + layerH)
                x += layerNodes.maxOfOrNull { sizeMap[it.id]!!.first } ?: 0f
            }
            // 重新计算 LR 布局（按层列）
            canvasW = 0f
            canvasH = 0f
            var x = 60f
            var maxColumnH = 0f
            for ((li, layerNodes) in byLayer.withIndex()) {
                val colW = layerNodes.maxOfOrNull { sizeMap[it.id]!!.first } ?: 112f
                val totalH = layerNodes.sumOf { sizeMap[it.id]!!.second.toDouble() }.toFloat() + 30f * (layerNodes.size - 1).coerceAtLeast(0)
                maxColumnH = max(maxColumnH, totalH)
                var y = 96f
                for (n in layerNodes) {
                    val (w, hh) = sizeMap[n.id]!!
                    boxes[n.id] = NodeBox(n.id, n.label, n.shape.lowercase(), x + (colW - w) / 2f, y, w, hh)
                    y += hh + 30f
                }
                x += colW + gapMain + 26f
            }
            canvasW = (x - gapMain + 20f).coerceIn(520f, 2000f)
            canvasH = (maxColumnH + 96f + 60f).coerceIn(360f, 2200f)
        }

        val sb = StringBuilder()
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${canvasW.toInt()}\" height=\"${canvasH.toInt()}\" viewBox=\"0 0 $canvasW $canvasH\">")
        sb.append("<defs><marker id=\"arrow\" viewBox=\"0 0 10 10\" refX=\"9\" refY=\"5\" markerWidth=\"7\" markerHeight=\"7\" orient=\"auto\"><path d=\"M 0 0 L 10 5 L 0 10 z\" fill=\"#64748B\"/></marker></defs>")
        sb.append("<rect width=\"$canvasW\" height=\"$canvasH\" rx=\"18\" fill=\"#FFFFFF\"/>")
        if (spec.title.isNotBlank()) {
            sb.append("<text x=\"${canvasW / 2}\" y=\"42\" font-family=\"$FONT\" font-size=\"22\" font-weight=\"600\" fill=\"$TEXT\" text-anchor=\"middle\">${esc(spec.title)}</text>")
        }

        // 边
        for (e in spec.edges) {
            val a = boxes[e.from] ?: continue
            val b = boxes[e.to] ?: continue
            val acx = a.x + a.w / 2f
            val acy = a.y + a.h / 2f
            val bcx = b.x + b.w / 2f
            val bcy = b.y + b.h / 2f
            val path: String
            var lx: Float
            var ly: Float
            if (dir == "TD") {
                if (b.y > a.y + a.h) {
                    val x1 = acx; val y1 = a.y + a.h
                    val x2 = bcx; val y2 = b.y - 2f
                    val midY = (y1 + y2) / 2f
                    path = "M $x1 $y1 C $x1 $midY $x2 $midY $x2 $y2"
                    lx = (x1 + x2) / 2f; ly = midY
                } else {
                    // 同层或回边：从右侧绕行
                    val x1 = a.x + a.w; val y1 = acy
                    val x2 = b.x + b.w; val y2 = bcy
                    val outX = max(x1, x2) + 42f
                    path = "M $x1 $y1 C $outX $y1 $outX $y2 $x2 $y2"
                    lx = outX - 4f; ly = (y1 + y2) / 2f
                }
            } else {
                if (b.x > a.x + a.w) {
                    val x1 = a.x + a.w; val y1 = acy
                    val x2 = b.x - 2f; val y2 = bcy
                    val midX = (x1 + x2) / 2f
                    path = "M $x1 $y1 C $midX $y1 $midX $y2 $x2 $y2"
                    lx = midX; ly = (y1 + y2) / 2f
                } else {
                    val x1 = acx; val y1 = a.y + a.h
                    val x2 = bcx; val y2 = b.y + b.h
                    val outY = max(y1, y2) + 34f
                    path = "M $x1 $y1 C $x1 $outY $x2 $outY $x2 $y2"
                    lx = (x1 + x2) / 2f; ly = outY
                }
            }
            sb.append("<path d=\"$path\" fill=\"none\" stroke=\"#64748B\" stroke-width=\"1.8\" marker-end=\"url(#arrow)\"/>")
            if (e.label.isNotBlank()) {
                val tw = textWidth(e.label.take(16), 13f) + 12f
                sb.append("<rect x=\"${lx - tw / 2}\" y=\"${ly - 11}\" width=\"$tw\" height=\"22\" rx=\"5\" fill=\"#FFFFFF\" stroke=\"#E2E8F0\"/>")
                sb.append("<text x=\"$lx\" y=\"${ly + 4.5f}\" font-family=\"$FONT\" font-size=\"13\" fill=\"$SUB\" text-anchor=\"middle\">${esc(e.label.take(16))}</text>")
            }
        }

        // 节点
        for (b in boxes.values) {
            val cx = b.x + b.w / 2f
            val cy = b.y + b.h / 2f
            val fill = "#F8FAFC"
            val stroke = "#475569"
            when (b.shape) {
                "diamond" -> {
                    val pts = "${cx},${b.y} ${b.x + b.w},${cy} ${cx},${b.y + b.h} ${b.x},${cy}"
                    sb.append("<polygon points=\"$pts\" fill=\"$fill\" stroke=\"$stroke\" stroke-width=\"1.8\"/>")
                }
                "circle" -> {
                    sb.append("<ellipse cx=\"$cx\" cy=\"$cy\" rx=\"${b.w / 2f}\" ry=\"${b.h / 2f}\" fill=\"$fill\" stroke=\"$stroke\" stroke-width=\"1.8\"/>")
                }
                "round" -> {
                    sb.append("<rect x=\"${b.x}\" y=\"${b.y}\" width=\"${b.w}\" height=\"${b.h}\" rx=\"${b.h / 2f}\" fill=\"$fill\" stroke=\"$stroke\" stroke-width=\"1.8\"/>")
                }
                "start", "end" -> {
                    sb.append("<rect x=\"${b.x}\" y=\"${b.y}\" width=\"${b.w}\" height=\"${b.h}\" rx=\"${b.h / 2f}\" fill=\"#DBEAFE\" stroke=\"#3B82F6\" stroke-width=\"1.8\"/>")
                }
                else -> {
                    sb.append("<rect x=\"${b.x}\" y=\"${b.y}\" width=\"${b.w}\" height=\"${b.h}\" rx=\"10\" fill=\"$fill\" stroke=\"$stroke\" stroke-width=\"1.8\"/>")
                }
            }
            val pad = if (b.shape == "diamond") b.w * 0.22f else 14f
            val lines = wrap(b.label, b.w - pad * 2f, fontSize, 3)
            sb.append(textLines(cx, cy, lines, fontSize))
        }
        sb.append("</svg>")
        sb.toString()
    }
}
