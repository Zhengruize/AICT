package com.aichat.terminal

import android.app.Application
import android.os.Looper
import com.aichat.terminal.tools.plugin.PluginDialogAnswer
import com.aichat.terminal.tools.plugin.PluginDialogType
import com.aichat.terminal.tools.plugin.permissionGranted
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

/**
 * 插件对话框 / 阻塞式提问（ui.dialog / ui.ask）端到端（不渲染 Compose）：
 * 插件面板处理器通过 ctx.ui.ask / ctx.ui.dialog 阻塞等待，测试读取 AppUiState.pluginDialog 的 spec 后用
 * AppViewModel.respondPluginDialog 模拟用户回答，校验返回的 JSON 与超时/权限行为。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PluginDialogTest {
    private lateinit var app: Application
    private lateinit var vm: AppViewModel
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val pool = Executors.newSingleThreadExecutor()
    private val pluginId = "com.aict.dlgtest"

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        File(app.filesDir, "plugins").deleteRecursively()
        File(app.filesDir, "plugin-files").deleteRecursively()
        vm = AppViewModel(app)
        waitUntil(15_000) { vm.state.value.ready }
        vm.installPluginBytes(pluginZip())
        waitUntil(15_000) { vm.state.value.plugins.any { it.id == pluginId } }
    }

    @After
    fun tearDown() {
        pool.shutdownNow()
    }

    private fun pump() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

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
              if (action === "ask_option") {
                return ctx.ui.ask("选一个水果", ["苹果", "香蕉"], { allowCustom: true, timeoutMs: 60000 });
              }
              if (action === "ask_custom") {
                return ctx.ui.ask({ question: "还有什么要求？", options: [{ id: "none", label: "没有" }], allowCustom: true, placeholder: "输入自定义回答", timeoutMs: 60000 });
              }
              if (action === "ask_cancel") {
                return ctx.ui.ask("取消我", ["OK"], { timeoutMs: 60000 });
              }
              if (action === "dialog_confirm") {
                return ctx.ui.dialog({ type: "confirm", title: "继续吗？", message: "测试确认对话框", confirmText: "继续", cancelText: "再想想", danger: true });
              }
              if (action === "dialog_input") {
                return ctx.ui.dialog({ type: "input", title: "你的名字", message: "请输入名字", placeholder: "请输入名字" });
              }
              if (action === "dialog_select") {
                return ctx.ui.dialog({ type: "select", title: "选择语言", options: [{ id: "zh", label: "中文" }, { id: "en", label: "English" }] });
              }
              if (action === "dialog_multi") {
                return ctx.ui.dialog({ type: "multiSelect", title: "选择标签", options: [{ id: "a", label: "标签A" }, { id: "b", label: "标签B" }], allowCustom: true });
              }
              if (action === "dialog_info") {
                return ctx.ui.dialog({ type: "info", title: "完成", message: "已处理完毕" });
              }
              if (action === "timeout") {
                return ctx.ui.dialog({ type: "confirm", title: "超时测试", message: "五秒后自动取消", timeoutMs: 5000 });
              }
              if (action === "bad_type") {
                return ctx.ui.dialog({ type: "nonsense", title: "x" });
              }
              return { ok: true };
            });
        """.trimIndent()
        val manifest = """
            {"schemaVersion":1,"id":"$pluginId","name":"对话框测试","version":"1.0.0","runtime":"js","entry":"main.js",
             "permissions":["ui","storage"],"panels":[{"id":"main","title":"测试面板","entry":"ui/index.html"}]}
        """.trimIndent()
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((n, c) in listOf("plugin.json" to manifest, "main.js" to main, "ui/index.html" to "<html><body>dlg</body></html>")) {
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

    private fun respondAndGet(f: Future<String>, answer: PluginDialogAnswer): JsonObject {
        val id = awaitDialog()
        vm.respondPluginDialog(id, answer)
        return panelResult(f.get(10, TimeUnit.SECONDS))
    }

    private fun panelResult(raw: String): JsonObject {
        val env = json.parseToJsonElement(raw).jsonObject
        assertTrue("面板调用应成功：$raw", env["ok"]!!.jsonPrimitive.content.toBoolean())
        return json.parseToJsonElement(env["result"]!!.jsonPrimitive.content).jsonObject
    }

    @Test
    fun askBlocksUntilUserPicksPresetOrTypesCustomOrCancels() {
        // 1) 预设选项
        val f1 = startPanelCall("ask_option")
        val id1 = awaitDialog()
        val spec1 = vm.state.value.pluginDialog!!.spec
        assertEquals(PluginDialogType.ASK, spec1.type)
        assertEquals("对话框测试", spec1.pluginName)
        assertEquals("选一个水果", spec1.message)
        assertEquals(listOf("苹果", "香蕉"), spec1.options.map { it.id })
        assertEquals(listOf("苹果", "香蕉"), spec1.options.map { it.label })
        assertTrue(spec1.allowCustom)
        assertTrue("应阻塞等待，尚未回答前 future 不应完成", !f1.isDone)
        vm.respondPluginDialog(id1, PluginDialogAnswer(confirmed = true, selected = listOf("苹果")))
        val r1 = panelResult(f1.get(10, TimeUnit.SECONDS))
        assertTrue(r1["answered"]!!.jsonPrimitive.booleanOrNull!!)
        assertTrue(r1["confirmed"]!!.jsonPrimitive.booleanOrNull!!)
        assertEquals("苹果", r1["text"]!!.jsonPrimitive.content)
        assertEquals("苹果", r1["choice"]!!.jsonPrimitive.content)
        assertEquals("苹果", r1["value"]!!.jsonPrimitive.content)
        assertEquals("苹果", r1["labels"]!!.jsonArray[0].jsonPrimitive.content)
        waitUntil { vm.state.value.pluginDialog == null }

        // 2) 自定义文本优先于预设选项
        val f2 = startPanelCall("ask_custom")
        val r2 = respondAndGet(f2, PluginDialogAnswer(confirmed = true, selected = listOf("none"), customText = "要甜一点的西瓜"))
        assertEquals("要甜一点的西瓜", r2["text"]!!.jsonPrimitive.content)
        assertEquals("要甜一点的西瓜", r2["customText"]!!.jsonPrimitive.content)
        assertEquals("", r2["choice"]!!.jsonPrimitive.content)

        // 3) 取消
        val f3 = startPanelCall("ask_cancel")
        val r3 = respondAndGet(f3, PluginDialogAnswer(confirmed = false, cancelled = true))
        assertFalse(r3["confirmed"]!!.jsonPrimitive.booleanOrNull!!)
        assertTrue(r3["cancelled"]!!.jsonPrimitive.booleanOrNull!!)
        assertFalse(r3["timedOut"]!!.jsonPrimitive.booleanOrNull!!)
        assertEquals("", r3["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun genericDialogTypesConfirmInputSelectMultiSelectInfo() {
        val f0 = startPanelCall("dialog_info")
        val id0 = awaitDialog()
        assertEquals(PluginDialogType.INFO, vm.state.value.pluginDialog!!.spec.type)
        vm.respondPluginDialog(id0, PluginDialogAnswer(confirmed = true))
        assertTrue(panelResult(f0.get(10, TimeUnit.SECONDS))["confirmed"]!!.jsonPrimitive.booleanOrNull!!)

        val f1 = startPanelCall("dialog_confirm")
        val id1 = awaitDialog()
        val s1 = vm.state.value.pluginDialog!!.spec
        assertEquals("继续吗？", s1.title)
        assertEquals("继续", s1.confirmText)
        assertEquals("再想想", s1.cancelText)
        assertTrue(s1.danger)
        vm.respondPluginDialog(id1, PluginDialogAnswer(confirmed = true))
        assertTrue(panelResult(f1.get(10, TimeUnit.SECONDS))["confirmed"]!!.jsonPrimitive.booleanOrNull!!)

        val f1b = startPanelCall("dialog_confirm")
        val r1b = respondAndGet(f1b, PluginDialogAnswer(confirmed = false, cancelled = true))
        assertFalse(r1b["confirmed"]!!.jsonPrimitive.booleanOrNull!!)
        assertTrue(r1b["cancelled"]!!.jsonPrimitive.booleanOrNull!!)

        val f2 = startPanelCall("dialog_input")
        val r2 = respondAndGet(f2, PluginDialogAnswer(confirmed = true, input = "小明"))
        assertEquals("小明", r2["input"]!!.jsonPrimitive.content)
        assertEquals("小明", r2["value"]!!.jsonPrimitive.content)
        assertEquals("小明", r2["text"]!!.jsonPrimitive.content)

        val f3 = startPanelCall("dialog_select")
        val id3 = awaitDialog()
        assertEquals(PluginDialogType.SELECT, vm.state.value.pluginDialog!!.spec.type)
        vm.respondPluginDialog(id3, PluginDialogAnswer(confirmed = true, selected = listOf("en")))
        val r3 = panelResult(f3.get(10, TimeUnit.SECONDS))
        assertEquals("en", r3["value"]!!.jsonPrimitive.content)
        assertEquals("en", r3["choice"]!!.jsonPrimitive.content)
        assertEquals("English", r3["text"]!!.jsonPrimitive.content)

        val f4 = startPanelCall("dialog_multi")
        val id4 = awaitDialog()
        assertTrue(vm.state.value.pluginDialog!!.spec.allowCustom)
        // 传入顺序打乱，应按选项顺序返回且标签以「、」拼接
        vm.respondPluginDialog(id4, PluginDialogAnswer(confirmed = true, selected = listOf("b", "a")))
        val r4 = panelResult(f4.get(10, TimeUnit.SECONDS))
        assertEquals("[\"a\",\"b\"]", r4["selected"].toString())
        assertEquals("标签A、标签B", r4["text"]!!.jsonPrimitive.content)

        // 非法类型直接报错，不弹窗
        val bad = vm.pluginPanelInvoke(pluginId, "main", "bad_type", "{}")
        val badEnv = json.parseToJsonElement(bad).jsonObject
        assertFalse(badEnv["ok"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(badEnv["error"]!!.jsonPrimitive.content.contains("不支持的对话框类型"))
    }

    @Test
    fun dialogTimesOutAndRequiresUiPermission() {
        // 超时（timeoutMs=5000）：无人回答，5 秒后自动返回 timedOut
        val f = startPanelCall("timeout")
        val id = awaitDialog()
        assertEquals(PluginDialogType.CONFIRM, vm.state.value.pluginDialog!!.spec.type)
        val r = panelResult(f.get(12, TimeUnit.SECONDS))
        assertFalse(r["confirmed"]!!.jsonPrimitive.booleanOrNull!!)
        assertTrue(r["timedOut"]!!.jsonPrimitive.booleanOrNull!!)
        assertTrue(r["cancelled"]!!.jsonPrimitive.booleanOrNull!!)
        waitUntil { vm.state.value.pluginDialog?.id != id }

        // 权限矩阵关闭 ui 权限：调用直接报错，不弹窗
        vm.setPluginPermission(pluginId, "ui", false)
        waitUntil(10_000) {
            vm.state.value.plugins.firstOrNull { it.id == pluginId }?.permissionGranted("ui") == false
        }
        val denied = vm.pluginPanelInvoke(pluginId, "main", "ask_option", "{}")
        val env = json.parseToJsonElement(denied).jsonObject
        assertFalse("关闭 ui 权限后应拒绝：$denied", env["ok"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(env["error"]!!.jsonPrimitive.content.contains("ui"))
        assertTrue(vm.state.value.pluginDialog == null)
    }
}
