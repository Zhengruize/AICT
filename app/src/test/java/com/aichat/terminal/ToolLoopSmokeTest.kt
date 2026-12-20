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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * 工具调用端到端冒烟测试（新工作流）：
 * 1. draw-chart 生成素材 chart_001_01 →
 * 2. draft 打草稿 →
 * 3. add_assets 按上文/下文把素材插入草稿 →
 * 4. reply 发布草稿为正式答复并结束循环。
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

    private fun toolCallChunk(callId: String, name: String, args: String): String =
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$callId","type":"function","function":{"name":"$name","arguments":${JsonPrimitive(args)}}}]}}]}"""

    @Test
    fun drawChartDraftReplyWorkflow() {
        val callCount = AtomicInteger(0)
        val requestBodies = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            if (body.contains("请为以下对话生成一个会话标题")) {
                // AI 自动生成会话标题的附加请求：不计入主流程轮次
                val titleChunks = listOf(
                    """{"choices":[{"delta":{"content":"销量图表标题"}}]}""",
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
            val n = callCount.incrementAndGet()
            requestBodies.add(body)
            val draftContent = "# 销量概览\n\n图表如下。\n\n销量从 A 到 B 上升。"
            val chunks: List<String> = when (n) {
                1 -> listOf(
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_chart","type":"function","function":{"name":"draw-chart","arguments":"{\"chart_type\":\"bar\",\"labels\":[\"A\",\"B\"],"}}]}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"series\":[{\"name\":\"销量\",\"values\":[1,2]}]}"}}]},"finish_reason":"tool_calls"}]}""",
                    """{"choices":[],"usage":{"prompt_tokens":20,"completion_tokens":10,"total_tokens":30}}""",
                    "[DONE]",
                )
                2 -> listOf(
                    """{"choices":[{"delta":{"content":"我先写个草稿。"}}]}""",
                    toolCallChunk(
                        "call_draft",
                        "draft",
                        buildJsonObject { put("content", draftContent) }.toString(),
                    ),
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    "[DONE]",
                )
                3 -> listOf(
                    toolCallChunk(
                        "call_assets",
                        "add_assets",
                        buildJsonObject {
                            put("asset_id", "chart_001_01")
                            put("above", "图表如下。")
                            put("below", "销量从 A 到 B 上升。")
                        }.toString(),
                    ),
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    "[DONE]",
                )
                else -> listOf(
                    toolCallChunk("call_reply", "reply", "{}"),
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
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

            // 发送消息，触发四轮模型调用
            rule.onNode(hasSetTextAction()).performTextInput("画个销量图")
            rule.onNodeWithContentDescription("发送").performClick()
            rule.waitForIdle()

            // reply 发布的草稿成为正式答复：标题、正文与插入的素材图都在
            waitText("销量概览", timeout = 25_000)
            waitText("销量从 A 到 B 上升。", timeout = 10_000)
            waitText("chart_001_01", timeout = 10_000)

            // 校验轮次与请求历史
            assertEquals(4, callCount.get())

            // 第 2 轮请求：应携带 draw-chart 的 assistant tool_calls 与 tool 结果（含新素材编号）
            val body2 = Json.parseToJsonElement(requestBodies[1]).jsonObject
            val msgs2 = body2["messages"]!!.jsonArray.map { it.jsonObject }
            val system = msgs2.first { it["role"]!!.jsonPrimitive.content == "system" }["content"]!!.jsonPrimitive.content
            assertTrue("system 应说明答复工作流", system.contains("答复工作流"))
            assertTrue("system 应要求调用 reply", system.contains("reply"))
            val assistantToolCall = msgs2.first { it["role"]!!.jsonPrimitive.content == "assistant" && it.containsKey("tool_calls") }
            assertEquals(
                "draw-chart",
                assistantToolCall["tool_calls"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content,
            )
            val toolMsg = msgs2.first { it["role"]!!.jsonPrimitive.content == "tool" }
            assertEquals("call_chart", toolMsg["tool_call_id"]!!.jsonPrimitive.content)
            val toolContent = toolMsg["content"]!!.jsonPrimitive.content
            assertTrue("工具结果应成功生成资产，实际：$toolContent", toolContent.contains("已生成并展示图表"))
            assertTrue("素材编号应按轮次编号：$toolContent", toolContent.contains("chart_001_01"))

            // 第 4 轮请求：应包含 add_assets 的结果
            val body4 = Json.parseToJsonElement(requestBodies[3]).jsonObject
            val toolContents4 = body4["messages"]!!.jsonArray.map { it.jsonObject }
                .filter { it["role"]?.jsonPrimitive?.content == "tool" }
                .map { it["content"]!!.jsonPrimitive.content }
            assertTrue("应包含草稿创建结果", toolContents4.any { it.contains("草稿已创建") })
            assertTrue("应包含素材插入结果", toolContents4.any { it.contains("已将素材 chart_001_01 插入草稿") })
        } finally {
            server.stop(0)
        }
    }
}
