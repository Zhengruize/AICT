package com.aichat.terminal

import com.aichat.terminal.tools.plugin.PluginHostBridge
import com.aichat.terminal.tools.plugin.PluginJsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 常驻 JS 引擎：跨调用状态保留、串行执行、超时后重建作用域。 */
class PluginJsEngineTest {

    private val script = """
var counter = 0;
Aict.registerTool({
  id: "ping", title: "ping", parameters: { type: "object", properties: {} },
  run: function () { counter++; return "pong:" + counter; }
});
Aict.registerTool({
  id: "spin", title: "spin", parameters: { type: "object", properties: {} },
  run: function () { while (true) {} }
});
    """.trimIndent()

    private fun bridge(): PluginHostBridge = PluginHostBridge { method, _ ->
        when (method) {
            "getConfig" -> "{}"
            "storageGet", "storageRemove" -> "ok"
            "http" -> """{"ok":false,"error":"no network"}"""
            "registerTool", "registerHook", "storageSet", "log", "notify" -> "ok"
            else -> "ok"
        }
    }

    @Test
    fun statePersistsAndTimeoutResetsScope() {
        val engine = PluginJsEngine(script, bridge = bridge())
        try {
            val desc = engine.call("describe", "{}", timeoutMs = 3_000).getOrThrow()
            assertTrue("describe 应返回 ok：$desc", desc.contains("\"ok\":true"))

            val first = engine.call("tool", """{"id":"ping","args":{}}""", timeoutMs = 3_000).getOrThrow()
            val second = engine.call("tool", """{"id":"ping","args":{}}""", timeoutMs = 3_000).getOrThrow()
            assertTrue("顶层变量应跨调用保留：$first", first.contains("pong:1"))
            assertTrue("顶层变量应跨调用保留：$second", second.contains("pong:2"))

            // 执行超时应中止并在下一次调用重建作用域
            val started = System.currentTimeMillis()
            val spin = engine.call("tool", """{"id":"spin","args":{}}""", timeoutMs = 500)
            assertTrue("死循环应超时失败", spin.isFailure)
            assertTrue("超时提示：${spin.exceptionOrNull()?.message}", spin.exceptionOrNull()!!.message!!.contains("超时"))
            assertTrue("超时应在合理时间内返回", System.currentTimeMillis() - started < 4_000)

            val afterReset = engine.call("tool", """{"id":"ping","args":{}}""", timeoutMs = 3_000).getOrThrow()
            assertTrue("超时后作用域应重建（计数从 1 重新开始）：$afterReset", afterReset.contains("pong:1"))

            // 未知模式/脚本错误应返回失败而不是抛出
            val bad = engine.call("no-such-mode", "{}", timeoutMs = 2_000).getOrThrow()
            assertTrue("未知模式应由插件分发器返回错误信封：$bad", bad.contains("\"ok\":false"))
        } finally {
            engine.close()
        }
        // 关闭后调用应失败
        val closed = engine.call("tool", """{"id":"ping","args":{}}""", timeoutMs = 1_000)
        assertTrue(closed.isFailure)
        assertFalse(closed.getOrNull()?.contains("pong") == true)
        assertEquals(false, engine.call("describe", "{}", 1_000).isSuccess)
    }
}
