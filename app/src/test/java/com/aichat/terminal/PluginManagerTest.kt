package com.aichat.terminal

import android.content.Context
import com.aichat.terminal.data.Role
import com.aichat.terminal.tools.plugin.PluginManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PluginManagerTest {

    private lateinit var context: Context
    private lateinit var manager: PluginManager

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        File(context.filesDir, "plugins").deleteRecursively()
        context.getSharedPreferences("aict_plugin_storage_com.aict.test.echo", Context.MODE_PRIVATE).edit().clear().commit()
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

    private fun jsPlugin(
        id: String = "com.aict.test.echo",
        name: String = "测试插件",
        version: String = "1.0.0",
        settings: String = """[{"key":"prefix","label":"前缀","type":"text","default":"PRE"},{"key":"num","label":"次数","type":"number","default":"3"},{"key":"flag","label":"开关","type":"switch","default":"true"}]""",
        panels: String = """[{"id":"main","title":"测试面板","entry":"ui/index.html"}]""",
        permissions: String = """["tools","providers","hooks","ui","storage","network"]""",
        networkDomains: String = "[]",
        extraFiles: Map<String, String> = emptyMap(),
        main: String = SAMPLE_MAIN,
    ): ByteArray {
        val files = LinkedHashMap<String, String>()
        files["plugin.json"] = """
            {
              "schemaVersion": 1,
              "id": "$id",
              "name": "$name",
              "version": "$version",
              "author": "tester",
              "description": "test plugin",
              "runtime": "js",
              "entry": "main.js",
              "permissions": $permissions,
              "networkDomains": $networkDomains,
              "settings": $settings,
              "panels": $panels
            }
        """.trimIndent()
        files["main.js"] = main
        files["ui/index.html"] = "<html><body><h1>test panel</h1></body></html>"
        files.putAll(extraFiles)
        return zipOf(files)
    }

    companion object {
        private const val SAMPLE_MAIN = """
Aict.registerTool({
  id: "word_count",
  title: "字数统计",
  description: "统计字数",
  parameters: { type: "object", properties: { text: { type: "string" } }, required: ["text"] },
  run: function (args, ctx) {
    var text = String(args.text == null ? "" : args.text);
    ctx.storage.set("last", text);
    return { chars: text.length, prefix: ctx.config.prefix, num: ctx.config.num, flag: ctx.config.flag };
  }
});
Aict.registerTool({
  id: "proxy",
  title: "网络测试",
  description: "请求网络",
  parameters: { type: "object", properties: { url: { type: "string" } }, required: ["url"] },
  run: function (args, ctx) {
    return JSON.stringify(ctx.http({ url: String(args.url), method: "GET" }));
  }
});
Aict.registerTool({
  id: "boom",
  title: "出错",
  description: "总是抛错",
  parameters: { type: "object", properties: {} },
  run: function (args, ctx) {
    throw new Error("故意出错");
  }
});
Aict.registerProvider({
  id: "myapi",
  name: "测试提供商",
  protocol: "openai-chat",
  baseUrl: "https://api.example.com/v1",
  models: [{ id: "m1", name: "模型一", vision: true }]
});
Aict.registerHook("beforeRequest", function (ctx) {
  return { systemPromptAppend: "HOOK:" + ctx.config.prefix + ":" + ctx.lastUserText };
});
Aict.registerHook("afterTool", function (ctx) {
  if (ctx.tool && ctx.tool.indexOf("word_count") >= 0) {
    return { result: String(ctx.result) + "|Hooked" };
  }
  return null;
});
Aict.registerPanelHandler("main", function (action, data, ctx) {
  if (action === "get_last") {
    return { last: ctx.storage.get("last") || "", prefix: ctx.config.prefix || "" };
  }
  if (action === "clear") {
    ctx.storage.remove("last");
    return { cleared: true };
  }
  return { error: "unknown" };
});
        """.trimIndent()
    }

    @Test
    fun installRunToolHooksProviderAndPanel() {
        val res = manager.installFromBytes(jsPlugin())
        assertTrue(res.isSuccess)
        val info = res.getOrThrow()
        assertEquals("com.aict.test.echo", info.id)
        assertTrue(info.enabled)
        assertNull(info.error)
        assertEquals(3, info.tools.size)
        val exposed = info.tools.first { it.id == "word_count" }.exposedName
        assertEquals("plugin_com_aict_test_echo_word_count", exposed)

        // 配置文件默认值与类型转换
        assertEquals("PRE", info.config["prefix"])
        assertEquals(1, info.providers.size)
        assertEquals("plugin_com_aict_test_echo_myapi", info.providers[0].id)
        assertEquals("com.aict.test.echo", info.providers[0].pluginId)
        assertEquals("https://api.example.com/v1", info.providers[0].baseUrl)
        assertEquals(true, info.providers[0].models[0].vision)
        assertEquals(2, info.hooks.size)

        // 工具执行：对象返回自动 JSON；storage 写入；config 类型为字符串/数字/布尔
        val out = manager.executeTool(exposed, """{"text":"你好AICT"}""").getOrThrow()
        Json.parseToJsonElement(out)
        assertTrue(out, out.contains("\"chars\":6"))
        assertTrue(out.contains("\"prefix\":\"PRE\""))
        assertTrue(out.contains("\"num\":3"))
        assertTrue(out.contains("\"flag\":true"))

        // beforeRequest 钩子读取 lastUserText 与配置
        val hay = manager.collectBeforeRequest("""{"lastUserText":"问题"}""")
        assertEquals("HOOK:PRE:问题", hay)

        // afterTool 钩子改写工具结果
        val hooked = manager.applyAfterToolHooks(exposed, "{}", "RESULT")
        assertEquals("RESULT|Hooked", hooked)

        // 面板文件、面板处理器、storage 读取
        val panelFile = manager.panelFile("com.aict.test.echo", "main")
        assertNotNull(panelFile)
        assertTrue(panelFile!!.isFile)
        val panelRes = manager.invokePanel("com.aict.test.echo", "main", "get_last", "{}").getOrThrow()
        assertNotNull(panelRes)
        assertTrue(panelRes!!.contains("你好AICT"))

        // 更新配置后生效
        assertTrue(manager.updateConfig("com.aict.test.echo", "prefix", "NEW").isSuccess)
        assertEquals("HOOK:NEW:问题", manager.collectBeforeRequest("""{"lastUserText":"问题"}"""))
    }

    @Test
    fun providerParamsObjectNormalized() {
        val main = """
Aict.registerProvider({
  id: "obj", name: "对象参数", protocol: "anthropic", baseUrl: "https://x.test",
  models: [{ id: "m", params: { temperature: 0.3 } }]
});
        """.trimIndent()
        val info = manager.installFromBytes(jsPlugin(id = "com.aict.test.params", main = main)).getOrThrow()
        assertNull(info.error)
        assertEquals(1, info.providers.size)
        assertEquals("{\"temperature\":0.3}", info.providers[0].models[0].params)
    }

    @Test
    fun networkWhitelistBlocksUndeclaredHost() {
        val info = manager.installFromBytes(
            jsPlugin(id = "com.aict.test.whitelist", networkDomains = """["allowed.example.com"]"""),
        ).getOrThrow()
        val proxy = info.tools.first { it.id == "proxy" }.exposedName
        val out = manager.executeTool(proxy, """{"url":"https://evil.example.com/x"}""").getOrThrow()
        assertTrue(out, out.contains("不在插件声明的 networkDomains"))
        assertTrue(out.contains("\"ok\":false"))
        // 未声明 network 权限时直接拒绝（即使是白名单域名或任意域名）
        val denied = manager.installFromBytes(
            jsPlugin(id = "com.aict.test.nonet", permissions = """["tools"]"""),
        ).getOrThrow()
        val proxy2 = denied.tools.first { it.id == "proxy" }.exposedName
        val out2 = manager.executeTool(proxy2, """{"url":"https://allowed.example.com/x"}""").getOrThrow()
        assertTrue(out2, out2.contains("未授予 network 权限"))
    }

    @Test
    fun toolAndHookErrorsAreReported() {
        val info = manager.installFromBytes(jsPlugin()).getOrThrow()
        val boom = info.tools.first { it.id == "boom" }.exposedName
        val res = manager.executeTool(boom, "{}")
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()!!.message!!.contains("故意出错"))
    }

    @Test
    fun disableHidesToolsAndProvidersAndUninstallRemovesData() {
        val info = manager.installFromBytes(jsPlugin()).getOrThrow()
        assertTrue(manager.pluginToolSpecs().isNotEmpty())
        assertTrue(manager.pluginProviders().isNotEmpty())

        assertTrue(manager.setEnabled(info.id, false).isSuccess)
        assertTrue(manager.pluginToolSpecs().isEmpty())
        assertTrue(manager.pluginProviders().isEmpty())
        assertFalse(manager.executeTool("plugin_com_aict_test_echo_word_count", "{}").isSuccess)

        assertTrue(manager.setEnabled(info.id, true).isSuccess)
        assertTrue(manager.pluginToolSpecs().isNotEmpty())

        assertTrue(manager.uninstall(info.id).isSuccess)
        assertNull(manager.pluginInfo(info.id))
        assertTrue(manager.pluginToolSpecs().isEmpty())
        assertFalse(File(context.filesDir, "plugins/com.aict.test.echo").exists())
        assertNull(manager.panelStorageGet(info.id, "last"))
    }

    @Test
    fun zipSlipAndInvalidManifestsRejected() {
        // zip-slip 路径
        val slip = zipOf(
            mapOf(
                "plugin.json" to """{"schemaVersion":1,"id":"com.aict.slip","name":"x","version":"1","entry":"main.js"}""",
                "main.js" to "1",
                "../evil.txt" to "bad",
            ),
        )
        assertTrue(manager.installFromBytes(slip).isFailure)

        // 非法 id
        val badId = jsPlugin(id = "../evil")
        assertTrue(manager.inspectZip(badId).isFailure)

        // entry 不存在
        val missingEntry = zipOf(
            mapOf("plugin.json" to """{"schemaVersion":1,"id":"com.aict.missing","name":"x","version":"1","entry":"nope.js"}"""),
        )
        assertTrue(manager.installFromBytes(missingEntry).isFailure)

        // 未知 runtime
        val badRuntime = zipOf(
            mapOf(
                "plugin.json" to """{"schemaVersion":1,"id":"com.aict.badrt","name":"x","version":"1","runtime":"lua","entry":"main.js"}""",
                "main.js" to "1",
            ),
        )
        assertTrue(manager.installFromBytes(badRuntime).isFailure)

        // zip 内单层顶层文件夹可自动剥离
        val nested = zipOf(
            mapOf(
                "folder/plugin.json" to """{"schemaVersion":1,"id":"com.aict.nested","name":"嵌套","version":"1","entry":"main.js"}""",
                "folder/main.js" to "Aict.registerTool({id:'t',title:'T',run:function(){return 'ok';}});",
            ),
        )
        val nestedRes = manager.installFromBytes(nested)
        assertTrue(nestedRes.isFailure || nestedRes.getOrNull()?.error == null)
        assertTrue(manager.pluginInfo("com.aict.nested") != null)
    }

    @Test
    fun reinstallKeepsConfigAndUpdatesVersion() {
        manager.installFromBytes(jsPlugin(version = "1.0.0")).getOrThrow()
        manager.updateConfig("com.aict.test.echo", "prefix", "KEEP").getOrThrow()
        val updated = manager.installFromBytes(jsPlugin(version = "1.1.0")).getOrThrow()
        assertEquals("1.1.0", updated.manifest.version)
        assertEquals("KEEP", updated.config["prefix"])
    }

    private fun manifestPlugin(
        id: String,
        version: String = "1.0.0",
        minHostVersion: String = "",
        dependencies: String = "[]",
        main: String = SAMPLE_MAIN,
    ): ByteArray {
        val files = LinkedHashMap<String, String>()
        files["plugin.json"] = """
            {
              "schemaVersion": 1,
              "id": "$id",
              "name": "$id",
              "version": "$version",
              "runtime": "js",
              "entry": "main.js",
              "permissions": ["tools"],
              "networkDomains": [],
              "settings": [],
              "panels": [],
              "minHostVersion": "$minHostVersion",
              "dependencies": $dependencies
            }
        """.trimIndent()
        files["main.js"] = main
        return zipOf(files)
    }

    @Test
    fun manifestHostVersionAndDependenciesAreEnforced() {
        // minHostVersion 高于宿主：发送前就拒绝安装
        val tooNew = manager.installFromBytes(manifestPlugin("com.aict.newer", minHostVersion = "99.0.0"))
        assertTrue(tooNew.isFailure)
        assertTrue(tooNew.exceptionOrNull()!!.message, tooNew.exceptionOrNull()!!.message!!.contains("宿主版本"))

        // 非法依赖格式与自依赖
        assertTrue(manager.installFromBytes(manifestPlugin("com.aict.baddep", dependencies = """["bad dep!!"]""")).isFailure)
        assertTrue(manager.installFromBytes(manifestPlugin("com.aict.selfdep", dependencies = """["com.aict.selfdep"]""")).isFailure)

        // 依赖未安装：拒绝安装
        val dependOnB = manifestPlugin(
            "com.aict.depend.a",
            dependencies = """["com.aict.depend.b>=1.2.0"]""",
        )
        val missing = manager.installFromBytes(dependOnB)
        assertTrue(missing.isFailure)
        assertTrue(missing.exceptionOrNull()!!.message, missing.exceptionOrNull()!!.message!!.contains("缺少依赖插件 com.aict.depend.b"))

        // 依赖版本过低：拒绝安装
        assertTrue(manager.installFromBytes(manifestPlugin("com.aict.depend.b", version = "1.0.0")).isSuccess)
        val oldDep = manager.installFromBytes(dependOnB)
        assertTrue(oldDep.isFailure)
        assertTrue(oldDep.exceptionOrNull()!!.message, oldDep.exceptionOrNull()!!.message!!.contains("版本过低"))

        // 升级依赖到满足版本：安装成功
        assertTrue(manager.installFromBytes(manifestPlugin("com.aict.depend.b", version = "1.2.0")).isSuccess)
        val ok = manager.installFromBytes(dependOnB)
        assertTrue(ok.isSuccess)
        assertNull(ok.getOrThrow().error)

        // 有插件依赖时不能卸载被依赖插件
        val blocked = manager.uninstall("com.aict.depend.b")
        assertTrue(blocked.isFailure)
        assertTrue(blocked.exceptionOrNull()!!.message, blocked.exceptionOrNull()!!.message!!.contains("依赖该插件"))
        // 先卸载依赖者后可卸载
        assertTrue(manager.uninstall("com.aict.depend.a").isSuccess)
        assertTrue(manager.uninstall("com.aict.depend.b").isSuccess)

        // 已安装的依赖被停用后，重新加载时依赖方报错且不启用运行时
        assertTrue(manager.installFromBytes(manifestPlugin("com.aict.depend.b", version = "1.2.0")).isSuccess)
        assertTrue(manager.installFromBytes(dependOnB).isSuccess)
        assertTrue(manager.setEnabled("com.aict.depend.b", false).isSuccess)
        val reloaded = PluginManager(context)
        reloaded.loadAll()
        val info = reloaded.pluginInfo("com.aict.depend.a")
        assertNotNull(info)
        assertTrue("依赖停用应标记错误：${info?.error}", info?.error?.contains("依赖插件 com.aict.depend.b 已停用") == true)
    }

    @Test
    fun jsTopLevelStatePersistsAndCallsAreSerialized() {
        val main = """
var counter = 0;
Aict.registerHook("beforeRequest", function (ctx) {
  counter++;
  return { systemPromptAppend: "HOOK#" + counter + ":" + (ctx.userText || "") };
});
Aict.registerTool({
  id: "count", title: "计数", parameters: { type: "object", properties: {} },
  run: function (args, ctx) {
    counter++;
    return "count=" + counter;
  }
});
        """.trimIndent()
        val info = manager.installFromBytes(
            jsPlugin(
                id = "com.aict.stateful",
                permissions = """["tools","hooks"]""",
                panels = "[]",
                settings = "[]",
                main = main,
            ),
        ).getOrThrow()
        assertNull(info.error)
        val h1 = manager.collectBeforeRequest("""{"userText":"a"}""")
        val h2 = manager.collectBeforeRequest("""{"userText":"b"}""")
        assertEquals("HOOK#1:a", h1)
        assertEquals("HOOK#2:b", h2)
        // 工具调用使用同一常驻作用域
        assertEquals("count=3", manager.executeTool("plugin_com_aict_stateful_count", "{}").getOrThrow())
        // 并发调用经插件独占线程串行执行：计数不丢、不重复
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val futures = (1..8).map { pool.submit<String> { manager.executeTool("plugin_com_aict_stateful_count", "{}").getOrThrow() } }
            val values = futures.map { it.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals("每个调用都应递增一次且串行", (4..11).map { "count=$it" }.toSet(), values.toSet())
        } finally {
            pool.shutdownNow()
        }
    }
}
