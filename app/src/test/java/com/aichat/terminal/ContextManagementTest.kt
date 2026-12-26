package com.aichat.terminal

import android.app.Application
import android.content.Context
import android.os.Looper
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ChatSession
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.Repository
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.SearchMode
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 上下文管理端到端：
 * - 手动压缩：把更早轮次压缩为摘要并写回会话（原文保留），后续请求用摘要替代旧消息，摘要可编辑/清空；
 * - 自动压缩：估算超过硬阈值时自动调用摘要模型，摘要后请求回到阈值内；
 * - 关闭自动压缩：不调用摘要模型，直接整轮裁剪最旧对话并记录 dropped 消息。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ContextManagementTest {
    private lateinit var app: Application
    private lateinit var vm: AppViewModel
    private val servers = ArrayList<HttpServer>()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        File(app.filesDir, "data").deleteRecursively()
        File(app.filesDir, "attachments").deleteRecursively()
        File(app.filesDir, "plugins").deleteRecursively()
        File(app.filesDir, "plugin-files").deleteRecursively()
        app.getSharedPreferences("secrets", Context.MODE_PRIVATE).edit().clear().commit()
        vm = AppViewModel(app)
        waitUntil(15_000) { vm.state.value.ready }
        vm.updateSettings { it.copy(aiGenerateTitle = false, contextKeepRecentRounds = 2) }
    }

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.stop(0) } }
        servers.clear()
    }

    private fun pump() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    private fun waitUntil(timeoutMs: Long = 12_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            pump()
            if (cond()) return
            Thread.sleep(15)
        }
        pump()
        assertTrue("等待条件超时", cond())
    }

    private fun textSse(text: String): String = listOf(
        "data: " + """{"choices":[{"delta":{"content":${JsonPrimitive(text)}}}]}""",
        "data: " + """{"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}""",
        "data: " + """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
        "data: [DONE]",
    ).joinToString("\n\n") + "\n\n"

    private fun startServer(bodies: MutableList<String>, handler: (body: String, index: Int) -> String): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            bodies.add(body)
            val bytes = handler(body, bodies.size).toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { out ->
                out.write(bytes)
                out.flush()
            }
        }
        server.start()
        servers.add(server)
        return server
    }

    private fun configure(port: Int, model: ModelConfig = ModelConfig(id = "m", name = "M")) {
        vm.saveProvider(
            ProviderConfig(
                id = "p-test",
                name = "Test",
                protocol = ApiProtocol.OPENAI_CHAT,
                baseUrl = "http://127.0.0.1:$port/v1",
                models = listOf(model),
            ),
            "sk-test",
        )
        vm.selectModel("p-test", "m")
        assertNotNull(vm.currentSelection())
    }

    private fun isSummaryRequest(body: String): Boolean = systemMessage(body).contains("对话上下文压缩器")

    private fun systemMessage(body: String): String =
        json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray
            .map { it.jsonObject }
            .firstOrNull { it["role"]?.jsonPrimitive?.contentOrNull == "system" }
            ?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun historyMessages(body: String): List<String> =
        json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray
            .map { it.jsonObject }
            .filter { it["role"]?.jsonPrimitive?.contentOrNull != "system" }
            .map { it["content"]?.jsonPrimitive?.contentOrNull.orEmpty() }

    private fun plainSession(id: String, rounds: List<Pair<String, String>>): ChatSession {
        val msgs = ArrayList<ChatMessage>()
        rounds.forEachIndexed { i, (u, a) ->
            msgs.add(ChatMessage(id = "${id}_u$i", role = Role.USER, content = u))
            msgs.add(ChatMessage(id = "${id}_a$i", role = Role.ASSISTANT, content = a))
        }
        return ChatSession(
            id = id,
            title = "上下文测试",
            messages = msgs,
            searchMode = SearchMode.OFF,
            toolDrawSvg = false,
            toolDrawChart = false,
            toolDrawFlow = false,
            toolViewAssets = false,
            toolRunJs = false,
            toolAskUser = false,
            requireDraftMode = false,
        )
    }

    @Test
    fun manualCompactReplacesOldRoundsWithSummaryAndKeepsOriginal() {
        val bodies = CopyOnWriteArrayList<String>()
        val server = startServer(bodies) { body, _ ->
            if (isSummaryRequest(body)) textSse("## 主题\n- 压缩纪要 KEY_FACT_42") else textSse("普通回答")
        }
        configure(server.address.port)

        val repo = Repository(app)
        val session = plainSession(
            "s-manual",
            (1..8).map { i -> "旧问题 $i" to "旧回答 $i" },
        )
        repo.saveSession(session)
        vm.openSession(session.id)
        waitUntil { vm.state.value.session?.id == session.id && vm.state.value.session?.messages?.size == 16 }
        vm.updateSettings { it.copy(contextKeepRecentRounds = 2, contextAutoCompact = true) }

        vm.compactContext()
        waitUntil(20_000) {
            vm.state.value.session?.contextSummary != null && !vm.state.value.contextCompacting
        }
        val summary = vm.state.value.session!!.contextSummary!!
        assertTrue("摘要应包含模型输出：${summary.text}", summary.text.contains("KEY_FACT_42"))
        assertEquals("保留最近 2 轮 → 覆盖前 6 轮 12 条消息", 12, summary.coveredCount)
        assertEquals("m", summary.model)
        assertEquals("原文不得删除", 16, vm.state.value.session!!.messages.size)
        assertTrue("摘要应落盘", repo.loadSession(session.id)?.contextSummary?.text?.contains("KEY_FACT_42") == true)
        assertTrue("摘要请求应带压缩器系统提示", isSummaryRequest(bodies.first()))

        // 发送新消息：旧轮次不再发送，摘要进入 system，最近 2 轮保留
        assertTrue(vm.send("新问题", emptyList()))
        waitUntil {
            vm.state.value.streamingSessionId == null &&
                vm.state.value.session?.messages?.lastOrNull()?.content == "普通回答"
        }
        val chatBody = bodies.last()
        assertFalse("聊天请求不是摘要请求", isSummaryRequest(chatBody))
        val sys = systemMessage(chatBody)
        assertTrue("摘要应注入 system：$sys", sys.contains("KEY_FACT_42") && sys.contains("此前对话纪要"))
        val hist = historyMessages(chatBody)
        val all = hist.joinToString("\n")
        for (i in 1..6) {
            assertFalse("已摘要的第 $i 轮不应再发送", all.contains("旧问题 $i"))
        }
        assertTrue("最近第 7 轮应保留", all.contains("旧问题 7"))
        assertTrue("最近第 8 轮应保留", all.contains("旧问题 8"))
        assertTrue("当前问题应保留", all.contains("新问题"))

        // 编辑摘要
        vm.updateContextSummary("改写后的摘要 EDIT")
        waitUntil { repo.loadSession(session.id)?.contextSummary?.text == "改写后的摘要 EDIT" }
        assertEquals("改写后的摘要 EDIT", vm.state.value.session?.contextSummary?.text)
        assertEquals("编辑不应改变覆盖范围", 12, vm.state.value.session?.contextSummary?.coveredCount)

        // 清空摘要：后续请求重新发送完整历史
        vm.updateContextSummary("   ")
        waitUntil { repo.loadSession(session.id)?.contextSummary == null }
        assertNull(vm.state.value.session?.contextSummary)

        assertTrue(vm.send("再问一次", emptyList()))
        waitUntil {
            vm.state.value.streamingSessionId == null &&
                vm.state.value.session?.messages?.lastOrNull()?.content == "普通回答"
        }
        val full = historyMessages(bodies.last()).joinToString("\n")
        assertTrue("清空摘要后应恢复完整历史", full.contains("旧问题 1") && full.contains("旧问题 8"))
        assertFalse(systemMessage(bodies.last()).contains("KEY_FACT_42"))
    }

    @Test
    fun autoCompactSummarizesWhenOverHardLimit() {
        val bodies = CopyOnWriteArrayList<String>()
        val server = startServer(bodies) { body, _ ->
            if (isSummaryRequest(body)) textSse("## 主题\n- 自动纪要 AUTO_SUMMARY") else textSse("回答完毕")
        }
        configure(server.address.port, ModelConfig(id = "m", name = "M", contextWindow = 8_000, maxOutput = 1_024))

        val longRounds = (1..8).map { i ->
            ("第${i}轮用户：" + "内容".repeat(175)) to ("第${i}轮助手：" + "回答".repeat(175))
        }
        val repo = Repository(app)
        val session = plainSession("s-auto", longRounds)
        repo.saveSession(session)
        vm.openSession(session.id)
        waitUntil { vm.state.value.session?.id == session.id && vm.state.value.session?.messages?.size == 16 }
        vm.updateSettings { it.copy(contextKeepRecentRounds = 2, contextAutoCompact = true) }

        assertTrue(vm.send("新问题", emptyList()))
        waitUntil(20_000) {
            vm.state.value.streamingSessionId == null &&
                vm.state.value.session?.messages?.lastOrNull()?.content == "回答完毕" &&
                vm.state.value.session?.contextMeta?.lastInputTokens == 10
        }
        assertEquals("1 次摘要请求 + 1 次聊天请求", 2, bodies.size)
        assertTrue("应先调用摘要模型", isSummaryRequest(bodies[0]))
        val chatBody = bodies[1]
        assertFalse(isSummaryRequest(chatBody))
        val sys = systemMessage(chatBody)
        assertTrue("自动摘要应注入 system：$sys", sys.contains("AUTO_SUMMARY") && sys.contains("此前对话纪要"))
        val all = historyMessages(chatBody).joinToString("\n")
        assertFalse("被摘要的旧轮次不应发送", all.contains("第1轮用户"))
        assertFalse("保留 2 轮 = 上一轮 + 当前轮，第 7 轮应被摘要", all.contains("第7轮用户"))
        assertTrue("保留最近一轮原文", all.contains("第8轮用户"))
        assertTrue("当前问题应发送", all.contains("新问题"))

        val cur = vm.state.value.session!!
        assertNotNull(cur.contextSummary)
        assertEquals("9 轮保留 2 轮 → 覆盖前 7 轮 14 条消息", 14, cur.contextSummary!!.coveredCount)
        assertTrue("摘要次数应记录", cur.contextMeta.compactedRounds >= 1)
        assertEquals("生成不应报错：${cur.messages.lastOrNull()?.error}", null, cur.messages.lastOrNull()?.error)
        assertEquals("真实输入 token 应写回；last usage=${cur.messages.lastOrNull()?.usage}", 10, cur.contextMeta.lastInputTokens)
        assertTrue("估算 token 应写回", cur.contextMeta.lastEstimateTokens > 0)
        assertTrue("未发生硬丢弃", cur.contextMeta.droppedMessageIds.isEmpty())
        // 磁盘落盘可能稍晚于内存 state，等待写回完成
        waitUntil(10_000) { repo.loadSession(session.id)?.contextMeta?.lastInputTokens == 10 }
        val disk = repo.loadSession(session.id)!!
        assertTrue(disk.contextSummary?.text?.contains("AUTO_SUMMARY") == true)
        assertEquals(10, disk.contextMeta.lastInputTokens)
    }

    @Test
    fun autoCompactOffDropsOldestRoundsWithoutSummaryCall() {
        val bodies = CopyOnWriteArrayList<String>()
        val server = startServer(bodies) { _, _ -> textSse("直接回答") }
        configure(server.address.port, ModelConfig(id = "m", name = "M", contextWindow = 8_000, maxOutput = 1_024))

        val longRounds = (1..8).map { i ->
            ("第${i}轮用户：" + "内容".repeat(175)) to ("第${i}轮助手：" + "回答".repeat(175))
        }
        val repo = Repository(app)
        val session = plainSession("s-off", longRounds)
        repo.saveSession(session)
        vm.openSession(session.id)
        waitUntil { vm.state.value.session?.id == session.id && vm.state.value.session?.messages?.size == 16 }
        vm.updateSettings { it.copy(contextKeepRecentRounds = 2, contextAutoCompact = false) }

        assertTrue(vm.send("新问题", emptyList()))
        waitUntil(20_000) {
            vm.state.value.streamingSessionId == null &&
                vm.state.value.session?.messages?.lastOrNull()?.content == "直接回答"
        }
        assertEquals("关闭自动压缩时不应调用摘要模型", 1, bodies.size)
        assertFalse(isSummaryRequest(bodies[0]))
        val all = historyMessages(bodies[0]).joinToString("\n")
        assertFalse("超限时应裁剪最旧轮次", all.contains("第1轮用户"))
        assertTrue("保留较新轮次", all.contains("第8轮用户"))
        assertTrue("当前问题必须保留", all.contains("新问题"))

        val cur = vm.state.value.session!!
        assertNull("不应生成摘要", cur.contextSummary)
        assertTrue("应记录被丢弃的消息 id", cur.contextMeta.droppedMessageIds.isNotEmpty())
        assertTrue("估算 token 应写回", cur.contextMeta.lastEstimateTokens > 0)
        assertEquals(10, cur.contextMeta.lastInputTokens)
    }
}
