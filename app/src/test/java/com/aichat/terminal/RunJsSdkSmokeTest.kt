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
 * run_js SDK 端到端测试：
 * 1. run_js 内用 JS 计算坐标并直接调用 aict.drawSvg / aict.drawChart（同一轮内素材编号连续：svg_001_01、chart_001_02）→
 * 2. draft → 3. add_assets（引用 SDK 生成的素材）→ 4. reply。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RunJsSdkSmokeTest {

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
    fun runJsSdkDrawsAssetsUsedByDraftWorkflow() {
        val callCount = AtomicInteger(0)
        val requestBodies = CopyOnWriteArrayList<String>()
        val jsCode = """
            const ys = [0, 1, 4, 9, 16];
            const pts = ys.map((y, i) => (i * 50 + 20) + ',' + (180 - y * 3)).join(' ');
            const svg = '<svg xmlns="http://www.w3.org/2000/svg" width="240" height="200"><polyline points="' + pts + '" fill="none" stroke="#e53935"/></svg>';
            const r1 = aict.drawSvg({ title: '函数图', svg: svg });
            const r2 = aict.drawChart({ chart_type: 'line', title: '平方数', labels: ['0','1','2','3','4'], series: [{ name: 'y', values: ys }] });
            print(r1);
            print(r2);
        """.trimIndent()
        val draftContent = "# 计算结果\n\n函数图像如下。\n\n平方数图表见上。\n\n以上由 JS 直接计算并生成。"
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            if (body.contains("请为以下对话生成一个会话标题")) {
                val chunks = listOf(
                    """{"choices":[{"delta":{"content":"JS 绘图测试"}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
                    "[DONE]",
                )
                ex.responseBody.use { out ->
                    for (c in chunks) {
                        out.write(("data: " + c + "\n\n").toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                }
                return@createContext
            }
            val n = callCount.incrementAndGet()
            requestBodies.add(body)
            val chunks: List<String> = when (n) {
                1 -> listOf(
                    toolCallChunk("call_js", "run_js", buildJsonObject { put("code", jsCode) }.toString()),
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    """{"choices":[],"usage":{"prompt_tokens":30,"completion_tokens":12,"total_tokens":42}}""",
                    "[DONE]",
                )
                2 -> listOf(
                    toolCallChunk("call_draft", "draft", buildJsonObject { put("content", draftContent) }.toString()),
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    "[DONE]",
                )
                3 -> listOf(
                    toolCallChunk(
                        "call_assets",
                        "add_assets",
                        buildJsonObject {
                            put("asset_id", "chart_001_02")
                            put("above", "平方数图表见上。")
                            put("below", "以上由 JS 直接计算并生成。")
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
            waitText("工具：")

            rule.onNode(hasSetTextAction()).performTextInput("用 JS 画函数图和平方数图表")
            rule.onNodeWithContentDescription("发送").performClick()
            rule.waitForIdle()

            // run_js 卡片与 SDK 生成的两张素材卡片（默认折叠，编号沿用同一规则）
            waitText("运行 JS 计算", timeout = 25_000)
            waitText("svg_001_01", timeout = 10_000)
            waitText("chart_001_02", timeout = 10_000)
            // 最终答复由 reply 发布，并嵌入 SDK 生成的素材
            waitText("计算结果", timeout = 10_000)
            waitText("以上由 JS 直接计算并生成。", timeout = 10_000)
            waitText("平方数", timeout = 10_000)

            assertEquals(4, callCount.get())

            // 第 2 轮请求携带 run_js 工具结果：两处 print 输出 + SDK 汇总
            val body2 = Json.parseToJsonElement(requestBodies[1]).jsonObject
            val toolMsg = body2["messages"]!!.jsonArray.map { it.jsonObject }
                .first { it["role"]!!.jsonPrimitive.content == "tool" }
            assertEquals("call_js", toolMsg["tool_call_id"]!!.jsonPrimitive.content)
            val toolContent = toolMsg["content"]!!.jsonPrimitive.content
            assertTrue("应包含 SDK 返回的 SVG 资产结果：$toolContent", toolContent.contains("已生成并展示图片（asset_id=svg_001_01"))
            assertTrue("应包含 SDK 返回的图表资产结果：$toolContent", toolContent.contains("已生成并展示图表（asset_id=chart_001_02"))
            assertTrue("应汇总 SDK 生成的素材：$toolContent", toolContent.contains("通过 SDK 生成了 2 个素材"))

            // 第 4 轮请求包含 add_assets 成功结果（引用 SDK 素材编号）
            val body4 = Json.parseToJsonElement(requestBodies[3]).jsonObject
            val toolContents4 = body4["messages"]!!.jsonArray.map { it.jsonObject }
                .filter { it["role"]?.jsonPrimitive?.content == "tool" }
                .map { it["content"]!!.jsonPrimitive.content }
            assertTrue("应包含插入 SDK 素材的结果：$toolContents4", toolContents4.any { it.contains("已将素材 chart_001_02 插入草稿") })
        } finally {
            server.stop(0)
        }
    }
}
