package com.aichat.terminal

import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ChatSession
import com.aichat.terminal.data.ContextMeta
import com.aichat.terminal.data.ContextSummary
import com.aichat.terminal.data.Repository
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.Usage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RepositoryTest {
    @Test
    fun exportImportRoundTripWithAttachments() {
        val ctx = RuntimeEnvironment.getApplication()
        val repo = Repository(ctx)
        repo.deleteAllSessions()
        val img = File(repo.attachmentsDir, "img_test_${System.nanoTime()}.jpg")
        img.writeBytes(byteArrayOf(1, 2, 3, 4))
        val session = ChatSession(
            title = "导出测试",
            systemPrompt = "你是助手",
            requireDraftMode = false,
            contextSummary = ContextSummary(
                coveredUntilMessageId = "m-0",
                coveredCount = 4,
                text = "更早对话的纪要",
                tokens = 12,
                model = "m",
                updatedAt = 12345L,
            ),
            contextMeta = ContextMeta(
                lastEstimateTokens = 321,
                lastInputTokens = 300,
                compactedRounds = 2,
                droppedMessageIds = listOf("old-1", "old-2"),
            ),
            messages = listOf(
                ChatMessage(
                    role = Role.USER,
                    content = "看看这张图",
                    attachments = listOf(
                        Attachment(type = AttachmentType.IMAGE, name = "a.jpg", mime = "image/jpeg", path = img.absolutePath),
                        Attachment(type = AttachmentType.TEXT, name = "note.txt", text = "文本内容"),
                    ),
                ),
                ChatMessage(
                    role = Role.ASSISTANT,
                    content = "好的",
                    reasoning = "先分析",
                    error = "示例失败原因",
                    usage = Usage(inputTokens = 10, outputTokens = 5, totalTokens = 15),
                ),
            ),
        )
        repo.saveSession(session)
        val exported = repo.exportSessions(repo.listSessions())
        assertTrue(exported.contains("ai-chat-terminal/export"))

        // 删除原会话与附件，模拟“导入到另一台设备”
        repo.deleteSession(session.id)
        img.delete()
        val imported = repo.importSessions(exported)
        assertEquals(1, imported.size)
        val s = imported[0]
        assertEquals("导出测试", s.title)
        assertEquals("你是助手", s.systemPrompt)
        assertEquals("导出应保留 draft 模式开关", false, s.requireDraftMode)
        assertEquals("导出/导入应保留上下文摘要", "更早对话的纪要", s.contextSummary?.text)
        assertEquals(4, s.contextSummary?.coveredCount)
        assertEquals("m-0", s.contextSummary?.coveredUntilMessageId)
        assertEquals("导出/导入应保留上下文诊断", 321, s.contextMeta.lastEstimateTokens)
        assertEquals(300, s.contextMeta.lastInputTokens)
        assertEquals(2, s.contextMeta.compactedRounds)
        assertEquals(listOf("old-1", "old-2"), s.contextMeta.droppedMessageIds)
        assertTrue("导出格式版本应升为 2", exported.contains("\"version\":2"))
        assertEquals(2, s.messages.size)
        val att0 = s.messages[0].attachments[0]
        assertTrue(File(att0.path).exists())
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), File(att0.path).readBytes())
        assertEquals("文本内容", s.messages[0].attachments[1].text)
        val loaded = repo.loadSession(s.id)!!
        assertEquals("先分析", loaded.messages[1].reasoning)
        assertEquals("导出/导入应保留 error 字段", "示例失败原因", loaded.messages[1].error)
        assertEquals(15, loaded.messages[1].usage!!.totalTokens)

        // 重复导入冲突时分配新 ID
        val again = repo.importSessions(exported)
        assertEquals(1, again.size)
        assertNotEquals(s.id, again[0].id)
        assertEquals(2, repo.listSessions().size)

        // 导入单个会话对象（非 bundle）也支持
        repo.deleteAllSessions()
        val single = """{"id":"single-1","title":"单会话","createdAt":1,"updatedAt":2,"messages":[{"id":"m1","role":"USER","content":"hi"}]}"""
        val singleImported = repo.importSessions(single)
        assertEquals("单会话", singleImported[0].title)
        assertEquals(1, singleImported[0].messages.size)

        // 非法输入抛异常
        var threw = false
        try {
            repo.importSessions("{\"foo\":1}")
        } catch (e: Exception) {
            threw = true
        }
        assertTrue(threw)
        repo.deleteAllSessions()
    }

    @Test
    fun configAndSessionMeta() {
        val ctx = RuntimeEnvironment.getApplication()
        val repo = Repository(ctx)
        repo.deleteAllSessions()
        val s = ChatSession(
            title = "T",
            messages = listOf(
                ChatMessage(role = Role.USER, content = "hello\nworld"),
                ChatMessage(role = Role.ASSISTANT, content = "", reasoning = "thinking", usage = Usage(1, 2, 3)),
            ),
        )
        repo.saveSession(s)
        val metas = repo.sessionMetas()
        assertTrue(metas.isNotEmpty())
        val meta = metas.first { it.id == s.id }
        assertEquals(2, meta.messageCount)
        assertEquals(3, meta.tokens)
        repo.deleteSession(s.id)
        assertTrue(repo.sessionMetas().none { it.id == s.id })

        // 0 条消息的空会话不应出现在会话列表（历史遗留的空对话一并过滤）
        val empty = ChatSession(title = "新对话")
        repo.saveSession(empty)
        assertTrue(repo.sessionMetas().none { it.id == empty.id })
        repo.deleteSession(empty.id)

        // 会话列表预览：剥离 Markdown / 公式 / 图片链接等格式控制符
        val md = ChatSession(
            title = "Markdown 预览",
            messages = listOf(
                ChatMessage(
                    role = Role.ASSISTANT,
                    content = "## 极小值点\n![极小值点标注](asset://svg_022_01) **加粗** 与 [链接](https://a.b)\n`code` \$x^2\$\n- 列表",
                ),
            ),
        )
        repo.saveSession(md)
        val preview = repo.sessionMetas().first { it.id == md.id }.preview
        assertEquals("极小值点 极小值点标注 加粗 与 链接 code x^2 列表", preview)
        repo.deleteSession(md.id)
    }

    @Test
    fun searchSessionsFindsTitleAndMessageContent() {
        val ctx = RuntimeEnvironment.getApplication()
        val repo = Repository(ctx)
        repo.deleteAllSessions()
        val s1 = ChatSession(
            title = "数学题讲解",
            updatedAt = 1000L,
            messages = listOf(
                ChatMessage(role = Role.USER, content = "如何求三角形的面积？"),
                ChatMessage(
                    role = Role.ASSISTANT,
                    content = "先找底和高",
                    processText = "过程里提到海伦公式",
                    toolRuns = listOf(com.aichat.terminal.data.ToolRun(name = "draw-svg", resultText = "已生成 SVG", asset = com.aichat.terminal.data.ToolAsset(id = "svg_1", title = "三角形示意图"))),
                ),
            ),
        )
        val s2 = ChatSession(
            title = "Plan weekend",
            updatedAt = 2000L,
            messages = listOf(
                ChatMessage(role = Role.USER, content = "What is the KEY_FACT for this plan?"),
                ChatMessage(role = Role.ASSISTANT, content = "Let's go hiking"),
            ),
        )
        repo.saveSession(s1)
        repo.saveSession(s2)

        // 内容命中（中文、大小写不敏感）
        val r1 = repo.searchSessions("三角形")
        assertEquals(1, r1.size)
        assertEquals(s1.id, r1[0].id)
        assertEquals("用户消息与工具素材标题各命中一次", 2, r1[0].matchCount)
        assertTrue("片段应包含关键词：${r1[0].snippet}", r1[0].snippet.contains("三角形"))

        // 标题命中
        val byTitle = repo.searchSessions("数学")
        assertEquals(1, byTitle.size)
        assertTrue(byTitle[0].titleMatched)

        // 英文关键词大小写不敏感
        val r2 = repo.searchSessions("key_fact")
        assertEquals(1, r2.size)
        assertEquals(s2.id, r2[0].id)
        assertTrue(r2[0].snippet.contains("KEY_FACT"))

        // 助手过程文字与工具素材标题也可命中
        assertEquals(s1.id, repo.searchSessions("海伦公式").single().id)
        assertEquals(s1.id, repo.searchSessions("三角形示意图").single().id)

        // 无结果 / 空查询
        assertTrue(repo.searchSessions("不存在的词").isEmpty())
        assertTrue(repo.searchSessions("   ").isEmpty())

        // 结果按最近更新排序
        val s3 = ChatSession(
            title = "补充",
            updatedAt = 3000L,
            messages = listOf(ChatMessage(role = Role.USER, content = "海伦公式也可以用")),
        )
        repo.saveSession(s3)
        val both = repo.searchSessions("海伦公式")
        assertEquals(listOf(s3.id, s1.id), both.map { it.id })
        repo.deleteAllSessions()
    }
}
