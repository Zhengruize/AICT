package com.aichat.terminal.context

import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ContextSummary
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.attachmentLabel
import com.aichat.terminal.tools.ToolSpec
import kotlin.math.ceil

/**
 * 上下文管理引擎（纯计算，无 Android / 网络依赖）：
 *
 * 1. 估算 system / tools / 摘要 / 历史各分区的 token；
 * 2. 按模型窗口与输出预留计算可用输入预算、软阈值与硬阈值；
 * 3. 发送前分层整理历史：摘要覆盖 -> 保留最近 N 轮 -> 软阈值瘦身（旧附件/旧图像占位、旧工具结果截断）
 *    -> 硬阈值整轮裁剪 -> 兜底强制截断当前轮工具结果；仍超则拦截并给出可操作提示。
 *
 * 只有「请求历史」会被改写；会话中的原始消息永远保持不变。
 */
object ContextEngine {
    const val DEFAULT_CONTEXT_WINDOW = 32_000
    const val MIN_CONTEXT_WINDOW = 1_024
    const val DEFAULT_RESERVED_OUTPUT = 4_096
    const val MIN_RESERVED_OUTPUT = 1_024

    const val DEFAULT_KEEP_RECENT_ROUNDS = 6
    const val MIN_KEEP_RECENT_ROUNDS = 2
    const val MAX_KEEP_RECENT_ROUNDS = 12
    const val IMAGE_KEEP_ROUNDS = 2

    const val HISTORY_TOOL_CHARS = 2_000
    const val CURRENT_TOOL_CHARS = 3_000

    const val IMAGE_TOKENS = 1_200
    const val PDF_TOKENS = 1_500
    const val AUDIO_TOKENS = 1_500
    const val VIDEO_TOKENS = 3_000

    const val SUMMARY_MAX_CHARS = 4_000
    const val SUMMARY_INPUT_MAX_CHARS = 24_000

    const val SUMMARY_SYSTEM_PROMPT =
        "你是一个对话上下文压缩器。请根据「已有纪要」（如果有）和「新增对话」，把旧对话压缩/合并为一份简洁、可追溯的中文纪要，供后续对话继续使用。\n" +
            "要求：\n" +
            "1. 只保留对后续对话仍有价值的信息：主题与目标、已确认的事实与数值、做出的决定、关键步骤/公式/代码结论、用户偏好与约束、未完成事项与待确认问题、重要产出（草稿、图表、文件）。\n" +
            "2. 不要编造对话中没有的信息；不要写寒暄、重复尝试或失败重试的过程。\n" +
            "3. 已有纪要中的有效信息必须保留；新增对话如有更新则覆盖旧条目。\n" +
            "4. 使用 Markdown 要点，依次包含以下小节（没有内容可省略）：## 主题 / ## 关键事实与结论 / ## 用户偏好与约束 / ## 未完成事项 / ## 重要产出与引用。\n" +
            "5. 总长度控制在 800 字以内，条目尽量短，数值与专有名词保持原样。"

    // ---------------- 数据结构 ----------------

    data class ContextBudget(
        val contextWindow: Int,
        val reservedOutput: Int,
        val safetyMargin: Int,
        /** 可用输入预算（system + tools + 摘要 + 历史） */
        val inputBudget: Int,
        val softLimit: Int,
        val hardLimit: Int,
    )

    data class RoundRange(val startIndex: Int, val endIndex: Int)

    data class ContextStats(
        val contextWindow: Int = 0,
        val reservedOutput: Int = 0,
        val safetyMargin: Int = 0,
        val inputBudget: Int = 0,
        val softLimit: Int = 0,
        val hardLimit: Int = 0,
        val systemTokens: Int = 0,
        val toolsTokens: Int = 0,
        val summaryTokens: Int = 0,
        val historyTokens: Int = 0,
        val totalTokens: Int = 0,
        val totalRounds: Int = 0,
        val sentRounds: Int = 0,
        val summarizedMessages: Int = 0,
        val droppedRounds: Int = 0,
        val droppedMessages: Int = 0,
        val slimmed: Boolean = false,
        val degradedAttachments: Int = 0,
        val removedImages: Int = 0,
        val truncatedToolRuns: Int = 0,
        val summaryFailed: Boolean = false,
        val blocked: String? = null,
    )

    data class ContextPlan(
        /** 实际发送给模型的历史（已排除摘要覆盖/省略的轮次，并做了瘦身） */
        val history: List<ChatMessage>,
        /** 需要追加到 system 末尾的纪要段落（空字符串表示无摘要） */
        val systemSuffix: String,
        val stats: ContextStats,
        /** 超过硬阈值且存在可摘要轮次：调用方应先摘要后重试 */
        val needsSummary: Boolean,
        /** 可摘要到的消息条数（从头开始的连续前缀，落在轮次边界） */
        val summarizableUntil: Int,
        /** 本次被硬丢弃的消息 id（用于诊断记录） */
        val droppedMessageIds: List<String>,
    )

    data class ContextReport(
        val stats: ContextStats,
        val summary: ContextSummary?,
        val compactedRounds: Int,
        val lastInputTokens: Int,
        val summaryModelName: String,
        val autoCompact: Boolean,
        val keepRounds: Int,
        val canCompact: Boolean,
        val compactableMessages: Int,
        val needsSummary: Boolean,
    )

    data class SlimResult(
        /** 与输入等长的消息列表，仅旧轮次被改写 */
        val messages: List<ChatMessage>,
        val changed: Boolean,
        val degradedAttachments: Int,
        val removedImages: Int,
        val truncatedTools: Int,
    )

    // ---------------- 估算 ----------------

    private fun isCjk(cp: Int): Boolean =
        cp in 0x2E80..0x9FFF || cp in 0xAC00..0xD7AF || cp in 0xF900..0xFAFF || cp in 0xFF00..0xFFEF ||
            cp in 0x20000..0x2FA1F

    /** 文本 token 估算：中文约 1 token/字，英文约 0.3/字符，空白更低，整体乘 1.15 安全系数。 */
    fun estimateTextTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var units = 0.0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            units += when {
                cp == '\n'.code || cp == '\r'.code -> 0.2
                Character.isWhitespace(cp) -> 0.08
                isCjk(cp) -> 1.0
                cp < 128 -> 0.30
                else -> 0.5
            }
        }
        return ceil(units * 1.15).toInt().coerceAtLeast(1)
    }

    fun estimateAttachmentTokens(a: Attachment): Int = when (a.type) {
        AttachmentType.IMAGE -> IMAGE_TOKENS
        AttachmentType.PDF -> PDF_TOKENS
        AttachmentType.AUDIO -> AUDIO_TOKENS
        AttachmentType.VIDEO -> VIDEO_TOKENS
        AttachmentType.TEXT -> estimateTextTokens(a.text.orEmpty())
    }

    fun estimateMessageTokens(m: ChatMessage): Int {
        var t = estimateTextTokens(m.content) + 6
        for (a in m.attachments) t += estimateAttachmentTokens(a)
        for (c in m.toolCalls) t += estimateTextTokens(c.name) + estimateTextTokens(c.arguments) + 6
        for (r in m.toolRuns) {
            t += estimateTextTokens(r.name) + estimateTextTokens(r.resultText) +
                estimateTextTokens(r.error.orEmpty()) + 8
            if (!r.imagePng.isNullOrEmpty()) t += IMAGE_TOKENS
        }
        return t
    }

    fun estimateHistoryTokens(history: List<ChatMessage>): Int = history.sumOf { estimateMessageTokens(it) }

    fun estimateToolsTokens(tools: List<ToolSpec>): Int = tools.sumOf { t ->
        estimateTextTokens(t.name) + estimateTextTokens(t.description) +
            estimateTextTokens(t.parameters.toString()) + 16
    }

    fun budgetFor(model: ModelConfig, settings: AppSettings): ContextBudget {
        val window = (model.contextWindow?.takeIf { it > 0 } ?: DEFAULT_CONTEXT_WINDOW)
            .coerceAtLeast(MIN_CONTEXT_WINDOW)
        val out = (model.maxOutput?.takeIf { it > 0 } ?: DEFAULT_RESERVED_OUTPUT)
            .coerceAtLeast(MIN_RESERVED_OUTPUT)
            .coerceAtMost((window / 3).coerceAtLeast(MIN_RESERVED_OUTPUT))
        val safety = maxOf(2_048, window * 8 / 100)
        val input = (window - out - safety).coerceAtLeast(minOf(window, MIN_RESERVED_OUTPUT))
        val softRatio = settings.contextSoftRatio.coerceIn(0.30f, 0.95f)
        val hardRatio = settings.contextHardRatio.coerceIn(softRatio, 0.99f)
        val soft = (input * softRatio).toInt().coerceAtLeast(256)
        val hard = (input * hardRatio).toInt().coerceIn(soft, input)
        return ContextBudget(window, out, safety, input, soft, hard)
    }

    fun keepRecentRounds(settings: AppSettings): Int =
        settings.contextKeepRecentRounds.coerceIn(MIN_KEEP_RECENT_ROUNDS, MAX_KEEP_RECENT_ROUNDS)

    // ---------------- 轮次与摘要覆盖 ----------------

    /** 按「用户消息」切分轮次；每条用户消息及其后的全部助手消息（含工具循环）属于同一轮。 */
    fun splitRounds(messages: List<ChatMessage>): List<RoundRange> {
        if (messages.isEmpty()) return emptyList()
        val out = ArrayList<RoundRange>()
        var start = 0
        for (i in messages.indices) {
            if (i > start && messages[i].role == Role.USER) {
                out.add(RoundRange(start, i))
                start = i
            }
        }
        out.add(RoundRange(start, messages.size))
        return out
    }

    /** 摘要覆盖的原始消息条数（优先按 id 定位，找不到时回退 coveredCount）。 */
    fun rawCoveredCount(messages: List<ChatMessage>, summary: ContextSummary?): Int {
        if (summary == null) return 0
        val idx = messages.indexOfFirst { it.id == summary.coveredUntilMessageId }
        val count = if (idx >= 0) idx + 1 else summary.coveredCount
        return count.coerceIn(0, messages.size)
    }

    /** 对齐到轮次边界的摘要覆盖条数（不会覆盖半轮，避免拆开工具调用与结果）。 */
    fun alignedCoveredCount(messages: List<ChatMessage>, summary: ContextSummary?): Int {
        val raw = rawCoveredCount(messages, summary)
        if (raw <= 0) return 0
        var aligned = 0
        for (r in splitRounds(messages)) {
            if (r.endIndex <= raw) aligned = r.endIndex else break
        }
        return aligned
    }

    /** 可摘要到的消息条数：保留最近 keep 轮原文后，之前全部轮次都可被摘要；无可摘要时返回 0。 */
    fun summaryTargetCount(
        messages: List<ChatMessage>,
        rounds: List<RoundRange>,
        covered: Int,
        keep: Int,
    ): Int {
        if (rounds.size <= keep.coerceAtLeast(1)) return 0
        val targetRounds = rounds.size - keep.coerceAtLeast(1)
        val targetCount = rounds[targetRounds - 1].endIndex
        return if (targetCount > covered) targetCount else 0
    }

    fun summaryTargetCount(
        messages: List<ChatMessage>,
        covered: Int,
        keep: Int,
    ): Int = summaryTargetCount(messages, splitRounds(messages), covered, keep)

    fun summarySystemSuffix(summary: ContextSummary?, coveredMessages: Int): String {
        if (summary == null || coveredMessages <= 0 || summary.text.isBlank()) return ""
        return buildString {
            append("【此前对话纪要】\n")
            append("说明：更早的 $coveredMessages 条对话已被系统压缩为以下纪要（原文仍完整保存在本地，如需细节可让用户提供原文）。请把它视为真实上下文的一部分，继续当前对话。\n")
            append(summary.text.trim())
        }
    }

    // ---------------- 瘦身 ----------------

    private fun attachmentPlaceholder(a: Attachment): String = when (a.type) {
        AttachmentType.TEXT -> "[历史文本 ${a.name.ifBlank { "文本" }}：内容已省略，保留引用 ${a.id}]"
        AttachmentType.IMAGE -> "[历史图片 ${a.name.ifBlank { "图片" }}：已省略图像内容，保留文件引用 ${a.id}]"
        AttachmentType.PDF -> "[历史 PDF ${a.name.ifBlank { "PDF" }}：已省略文档内容，保留文件引用 ${a.id}]"
        AttachmentType.AUDIO -> "[历史音频 ${a.name.ifBlank { "音频" }}：已省略音频内容，保留文件引用 ${a.id}]"
        AttachmentType.VIDEO -> "[历史视频 ${a.name.ifBlank { "视频" }}：已省略视频内容，保留文件引用 ${a.id}]"
    }

    /** 头 70% + 尾 20%，中间标注省略字符数。 */
    fun truncateMiddle(text: String, maxChars: Int): String {
        if (maxChars < 40 || text.length <= maxChars) return text
        val head = (maxChars * 0.7).toInt()
        val tail = (maxChars * 0.2).toInt()
        val omitted = (text.length - head - tail).coerceAtLeast(0)
        return text.take(head) + "\n…[已省略 $omitted 字符]…\n" + text.takeLast(tail)
    }

    /**
     * 对「请求历史」做无损瘦身（不改原文）：
     * - 最近 [keepRounds] 轮完整保留（其中最近 [imageKeepRounds] 轮保留原图/图像渲染 PNG）；
     * - 更早轮次的图片/音视频/PDF/文本附件降级为占位文本，PNG 图像渲染结果移除并留占位标记；
     * - 超出最近 [keepRounds] 轮的历史工具结果截断到 [HISTORY_TOOL_CHARS]（头尾保留）。
     */
    fun slimMessages(
        messages: List<ChatMessage>,
        rounds: List<RoundRange>,
        covered: Int,
        keepRounds: Int,
        imageKeepRounds: Int = IMAGE_KEEP_ROUNDS,
        maxToolChars: Int = HISTORY_TOOL_CHARS,
    ): SlimResult {
        if (messages.isEmpty()) return SlimResult(messages, false, 0, 0, 0)
        val n = rounds.size
        val roundOf = IntArray(messages.size) { -1 }
        rounds.forEachIndexed { ri, r -> for (i in r.startIndex until r.endIndex) if (i < roundOf.size) roundOf[i] = ri }
        var changed = false
        var degradedAttachments = 0
        var removedImages = 0
        var truncatedTools = 0
        val out = ArrayList<ChatMessage>(messages.size)

        for (i in messages.indices) {
            val m = messages[i]
            val ri = roundOf[i]
            if (ri < 0 || rounds[ri].endIndex <= covered) {
                out.add(m)
                continue
            }
            val age = n - 1 - ri
            val stripImages = age >= imageKeepRounds
            val truncateTools = age >= keepRounds
            if (!stripImages && !truncateTools) {
                out.add(m)
                continue
            }
            var x = m
            if (stripImages && x.attachments.isNotEmpty()) {
                val placeholders = x.attachments.map { attachmentPlaceholder(it) }
                degradedAttachments += x.attachments.size
                x = x.copy(
                    content = (listOf(x.content.trim()) + placeholders)
                        .filter { it.isNotBlank() }
                        .joinToString("\n\n"),
                    attachments = emptyList(),
                )
                changed = true
            }
            if (x.toolRuns.isNotEmpty()) {
                var runsChanged = false
                val runs = x.toolRuns.map { run ->
                    var rr = run
                    if (stripImages && !rr.imagePng.isNullOrEmpty()) {
                        val assetId = rr.viewingAssetId?.takeIf { it.isNotBlank() } ?: rr.asset?.id
                        val marker = "\n[图像渲染结果${if (!assetId.isNullOrBlank()) " $assetId" else ""} 已省略，如需查看可重新调用 view-assets]"
                        rr = rr.copy(
                            imagePng = null,
                            resultText = if (rr.resultText.contains("已省略，如需查看可重新调用")) rr.resultText
                            else rr.resultText.trimEnd() + marker,
                        )
                        removedImages++
                        runsChanged = true
                    }
                    if (truncateTools && rr.resultText.length > maxToolChars) {
                        rr = rr.copy(resultText = truncateMiddle(rr.resultText, maxToolChars))
                        truncatedTools++
                        runsChanged = true
                    }
                    rr
                }
                if (runsChanged) {
                    x = x.copy(toolRuns = runs)
                    changed = true
                }
            }
            if (x !== m) out.add(x) else out.add(m)
        }
        return SlimResult(out, changed, degradedAttachments, removedImages, truncatedTools)
    }

    /** 兜底：仅剩当前轮仍超限时，强制截断该轮工具结果并移除图像 PNG。 */
    fun forceTrimLastRound(history: List<ChatMessage>, maxChars: Int = CURRENT_TOOL_CHARS): Pair<List<ChatMessage>, Int> {
        if (history.isEmpty()) return history to 0
        val rounds = splitRounds(history)
        val last = rounds.lastOrNull() ?: return history to 0
        val out = history.toMutableList()
        var count = 0
        for (i in last.startIndex until last.endIndex) {
            val m = out[i]
            if (m.toolRuns.isEmpty()) continue
            var changed = false
            val runs = m.toolRuns.map { r ->
                var rr = r
                if (rr.resultText.length > maxChars) {
                    rr = rr.copy(resultText = truncateMiddle(rr.resultText, maxChars))
                    count++
                    changed = true
                }
                if (!rr.imagePng.isNullOrEmpty()) {
                    rr = rr.copy(imagePng = null)
                    changed = true
                }
                rr
            }
            if (changed) out[i] = m.copy(toolRuns = runs)
        }
        return out to count
    }

    // ---------------- 请求上下文规划 ----------------

    /**
     * 生成请求上下文。当估算超过硬阈值时：
     * - 存在可摘要轮次且未禁止摘要（[allowDrop] = false，且开启自动压缩）→ 返回 needsSummary = true，由调用方生成摘要后重试；
     * - 否则整轮丢弃最旧历史直到满足硬阈值（至少保留当前轮）；
     * - 仍超过可用输入预算 → stats.blocked 给出可操作提示，调用方不应发送请求。
     */
    fun plan(
        messages: List<ChatMessage>,
        summary: ContextSummary?,
        model: ModelConfig,
        settings: AppSettings,
        systemPrompt: String,
        tools: List<ToolSpec>,
        allowDrop: Boolean = false,
        forceSlim: Boolean = false,
    ): ContextPlan {
        val budget = budgetFor(model, settings)
        val rounds = splitRounds(messages)
        val covered = alignedCoveredCount(messages, summary)
        val keep = keepRecentRounds(settings)
        val systemTokens = estimateTextTokens(systemPrompt)
        val toolsTokens = estimateToolsTokens(tools)
        val suffix = summarySystemSuffix(summary, covered)
        val summaryTokens = if (suffix.isBlank()) 0 else estimateTextTokens(suffix)
        val summaryChars = if (suffix.isBlank()) 0 else summary!!.text.length

        fun totalOf(hist: List<ChatMessage>): Int =
            systemTokens + toolsTokens + summaryTokens + estimateHistoryTokens(hist)

        val baseHistory = if (covered > 0) messages.drop(covered) else messages
        val remainingRoundCount = rounds.count { it.endIndex > covered }

        fun statsFor(
            hist: List<ChatMessage>,
            total: Int,
            slim: SlimResult?,
            droppedRounds: Int,
            droppedMessages: Int,
            extraTrimmedTools: Int = 0,
            summaryFailed: Boolean = false,
            blocked: String? = null,
        ): ContextStats = ContextStats(
            contextWindow = budget.contextWindow,
            reservedOutput = budget.reservedOutput,
            safetyMargin = budget.safetyMargin,
            inputBudget = budget.inputBudget,
            softLimit = budget.softLimit,
            hardLimit = budget.hardLimit,
            systemTokens = systemTokens,
            toolsTokens = toolsTokens,
            summaryTokens = summaryTokens,
            historyTokens = estimateHistoryTokens(hist),
            totalTokens = total,
            totalRounds = rounds.size,
            sentRounds = (remainingRoundCount - droppedRounds).coerceAtLeast(0),
            summarizedMessages = covered,
            droppedRounds = droppedRounds,
            droppedMessages = droppedMessages,
            slimmed = slim?.changed == true,
            degradedAttachments = slim?.degradedAttachments ?: 0,
            removedImages = slim?.removedImages ?: 0,
            truncatedToolRuns = (slim?.truncatedTools ?: 0) + extraTrimmedTools,
            summaryFailed = summaryFailed,
            blocked = blocked,
        )

        val baseTotal = totalOf(baseHistory)
        if (baseTotal <= budget.softLimit && !forceSlim) {
            return ContextPlan(
                history = baseHistory,
                systemSuffix = suffix,
                stats = statsFor(baseHistory, baseTotal, null, 0, 0),
                needsSummary = false,
                summarizableUntil = 0,
                droppedMessageIds = emptyList(),
            )
        }

        // 第一层：无损瘦身（只改写请求副本）
        val slim = slimMessages(messages, rounds, covered, keep, IMAGE_KEEP_ROUNDS)
        var hist = slim.messages.drop(covered)
        var total = totalOf(hist)

        val target = summaryTargetCount(messages, rounds, covered, keep)

        if (total > budget.hardLimit) {
            if (!allowDrop && settings.contextAutoCompact && target > covered) {
                return ContextPlan(
                    history = hist,
                    systemSuffix = suffix,
                    stats = statsFor(hist, total, slim, 0, 0),
                    needsSummary = true,
                    summarizableUntil = target,
                    droppedMessageIds = emptyList(),
                )
            }
            // 第三层：整轮丢弃最旧历史（保留至少当前一轮）
            val remaining = rounds.filter { it.endIndex > covered }
            var dropIdx = 0
            var droppedRounds = 0
            val droppedIds = ArrayList<String>()
            while (total > budget.hardLimit && remaining.size - dropIdx > 1) {
                val r = remaining[dropIdx]
                for (j in r.startIndex until r.endIndex) droppedIds.add(messages[j].id)
                droppedRounds++
                dropIdx++
                hist = slim.messages.drop(r.endIndex)
                total = totalOf(hist)
            }
            // 兜底：只剩当前轮仍超限 → 强制截断当前轮工具结果
            var extraTrimmed = 0
            if (total > budget.hardLimit) {
                val (trimmed, trimCount) = forceTrimLastRound(hist, CURRENT_TOOL_CHARS)
                if (trimCount > 0) {
                    hist = trimmed
                    extraTrimmed = trimCount
                    total = totalOf(hist)
                }
            }
            val baseOnly = systemTokens + toolsTokens + summaryTokens
            val blocked = when {
                total <= budget.inputBudget -> null
                baseOnly > budget.inputBudget ->
                    "上下文超限：系统提示词与工具定义约 $baseOnly tokens，已超过当前模型可用输入预算 ${budget.inputBudget} tokens。" +
                        "请精简提示词、关闭部分工具，或切换到上下文窗口更大的模型。"
                else ->
                    "上下文超限：当前消息与工具结果约 $total tokens，已超过当前模型可用输入预算 ${budget.inputBudget} tokens。" +
                        "请缩短当前内容、减少附件，或切换到上下文窗口更大的模型。"
            }
            val summaryFailed = settings.contextAutoCompact && target > covered && allowDrop
            return ContextPlan(
                history = hist,
                systemSuffix = suffix,
                stats = statsFor(
                    hist, total, slim, droppedRounds, droppedIds.size,
                    extraTrimmedTools = extraTrimmed,
                    summaryFailed = summaryFailed,
                    blocked = blocked,
                ),
                needsSummary = false,
                summarizableUntil = target,
                droppedMessageIds = droppedIds,
            )
        }

        return ContextPlan(
            history = hist,
            systemSuffix = suffix,
            stats = statsFor(hist, total, slim, 0, 0),
            needsSummary = false,
            summarizableUntil = target,
            droppedMessageIds = emptyList(),
        )
    }

    // ---------------- 历史原文检索（recall_context） ----------------

    /** 召回单条消息中与查询匹配的最高价值片段（已经是纯文本，不含 base64）。 */
    private data class RecallHit(
        val index: Int,
        val label: String,
        val score: Int,
        val occurrence: Int,
        val snippet: String,
    )

    private fun recallSnippet(text: String, terms: List<String>, maxChars: Int = 240): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        if (flat.isEmpty()) return ""
        val lower = flat.lowercase()
        var at = -1
        var matchedTerm = ""
        for (t in terms) {
            val p = lower.indexOf(t)
            if (p >= 0 && (at < 0 || p < at)) {
                at = p
                matchedTerm = t
            }
        }
        if (at < 0) return ""
        val start = (at - maxChars / 3).coerceAtLeast(0)
        val end = (at + maxChars * 2 / 3).coerceAtMost(flat.length)
        val body = flat.substring(start, end).trim()
        return (if (start > 0) "…" else "") + body + (if (end < flat.length) "…" else "")
    }

    /**
     * 本地历史原文关键词检索（recall_context 工具的实现）：
     * 不把完整旧历史放回请求，只返回命中消息的标识与片段；原文始终保留在本地。
     */
    fun recall(messages: List<ChatMessage>, query: String, limit: Int = 4, maxTotalChars: Int = 4_000): String {
        val q = query.trim()
        val terms = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.distinct().take(8)
        if (terms.isEmpty()) return "query 不能为空"
        val maxHits = limit.coerceIn(1, 10)
        val hits = ArrayList<RecallHit>()
        for ((i, m) in messages.withIndex()) {
            val candidates = ArrayList<Pair<String, String>>()
            if (m.content.isNotBlank()) {
                candidates.add((if (m.role == Role.USER) "用户" else "助手") to m.content)
            }
            if (m.role == Role.ASSISTANT && m.processText.isNotBlank()) {
                candidates.add("助手过程" to m.processText)
            }
            for (r in m.toolRuns) {
                if (r.resultText.isNotBlank()) {
                    candidates.add("工具 ${r.name.ifBlank { "?" }}" to r.resultText)
                }
                r.error?.takeIf { it.isNotBlank() }?.let { candidates.add("工具 ${r.name.ifBlank { "?" }} 错误" to it) }
                r.asset?.title?.takeIf { it.isNotBlank() }?.let { candidates.add("素材" to it) }
            }
            if (candidates.isEmpty()) continue
            var bestLabel = ""
            var bestSnippet = ""
            var bestScore = 0
            var bestOcc = 0
            for ((label, text) in candidates) {
                val lower = text.lowercase()
                var distinct = 0
                var occ = 0
                var firstAt = -1
                for (t in terms) {
                    val p = lower.indexOf(t)
                    if (p >= 0) {
                        distinct++
                        if (firstAt < 0 || p < firstAt) firstAt = p
                        var from = 0
                        while (occ < 40) {
                            val k = lower.indexOf(t, from)
                            if (k < 0) break
                            occ++
                            from = k + t.length
                        }
                    }
                }
                if (distinct == 0) continue
                val score = distinct * 100 + occ
                if (score > bestScore) {
                    bestScore = score
                    bestOcc = occ
                    bestLabel = label
                    bestSnippet = recallSnippet(text, terms)
                }
            }
            if (bestScore > 0) {
                hits.add(RecallHit(i, bestLabel, bestScore, bestOcc, bestSnippet))
            }
        }
        if (hits.isEmpty()) {
            return "没有在本地历史原文中找到包含「$q」的消息（共 ${messages.size} 条）。可尝试更短或不同的关键词。"
        }
        val ordered = hits.sortedWith(compareByDescending<RecallHit> { it.score }.thenByDescending { it.index }).take(maxHits)
        val sb = StringBuilder()
        sb.append("在本地历史原文（共 ${messages.size} 条消息）中命中 ${ordered.size} 条（按相关度与时间排序，仅返回片段）：\n")
        ordered.forEachIndexed { n, h ->
            sb.append("${n + 1}. [第 ${h.index + 1} 条 · ${h.label}] ${h.snippet}\n")
        }
        sb.append("（完整原文仍保存在本地；如需更多细节可更换关键词再次调用 recall_context。）")
        val out = sb.toString()
        return if (out.length > maxTotalChars) out.take(maxTotalChars) + "\n…（结果过长已截断）" else out
    }

    // ---------------- 摘要输入 / 输出 ----------------

    /** 把一批消息渲染为摘要模型的输入文本：不含 base64，截断超长工具结果，控制总长。 */
    fun renderForSummary(batch: List<ChatMessage>, maxChars: Int = SUMMARY_INPUT_MAX_CHARS): String {
        val sb = StringBuilder()
        for (m in batch) {
            if (m.role == Role.USER) {
                val att = if (m.attachments.isNotEmpty()) {
                    " [附件：" + m.attachments.joinToString("、") { a ->
                        val label = attachmentLabel(a)
                        val name = a.name.trim()
                        if (name.isNotEmpty()) "$label($name)" else label
                    } + "]"
                } else ""
                val text = m.content.trim().take(4_000)
                if (text.isNotBlank() || att.isNotBlank()) {
                    sb.append("用户：").append(text).append(att).append('\n')
                }
            } else {
                val text = (m.content.ifBlank { m.processText }).trim()
                if (text.isNotBlank()) sb.append("助手：").append(text.take(4_000)).append('\n')
                for (r in m.toolRuns) {
                    if (r.name.isBlank()) continue
                    val res = r.resultText.replace(Regex("\\s+"), " ").trim()
                    val keep = if (r.name in setOf("draft", "reply", "read_draft", "edit_draft", "add_assets")) 200 else 600
                    sb.append("  [工具 ").append(r.name).append("] ").append(res.take(keep)).append('\n')
                }
            }
        }
        var s = sb.toString().trim()
        if (s.length > maxChars && maxChars > 200) {
            val head = (maxChars * 0.7).toInt()
            val tail = (maxChars * 0.25).toInt()
            s = s.take(head) + "\n…（中段过长，摘要输入已截断）…\n" + s.takeLast(tail)
        }
        return s
    }

    fun buildSummaryPrompt(previousSummary: String?, batchText: String): String = buildString {
        if (!previousSummary.isNullOrBlank()) {
            append("【已有纪要】\n").append(previousSummary.trim()).append("\n\n")
        }
        append("【新增对话】\n").append(batchText.trim()).append("\n\n")
        append("请输出合并后的完整纪要。")
    }

    fun cleanSummaryOutput(raw: String): String {
        var t = raw.trim()
        if (t.startsWith("```")) {
            val lines = t.lines().toMutableList()
            if (lines.isNotEmpty() && lines.first().trim().startsWith("```")) lines.removeAt(0)
            if (lines.isNotEmpty() && lines.last().trim() == "```") lines.removeAt(lines.lastIndex)
            t = lines.joinToString("\n").trim()
        }
        t = t.removePrefix("【会话纪要】").trim()
        return t.take(SUMMARY_MAX_CHARS)
    }
}
