package com.aichat.terminal

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
 * 工具调用端到端冒烟测试：
 * 模型第一轮返回 draw-chart 工具调用 → 应用本地绘制图表资产 →
 * 第二轮请求携带 tool_calls / tool 结果 → 模型输出最终回答，界面展示图表卡片。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolLoopSmokeTest {

    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(ClearAppDataRule()).around(composeRule)

    private val rule get() = composeRule

    private fun exists(text: String): Boolean =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitText(text: String, timeout: Long = 15_000) {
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
    fun drawChartToolLoop() {
        val callCount = AtomicInteger(0)
        val secondRequest = AtomicReference("")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            val n = callCount.incrementAndGet()
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            val chunks = if (n == 1) {
                listOf(
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_chart","type":"function","function":{"name":"draw-chart","arguments":"{\"chart_type\":\"bar\",\"labels\":[\"A\",\"B\"],"}}]}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"series\":[{\"name\":\"销量\",\"values\":[1,2]}]}"}}]},"finish_reason":"tool_calls"}]}""",
                    """{"choices":[],"usage":{"prompt_tokens":20,"completion_tokens":10,"total_tokens":30}}""",
                    "[DONE]",
                )
            } else {
                secondRequest.set(body)
                listOf(
                    """{"choices":[{"delta":{"content":"图表已生成。"}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
                    """{"choices":[],"usage":{"prompt_tokens":50,"completion_tokens":5,"total_tokens":55}}""",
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

            // 配置 DeepSeek 提供商指向本地服务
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

            // 新会话 → 选 DeepSeek V4.1 Flash
            clickExact("对话")
            rule.waitUntil(timeoutMillis = 8_000) { exists("开始新对话") || exists("新对话") }
            if (exists("开始新对话")) clickFirst("开始新对话")
            else {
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
            waitText("搜索：按需")

            // 发送消息，触发两轮模型调用
            rule.onNode(hasSetTextAction()).performTextInput("画个销量图")
            rule.onNodeWithContentDescription("发送").performClick()
            rule.waitForIdle()

            waitText("图表已生成。", timeout = 20_000)

            // 校验第二轮请求包含 assistant tool_calls 与 role=tool 的结果
            val body = Json.parseToJsonElement(secondRequest.get()).jsonObject
            val msgs = body["messages"]!!.jsonArray.map { it.jsonObject }
            val assistantToolCall = msgs.first { it["role"]!!.jsonPrimitive.content == "assistant" && it.containsKey("tool_calls") }
            assertEquals(
                "draw-chart",
                assistantToolCall["tool_calls"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content,
            )
            val toolMsg = msgs.first { it["role"]!!.jsonPrimitive.content == "tool" }
            assertEquals("call_chart", toolMsg["tool_call_id"]!!.jsonPrimitive.content)
            val toolContent = toolMsg["content"]!!.jsonPrimitive.content
            assertTrue("工具结果应成功生成资产，实际：$toolContent", toolContent.contains("已生成并展示图表"))
            assertTrue(toolContent.contains("asset_id="))
            assertEquals(2, callCount.get())
        } finally {
            server.stop(0)
        }
    }
}
