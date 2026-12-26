package com.aichat.terminal

import android.app.Application
import android.content.Context
import android.os.Looper
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.SearchMode
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 插件观察钩子：
 * - onContextBuild 在请求上下文规划完成后收到预算/分区/瘦身状态；
 * - onError 在工具失败与模型请求失败时分别收到 stage=tool / stage=model。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PluginHooksTest {
    private lateinit var app: Application
    private lateinit var vm: AppViewModel
    private val pluginId = "com.aict.hooktest"
    private var server: HttpServer? = null
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        File(app.filesDir, "data").deleteRecursively()
        File(app.filesDir, "attachments").deleteRecursively()
        File(app.filesDir, "plugins").deleteRecursively()
        File(app.filesDir, "plugin-files").deleteRecursively()
        app.getSharedPreferences("secrets", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("aict_plugin_storage_$pluginId", Context.MODE_PRIVATE).edit().clear().commit()
        vm = AppViewModel(app)
        waitUntil(15_000) { vm.state.value.ready }
        vm.updateSettings { it.copy(aiGenerateTitle = false) }
    }

    @After
    fun tearDown() {
        server?.stop(0)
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

    private fun pluginZip(): ByteArray {
        val main = """
var buildCount = 0;
Aict.registerHook("onContextBuild", function (ctx) {
  buildCount++;
  ctx.storage.set("ctxBuild", JSON.stringify({
    n: buildCount,
    totalTokens: ctx.totalTokens,
    inputBudget: ctx.inputBudget,
    softLimit: ctx.softLimit,
    hardLimit: ctx.hardLimit,
    messageCount: ctx.messageCount,
    sentRounds: ctx.sentRounds,
    needsSummary: ctx.needsSummary,
    slimmed: ctx.slimmed,
    blocked: ctx.blocked,
    modelId: ctx.modelId,
    historyTokens: ctx.historyTokens,
    toolsTokens: ctx.toolsTokens
  }));
  return null;
});
Aict.registerHook("onError", function (ctx) {
  ctx.storage.set("ctxError", JSON.stringify({
    stage: ctx.stage,
    message: ctx.message,
    toolName: ctx.toolName || "",
    modelId: ctx.modelId || ""
  }));
  return null;
});
Aict.registerTool({
  id: "boom", title: "boom", description: "always fails",
  parameters: { type: "object", properties: {} },
  run: function () { throw new Error("tool exploded"); }
});
        """.trimIndent()
        val manifest = """
            {"schemaVersion":1,"id":"$pluginId","name":"钩子观察测试","version":"1.0.0","runtime":"js","entry":"main.js",
             "permissions":["tools","hooks","storage"],"networkDomains":[],"settings":[],"panels":[]}
        """.trimIndent()
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((n, c) in listOf("plugin.json" to manifest, "main.js" to main)) {
                zos.putNextEntry(ZipEntry(n)); zos.write(c.toByteArray(Charsets.UTF_8)); zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun toolCallChunk(callId: String, name: String, args: String): String =
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$callId","type":"function","function":{"name":"$name","arguments":${JsonPrimitive(args)}}}]}}]}"""

    @Test
    fun contextBuildAndErrorHooksFire() {
        val step = AtomicInteger(0)
        val failMode = AtomicBoolean(false)
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { srv ->
            srv.createContext("/v1/chat/completions") { ex ->
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                if (failMode.get()) {
                    val bytes = """{"error":{"message":"server burned"}}""".toByteArray(Charsets.UTF_8)
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(500, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                    return@createContext
                }
                val chunks: List<String> = when (step.getAndIncrement()) {
                    0 -> listOf(
                        toolCallChunk("call_boom", "plugin_com_aict_hooktest_boom", "{}"),
                        """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                        """{"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":3,"total_tokens":13}}""",
                        "[DONE]",
                    )
                    else -> listOf(
                        """{"choices":[{"delta":{"content":"工具报错已处理"}}]}""",
                        """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
                        """{"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":4,"total_tokens":16}}""",
                        "[DONE]",
                    )
                }
                val sse = chunks.joinToString("\n\n") { "data: $it" } + "\n\n"
                val bytes = sse.toByteArray(Charsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "text/event-stream")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { out ->
                    out.write(bytes)
                    out.flush()
                }
            }
            srv.start()
        }

        vm.saveProvider(
            ProviderConfig(
                id = "p-hooks",
                name = "Hooks",
                protocol = ApiProtocol.OPENAI_CHAT,
                baseUrl = "http://127.0.0.1:${server!!.address.port}/v1",
                models = listOf(ModelConfig(id = "m", name = "M")),
            ),
            "sk-test",
        )
        vm.selectModel("p-hooks", "m")
        assertNotNull(vm.currentSelection())

        vm.installPluginBytes(pluginZip())
        waitUntil { vm.state.value.plugins.any { it.id == pluginId } && vm.state.value.plugins.first { it.id == pluginId }.error == null }

        vm.newSession()
        waitUntil { vm.state.value.session != null }
        vm.updateCurrentSession { s ->
            s.copy(
                searchMode = SearchMode.OFF,
                toolDrawSvg = false,
                toolDrawChart = false,
                toolDrawFlow = false,
                toolViewAssets = false,
                toolRunJs = false,
                toolAskUser = false,
                toolRecallContext = false,
                requireDraftMode = false,
            )
        }

        // 第一轮：模型调用插件工具（执行失败 → onError stage=tool），随后正常回答
        assertTrue(vm.send("请调用工具", emptyList()))
        waitUntil(20_000) {
            vm.state.value.streamingSessionId == null &&
                vm.state.value.session?.messages?.lastOrNull()?.content == "工具报错已处理"
        }
        val prefs = app.getSharedPreferences("aict_plugin_storage_$pluginId", Context.MODE_PRIVATE)
        val buildJson = prefs.getString("ctxBuild", null)
        assertNotNull("应触发 onContextBuild 并写入插件存储", buildJson)
        val build = json.parseToJsonElement(buildJson!!).let { it as kotlinx.serialization.json.JsonObject }
        assertTrue("应按请求次数触发（工具调用 + 后续回答至少 2 次）：$buildJson", build["n"]!!.toString().toInt() >= 2)
        assertTrue("应包含预算字段：$buildJson", buildJson.contains("inputBudget") && buildJson.contains("totalTokens"))
        assertTrue("应包含模型信息：$buildJson", buildJson.contains("\"modelId\":\"m\""))
        assertTrue("正常请求 blocked 为空：$buildJson", buildJson.contains("\"blocked\":\"\""))
        assertTrue("应包含工具与历史分区：$buildJson", build.containsKey("toolsTokens") && build.containsKey("historyTokens"))

        val toolErrJson = prefs.getString("ctxError", null)
        assertNotNull("工具失败应触发 onError", toolErrJson)
        assertTrue("错误钩子应记录工具阶段：$toolErrJson", toolErrJson!!.contains("\"stage\":\"tool\""))
        assertTrue("应携带失败工具名：$toolErrJson", toolErrJson.contains("plugin_com_aict_hooktest_boom"))
        assertTrue("应携带错误信息：$toolErrJson", toolErrJson.contains("tool exploded"))

        // 第二轮：模型请求失败（HTTP 500）→ onError stage=model
        failMode.set(true)
        assertTrue(vm.send("这次会失败", emptyList()))
        waitUntil(20_000) {
            vm.state.value.streamingSessionId == null &&
                vm.state.value.session?.messages?.lastOrNull()?.error != null
        }
        val modelErrJson = prefs.getString("ctxError", null)
        assertNotNull(modelErrJson)
        assertTrue("模型失败应触发 onError stage=model：$modelErrJson", modelErrJson!!.contains("\"stage\":\"model\""))
        assertTrue("应携带模型 id：$modelErrJson", modelErrJson.contains("\"modelId\":\"m\""))
    }
}
