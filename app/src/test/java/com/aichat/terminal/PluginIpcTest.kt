package com.aichat.terminal

import android.content.Context
import com.aichat.terminal.tools.plugin.PluginManager
import com.aichat.terminal.tools.plugin.permissionGranted
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 插件间通信（V6）：
 * - 事件广播 emit/on 有序投递、载荷与 from 字段；
 * - 点对点调用 expose/callPlugin 与清单 provides / consumes 白名单；
 * - ipc 权限与逐事件/逐通道功能开关；
 * - 循环调用检测、载荷上限、清单白名单格式校验。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PluginIpcTest {
    private lateinit var context: Context
    private lateinit var manager: PluginManager
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        File(context.filesDir, "plugins").deleteRecursively()
        listOf("com.aict.ipc.producer", "com.aict.ipc.consumer").forEach {
            context.getSharedPreferences("aict_plugin_storage_$it", Context.MODE_PRIVATE).edit().clear().commit()
        }
        manager = PluginManager(context)
        manager.loadAll()
    }

    private fun zipOf(files: Map<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((name, content) in files) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun plugin(
        id: String,
        main: String,
        permissions: String = """["ipc","tools","hooks","storage"]""",
        provides: String = "[]",
        consumesEvents: String = "[]",
        consumesCalls: String = "[]",
    ): ByteArray = zipOf(
        mapOf(
            "plugin.json" to """
            {
              "schemaVersion": 1,
              "id": "$id",
              "name": "$id",
              "version": "1.0.0",
              "author": "tester",
              "description": "ipc test",
              "runtime": "js",
              "entry": "main.js",
              "permissions": $permissions,
              "provides": $provides,
              "consumes": { "events": $consumesEvents, "calls": $consumesCalls }
            }
            """.trimIndent(),
            "main.js" to main,
        ),
    )

    private fun waitUntil(timeoutMs: Long = 8_000, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(20)
        }
        return cond()
    }

    private fun ticksOfConsumer(): List<String> {
        val raw = context.getSharedPreferences("aict_plugin_storage_com.aict.ipc.consumer", Context.MODE_PRIVATE)
            .getString("ticks", null) ?: return emptyList()
        return json.parseToJsonElement(raw).jsonArray.map { it.toString().trim('"') }
    }

    @Test
    fun emitsOrderedEventsAndDeliversToSubscriber() {
        val producer = plugin(
            "com.aict.ipc.producer",
            """
            AICT.registerTool({
              id: "push", title: "推送", description: "广播事件",
              parameters: { type: "object", properties: { count: { type: "number" } } },
              run: function (args, ctx) {
                for (var i = 0; i < args.count; i++) { ctx.emit("com.aict.tick", { n: i }); }
                return { sent: args.count };
              }
            });
            """.trimIndent(),
        )
        val consumer = plugin(
            "com.aict.ipc.consumer",
            """
            AICT.on("com.aict.tick", function (ctx) {
              var list = JSON.parse(ctx.storage.get("ticks") || "[]");
              list.push(ctx.payload.n + ":" + ctx.from);
              ctx.storage.set("ticks", JSON.stringify(list));
            });
            """.trimIndent(),
            consumesEvents = """["com.aict.tick"]""",
        )
        manager.installFromBytes(producer).getOrThrow()
        manager.installFromBytes(consumer).getOrThrow()

        val info = manager.pluginInfo("com.aict.ipc.consumer")!!
        assertEquals(listOf("com.aict.tick"), info.ipcEvents)
        assertTrue(info.permissionGranted("ipc"))

        manager.executeTool("plugin_com_aict_ipc_producer_push", """{"count":5}""").getOrThrow()
        assertTrue("订阅者应收到全部 5 条有序事件", waitUntil { ticksOfConsumer().size == 5 })
        assertEquals("0:com.aict.ipc.producer", ticksOfConsumer()[0])
        assertEquals("4:com.aict.ipc.producer", ticksOfConsumer()[4])

        // 关闭订阅事件开关后不再投递
        manager.setFeatureEnabled("com.aict.ipc.consumer", "ipcEvent", "com.aict.tick", false).getOrThrow()
        manager.executeTool("plugin_com_aict_ipc_producer_push", """{"count":2}""").getOrThrow()
        Thread.sleep(300)
        assertEquals(5, ticksOfConsumer().size)
    }

    @Test
    fun exposeAndCallPluginWithWhitelistAndFeatureSwitch() {
        val producer = plugin(
            "com.aict.ipc.producer",
            """
            AICT.expose("upper", function (args, ctx) {
              return { text: String(args.text || "").toUpperCase(), from: ctx.from };
            });
            """.trimIndent(),
            provides = """["upper"]""",
        )
        val consumer = plugin(
            "com.aict.ipc.consumer",
            """
            AICT.registerTool({
              id: "call", title: "调用", description: "调用对方通道",
              parameters: { type: "object", properties: { text: { type: "string" } } },
              run: function (args, ctx) {
                return ctx.callPlugin("com.aict.ipc.producer", "upper", { text: args.text });
              }
            });
            """.trimIndent(),
            consumesCalls = """["com.aict.ipc.producer/upper"]""",
        )
        manager.installFromBytes(producer).getOrThrow()
        manager.installFromBytes(consumer).getOrThrow()

        assertEquals(listOf("upper"), manager.pluginInfo("com.aict.ipc.producer")!!.ipcChannels)
        val out = manager.executeTool("plugin_com_aict_ipc_consumer_call", """{"text":"hello"}""").getOrThrow()
        assertTrue("预期大写文本，实际 $out", out.contains("\"text\":\"HELLO\""))
        assertTrue("预期包含 from，实际 $out", out.contains("\"from\":\"com.aict.ipc.consumer\""))

        // 通道功能开关关闭后，调用失败
        manager.setFeatureEnabled("com.aict.ipc.producer", "ipcChannel", "upper", false).getOrThrow()
        val blocked = manager.executeTool("plugin_com_aict_ipc_consumer_call", """{"text":"hello"}""")
        assertTrue(blocked.isFailure)
        assertTrue("预期通道已关闭，实际 ${blocked.exceptionOrNull()?.message}", blocked.exceptionOrNull()!!.message!!.contains("关闭"))
    }

    @Test
    fun forbidsUndeclaredConsumesAndDisablesIpcPermission() {
        val producer = plugin(
            "com.aict.ipc.producer",
            """AICT.expose("ping", function (args, ctx) { return "pong"; });""".trimIndent(),
            provides = """["ping"]""",
        )
        val consumer = plugin(
            "com.aict.ipc.consumer",
            """
            AICT.registerTool({
              id: "call", title: "调用", description: "调用",
              parameters: { type: "object", properties: {} },
              run: function (args, ctx) { return ctx.callPlugin("com.aict.ipc.producer", "ping", {}); }
            });
            """.trimIndent(),
            consumesCalls = "[]",
        )
        manager.installFromBytes(producer).getOrThrow()
        manager.installFromBytes(consumer).getOrThrow()

        val denied = manager.executeTool("plugin_com_aict_ipc_consumer_call", "{}")
        assertTrue(denied.isFailure)
        assertTrue(denied.exceptionOrNull()!!.message!!.contains("consumes.calls"))

        // 声明白名单后成功
        manager.setPermission("com.aict.ipc.consumer", "ipc", false).getOrThrow()
        val denied2 = manager.executeTool("plugin_com_aict_ipc_consumer_call", "{}")
        assertTrue(denied2.isFailure)
    }

    @Test
    fun rejectsReservedEventNamesAndOversizedPayload() {
        val producer = plugin(
            "com.aict.ipc.producer",
            """
            AICT.registerTool({
              id: "push", title: "推送", description: "广播",
              parameters: { type: "object", properties: { event: { type: "string" }, big: { type: "boolean" } } },
              run: function (args, ctx) {
                if (args.big) { ctx.emit("com.aict.big", { data: new Array(70000).join("x") }); return "big"; }
                ctx.emit(args.event, { v: 1 });
                return "ok";
              }
            });
            """.trimIndent(),
        )
        manager.installFromBytes(producer).getOrThrow()
        val reserved = manager.executeTool("plugin_com_aict_ipc_producer_push", """{"event":"onReply"}""")
        assertTrue(reserved.isFailure)
        assertTrue(reserved.exceptionOrNull()!!.message!!.contains("事件名不合法"))
        val big = manager.executeTool("plugin_com_aict_ipc_producer_push", """{"big":true}""")
        assertTrue(big.isFailure)
        assertTrue(big.exceptionOrNull()!!.message!!.contains("载荷过长"))
    }

    @Test
    fun detectsCallCycleAndRejectsInvalidManifests() {
        val a = plugin(
            "com.aict.ipc.producer",
            """
            AICT.expose("toB", function (args, ctx) {
              return ctx.callPlugin("com.aict.ipc.consumer", "toA", {});
            });
            """.trimIndent(),
            provides = """["toB"]""",
            consumesCalls = """["com.aict.ipc.consumer/toA"]""",
        )
        val b = plugin(
            "com.aict.ipc.consumer",
            """
            AICT.expose("toA", function (args, ctx) {
              return ctx.callPlugin("com.aict.ipc.producer", "toB", {});
            });
            AICT.registerTool({
              id: "start", title: "开始", description: "触发环",
              parameters: { type: "object", properties: {} },
              run: function (args, ctx) { return ctx.callPlugin("com.aict.ipc.producer", "toB", {}); }
            });
            """.trimIndent(),
            provides = """["toA"]""",
            consumesCalls = """["com.aict.ipc.producer/toB"]""",
        )
        manager.installFromBytes(a).getOrThrow()
        manager.installFromBytes(b).getOrThrow()
        val res = manager.executeTool("plugin_com_aict_ipc_consumer_start", "{}")
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()!!.message!!.contains("循环调用"))

        // 清单白名单格式校验
        val badProvide = plugin(
            "com.aict.ipc.producer",
            "AICT.expose(\"x\", function(){ return 1; });",
            provides = """["bad name!"]""",
        )
        assertTrue(manager.installFromBytes(badProvide).isFailure)
        val badConsume = plugin(
            "com.aict.ipc.producer",
            "AICT.expose(\"x\", function(){ return 1; });",
            consumesCalls = """["no-slash"]""",
        )
        assertTrue(manager.installFromBytes(badConsume).isFailure)
    }
}
