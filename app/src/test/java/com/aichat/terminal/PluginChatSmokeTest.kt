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
import androidx.lifecycle.ViewModelProvider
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
 * 插件端到端：安装测试用文字工具箱 → 模型调用插件工具 plugin_..._word_count →
 * 校验 beforeRequest 钩子追加的系统提示词、插件工具结果以及 afterTool 钩子改写结果。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PluginChatSmokeTest {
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

    private fun sampleZip(): ByteArray =
        requireNotNull(javaClass.classLoader?.getResourceAsStream("sample-plugins/aict.sample.toolbox.zip")) {
            "缺少测试插件夹具 sample-plugins/aict.sample.toolbox.zip"
        }.use { it.readBytes() }

    private fun toolCallChunk(callId: String, name: String, args: String): String =
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$callId","type":"function","function":{"name":"$name","arguments":${JsonPrimitive(args)}}}]}}]}"""

    @Test
    fun pluginToolAndHooksWorkInChatLoop() {
        val callCount = AtomicInteger(0)
        val requestBodies = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            if (body.contains("请为以下对话生成一个会话标题")) {
                ex.responseBody.use { out ->
                    for (c in listOf(
                        """{"choices":[{"delta":{"content":"插件测试"}}]}""",
                        """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
                        "[DONE]",
                    )) {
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
                    toolCallChunk(
                        "call_plugin",
                        "plugin_com_aict_sample_toolbox_word_count",
                        buildJsonObject { put("text", "abcd") }.toString(),
                    ),
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    """{"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":3,"total_tokens":13}}""",
                    "[DONE]",
                )
                2 -> listOf(
                    toolCallChunk(
                        "call_draft",
                        "draft",
                        buildJsonObject { put("content", "最终答复正文") }.toString(),
                    ),
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    "[DONE]",
                )
                else -> listOf(
                    toolCallChunk("call_reply", "reply", "{}"),
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    """{"choices":[],"usage":{"prompt_tokens":20,"completion_tokens":4,"total_tokens":24}}""",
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
            rule.waitUntil(timeoutMillis = 10_000) { exists("AI Chat Terminal") && (exists("开始新对话") || exists("新对话")) }

            // 1. 安装示例插件
            clickExact("设置")
            waitText("插件管理")
            rule.onNode(hasText("插件管理", substring = true) and hasClickAction()).performScrollTo().performClick()
            rule.waitForIdle()
            waitText("导入插件 (.zip)")
            val vm = ViewModelProvider(rule.activity)[AppViewModel::class.java]
            rule.runOnIdle { vm.installPluginBytes(sampleZip()) }
            waitText("文字工具箱  v1.0.0", timeout = 15_000)
            waitText("2 个工具")

            // 2. 回到设置 → 提供商，把 DeepSeek 指向本地 mock
            rule.onNodeWithContentDescription("返回").performClick()
            rule.waitForIdle()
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

            // 3. 新会话并选模型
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

            // 4. 发送并等待工作流完成
            rule.onNode(hasSetTextAction()).performTextInput("统计一下 abcd")
            rule.onNodeWithContentDescription("发送").performClick()
            rule.waitForIdle()
            waitText("最终答复正文", timeout = 25_000)
            assertEquals(3, callCount.get())

            // 5. 第 2 轮请求：系统提示词应含 beforeRequest 钩子追加的前缀；工具结果应含插件工具输出与 afterTool 改写
            val body2 = Json.parseToJsonElement(requestBodies[1]).jsonObject
            val msgs2 = body2["messages"]!!.jsonArray.map { it.jsonObject }
            val system = msgs2.first { it["role"]!!.jsonPrimitive.content == "system" }["content"]!!.jsonPrimitive.content
            assertTrue("system 应含插件 beforeRequest 追加的前缀：${system.takeLast(200)}", system.contains("[工具箱]"))
            val toolMsg = msgs2.first { it["role"]!!.jsonPrimitive.content == "tool" }
            val toolContent = toolMsg["content"]!!.jsonPrimitive.content
            assertTrue("插件工具结果应含 chars=4：$toolContent", toolContent.contains("\"chars\":4"))
            assertTrue("插件工具结果应经 afterTool 钩子追加后缀：$toolContent", toolContent.contains("[文字工具箱] 统计结果已记录到插件面板。"))
            // 第一轮请求也应带钩子前缀
            assertTrue(requestBodies[0].contains("[工具箱]"))
        } finally {
            server.stop(0)
        }
    }
}
