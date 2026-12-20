package com.aichat.terminal

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 联网搜索端到端冒烟测试：
 * 配置 DeepSeek 提供商（复用其 Key 作为 DeepSeek 搜索 Key）→ 在设置中把搜索端点指向本地服务 →
 * 新会话切到 DeepSeek 模型 → 打开「联网搜索」→ 发送消息 →
 * 校验搜索请求、模型请求中的搜索上下文注入，以及界面上的来源卡片。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WebSearchSmokeTest {

    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(ClearAppDataRule()).around(composeRule)

    private val rule get() = composeRule

    private fun exists(text: String): Boolean =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitText(text: String, timeout: Long = 10_000) {
        rule.waitUntil(timeoutMillis = timeout) { exists(text) }
        assertTrue("Expected text not found: $text", exists(text))
    }

    private fun clickFirst(text: String) {
        val nodes = rule.onAllNodesWithText(text, substring = true)
        assertTrue("No node found for click: $text", nodes.fetchSemanticsNodes().isNotEmpty())
        nodes[0].performClick()
        rule.waitForIdle()
    }

    private fun clickExact(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performClick()
        rule.waitForIdle()
    }

    @Test
    fun webSearchFlow() {
        val searchRequest = AtomicReference("")
        val chatRequest = AtomicReference("")
        val chatCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/tools/search") { ex ->
            searchRequest.set(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            val resp = """
                {"results":[
                  {"title":"测试搜索结果标题","url":"https://example.com/news","snippet":"短摘要","summary":"搜索摘要","content":"这是搜索到的正文内容。","site_name":"Example News","date":"2026-12-20T00:00:00+00:00"},
                  {"title":"第二条结果","url":"https://example.org/b","snippet":"摘要B","summary":"摘要B","content":"正文B"}
                ]}
            """.trimIndent()
            val bytes = resp.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/v1/chat/completions") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            if (body.contains("请为以下对话生成一个会话标题")) {
                // AI 自动生成会话标题的附加请求：不计入主流程轮次
                val titleChunks = listOf(
                    """{"choices":[{"delta":{"content":"今日新闻摘要"}}]}""",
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
            val n = chatCalls.incrementAndGet()
            if (n == 1) chatRequest.set(body)
            // 走新工作流：第一轮调用 draft 写草稿，第二轮调用 reply 发布
            val draftArgs = buildJsonObject { put("content", "这是带搜索的回答。") }.toString()
            val chunks = if (n == 1) {
                listOf(
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_draft","type":"function","function":{"name":"draft","arguments":${JsonPrimitive(draftArgs)}}}]}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    """{"choices":[],"usage":{"prompt_tokens":30,"completion_tokens":10,"total_tokens":40}}""",
                    "[DONE]",
                )
            } else {
                listOf(
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_reply","type":"function","function":{"name":"reply","arguments":"{}"}}]}}]}""",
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
            rule.waitUntil(timeoutMillis = 10_000) {
                exists("AI Chat Terminal") && (exists("开始新对话") || exists("新对话"))
            }

            // 0. 设置中改搜索端点（在设置里切换搜索服务，聊天页不再切换服务）
            clickExact("设置")
            waitText("搜索服务")
            // 设置页较长，先滚动到「搜索服务」入口卡片再点击
            rule.onNode(hasText("搜索服务") and hasClickAction()).performScrollTo().performClick()
            rule.waitForIdle()
            rule.waitUntil(timeoutMillis = 10_000) {
                rule.onAllNodes(hasText("编辑参数") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
            }
            rule.onAllNodes(hasText("编辑参数") and hasClickAction())[0].performClick()
            rule.waitForIdle()
            waitText("编辑搜索服务")
            rule.onNode(hasSetTextAction() and hasText("搜索端点 URL"))
                .performTextReplacement("http://127.0.0.1:$port/v1/tools/search")
            clickExact("保存")
            waitText("当前使用")
            rule.onNodeWithContentDescription("返回").performClick()
            rule.waitForIdle()
            waitText("DeepSeek 搜索 / Tavily")

            // 1. 提供商 → DeepSeek：填本地 Base URL 与 API Key
            clickExact("提供商")
            waitText("DeepSeek")
            clickFirst("DeepSeek")
            waitText("编辑提供商")
            rule.onNode(hasSetTextAction() and hasText("Base URL"))
                .performTextReplacement("http://127.0.0.1:$port/v1")
            rule.onNode(hasSetTextAction() and hasText("API Key"))
                .performTextReplacement("test-key")
            clickExact("保存")
            waitText("2 个模型")

            // 2. 对话 → 新会话 → 选 DeepSeek V4.1 Flash → 切换搜索模式为「强制」
            clickExact("对话")
            rule.waitUntil(timeoutMillis = 8_000) { exists("开始新对话") || exists("新对话") }
            if (exists("开始新对话")) {
                clickFirst("开始新对话")
            } else {
                rule.onAllNodes(hasText("新对话") and hasClickAction())[0].performClick()
                rule.waitForIdle()
            }
            rule.waitUntil(timeoutMillis = 8_000) {
                exists("DeepSeek · DeepSeek V4.1 Flash") || exists("Agnes CN · Agnes 3.0 Flash")
            }
            if (!exists("DeepSeek · DeepSeek V4.1 Flash")) {
                clickFirst("Agnes CN · Agnes 3.0 Flash")
                waitText("选择模型")
                clickFirst("DeepSeek V4.1 Flash")
            }
            waitText("DeepSeek · DeepSeek V4.1 Flash")
            // 等会话页真正打开：输入栏上方只有搜索模式 chip，不再显示搜索服务切换
            waitText("搜索：按需")
            assertTrue(
                "聊天页不应再出现搜索服务切换入口",
                rule.onAllNodesWithText("搜索：DeepSeek 搜索").fetchSemanticsNodes().isEmpty(),
            )
            rule.onNode(hasText("搜索：按需") and hasClickAction()).performClick()
            rule.waitForIdle()
            waitText("不提供联网搜索工具，也不自动搜索")
            rule.onAllNodes(hasText("强制") and hasClickAction())[0].performClick()
            rule.waitForIdle()
            waitText("搜索：强制")

            // 4. 发送 → 先搜索再生成
            rule.onNode(hasSetTextAction()).performTextInput("帮我查一下今天的新闻")
            rule.onNodeWithContentDescription("发送").performClick()
            rule.waitForIdle()

            waitText("这是带搜索的回答。", timeout = 15_000)
            waitText("工作过程", timeout = 10_000)
            clickFirst("工作过程")
            waitText("联网搜索 · 2 个来源", timeout = 10_000)

            // 5. 校验搜索请求与模型请求
            val sBody = Json.parseToJsonElement(searchRequest.get()).jsonObject
            assertEquals("帮我查一下今天的新闻", sBody["query"]!!.jsonPrimitive.content)
            assertEquals(5, sBody["count"]?.jsonPrimitive?.content?.toInt())
            assertEquals(true, sBody["need_content"]?.jsonPrimitive?.content?.toBoolean())

            val cBody = Json.parseToJsonElement(chatRequest.get()).jsonObject
            assertEquals("deepseek-flash", cBody["model"]!!.jsonPrimitive.content)
            val msgs = cBody["messages"]!!.jsonArray.map { it.jsonObject }
            val system = msgs.first { it["role"]!!.jsonPrimitive.content == "system" }["content"]!!.jsonPrimitive.content
            assertTrue("system 应包含搜索上下文", system.contains("【联网搜索结果】"))
            assertTrue(system.contains("测试搜索结果标题"))
            assertTrue(system.contains("这是搜索到的正文内容。"))
            assertTrue(system.contains("[1]"))
            assertTrue("system 应包含工具使用说明", system.contains("工具使用说明"))
            val tools = cBody["tools"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
            assertTrue("应提供 websearch 工具", "websearch" in tools)
            assertTrue("应提供 draw-svg 工具", "draw-svg" in tools)
            assertTrue("应提供 draw-chart 工具", "draw-chart" in tools)
            assertTrue("应提供 draw-flow 工具", "draw-flow" in tools)
            assertTrue("视觉模型应提供 view-assets 工具", "view-assets" in tools)
            assertTrue("应提供 draft 工具", "draft" in tools)
            assertTrue("应提供 add_assets 工具", "add_assets" in tools)
            assertTrue("应提供 reply 工具", "reply" in tools)
            assertEquals("user", msgs.last()["role"]!!.jsonPrimitive.content)
            assertEquals("帮我查一下今天的新闻", msgs.last()["content"]!!.jsonPrimitive.content)
            assertEquals(2, chatCalls.get())
        } finally {
            server.stop(0)
        }
    }
}
