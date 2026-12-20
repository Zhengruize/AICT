package com.aichat.terminal

import com.aichat.terminal.tools.JsRunner
import com.aichat.terminal.tools.JsToolBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsRunnerTest {

    @Test
    fun runsArithmeticAndPrint() {
        val out = JsRunner.run(
            """
            print(2 + 3 * 4);
            print(Math.sqrt(144));
            console.log("面积", Math.round(Math.PI * 10 * 10 * 100) / 100);
            """.trimIndent(),
        ).getOrThrow()
        assertEquals("14\n12\n面积 314.16", out.trim())
    }

    @Test
    fun lastExpressionBecomesResult() {
        val out = JsRunner.run(
            """
            const nums = [12, 45, 7, 30, 88];
            const total = nums.reduce((a, b) => a + b, 0);
            [total, total / nums.length]
            """.trimIndent(),
        ).getOrThrow()
        assertEquals("[182,36.4]", out.trim())

        val plain = JsRunner.run("6 * 7").getOrThrow()
        assertEquals("42", plain.trim())
    }

    @Test
    fun objectsAndJsonAreReadable() {
        val out = JsRunner.run(
            """
            const o = {a: 1, b: [1, 2, 3], s: "hi"};
            console.log(JSON.stringify(o));
            print(o);
            """.trimIndent(),
        ).getOrThrow()
        assertEquals("{\"a\":1,\"b\":[1,2,3],\"s\":\"hi\"}\n{\"a\":1,\"b\":[1,2,3],\"s\":\"hi\"}", out.trim())
    }

    @Test
    fun bigIntKeepsExactPrecision() {
        val out = JsRunner.run("(2n ** 100n).toString()").getOrThrow()
        assertEquals("1267650600228229401496703205376", out.trim())
    }

    @Test
    fun noOutputIsEmptyString() {
        assertEquals("", JsRunner.run("const x = 1 + 1;").getOrThrow())
    }

    @Test
    fun reportsSyntaxAndRuntimeErrorsWithLine() {
        val syntax = JsRunner.run("const a = 1;\nconst b = ;").exceptionOrNull()
        assertTrue(syntax != null)
        assertTrue("应包含出错提示：${syntax?.message}", syntax!!.message!!.contains("JS 执行出错"))
        assertTrue("应包含行号：${syntax.message}", syntax.message!!.contains("第 2 行"))

        val runtime = JsRunner.run("let x = 1;\nnotDefinedFn(x);").exceptionOrNull()
        assertTrue(runtime?.message?.contains("JS 执行出错") == true)
        assertTrue(runtime?.message?.contains("第 2 行") == true)
    }

    @Test
    fun timeoutStopsInfiniteLoop() {
        val started = System.currentTimeMillis()
        val res = JsRunner.run("while (true) {}", timeoutMs = 300)
        val elapsed = System.currentTimeMillis() - started
        assertTrue(res.isFailure)
        assertTrue("超时提示：${res.exceptionOrNull()?.message}", res.exceptionOrNull()?.message?.contains("超时") == true)
        assertTrue("应在合理时间内结束，实际 $elapsed ms", elapsed < 5_000)
    }

    @Test
    fun javaAccessIsBlocked() {
        val direct = JsRunner.run("java.lang.System.currentTimeMillis()")
        assertTrue("不应能访问 Java 类", direct.isFailure)

        val packages = JsRunner.run("Packages.java.lang.System.currentTimeMillis()")
        assertTrue("不应能通过 Packages 访问 Java 类", packages.isFailure)

        val adapter = JsRunner.run("new JavaAdapter(java.lang.Object, {})")
        assertTrue("不应能使用 JavaAdapter", adapter.isFailure)
    }

    @Test
    fun rejectsEmptyOrOversizedCode() {
        assertTrue(JsRunner.run("   ").isFailure)
        assertTrue(JsRunner.run("print(1);\n" + "1 + 1;\n".repeat(6_000)).isFailure)
    }

    @Test
    fun outputIsTruncated() {
        val out = JsRunner.run("for (let i = 0; i < 2000; i++) print('0123456789');").getOrThrow()
        assertTrue("输出应被截断，实际 ${out.length}", out.length < 8_500)
        assertTrue(out.contains("输出过长"))
        assertFalse(out.contains("undefined"))
    }

    @Test
    fun sdkBridgeCallsToolsAndReturnsResultText() {
        val calls = mutableListOf<String>()
        val bridge = JsToolBridge { toolName, paramsJson ->
            calls.add("$toolName::$paramsJson")
            when (toolName) {
                "draw-svg" -> """{"ok":true,"result":"已生成并展示图片（asset_id=svg_001_01，标题：函数图）。"}"""
                "draw-chart" -> """{"ok":true,"result":"已生成并展示图表（asset_id=chart_001_02，类型：line）。"}"""
                "draft" -> """{"ok":true,"result":"草稿已创建（3 字符）。"}"""
                "read_draft" -> """{"ok":true,"result":"当前草稿（3 字符）：正文"}"""
                "edit_draft" -> """{"ok":false,"error":"未找到与 old_string 精确匹配的原文"}"""
                else -> """{"ok":false,"error":"未知工具"}"""
            }
        }
        val out = JsRunner.run(
            """
            const pts = [0, 1, 2].map(i => (i * 10) + ',' + (20 - i * i)).join(' ');
            const svg = `<svg xmlns="http://www.w3.org/2000/svg"><polyline points="${'$'}{pts}"/></svg>`;
            const r1 = aict.drawSvg({ title: "函数图", svg: svg });
            print(r1);
            print(aict.drawChart({ chart_type: "line", labels: ["a", "b"], series: [{ name: "s", values: [1, 2] }] }));
            print(aict.draft("正文"));
            const r2 = aict.readDraft();
            try {
              aict.editDraft({ old_string: "x", new_string: "y" });
            } catch (e) {
              print("捕获：" + e.message);
            }
            print(aict.draw_svg("<svg/>"));
            """.trimIndent(),
            bridge = bridge,
        ).getOrThrow()
        assertTrue(out.contains("已生成并展示图片（asset_id=svg_001_01，标题：函数图）。"))
        assertTrue(out.contains("已生成并展示图表（asset_id=chart_001_02，类型：line）。"))
        assertTrue(out.contains("草稿已创建（3 字符）。"))
        assertTrue(out.contains("捕获：未找到与 old_string 精确匹配的原文"))
        assertEquals("draw-svg", calls[0].substringBefore("::"))
        val params0 = calls[0].substringAfter("::")
        assertTrue("参数应携带标题与 SVG：$params0", params0.contains("\"title\":\"函数图\"") && params0.contains("0,20 10,19 20,16"))
        assertEquals("draw-chart", calls[1].substringBefore("::"))
        assertTrue(calls[1].contains("\"chart_type\":\"line\""))
        assertEquals("draft::{\"content\":\"正文\"}", calls[2])
        assertEquals("read_draft::{}", calls[3])
        assertEquals("edit_draft::{\"old_string\":\"x\",\"new_string\":\"y\"}", calls[4])
        // 别名同样映射到 draw-svg，且字符串参数自动包装为 {svg: ...}
        assertEquals("draw-svg::{\"svg\":\"<svg/>\"}", calls[5])
    }

    @Test
    fun sdkUncaughtErrorFailsAndUnsupportedToolIsRejected() {
        val bridge = JsToolBridge { _, _ -> """{"ok":false,"error":"series 不能为空"}""" }
        val failed = JsRunner.run("aict.drawChart({labels: []});", bridge = bridge).exceptionOrNull()
        assertTrue(failed != null && failed.message!!.contains("series 不能为空"))

        // websearch / view-assets 等不在 SDK 白名单内，即使直接调用内部桥也会被拒绝
        val out = JsRunner.run(
            "const r = JSON.parse(__aict_call('websearch', '{}')); print(r.ok + '|' + r.error);",
            bridge = bridge,
        ).getOrThrow()
        assertTrue(out.startsWith("false|"))
        assertTrue(out.contains("websearch"))

        // 会话里未启用的工具：即使 JS 直接调用 SDK 方法也会被拒绝
        val okBridge = JsToolBridge { _, _ -> """{"ok":true,"result":"ok"}""" }
        val restricted = JsRunner.run(
            "try { aict.drawSvg('<svg/>'); } catch (e) { print(e.message); } print(aict.draft('正文'));",
            bridge = okBridge,
            allowedToolNames = setOf("draft"),
        ).getOrThrow()
        assertTrue("应提示未启用：$restricted", restricted.contains("无法调用「draw-svg」"))
        assertTrue(restricted.trim().endsWith("ok"))
    }
}
