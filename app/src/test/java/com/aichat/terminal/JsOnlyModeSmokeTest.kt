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
class JsOnlyModeSmokeTest {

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
    fun jsOnlyModeExposesOnlyRunJsAndCompletesWorkflowViaSdk() {
        val callCount = AtomicInteger(0)
        val requestBodies = CopyOnWriteArrayList<String>()
        val draftContent = "# JS 模式\n\n图表见下。\n\n完成。"
        val jsCode = """
            const values = [3, 1, 4, 1, 5];
            const max = Math.max.apply(null, values);
            const svg = '<svg xmlns="http://www.w3.org/2000/svg" width="120" height="60"><rect width="120" height="60" fill="#e3f2fd"/><text x="12" y="36" font-size="18">max=' + max + '</text></svg>';
            print(aict.drawSvg({ title: '最大值', svg: svg }));
            print(aict.draft(${JsonPrimitive(draftContent)}));
            print(aict.addAssets({ asset_id: 'svg_001_01', above: '图表见下。', below: '完成。' }));
            print(aict.reply());
        """.trimIndent()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            if (body.contains("请为以下对话生成一个会话标题")) {
                val chunks = listOf(
                    """{"choices":[{"delta":{"content":"仅 JS 模式测试"}}]}""",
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
            // 仅 JS 调用模式：模型只能拿到 run_js；一次 run_js 内完成画图 → 草稿 → 插图 → 发布
            val chunks: List<String> = if (n == 1) {
                listOf(
                    toolCallChunk("call_js", "run_js", buildJsonObject { put("code", jsCode) }.toString()),
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    """{"choices":[],"usage":{"prompt_tokens":20,"completion_tokens":20,"total_tokens":40}}""",
                    "[DONE]",
                )
            } else {
                listOf(
                    """{"choices":[{"delta":{"content":"不应再请求模型"}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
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
            waitText("调用：两者")

            // 切换会话级调用方式为「仅 JS 调用」
            rule.waitForIdle()
            for (attempt in 0 until 3) {
                rule.onNode(hasText("调用：两者") and hasClickAction()).performClick()
                rule.waitForIdle()
                val opened = runCatching {
                    rule.waitUntil(timeoutMillis = 2_000) { exists("仅 JS 调用") }
                }.isSuccess
                if (opened) break
            }
            assertTrue("调用方式下拉菜单应能打开", exists("仅 JS 调用"))
            clickExact("仅 JS 调用")
            rule.waitForIdle()
            waitText("调用：仅 JS")

            rule.onNode(hasSetTextAction()).performTextInput("算一下并画图")
            rule.onNodeWithContentDescription("发送").performClick()
            rule.waitForIdle()

            waitText("JS 模式", timeout = 25_000)
            waitText("图表见下。", timeout = 10_000)
            waitText("完成。", timeout = 10_000)
            waitText("svg_001_01", timeout = 10_000)

            // 流程在第一次 run_js 内通过 aict.reply() 结束，不应再请求模型
            assertEquals(1, callCount.get())
            val body1 = Json.parseToJsonElement(requestBodies[0]).jsonObject
            val toolNames = body1["tools"]!!.jsonArray.map {
                it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
            }
            assertEquals("仅 JS 调用模式应只下发 run_js", listOf("run_js"), toolNames)
            val system = body1["messages"]!!.jsonArray.map { it.jsonObject }
                .first { it["role"]!!.jsonPrimitive.content == "system" }["content"]!!.jsonPrimitive.content
            assertTrue("提示词应说明只允许 JS 调用", system.contains("只允许通过 JS 调用工具"))
            assertTrue("提示词应包含 aict SDK 说明", system.contains("aict"))
        } finally {
            server.stop(0)
        }
    }
}
