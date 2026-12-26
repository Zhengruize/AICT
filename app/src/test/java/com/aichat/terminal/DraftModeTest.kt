package com.aichat.terminal

import android.app.Application
import android.content.Context
import android.os.Looper
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ChatSession
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.Repository
import com.aichat.terminal.data.Role
import com.aichat.terminal.tools.Tooling
import com.aichat.terminal.tools.plugin.PluginDialogAnswer
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
 * draft 模式开关与兜底：
 * - 未勾选时普通文字直接作为答复，不下发 draft 工作流；
 * - 勾选时未调 reply 会带提示重试（默认 3 次，可调），耗尽后降级为正式答复；
 * - 重试后调用 draft → reply 可正常发布；等待 ask_user 的时间不计入工作过程用时。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DraftModeTest {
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
        vm.updateSettings { it.copy(aiGenerateTitle = false) }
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

    private fun toolSse(id: String, name: String, args: String): String = listOf(
        "data: " + """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":${JsonPrimitive(id)},"type":"function","function":{"name":${JsonPrimitive(name)},"arguments":${JsonPrimitive(args)}}}]}}]}""",
        "data: " + """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
        "data: [DONE]",
    ).joinToString("\n\n") + "\n\n"

    private fun startServer(
        bodies: MutableList<String>,
        handler: (body: String, index: Int) -> String,
    ): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            bodies.add(body)
            val sse = handler(body, bodies.size)
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { out ->
                out.write(sse.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        }
        server.start()
        servers.add(server)
        return server
    }

    private fun configure(port: Int) {
        vm.saveProvider(
            ProviderConfig(
                id = "p-test",
                name = "Test",
                protocol = ApiProtocol.OPENAI_CHAT,
                baseUrl = "http://127.0.0.1:$port/v1",
                models = listOf(ModelConfig(id = "m", name = "M")),
            ),
            "sk-test",
        )
        vm.selectModel("p-test", "m")
        assertNotNull(vm.currentSelection())
    }

    private fun messages(): List<ChatMessage> = vm.state.value.session?.messages.orEmpty()

    private fun lastAssistant(): ChatMessage? = messages().lastOrNull { it.role == Role.ASSISTANT }

    private fun waitIdleWithContent(content: String) {
        waitUntil {
            vm.state.value.streamingSessionId == null && lastAssistant()?.content == content
        }
    }

    private fun systemContent(body: String): String =
        json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray
            .map { it.jsonObject }
            .first { it["role"]!!.jsonPrimitive.content == "system" }["content"]!!.jsonPrimitive.content

    private fun toolNames(body: String): List<String> =
        json.parseToJsonElement(body).jsonObject["tools"]?.jsonArray.orEmpty()
            .map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }

    @Test
    fun nonDraftModeAcceptsPlainTextAndOmitsWorkflow() {
        val bodies = CopyOnWriteArrayList<String>()
        val server = startServer(bodies) { _, _ -> textSse("普通回答") }
        configure(server.address.port)

        vm.newSession()
        val sid = vm.state.value.session!!.id
        vm.updateCurrentSession { it.copy(requireDraftMode = false) }
        waitUntil { vm.state.value.session?.requireDraftMode == false }

        assertTrue(vm.send("你好", emptyList()))
        waitIdleWithContent("普通回答")

        val msg = lastAssistant()!!
        assertEquals("普通回答", msg.content)
        assertTrue("普通模式不应写入 processText", msg.processText.isBlank())
        assertNull("普通模式不应产生 draft 工作流错误", msg.error)

        val body = bodies[0]
        val sys = systemContent(body)
        assertTrue("应有工具使用说明", sys.contains("工具使用说明"))
        assertFalse("未勾选 draft 模式时不应注入强引导", sys.contains("draft 模式强制要求"))
        assertFalse("未勾选 draft 模式时不应有答复工作流", sys.contains("答复工作流"))
        val names = toolNames(body)
        assertFalse("未勾选时不下发 draft", "draft" in names)
        assertFalse("未勾选时不下发 reply", "reply" in names)
        assertTrue("其它工具仍可用", "ask_user" in names)
        val loaded = Repository(app).loadSession(sid)
        assertEquals(false, loaded?.requireDraftMode)
    }

    @Test
    fun draftModeRetriesThenDegradesToAnswer() {
        val bodies = CopyOnWriteArrayList<String>()
        val server = startServer(bodies) { _, _ -> textSse("直接输出的答复") }
        configure(server.address.port)
        vm.updateSettings { it.copy(draftReplyRetries = 2) }
        vm.newSession()

        assertTrue(vm.send("你好", emptyList()))
        waitUntil { vm.state.value.streamingSessionId == null && lastAssistant()?.error != null }

        assertEquals("默认重试 2 次 → 共 1 + 2 次请求", 3, bodies.size)
        val msg = lastAssistant()!!
        assertEquals("重试耗尽后应把普通文字降级为正式答复", "直接输出的答复", msg.content)
        assertTrue("正文已降级，不应留在 processText", msg.processText.isBlank())
        val err = msg.error.orEmpty()
        assertTrue("应标注已自动重试次数：$err", err.contains("已自动重试 2 次"))
        assertTrue("错误应说明已降级展示：$err", err.contains("降级为正式答复"))
        assertEquals("重试消耗的 token 应累计（3 × 15）", 45, msg.usage?.totalTokens)

        // 第 2 次请求系统提示注入强引导；历史带上一次文字 + 自动校验提示；
        val sys0 = systemContent(bodies[0])
        assertTrue("勾选时应注入 draft 强引导", sys0.contains("draft 模式强制要求"))
        assertTrue("勾选时应包含答复工作流与 reply", sys0.contains("答复工作流") && sys0.contains("reply"))
        assertTrue("下发的工具应包含 draft/reply", "draft" in toolNames(bodies[0]) && "reply" in toolNames(bodies[0]))
        val msgs2 = json.parseToJsonElement(bodies[1]).jsonObject["messages"]!!.jsonArray.map { it.jsonObject }
        assertTrue(
            "重试请求应附带上一次助手文字",
            msgs2.any { it["role"]!!.jsonPrimitive.content == "assistant" && it["content"]?.jsonPrimitive?.content == "直接输出的答复" },
        )
        val last2 = msgs2.last()
        assertEquals("user", last2["role"]!!.jsonPrimitive.content)
        assertTrue("重试请求末尾应有自动校验提示", last2["content"]!!.jsonPrimitive.content.contains("未完成 draft 模式"))
    }

    @Test
    fun draftModeRecoversWhenRetryCallsDraftAndReply() {
        val bodies = CopyOnWriteArrayList<String>()
        val draftArgs = buildJsonObject { put("content", "最终答复正文") }.toString()
        val server = startServer(bodies) { _, index ->
            when (index) {
                1 -> textSse("最终答复正文")
                2 -> toolSse("call_draft", "draft", draftArgs)
                else -> toolSse("call_reply", "reply", "{}")
            }
        }
        configure(server.address.port)
        vm.newSession()

        assertTrue(vm.send("你好", emptyList()))
        waitIdleWithContent("最终答复正文")

        assertEquals("1 次首答 + 1 次 draft + 1 次 reply", 3, bodies.size)
        val msg = lastAssistant()!!
        assertEquals("最终答复正文", msg.content)
        assertNull("按 draft → reply 发布后不应有错误", msg.error)
        val msgs2 = json.parseToJsonElement(bodies[1]).jsonObject["messages"]!!.jsonArray.map { it.jsonObject }
        assertTrue(
            "重试请求应包含自动校验提示",
            msgs2.any { it["role"]!!.jsonPrimitive.content == "user" && it["content"]!!.jsonPrimitive.content.contains("未完成 draft 模式") },
        )
    }

    @Test
    fun askUserWaitIsExcludedFromTurnDuration() {
        val bodies = CopyOnWriteArrayList<String>()
        val askArgs = buildJsonObject {
            put("question", "选哪个？")
            put("options", kotlinx.serialization.json.buildJsonArray {
                add(JsonPrimitive("A"))
                add(JsonPrimitive("B"))
            })
            put("allowCustom", true)
            put("timeoutSeconds", 60)
        }.toString()
        val server = startServer(bodies) { _, index ->
            if (index == 1) toolSse("call_ask", "ask_user", askArgs) else textSse("已收到")
        }
        configure(server.address.port)
        vm.newSession()
        vm.updateCurrentSession { it.copy(requireDraftMode = false) }
        waitUntil { vm.state.value.session?.requireDraftMode == false }

        assertTrue(vm.send("开始", emptyList()))
        waitUntil { vm.state.value.pluginDialog != null }
        val reqId = vm.state.value.pluginDialog!!.id
        Thread.sleep(1000)
        vm.respondPluginDialog(reqId, PluginDialogAnswer(confirmed = true, selected = listOf("A")))
        waitIdleWithContent("已收到")

        val msg = lastAssistant()!!
        assertNull(msg.error)
        val duration = msg.turnDurationMs
        assertTrue("用时应该为正数：$duration", duration > 0)
        assertTrue("等待用户回答的 1 秒不应计入工作过程用时：$duration", duration < 700)
        assertTrue("应确实调用了两轮模型请求", bodies.size == 2)
        val askResult = messages().last { it.role == Role.ASSISTANT && it.toolRuns.isNotEmpty() }
            .toolRuns.first().resultText
        assertTrue("ask_user 应返回用户选择：$askResult", askResult.contains("\"answered\":true"))
    }

    @Test
    fun defaultsToolingAndPromptSaveRespectDraftSwitch() {
        assertTrue("会话默认勾选 draft 模式", ChatSession().requireDraftMode)
        assertEquals("draft 未回复重试默认 3 次", 3, AppSettings().draftReplyRetries)

        val model = ModelConfig(id = "m")
        val offSpecs = Tooling.specs(AppSettings(), model, false, requireDraftMode = false)
        assertFalse("关闭时 specs 不含 draft", offSpecs.any { it.name == Tooling.DRAFT })
        assertFalse("关闭时 specs 不含 reply", offSpecs.any { it.name == Tooling.REPLY })
        val offGuidance = Tooling.guidance(offSpecs, requireDraftMode = false)
        assertFalse(offGuidance.contains("答复工作流"))
        assertFalse(offGuidance.contains("draft 模式强制要求"))
        assertFalse(
            "关闭时 SDK 也不暴露草稿工作流",
            Tooling.WORKFLOW_TOOLS.any { it in Tooling.sdkToolNames(AppSettings(), model, false, requireDraftMode = false) },
        )

        val onSpecs = Tooling.specs(AppSettings(), model, false, requireDraftMode = true)
        assertTrue(onSpecs.any { it.name == Tooling.DRAFT })
        assertTrue(onSpecs.any { it.name == Tooling.REPLY })
        val onGuidance = Tooling.guidance(onSpecs, requireDraftMode = true)
        assertTrue(onGuidance.contains("答复工作流"))
        assertTrue(onGuidance.contains("draft 模式强制要求"))
        assertTrue(
            "开启时 SDK 应暴露草稿工作流",
            Tooling.WORKFLOW_TOOLS.all { it in Tooling.sdkToolNames(AppSettings(), model, false, requireDraftMode = true) },
        )

        // 系统提示词对话框保存：同步 requireDraftMode 到会话与磁盘
        vm.newSession()
        val sid = vm.state.value.session!!.id
        vm.savePrompts(sid, "会话提示词", "全局提示词", false)
        waitUntil { Repository(app).loadSession(sid)?.requireDraftMode == false }
        val loaded = Repository(app).loadSession(sid)!!
        assertEquals("会话提示词", loaded.systemPrompt)
        assertFalse(loaded.requireDraftMode)
        assertEquals("全局提示词", vm.state.value.settings.globalSystemPrompt)
    }
}
