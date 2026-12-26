package com.aichat.terminal

import com.aichat.terminal.context.ContextEngine
import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ContextSummary
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.ToolCall
import com.aichat.terminal.data.ToolRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 上下文引擎纯计算测试：估算、预算、轮次、瘦身、摘要覆盖、硬丢弃、拦截。 */
class ContextEngineTest {

    private fun round(
        i: Int,
        userText: String = "问题$i",
        assistantText: String = "回答$i",
        toolResult: String? = null,
        toolName: String = "websearch",
        attachments: List<Attachment> = emptyList(),
        imagePng: String? = null,
    ): List<ChatMessage> {
        val user = ChatMessage(id = "u$i", role = Role.USER, content = userText, attachments = attachments)
        val calls = if (toolResult != null) listOf(ToolCall(id = "call_$i", name = toolName, arguments = "{\"q\":\"$i\"}")) else emptyList()
        val runs = if (toolResult != null) {
            listOf(
                ToolRun(
                    id = "call_$i",
                    name = toolName,
                    arguments = "{\"q\":\"$i\"}",
                    status = "done",
                    resultText = toolResult,
                    imagePng = imagePng,
                    viewingAssetId = if (imagePng != null) "svg_00${i}_01" else null,
                ),
            )
        } else if (imagePng != null) {
            listOf(
                ToolRun(
                    id = "call_$i",
                    name = "view-assets",
                    status = "done",
                    resultText = "已渲染",
                    imagePng = imagePng,
                    viewingAssetId = "svg_00${i}_01",
                ),
            )
        } else emptyList()
        val assistant = ChatMessage(
            id = "a$i",
            role = Role.ASSISTANT,
            content = assistantText,
            toolCalls = calls,
            toolRuns = runs,
        )
        return listOf(user, assistant)
    }

    private fun longRounds(n: Int, zhLen: Int = 350): List<ChatMessage> {
        val out = ArrayList<ChatMessage>()
        for (i in 1..n) {
            val u = "第${i}轮用户：" + "内容".repeat(zhLen / 2)
            val a = "第${i}轮助手：" + "回答".repeat(zhLen / 2)
            out.addAll(round(i, userText = u, assistantText = a))
        }
        return out
    }

    @Test
    fun estimatesTextAttachmentAndTools() {
        assertEquals(0, ContextEngine.estimateTextTokens(""))
        val zh = ContextEngine.estimateTextTokens("你好世界".repeat(25))
        assertTrue("100 个汉字应约 100+ tokens：$zh", zh in 100..140)
        val en = ContextEngine.estimateTextTokens("hello world ".repeat(100))
        assertTrue("英文按字符系数估算：$en", en in 350..700)
        assertTrue("同长度英文应明显少于中文", ContextEngine.estimateTextTokens("a".repeat(100)) < zh)

        val m = ChatMessage(
            role = Role.USER,
            content = "看图",
            attachments = listOf(Attachment(type = AttachmentType.IMAGE, path = "/x.jpg")),
        )
        assertTrue(ContextEngine.estimateMessageTokens(m) >= ContextEngine.IMAGE_TOKENS)
        val textAtt = ChatMessage(
            role = Role.USER,
            content = "",
            attachments = listOf(Attachment(type = AttachmentType.TEXT, text = "字".repeat(100))),
        )
        assertTrue(ContextEngine.estimateMessageTokens(textAtt) >= 100)
        // reasoning / processText 不发送，不参与估算
        val a = ChatMessage(role = Role.ASSISTANT, content = "短", reasoning = "思".repeat(5000), processText = "过".repeat(5000))
        assertTrue(ContextEngine.estimateMessageTokens(a) < 30)
    }

    @Test
    fun budgetDefaultsAndOverrides() {
        val def = ContextEngine.budgetFor(ModelConfig(id = "m"), AppSettings())
        assertEquals(32_000, def.contextWindow)
        assertEquals(4_096, def.reservedOutput)
        assertEquals(2_560, def.safetyMargin)
        assertEquals(32_000 - 4_096 - 2_560, def.inputBudget)
        assertEquals((def.inputBudget * 0.75f).toInt(), def.softLimit)
        assertEquals((def.inputBudget * 0.90f).toInt(), def.hardLimit)

        val big = ContextEngine.budgetFor(ModelConfig(id = "m", contextWindow = 128_000, maxOutput = 8_192), AppSettings())
        assertEquals(128_000, big.contextWindow)
        assertEquals(8_192, big.reservedOutput)
        assertEquals(10_240, big.safetyMargin)
        assertEquals(128_000 - 8_192 - 10_240, big.inputBudget)

        val custom = ContextEngine.budgetFor(
            ModelConfig(id = "m", contextWindow = 100_000, maxOutput = 2_048),
            AppSettings(contextSoftRatio = 0.6f, contextHardRatio = 0.8f),
        )
        assertEquals(100_000, custom.contextWindow)
        assertEquals(2_048, custom.reservedOutput)
        assertEquals((custom.inputBudget * 0.6f).toInt(), custom.softLimit)
        assertEquals((custom.inputBudget * 0.8f).toInt(), custom.hardLimit)
    }

    @Test
    fun splitRoundsAndCoveredAlignment() {
        val msgs = buildList {
            addAll(round(1, toolResult = "r1"))
            add(ChatMessage(id = "a1_more", role = Role.ASSISTANT, content = "补充"))
            addAll(round(2))
        }
        val rounds = ContextEngine.splitRounds(msgs)
        assertEquals(2, rounds.size)
        assertEquals(0, rounds[0].startIndex)
        assertEquals(3, rounds[0].endIndex)
        assertEquals(3, rounds[1].startIndex)
        assertEquals(5, rounds[1].endIndex)

        // 摘要覆盖到半轮（第 2 条消息）时不对齐 → 视为未覆盖该轮
        val half = ContextSummary(coveredUntilMessageId = "a1", coveredCount = 2, text = "x")
        assertEquals(0, ContextEngine.alignedCoveredCount(msgs, half))
        // 覆盖到轮边界（第 3 条消息）
        val aligned = ContextSummary(coveredUntilMessageId = "a1_more", coveredCount = 3, text = "x")
        assertEquals(3, ContextEngine.alignedCoveredCount(msgs, aligned))
        // id 丢失时回退 coveredCount
        val lost = ContextSummary(coveredUntilMessageId = "gone", coveredCount = 3, text = "x")
        assertEquals(3, ContextEngine.alignedCoveredCount(msgs, lost))
        assertEquals(5, ContextEngine.alignedCoveredCount(msgs, ContextSummary(coveredUntilMessageId = "gone", coveredCount = 5, text = "x")))
    }

    @Test
    fun slimKeepsRecentRoundsAndDegradesOldHistory() {
        val msgs = ArrayList<ChatMessage>()
        for (i in 1..8) {
            msgs.addAll(
                round(
                    i,
                    userText = "第${i}轮",
                    assistantText = "答$i",
                    toolResult = "r".repeat(5_000),
                    toolName = "run_js",
                    attachments = listOf(Attachment(id = "att_img_$i", type = AttachmentType.IMAGE, name = "pic$i.jpg", path = "/p$i.jpg")),
                    imagePng = "BASE64DATA$i",
                ),
            )
        }
        val plan = ContextEngine.plan(
            messages = msgs,
            summary = null,
            model = ModelConfig(id = "m", contextWindow = 500_000),
            settings = AppSettings(),
            systemPrompt = "系统",
            tools = emptyList(),
            forceSlim = true,
        )
        val h = plan.history
        assertEquals("不丢消息，只做瘦身", msgs.size, h.size)
        assertTrue(plan.stats.slimmed)
        assertEquals("8 轮中 6 轮旧于最近 2 轮 → 6 个附件降级", 6, plan.stats.degradedAttachments)
        assertEquals("最近 2 轮（第 7、8 轮）保留图像，其余 6 轮去 PNG", 6, plan.stats.removedImages)
        assertEquals("只有超过最近 6 轮的 2 轮截断工具结果", 2, plan.stats.truncatedToolRuns)

        // 第 1 轮（最旧）：用户附件降级 + 助手 PNG 移除 + 工具结果截断
        val oldUser = h[0]
        assertTrue(oldUser.attachments.isEmpty())
        assertTrue("占位文本：${oldUser.content}", oldUser.content.contains("历史图片 pic1.jpg") && oldUser.content.contains("已省略图像内容"))
        assertTrue(oldUser.content.contains("att_img_1"))
        val old = h[1]
        val oldRun = old.toolRuns.single()
        assertNull(oldRun.imagePng)
        assertTrue(oldRun.resultText.contains("已省略，如需查看可重新调用 view-assets"))
        assertTrue("结果应被截断：${oldRun.resultText.length}", oldRun.resultText.length < 2_400)
        assertTrue(oldRun.resultText.contains("已省略"))

        // 第 5 轮（age=3）：在最近 6 轮内但超过最近 2 轮 → 只降级附件/图像，不截断工具结果
        val midUser = h[8]
        val mid = h[9]
        assertTrue(midUser.attachments.isEmpty())
        assertTrue(midUser.content.contains("历史图片 pic5.jpg"))
        assertNull(mid.toolRuns.single().imagePng)
        assertTrue(
            "只去图像并追加占位，不截断工具结果",
            mid.toolRuns.single().resultText.startsWith("r".repeat(5_000)),
        )

        // 第 7 轮（age=1）：完整保留
        val recentUser = h[12]
        val recent = h[13]
        assertEquals(1, recentUser.attachments.size)
        assertEquals("BASE64DATA7", recent.toolRuns.single().imagePng)
        assertEquals(5_000, recent.toolRuns.single().resultText.length)
        assertEquals("第8轮", h[14].content)
        assertTrue(h[14].attachments.isNotEmpty())
    }

    @Test
    fun planRequestsSummaryAtHardLimitThenUsesSummary() {
        val msgs = longRounds(10)
        val model = ModelConfig(id = "m", contextWindow = 9_000, maxOutput = 1_024)
        val settings = AppSettings(contextAutoCompact = true, contextKeepRecentRounds = 6)

        val first = ContextEngine.plan(msgs, null, model, settings, "系统", emptyList())
        assertTrue("应触发摘要", first.needsSummary)
        assertFalse(first.stats.slimmed)
        assertEquals("保留最近 6 轮 → 可摘要前 8 条消息", 8, first.summarizableUntil)

        val summary = ContextSummary(
            coveredUntilMessageId = msgs[7].id,
            coveredCount = 8,
            text = "## 主题\n- 关键结论 KEY_FACT_42",
            tokens = 30,
        )
        val second = ContextEngine.plan(msgs, summary, model, settings, "系统", emptyList())
        assertFalse(second.needsSummary)
        assertFalse("摘要后应回到阈值内", second.needsSummary)
        assertEquals("覆盖的消息不再发送", 20 - 8, second.history.size)
        assertEquals(msgs[8].id, second.history.first().id)
        assertTrue(second.systemSuffix.contains("KEY_FACT_42"))
        assertTrue(second.systemSuffix.contains("此前对话纪要"))
        assertEquals(6, second.stats.sentRounds)
        assertEquals(8, second.stats.summarizedMessages)
        assertTrue(second.stats.summaryTokens > 0)
        assertTrue("摘要后 token 应明显下降", second.stats.totalTokens < first.stats.totalTokens)
        assertNull(second.stats.blocked)
    }

    @Test
    fun planDropsOldestRoundsWhenOverHardWithoutSummary() {
        val msgs = longRounds(10)
        val model = ModelConfig(id = "m", contextWindow = 9_000, maxOutput = 1_024)
        val settings = AppSettings(contextAutoCompact = false, contextKeepRecentRounds = 6)

        val plan = ContextEngine.plan(msgs, null, model, settings, "系统", emptyList())
        assertFalse(plan.needsSummary)
        assertTrue("应整轮丢弃", plan.stats.droppedRounds > 0)
        assertTrue(plan.stats.droppedMessages > 0)
        assertEquals(plan.stats.droppedMessages, plan.droppedMessageIds.size)
        assertTrue("丢弃后应回到硬阈值内：${plan.stats.totalTokens}/${plan.stats.hardLimit}", plan.stats.totalTokens <= plan.stats.hardLimit)
        assertEquals("当前轮（最后一条）必须保留", msgs.last().id, plan.history.last().id)
        assertEquals(Role.USER, plan.history.first().role)
        assertFalse(plan.history.any { it.id == "u1" })
        assertTrue("不得拆开轮次：从 user 消息开始", plan.history.first().id.startsWith("u"))

        // allowDrop=true 会跳过摘要直接裁剪（用于摘要失败降级）
        val dropped = ContextEngine.plan(msgs, null, model, settings.copy(contextAutoCompact = true), "系统", emptyList(), allowDrop = true)
        assertFalse(dropped.needsSummary)
        assertTrue(dropped.stats.summaryFailed)
        assertTrue(dropped.stats.droppedRounds > 0)
    }

    @Test
    fun planBlocksWhenSystemAndToolsExceedWindow() {
        val msgs = round(1)
        val model = ModelConfig(id = "m", contextWindow = 4_000)
        val plan = ContextEngine.plan(
            messages = msgs,
            summary = null,
            model = model,
            settings = AppSettings(),
            systemPrompt = "指令".repeat(1_500),
            tools = emptyList(),
        )
        val blocked = plan.stats.blocked
        assertNotNull("系统提示词超预算应拦截", blocked)
        assertTrue(blocked!!.contains("上下文超限"))
        assertTrue(blocked.contains("系统提示词与工具定义"))
    }

    @Test
    fun forceTrimLastRoundAndTruncateMiddle() {
        val msgs = round(1, toolResult = "x".repeat(10_000))
        val (trimmed, count) = ContextEngine.forceTrimLastRound(msgs, 1_000)
        assertEquals(1, count)
        val t = trimmed[1].toolRuns.single().resultText
        assertTrue("头尾应保留 + 省略标记：${t.length}", t.length in 900..1_100 && t.contains("已省略"))
        assertTrue(t.startsWith("xxxx"))
        assertTrue(t.endsWith("xxxx"))

        val short = "abc"
        assertEquals(short, ContextEngine.truncateMiddle(short, 100))
        val big = ContextEngine.truncateMiddle("a".repeat(100) + "b".repeat(4_000), 1_000)
        assertTrue(big.contains("已省略"))
        assertTrue(big.length < 1_100)
    }

    @Test
    fun summaryPromptRenderAndClean() {
        val batch = buildList {
            addAll(round(1, userText = "早期问题", assistantText = "早期回答"))
            add(
                ChatMessage(
                    role = Role.ASSISTANT,
                    content = "",
                    toolRuns = listOf(ToolRun(name = "websearch", resultText = "网页".repeat(500))),
                ),
            )
        }
        val rendered = ContextEngine.renderForSummary(batch)
        assertTrue(rendered.contains("用户：早期问题"))
        assertTrue(rendered.contains("助手：早期回答"))
        assertTrue(rendered.contains("[工具 websearch]"))
        val prompt = ContextEngine.buildSummaryPrompt("旧纪要内容", rendered)
        assertTrue(prompt.contains("已有纪要") && prompt.contains("旧纪要内容") && prompt.contains("新增对话"))

        assertEquals("## 主题\n- 要点", ContextEngine.cleanSummaryOutput("```markdown\n## 主题\n- 要点\n```"))
        assertEquals("纪要正文", ContextEngine.cleanSummaryOutput("【会话纪要】\n纪要正文"))
        assertTrue(ContextEngine.cleanSummaryOutput("字".repeat(9000)).length <= ContextEngine.SUMMARY_MAX_CHARS)
    }

    @Test
    fun summaryTargetRespectsKeepAndDefaults() {
        val msgs = longRounds(8)
        val rounds = ContextEngine.splitRounds(msgs)
        assertEquals("8 轮保留 2 轮 → 前 12 条", 12, ContextEngine.summaryTargetCount(msgs, rounds, 0, 2))
        assertEquals("8 轮 ≤ 保留 8 轮时无可摘要", 0, ContextEngine.summaryTargetCount(msgs, rounds, 0, 8))
        assertEquals("已全部覆盖时返回 0", 0, ContextEngine.summaryTargetCount(msgs, rounds, 12, 2))
        assertTrue(AppSettings().contextAutoCompact)
        assertEquals(6, AppSettings().contextKeepRecentRounds)
        assertEquals(0.75f, AppSettings().contextSoftRatio)
        assertEquals(0.90f, AppSettings().contextHardRatio)
        assertTrue(AppSettings().contextSummaryModel.isEmpty())
    }

    @Test
    fun recallSearchesLocalHistoryAndReturnsBoundedSnippets() {
        val msgs = listOf(
            ChatMessage(id = "u1", role = Role.USER, content = "请帮我记住密码是 KEY_FACT_42，以后要用"),
            ChatMessage(
                id = "a1",
                role = Role.ASSISTANT,
                content = "好的，已记住。",
                processText = "过程记录：用户提到 KEY_FACT_42，需要在后续回答引用",
                toolRuns = listOf(
                    com.aichat.terminal.data.ToolRun(
                        name = "websearch",
                        resultText = "搜索结果：another_key_fact_42 appears here",
                    ),
                ),
            ),
            ChatMessage(id = "u2", role = Role.USER, content = "今天天气怎么样"),
            ChatMessage(id = "u3", role = Role.USER, content = "再问一个无关问题"),
        )
        val out = ContextEngine.recall(msgs, "key_fact_42", limit = 3)
        assertTrue(out, out.contains("第 1 条 · 用户"))
        // 同一消息只返回最佳片段（这里过程文字与工具结果都命中，取先匹配到的过程文字），命中 2 条消息
        assertTrue(out, out.contains("第 2 条 · 助手过程"))
        assertTrue(out, out.contains("命中 2 条"))
        assertFalse("不相关消息不应返回", out.contains("今天天气"))

        // 仅工具结果命中的消息也能被检索到
        val toolOnly = listOf(
            ChatMessage(
                id = "t1",
                role = Role.ASSISTANT,
                content = "已完成搜索",
                toolRuns = listOf(com.aichat.terminal.data.ToolRun(name = "websearch", resultText = "结果包含 UNIQUE_TOKEN_777")),
            ),
        )
        val toolOut = ContextEngine.recall(toolOnly, "unique_token_777")
        assertTrue(toolOut, toolOut.contains("工具 websearch") && toolOut.contains("UNIQUE_TOKEN_777"))

        // limit 生效
        val limited = ContextEngine.recall(msgs, "key_fact_42", limit = 1)
        assertTrue(limited, limited.contains("命中 1 条"))

        // 多个关键词提高排序权重，且只返回片段而非完整原文
        val long = "前缀".repeat(40) + " TARGET_ALPHA 中间 " + "TARGET_BETA " + "后缀".repeat(200)
        val longMsgs = listOf(ChatMessage(id = "l1", role = Role.ASSISTANT, content = long))
        val multi = ContextEngine.recall(longMsgs, "TARGET_ALPHA TARGET_BETA", limit = 2)
        assertTrue(multi, multi.contains("TARGET_ALPHA") && multi.contains("TARGET_BETA"))
        assertTrue("片段应带省略号", multi.contains("…"))
        assertTrue("不应返回完整原文", multi.length < long.length)

        // 无结果提示
        val none = ContextEngine.recall(msgs, "不存在的内容")
        assertTrue(none, none.contains("没有在本地历史原文中找到"))
        assertTrue(ContextEngine.recall(msgs, "  ").contains("query 不能为空"))
    }
}
