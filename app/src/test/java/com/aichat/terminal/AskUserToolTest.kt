package com.aichat.terminal

import android.app.Application
import android.os.Looper
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.ToolCallMode
import com.aichat.terminal.tools.Tooling
import com.aichat.terminal.tools.plugin.PluginDialogAnswer
import com.aichat.terminal.tools.plugin.PluginDialogType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 原生内置工具 ask_user：模型直接调用 → 原生对话框阻塞等待 → 预设选项 / 自定义文本 / 取消。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AskUserToolTest {
    private lateinit var app: Application
    private lateinit var vm: AppViewModel
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val pool = Executors.newSingleThreadExecutor()
    private val pluginId = "com.aict.asknative"

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        File(app.filesDir, "plugins").deleteRecursively()
        File(app.filesDir, "plugin-files").deleteRecursively()
        vm = AppViewModel(app)
        waitUntil(15_000) { vm.state.value.ready }
        // 提供当前模型，插件面板处理器才能经宿主 tools.call 调内置工具
        vm.saveProvider(
            ProviderConfig(
                id = "p-test",
                name = "Test",
                protocol = ApiProtocol.OPENAI_CHAT,
                baseUrl = "http://127.0.0.1",
                models = listOf(ModelConfig(id = "m", name = "M")),
            ),
            null,
        )
        assertTrue(vm.currentSelection() != null)
        vm.installPluginBytes(pluginZip())
        waitUntil(15_000) { vm.state.value.plugins.any { it.id == pluginId } }
    }

    @After
    fun tearDown() {
        pool.shutdownNow()
    }

    private fun pump() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    private fun waitUntil(timeoutMs: Long = 8_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            pump()
            if (cond()) return
            Thread.sleep(20)
        }
        pump()
        assertTrue("等待条件超时", cond())
    }

    private fun pluginZip(): ByteArray {
        val main = """
            AICT.registerPanelHandler("main", function (action, data, ctx) {
              if (action === "preset") {
                return ctx.tools.call("ask_user", { question: "选一个方案", options: ["方案甲", "方案乙"], allowCustom: true, timeoutSeconds: 60 });
              }
              if (action === "custom") {
                return ctx.tools.call("ask_user", { question: "随便说点什么" });
              }
              if (action === "no_custom") {
                return ctx.tools.call("ask_user", { question: "确认继续吗？", options: ["继续", "停止"], allowCustom: false });
              }
              if (action === "cancel") {
                return ctx.tools.call("ask_user", { question: "要取消吗？", options: ["是"], timeoutSeconds: 60 });
              }
              if (action === "runjs_branch") {
                return ctx.tools.call("run_js", { code: "var r = JSON.parse(aict.askUser({question: '选路线', options: ['路线A', '路线B'], timeoutSeconds: 60})); if (!r.answered) { print('no-answer'); } else if (r.choice === '路线B') { print('branch-B:' + r.answer); } else { print('branch-A:' + r.answer); }" });
              }
              return { ok: true };
            });
        """.trimIndent()
        val manifest = """
            {"schemaVersion":1,"id":"$pluginId","name":"问用户原生测试","version":"1.0.0","runtime":"js","entry":"main.js",
             "permissions":["tools","ui","storage"],"panels":[{"id":"main","title":"测试面板","entry":"ui/index.html"}]}
        """.trimIndent()
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((n, c) in listOf("plugin.json" to manifest, "main.js" to main, "ui/index.html" to "<html><body>ask</body></html>")) {
                zos.putNextEntry(ZipEntry(n)); zos.write(c.toByteArray(Charsets.UTF_8)); zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun startPanelCall(action: String): Future<String> =
        pool.submit<String> { vm.pluginPanelInvoke(pluginId, "main", action, "{}") }

    private fun awaitDialog(): String {
        waitUntil(8_000) { vm.state.value.pluginDialog != null }
        return vm.state.value.pluginDialog!!.id
    }

    private fun panelResult(raw: String): JsonObject {
        val env = json.parseToJsonElement(raw).jsonObject
        assertTrue("面板调用应成功：$raw", env["ok"]!!.jsonPrimitive.content.toBoolean())
        return json.parseToJsonElement(env["result"]!!.jsonPrimitive.content).jsonObject
    }

    private fun panelRawResult(raw: String): String {
        val env = json.parseToJsonElement(raw).jsonObject
        assertTrue("面板调用应成功：$raw", env["ok"]!!.jsonPrimitive.content.toBoolean())
        return env["result"]!!.jsonPrimitive.content
    }

    @Test
    fun nativeToolIsOfferedToModelOutsideJsOnlyMode() {
        val model = ModelConfig(id = "m", name = "M")
        val specs = Tooling.specs(AppSettings(), model, searchAvailable = false)
        assertTrue("应包含内置 ask_user 工具", specs.any { it.name == Tooling.ASK_USER })
        val spec = specs.first { it.name == Tooling.ASK_USER }
        assertTrue(spec.parameters.toString().contains("question"))
        assertTrue(spec.parameters.toString().contains("options"))
        assertTrue(Tooling.guidance(specs).contains("ask_user"))
        // 会话级开关关闭后不下发
        val disabled = AppSettings(toolAskUser = false)
        assertFalse(Tooling.specs(disabled, model, searchAvailable = false).any { it.name == Tooling.ASK_USER })

        val jsOnly = Tooling.specs(AppSettings(toolCallMode = ToolCallMode.JS_ONLY), model, searchAvailable = false)
        assertFalse("仅 JS 调用模式下不直接下发 ask_user", jsOnly.any { it.name == Tooling.ASK_USER })
        // run_js 的 aict SDK：支持 ask_user 并在脚本内按回答分支；关闭开关或 DIRECT_ONLY 时不下发
        assertTrue(Tooling.ASK_USER in Tooling.sdkToolNames(AppSettings(), model, searchAvailable = false))
        assertTrue(Tooling.ASK_USER in Tooling.sdkToolNames(AppSettings(toolCallMode = ToolCallMode.JS_ONLY), model, searchAvailable = false))
        assertFalse(Tooling.ASK_USER in Tooling.sdkToolNames(disabled, model, searchAvailable = false))
        assertTrue(Tooling.sdkToolNames(AppSettings(toolCallMode = ToolCallMode.DIRECT_ONLY), model, searchAvailable = false).isEmpty())
        val sdkGuidance = Tooling.guidance(specs, sdkEnabled = true, sdkTools = Tooling.sdkToolNames(AppSettings(), model, false))
        assertTrue("提示词应说明 run_js 内可用 aict.askUser", sdkGuidance.contains("aict.askUser"))
    }

    @Test
    fun askUserBlocksAndReturnsPresetCustomAndCancelAnswers() {
        // 1) 预设选项
        val f1 = startPanelCall("preset")
        val id1 = awaitDialog()
        val s1 = vm.state.value.pluginDialog!!.spec
        assertEquals(PluginDialogType.ASK, s1.type)
        assertEquals("AICT 需要你的回答", s1.title)
        assertEquals("", s1.pluginName)
        assertEquals("选一个方案", s1.message)
        assertEquals(listOf("方案甲", "方案乙"), s1.options.map { it.id })
        assertTrue(s1.allowCustom)
        assertFalse("回答前应保持阻塞", f1.isDone)
        vm.respondPluginDialog(id1, PluginDialogAnswer(confirmed = true, selected = listOf("方案乙")))
        val r1 = panelResult(f1.get(10, TimeUnit.SECONDS))
        assertTrue(r1["answered"]!!.jsonPrimitive.booleanOrNull!!)
        assertFalse(r1["cancelled"]!!.jsonPrimitive.booleanOrNull!!)
        assertEquals("方案乙", r1["answer"]!!.jsonPrimitive.content)
        assertEquals("方案乙", r1["choice"]!!.jsonPrimitive.content)
        assertEquals("[\"方案乙\"]", r1["selected"].toString())
        assertFalse(r1["custom"]!!.jsonPrimitive.booleanOrNull!!)
        waitUntil { vm.state.value.pluginDialog == null }

        // 2) 无预设选项，默认允许自定义文本
        val f2 = startPanelCall("custom")
        val id2 = awaitDialog()
        val s2 = vm.state.value.pluginDialog!!.spec
        assertTrue(s2.options.isEmpty())
        assertTrue(s2.allowCustom)
        assertEquals("请输入回答", s2.placeholder)
        vm.respondPluginDialog(id2, PluginDialogAnswer(confirmed = true, selected = listOf("方案甲"), customText = "方案丙（自定义）"))
        val r2 = panelResult(f2.get(10, TimeUnit.SECONDS))
        assertTrue(r2["answered"]!!.jsonPrimitive.booleanOrNull!!)
        assertEquals("方案丙（自定义）", r2["answer"]!!.jsonPrimitive.content)
        assertTrue("自定义文本优先", r2["custom"]!!.jsonPrimitive.booleanOrNull!!)
        assertEquals("", r2["choice"]!!.jsonPrimitive.content)
        assertEquals("[]", r2["selected"].toString())
        waitUntil { vm.state.value.pluginDialog == null }

        // 3) allowCustom=false：只能从选项里选
        val f3 = startPanelCall("no_custom")
        val id3 = awaitDialog()
        val s3 = vm.state.value.pluginDialog!!.spec
        assertFalse(s3.allowCustom)
        assertEquals(listOf("继续", "停止"), s3.options.map { it.label })
        vm.respondPluginDialog(id3, PluginDialogAnswer(confirmed = true, selected = listOf("停止")))
        val r3 = panelResult(f3.get(10, TimeUnit.SECONDS))
        assertEquals("停止", r3["answer"]!!.jsonPrimitive.content)
        waitUntil { vm.state.value.pluginDialog == null }

        // 4) 用户取消：answered=false + 明确 note，避免模型编造答案
        val f4 = startPanelCall("cancel")
        val r4 = run {
            val id4 = awaitDialog()
            vm.respondPluginDialog(id4, PluginDialogAnswer(confirmed = false, cancelled = true))
            panelResult(f4.get(10, TimeUnit.SECONDS))
        }
        assertFalse(r4["answered"]!!.jsonPrimitive.booleanOrNull!!)
        assertTrue(r4["cancelled"]!!.jsonPrimitive.booleanOrNull!!)
        assertFalse(r4["timedOut"]!!.jsonPrimitive.booleanOrNull!!)
        assertEquals("", r4["answer"]!!.jsonPrimitive.content)
        assertTrue(r4["note"]!!.jsonPrimitive.content.contains("取消"))
    }

    @Test
    fun runJsCanCallAskUserAndBranchInsideScript() {
        val f = startPanelCall("runjs_branch")
        val id = awaitDialog()
        val s = vm.state.value.pluginDialog!!.spec
        assertEquals("选路线", s.message)
        assertEquals(listOf("路线A", "路线B"), s.options.map { it.label })
        assertTrue(s.allowCustom)
        assertFalse("run_js 应阻塞等待用户回答", f.isDone)
        vm.respondPluginDialog(id, PluginDialogAnswer(confirmed = true, selected = listOf("路线B")))
        val text = panelRawResult(f.get(15, TimeUnit.SECONDS))
        assertTrue("应在同一个 run_js 脚本内按回答走 B 分支：$text", text.contains("branch-B:路线B"))
        assertFalse("不应走 A 分支：$text", text.contains("branch-A"))
    }
}
