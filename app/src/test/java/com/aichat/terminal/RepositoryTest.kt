package com.aichat.terminal

import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ChatSession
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
}
