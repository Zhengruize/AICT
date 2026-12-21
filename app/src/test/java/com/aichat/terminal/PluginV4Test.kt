package com.aichat.terminal

import android.content.Context
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ChatSession
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.Role
import com.aichat.terminal.net.ApiClient
import com.aichat.terminal.net.ChatRequest
import com.aichat.terminal.net.StreamEvent
import com.aichat.terminal.tools.plugin.PluginAppHost
import com.aichat.terminal.tools.plugin.PluginManager
import com.aichat.terminal.tools.plugin.featureEnabled
import com.aichat.terminal.tools.plugin.permissionGranted
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PluginV4Test {
    private lateinit var context: Context
    private lateinit var manager: PluginManager

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        File(context.filesDir, "plugins").deleteRecursively()
        File(context.filesDir, "plugin-files").deleteRecursively()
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

    private fun makePlugin(
        id: String,
        main: String,
        permissions: String = """["*"]""",
        networkDomains: String = "[]",
        panels: String = """[{"id":"main","title":"面板","entry":"ui/index.html"}]""",
        settings: String = "[]",
    ): ByteArray = zipOf(
        mapOf(
            "plugin.json" to """
                {
                  "schemaVersion": 1,
                  "id": "$id",
                  "name": "$id",
                  "version": "1.0.0",
                  "runtime": "js",
                  "entry": "main.js",
                  "permissions": $permissions,
                  "networkDomains": $networkDomains,
                  "settings": $settings,
                  "panels": $panels
                }
            """.trimIndent(),
            "main.js" to main,
            "ui/index.html" to "<html><body>panel</body></html>",
        ),
    )

    @Test
    fun permissionMatrixAndFeatureToggles() {
        val main = """
Aict.registerTool({ id: "t1", title: "T1", run: function (args, ctx) {
  ctx.storage.set("k", "v");
  return "storage=" + String(ctx.storage.get("k"));
}});
Aict.registerTool({ id: "t2", title: "T2", run: function () { return "T2"; } });
Aict.registerHook("beforeRequest", function (ctx) { return { systemPromptAppend: "PFX" }; });
Aict.registerAction({ id: "act1", title: "动作1", placement: "chat", run: function (ctx) { return "ACTED"; } });
        """.trimIndent()
        val info = manager.installFromBytes(makePlugin("com.aict.v4.perm", main)).getOrThrow()
        assertNull(info.error)
        // "*" 声明默认授予全部权限
        listOf("network", "filesystem", "java", "tools", "providers", "hooks", "sessions", "settings", "search", "ui", "storage", "core").forEach { key ->
            assertTrue("权限 $key 应默认授予", info.permissionGranted(key))
        }
        // 工具与动作可用
        assertEquals("storage=v", manager.executeTool("plugin_com_aict_v4_perm_t1", "{}").getOrThrow())
        assertEquals("PFX", manager.collectBeforeRequest("{}"))
        assertEquals("ACTED", manager.executeAction("com.aict.v4.perm", "act1", "{}").getOrThrow())

        // 关闭 storage 权限：存储写入/读取失效
        assertTrue(manager.setPermission("com.aict.v4.perm", "storage", false).isSuccess)
        assertEquals("storage=null", manager.executeTool("plugin_com_aict_v4_perm_t1", "{}").getOrThrow())

        // 关闭 hooks 权限：钩子不再触发
        assertTrue(manager.setPermission("com.aict.v4.perm", "hooks", false).isSuccess)
        assertEquals("", manager.collectBeforeRequest("{}"))

        // 单独关闭 t2 工具：列表与调用都不再包含
        assertTrue(manager.setFeatureEnabled("com.aict.v4.perm", "tool", "t2", false).isSuccess)
        assertTrue(manager.pluginToolSpecs().none { it.id == "t2" })
        assertFalse(manager.isPluginTool("plugin_com_aict_v4_perm_t2"))
        assertTrue(manager.isPluginTool("plugin_com_aict_v4_perm_t1"))

        // 关闭 tools 权限：所有插件工具下线
        assertTrue(manager.setPermission("com.aict.v4.perm", "tools", false).isSuccess)
        assertTrue(manager.pluginToolSpecs().isEmpty())
        assertFalse(manager.executeTool("plugin_com_aict_v4_perm_t1", "{}").isSuccess)

        // 关闭 ui 权限：面板、动作不可用
        assertTrue(manager.setPermission("com.aict.v4.perm", "ui", false).isSuccess)
        assertNull(manager.panelFile("com.aict.v4.perm", "main"))
        assertFalse(manager.executeAction("com.aict.v4.perm", "act1", "{}").isSuccess)

        // 恢复默认后全部恢复
        assertTrue(manager.resetGrants("com.aict.v4.perm").isSuccess)
        val restored = manager.pluginInfo("com.aict.v4.perm")!!
        assertTrue(restored.permissionGranted("tools"))
        assertTrue(restored.featureEnabled("tool", "t2"))
        assertEquals("PFX", manager.collectBeforeRequest("{}"))
        assertEquals("ACTED", manager.executeAction("com.aict.v4.perm", "act1", "{}").getOrThrow())
    }

    @Test
    fun unrestrictedNetworkAndFilesAndHttpDeniedWhenRevoked() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ping") { ex ->
            val body = "pong-ok".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val port = server.address.port
            val main = """
Aict.registerTool({ id: "net", title: "net", run: function (args, ctx) {
  var r = ctx.http({ url: "http://127.0.0.1:$port/ping", method: "GET" });
  return JSON.stringify(r);
}});
Aict.registerTool({ id: "files", title: "files", run: function (args, ctx) {
  ctx.files.write("sub/a.txt", "hello");
  var p = ctx.files.stat("sub/a.txt").path;
  ctx.files.write(p.replace("a.txt", "b.txt"), "abs-content");
  return {
    rel: ctx.files.read("sub/a.txt"),
    abs: ctx.files.read(p.replace("a.txt", "b.txt")),
    exists: ctx.files.exists("sub/a.txt"),
    list: ctx.files.list("sub").length
  };
}});
            """.trimIndent()
            val info = manager.installFromBytes(makePlugin("com.aict.v4.open", main)).getOrThrow()
            assertNull(info.error)
            // 未写 networkDomains 且授权 network：访问任意地址
            val netOut = manager.executeTool("plugin_com_aict_v4_open_net", "{}").getOrThrow()
            assertTrue(netOut, netOut.contains("\"status\":200") && netOut.contains("pong-ok"))
            val filesOut = manager.executeTool("plugin_com_aict_v4_open_files", "{}").getOrThrow()
            assertTrue(filesOut, filesOut.contains("\"rel\":\"hello\""))
            assertTrue(filesOut, filesOut.contains("\"abs\":\"abs-content\""))
            assertTrue(filesOut, filesOut.contains("\"exists\":true"))
            assertTrue(filesOut, filesOut.contains("\"list\":2"))
            // 插件私有目录落盘
            assertTrue(File(context.filesDir, "plugin-files/com.aict.v4.open/sub/a.txt").isFile)

            // 关闭 network 权限：http 被拒绝
            assertTrue(manager.setPermission("com.aict.v4.open", "network", false).isSuccess)
            val denied = manager.executeTool("plugin_com_aict_v4_open_net", "{}").getOrThrow()
            assertTrue(denied, denied.contains("未授予 network 权限"))

            // 关闭 filesystem 权限：files API 被拒绝
            assertTrue(manager.setPermission("com.aict.v4.open", "filesystem", false).isSuccess)
            val deniedFiles = manager.executeTool("plugin_com_aict_v4_open_files", "{}")
            assertTrue(deniedFiles.isFailure)
            assertTrue(deniedFiles.exceptionOrNull()!!.message!!.contains("未授予 filesystem 权限"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun javaInteropEnabledAndRevocable() {
        val main = """
Aict.registerTool({ id: "jtest", title: "jtest", run: function (args, ctx) {
  var f = new java.io.File("/");
  return "root=" + f.exists() + ",sep=" + java.io.File.separator;
}});
        """.trimIndent()
        val info = manager.installFromBytes(makePlugin("com.aict.v4.java", main)).getOrThrow()
        assertNull(info.error)
        val out = manager.executeTool("plugin_com_aict_v4_java_jtest", "{}").getOrThrow()
        assertTrue(out, out.contains("root=true"))
        assertTrue(out, out.contains("sep=/"))

        // 关闭 java 权限后重新加载沙箱：java 类不可访问
        assertTrue(manager.setPermission("com.aict.v4.java", "java", false).isSuccess)
        val denied = manager.executeTool("plugin_com_aict_v4_java_jtest", "{}")
        assertTrue("关闭 java 权限后应无法访问 Java 类", denied.isFailure)

        // 重新授予后恢复
        assertTrue(manager.setPermission("com.aict.v4.java", "java", true).isSuccess)
        assertTrue(manager.executeTool("plugin_com_aict_v4_java_jtest", "{}").getOrThrow().contains("root=true"))
    }

    @Test
    fun hostApiDelegationAndPermissions() {
        var lastMethod = ""
        var lastArgs = ""
        manager.appHost = object : PluginAppHost {
            override fun handlePluginHost(method: String, argsJson: String): String {
                lastMethod = method
                lastArgs = argsJson
                return """{"ok":true,"result":{"echo":"$method"}}"""
            }
        }
        val main = """
Aict.registerTool({ id: "host", title: "host", run: function (args, ctx) {
  var s = ctx.settings.get();
  var p = ctx.providers.list();
  return JSON.stringify({ s: s, p: p });
}});
        """.trimIndent()
        val info = manager.installFromBytes(makePlugin("com.aict.v4.host", main)).getOrThrow()
        val out = manager.executeTool("plugin_com_aict_v4_host_host", "{}").getOrThrow()
        assertTrue(out, out.contains("settings.get"))
        assertEquals("providers.list", lastMethod)
        assertEquals("{}", lastArgs)

        // 关闭 settings 权限：settings.get 被拒绝且不再委派给宿主
        assertTrue(manager.setPermission("com.aict.v4.host", "settings", false).isSuccess)
        val res = manager.executeTool("plugin_com_aict_v4_host_host", "{}")
        assertTrue(res.isFailure)
        val msg = res.exceptionOrNull()!!.message!!
        assertTrue("实际错误：$msg", msg.contains("未授予 settings 权限"))
    }

    @Test
    fun beforeToolSkipBeforeRequestOverrideGenerateTitleActionThemeObserve() {
        val main = """
Aict.registerHook("beforeTool", function (ctx) {
  if (ctx.tool === "draw-svg") { return { skip: true, result: "REPLACED_SVG" }; }
  if (ctx.tool === "draft") { return { args: { content: "改写的草稿" } }; }
  return null;
});
Aict.registerHook("beforeRequest", function (ctx) {
  return {
    systemPrompt: "完全替换的系统提示词",
    systemPromptAppend: "追加段",
    params: { temperature: 0.42, custom_flag: true }
  };
});
Aict.registerHook("generateTitle", function (ctx) { return { title: "插件生成标题" }; });
Aict.registerHook("onUserMessage", function (ctx) { ctx.log("seen:" + ctx.text); });
Aict.registerAction({ id: "chat_act", title: "聊天动作", placement: "chat", run: function (ctx) {
  ctx.storage.set("act", ctx.lastUserText || "");
  return "动作完成";
}});
Aict.registerTheme({ id: "sunset", name: "落日", primary: "#FF7043" });
Aict.registerProtocol({ id: "mini", name: "迷你协议", buildRequest: function (ctx) { return { url: "http://127.0.0.1:1/" }; }, onEvent: function () { return { events: [] }; } });
Aict.registerProvider({ id: "mini-p", name: "迷你提供商", protocol: "plugin:mini", baseUrl: "", models: [{ id: "m" }] });
        """.trimIndent()
        val info = manager.installFromBytes(makePlugin("com.aict.v4.hooks", main)).getOrThrow()
        assertNull(info.error)
        assertTrue(info.themes.any { it.id == "sunset" && it.primary == "#FF7043" })
        assertTrue(info.protocols.any { it.id == "mini" })
        assertTrue(info.actions.any { it.id == "chat_act" && it.placement == "chat" })
        val provider = manager.pluginProviders().first { it.name == "迷你提供商" }
        assertEquals("mini", provider.pluginProtocolId)
        assertNotNull(manager.protocolAdapterFor(provider))

        // beforeTool skip 替换内置工具
        val skip = manager.applyBeforeToolHooks("draw-svg", "{}")
        assertTrue(skip.skip)
        assertEquals("REPLACED_SVG", skip.result)
        // beforeTool 改写参数
        val rewrite = manager.applyBeforeToolHooks("draft", """{"content":"原草稿"}""")
        assertFalse(rewrite.skip)
        assertTrue(rewrite.argumentsJson!!.contains("改写的草稿"))

        // beforeRequest 替换提示词 + 追加 + 合并参数
        val req = manager.applyBeforeRequestHooks("{}")
        assertEquals("完全替换的系统提示词", req.systemPromptOverride)
        assertEquals("追加段", req.systemPromptAppend)
        assertTrue(req.paramsOverrideJson!!.contains("0.42"))
        assertTrue(req.paramsOverrideJson!!.contains("custom_flag"))

        // generateTitle 覆盖标题
        assertEquals("插件生成标题", manager.generateTitleWithPlugins("transcript", "s1"))

        // 事件观察钩子写入插件日志
        manager.dispatchObserveHooks("onUserMessage", """{"text":"你好"}""")
        assertTrue(manager.logsOf("com.aict.v4.hooks").any { it.contains("seen:你好") || it.contains("seen") })

        // 动作、主题与协议适配
        assertEquals("动作完成", manager.executeAction("com.aict.v4.hooks", "chat_act", """{"lastUserText":"abcd"}""").getOrThrow())
        val adapter = manager.protocolAdapterFor(provider)!!
        val built = adapter.buildRequest("{}").getOrThrow()
        assertTrue(built.contains("http://127.0.0.1:1/"))
        // 关闭协议功能开关后适配器不可用
        assertTrue(manager.setFeatureEnabled("com.aict.v4.hooks", "protocol", "mini", false).isSuccess)
        assertNull(manager.protocolAdapterFor(provider))
        // 关闭提供商预设后 pluginProviders 不再包含
        assertTrue(manager.pluginProviders().none { it.name == "迷你提供商" })
    }

    @Test
    fun pluginToolCallingToolsCallDoesNotDeadlock() {
        manager.appHost = object : PluginAppHost {
            override fun handlePluginHost(method: String, argsJson: String): String {
                if (method != "tools.call") return """{"ok":false,"error":"unsupported"}"""
                val args = kotlinx.serialization.json.Json.parseToJsonElement(argsJson).let { it as kotlinx.serialization.json.JsonObject }
                val name = (args["name"] as? JsonPrimitive)?.content ?: return """{"ok":false,"error":"no name"}"""
                val a = args["arguments"]?.toString() ?: "{}"
                return manager.executeTool(name, a).fold(
                    onSuccess = { """{"ok":true,"result":${JsonPrimitive(it)}}""" },
                    onFailure = { """{"ok":false,"error":${JsonPrimitive(it.message ?: "fail")}}""" },
                )
            }
        }
        val main = """
Aict.registerTool({ id: "target", title: "target", run: function () { return "TARGET_OK"; } });
Aict.registerTool({ id: "caller", title: "caller", run: function (args, ctx) {
  var r = ctx.tools.call("plugin_com_aict_v4_nested_target", {});
  return "via:" + r;
}});
        """.trimIndent()
        val info = manager.installFromBytes(makePlugin("com.aict.v4.nested", main)).getOrThrow()
        assertNull(info.error)
        val out = manager.executeTool("plugin_com_aict_v4_nested_caller", "{}").getOrThrow()
        assertEquals("via:TARGET_OK", out)
    }

    @Test
    fun customProtocolStreamsThroughApiClient() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/custom") { ex ->
            val reqBody = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { out ->
                val chunks = listOf(
                    """data: {"delta":"你"}""",
                    """data: {"delta":"好","from":"${if (reqBody.contains("hello")) "ok" else "bad"}"}""",
                    """data: {"done":true}""",
                )
                chunks.forEach { out.write((it + "\n\n").toByteArray(Charsets.UTF_8)); out.flush() }
            }
        }
        server.start()
        try {
            val port = server.address.port
            val main = """
Aict.registerProtocol({
  id: "mini",
  name: "迷你协议",
  description: "测试自定义协议",
  buildRequest: function (ctx, api) {
    var last = ctx.history.length ? ctx.history[ctx.history.length - 1].content : "";
    return {
      url: "http://127.0.0.1:$port/custom",
      method: "POST",
      headers: { "Content-Type": "application/json", "X-Test": "1" },
      body: JSON.stringify({ question: last, model: ctx.model.id }),
      stream: true,
      state: { pieces: 0 }
    };
  },
  onEvent: function (event, state, api) {
    var obj = JSON.parse(event);
    state.pieces = (state.pieces || 0) + 1;
    var events = [];
    if (obj.delta) { events.push({ type: "text", delta: obj.delta }); }
    if (obj.done) {
      events.push({ type: "usage", usage: { prompt_tokens: 5, completion_tokens: 2, total_tokens: 7 } });
      events.push({ type: "done", finishReason: "stop" });
    }
    return { events: events, state: state };
  }
});
Aict.registerProvider({
  id: "customp",
  name: "自定义协议提供商",
  protocol: "plugin:mini",
  baseUrl: "",
  models: [{ id: "m-test", name: "M Test" }]
});
            """.trimIndent()
            val info = manager.installFromBytes(makePlugin("com.aict.v4.proto", main)).getOrThrow()
            assertNull(info.error)
            val provider = manager.pluginProviders().first { it.name == "自定义协议提供商" }
            val model = provider.models.first()
            val adapter = manager.protocolAdapterFor(provider)
            assertNotNull(adapter)
            val req = ChatRequest(
                provider = provider,
                model = model,
                apiKey = "",
                systemPrompt = "sys",
                history = listOf(ChatMessage(role = Role.USER, content = "hello")),
                customProtocol = adapter,
            )
            val events = runBlocking { ApiClient.streamChat(req).toList() }
            val texts = events.filterIsInstance<StreamEvent.Text>().joinToString("") { it.delta }
            assertEquals("你好", texts)
            assertTrue(events.any { it is StreamEvent.UsageUpdate && it.usage.totalTokens == 7 })
            assertTrue(events.any { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Failure })
        } finally {
            server.stop(0)
        }
    }
}
