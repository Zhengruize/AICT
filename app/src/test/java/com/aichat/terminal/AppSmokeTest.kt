package com.aichat.terminal

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 单条完整冒烟流程（Robolectric + Compose UI）：
 * 会话 → 欢迎页 → 去配置（提供商编辑页）→ 返回提供商列表 → 设置（主题切换）→
 * 回对话 → 模型选择 → 参数面板启用 temperature 并保存 → 再次打开验证持久化。
 *
 * 注意：Robolectric 在同一个测试类的多个测试方法之间会复用应用数据目录，
 * 因此这里合并为一个自适应的顺序流程，兼容“全新安装”和“已有空会话”两种起点。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppSmokeTest {

    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(ClearAppDataRule()).around(composeRule)

    private val rule get() = composeRule

    private fun exists(text: String): Boolean =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun dumpTree(): String = runCatching {
        val roots = rule.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = false)
        roots.fetchSemanticsNodes().indices.joinToString("\n---ROOT---\n") { i ->
            roots[i].printToString(maxDepth = 16)
        }
    }.getOrElse { "dump failed: $it" }

    private fun waitText(text: String, timeout: Long = 8_000) {
        try {
            rule.waitUntil(timeoutMillis = timeout) { exists(text) }
        } catch (e: Throwable) {
            throw AssertionError("Expected text not found: '$text'\n" + dumpTree(), e)
        }
        assertTrue("Expected text not found: $text", exists(text))
    }

    private fun clickFirst(text: String) {
        val nodes = rule.onAllNodesWithText(text, substring = true)
        assertTrue("No node found for click: $text\n" + dumpTree(), nodes.fetchSemanticsNodes().isNotEmpty())
        nodes[0].performClick()
        rule.waitForIdle()
    }

    private fun clickExact(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performClick()
        rule.waitForIdle()
    }

    private fun clickBackButton() {
        rule.onNodeWithContentDescription("返回").performClick()
        rule.waitForIdle()
    }

    @Test
    fun fullSmokeFlow() {
        // 1. 启动后进入对话列表（全新安装为空态；空对话不保留，不会出现 0 条消息的会话卡片）
        rule.waitUntil(timeoutMillis = 10_000) { exists("AI Chat Terminal") && exists("开始新对话") }
        rule.waitForIdle()
        assertTrue("空对话不应留在会话列表", !exists("0 条消息"))

        // 2. 新建对话 → 欢迎页
        clickFirst("开始新对话")
        waitText("去配置")
        waitText("Agnes CN · Agnes 3.0 Flash")

        // 3. 去配置 → 打开 Agnes CN 编辑页（3 个预置模型）
        clickFirst("去配置")
        waitText("编辑提供商")
        waitText("模型（3）")
        waitText("API Key")

        // 4. 点返回按钮 → 提供商列表（用「3 个模型 / 2 个模型」区分列表页与编辑页）
        clickBackButton()
        waitText("3 个模型")
        waitText("2 个模型")
        waitText("DeepSeek")

        // 5. 设置：CRT 主题已移除，提供自定义主题色入口
        clickExact("设置")
        waitText("外观")
        waitText("自定义主题色")
        waitText("动态取色（Material You）")
        assertTrue(
            "CRT 主题入口应已移除",
            rule.onAllNodesWithText("终端 CRT").fetchSemanticsNodes().isEmpty(),
        )

        // 6. 回对话 → 空对话未发消息已丢弃，列表仍为空态 → 新建对话进入欢迎页
        clickExact("对话")
        rule.waitUntil(timeoutMillis = 8_000) { exists("开始新对话") }
        assertTrue("未发消息的空对话不应留在会话列表", !exists("0 条消息"))
        clickFirst("开始新对话")
        waitText("去配置")

        // 7. 模型选择：切到 DeepSeek V4.1 Flash
        clickFirst("Agnes CN · Agnes 3.0 Flash")
        waitText("选择模型")
        waitText("DeepSeek V4.1 Flash")
        clickFirst("DeepSeek V4.1 Flash")
        waitText("DeepSeek · DeepSeek V4.1 Flash")

        // 8. 打开参数面板，启用 temperature 并保存
        rule.onNodeWithContentDescription("模型参数").performClick()
        rule.waitForIdle()
        waitText("常用参数")
        waitText("temperature")
        clickFirst("启用")
        waitText("0.7")
        clickFirst("保存参数")
        waitText("参数已保存")

        // 9. 再次打开参数面板，确认 temperature 已持久化
        rule.onNodeWithContentDescription("模型参数").performClick()
        rule.waitForIdle()
        waitText("常用参数")
        assertTrue("temperature 0.7 应该已经保存到模型参数 JSON", exists("0.7"))
        // 关闭参数面板
        clickFirst("保存参数")
        rule.waitForIdle()

        // 10. 端到端流式对话：本地 SSE 服务器模拟 OpenAI Chat Completions
        val received = AtomicReference("")
        val chatCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            val bodyText = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            if (bodyText.contains("请为以下对话生成一个会话标题")) {
                // AI 自动生成会话标题的附加请求：不计入主流程轮次
                val titleChunks = listOf(
                    """{"choices":[{"delta":{"content":"测试会话标题"}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
                    "[DONE]",
                )
                ex.responseBody.use { out ->
                    for (c in titleChunks) {
                        out.write(("data: " + c + "\n\n").toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                }
                return@createContext
            }
            val callIndex = chatCalls.incrementAndGet()
            // 每次提问走两轮：第一轮 draft 打草稿（同时输出思考与过程文字），第二轮 reply 发布答复
            val group = (callIndex - 1) / 2
            val step = (callIndex - 1) % 2
            if (step == 0) received.set(bodyText)
            val answer = if (group == 0) "你好，这是测试回复。" else "这是分支回复。"
            val chunks: List<String> = if (step == 0) {
                val draftArgs = buildJsonObject { put("content", answer) }.toString()
                listOf(
                    """{"choices":[{"delta":{"reasoning_content":"先想一想。"}}]}""",
                    """{"choices":[{"delta":{"content":"我先打个草稿。"}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_draft_$callIndex","type":"function","function":{"name":"draft","arguments":${JsonPrimitive(draftArgs)}}}]}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    """{"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":8,"total_tokens":20,"completion_tokens_details":{"reasoning_tokens":3}}}""",
                    "[DONE]",
                )
            } else {
                listOf(
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_reply_$callIndex","type":"function","function":{"name":"reply","arguments":"{}"}}]}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    "[DONE]",
                )
            }
            ex.responseBody.use { out ->
                for (c in chunks) {
                    out.write(("data: " + c + "\n\n").toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            }
        }
        server.start()
        try {
            val port = server.address.port
            // 从会话页返回 → 提供商 tab
            rule.onNodeWithContentDescription("返回").performClick()
            rule.waitForIdle()
            clickExact("提供商")
            waitText("3 个模型")
            // 打开 DeepSeek 编辑页，填入本地 Base URL 与 API Key
            clickFirst("DeepSeek")
            waitText("编辑提供商")
            rule.onNode(hasSetTextAction() and hasText("Base URL"))
                .performTextReplacement("http://127.0.0.1:$port/v1")
            rule.onNode(hasSetTextAction() and hasText("API Key"))
                .performTextReplacement("test-key")
            clickExact("保存")
            waitText("3 个模型")

            // 回到对话 → 列表仍为空态 → 新建对话 → 欢迎页（已有 Key，不再显示「去配置」）
            clickExact("对话")
            rule.waitUntil(timeoutMillis = 8_000) { exists("开始新对话") }
            assertTrue("未发消息的空对话不应留在会话列表", !exists("0 条消息"))
            clickFirst("开始新对话")
            // 等会话页真正打开（输入框占位符只在 ChatScreen 出现，避免与列表页的模型 chip 文案混淆）
            waitText("输入消息…")
            waitText("DeepSeek · DeepSeek V4.1 Flash")

            // 发送消息
            rule.onNode(hasSetTextAction()).performTextInput("你好")
            rule.onNodeWithContentDescription("发送").performClick()
            rule.waitForIdle()

            // 等待流式回复渲染完成（文本 + token 统计 + 自动折叠的思考卡片）
            waitText("这是测试回复。", timeout = 15_000)
            waitText("共 20 tokens", timeout = 15_000)
            // 工作过程在整轮结束后自动折叠；点击展开后可见里面的思考卡片
            waitText("工作过程", timeout = 8_000)
            clickFirst("工作过程")
            waitText("思考过程", timeout = 8_000)
            // 首次提问结束后自动由 AI 生成会话标题，应更新到会话标题栏
            waitText("测试会话标题", timeout = 10_000)

            // 校验服务端收到的请求：模型、已保存的 temperature、用户消息
            val body = Json.parseToJsonElement(received.get()).jsonObject
            assertEquals("deepseek-flash", body["model"]!!.jsonPrimitive.content)
            assertEquals(0.7, body["temperature"]!!.jsonPrimitive.double, 0.0001)
            assertEquals(true, body["stream"]!!.jsonPrimitive.content.toBoolean())
            val msgs = body["messages"]!!.jsonArray.map { it.jsonObject }
            assertEquals("user", msgs.last()["role"]!!.jsonPrimitive.content)
            assertEquals("你好", msgs.last()["content"]!!.jsonPrimitive.content)

            // 11. 长按用户消息 → 编辑并创建分支（新会话，原会话保持不变）
            rule.onNode(hasText("你好") and hasClickAction())
                .performSemanticsAction(SemanticsActions.OnLongClick)
            waitText("编辑并创建分支")
            rule.onNode(hasSetTextAction() and hasText("消息内容"))
                .performTextReplacement("你好，分支")
            rule.onNode(hasText("创建分支") and hasClickAction()).performClick()
            rule.waitForIdle()

            // 分支已自动发送并收到第二轮回复
            waitText("这是分支回复。", timeout = 15_000)
            waitText("分支 · 你好，分支")
            val branchBody = Json.parseToJsonElement(received.get()).jsonObject
            val branchMsgs = branchBody["messages"]!!.jsonArray.map { it.jsonObject }
                .filter { it["role"]?.jsonPrimitive?.content != "system" }
            assertEquals(1, branchMsgs.size)
            assertEquals("user", branchMsgs[0]["role"]!!.jsonPrimitive.content)
            assertEquals("你好，分支", branchMsgs[0]["content"]!!.jsonPrimitive.content)
        } finally {
            server.stop(0)
        }
    }
}

/** 在 Activity 启动前清空应用数据，保证每个测试都从“全新安装”开始 */
class ClearAppDataRule : ExternalResource() {
    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        runCatching { File(app.filesDir, "data").deleteRecursively() }
        runCatching { File(app.filesDir, "attachments").deleteRecursively() }
        runCatching { File(app.filesDir, "plugins").deleteRecursively() }
        runCatching { File(app.cacheDir, "camera").deleteRecursively() }
        runCatching {
            app.getSharedPreferences("secrets", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}
