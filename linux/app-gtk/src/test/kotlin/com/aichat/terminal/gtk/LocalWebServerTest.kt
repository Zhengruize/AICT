package com.aichat.terminal.gtk

import com.aichat.terminal.AppViewModel
import com.aichat.terminal.data.AppPaths
import com.aichat.terminal.data.Repository
import com.aichat.terminal.data.SecretStore
import com.aichat.terminal.platform.MediaLinux
import com.aichat.terminal.platform.SvgRendererBatik
import com.aichat.terminal.tools.plugin.PluginManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LocalWebServerTest {
    private lateinit var root: File
    private lateinit var paths: AppPaths
    private lateinit var pluginManager: PluginManager
    private lateinit var scope: CoroutineScope
    private lateinit var vm: AppViewModel
    private lateinit var server: LocalWebServer
    private val client: HttpClient = HttpClient.newHttpClient()

    private class MemorySecretStore : SecretStore {
        private val map = HashMap<String, String>()
        override fun put(providerId: String, value: String) {
            if (value.isBlank()) map.remove(providerId) else map[providerId] = value
        }
        override fun get(providerId: String): String = map[providerId].orEmpty()
        override fun remove(providerId: String) { map.remove(providerId) }
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("aict-web-test").toFile()
        paths = AppPaths(File(root, "data"), File(root, "config"))
        paths.dataDir.mkdirs(); paths.configDir.mkdirs()
        val repo = Repository(paths.dataDir, paths.configDir)
        pluginManager = PluginManager(paths.dataDir)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        vm = AppViewModel(
            scope = scope,
            repo = repo,
            secrets = MemorySecretStore(),
            pluginManager = pluginManager,
            media = MediaLinux(),
            svgRenderer = SvgRendererBatik(),
            appPaths = paths,
        )
        server = LocalWebServer(vm)
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.close() }
        runCatching { vm.close() }
        runCatching { scope.cancel() }
        root.deleteRecursively()
    }

    private fun get(path: String): HttpResponse<String> {
        val req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${server.port}$path")).GET().build()
        return client.send(req, HttpResponse.BodyHandlers.ofString())
    }

    private fun postJson(path: String, body: String): HttpResponse<String> {
        val req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${server.port}$path"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        return client.send(req, HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun servesChatPageAndVendorAssets() {
        val html = get("/web/chat.html")
        assertEquals(200, html.statusCode())
        assertTrue(html.body().contains("/web/chat.js"))
        assertTrue(html.body().contains("/web/vendor/katex/katex.min.css"))

        val js = get("/web/chat.js")
        assertEquals(200, js.statusCode())
        assertTrue(js.body().contains("aictPush"))

        val katex = get("/web/vendor/katex/katex.min.js")
        assertEquals(200, katex.statusCode())
        assertTrue(katex.body().length > 100_000)

        val font = get("/web/vendor/katex/fonts/KaTeX_Main-Regular.woff2")
        assertEquals(200, font.statusCode())
        assertTrue(font.body().isNotEmpty())

        val docs = get("/web/docs.html")
        assertEquals(200, docs.statusCode())
        assertTrue(docs.body().contains("/web/docs.js"))
        val docsJs = get("/web/docs.js")
        assertEquals(200, docsJs.statusCode())
        assertTrue(docsJs.body().contains("aictSetMarkdown"))
    }

    @Test
    fun panelPageAndBridgeApi() {
        val pid = "com.aict.panel"
        val zip = zipOf(
            mapOf(
                "plugin.json" to """
                    {"schemaVersion":1,"id":"$pid","name":"面板测试","version":"1.0.0","runtime":"js","entry":"main.js",
                     "permissions":["ui","storage"],"settings":[{"key":"foo","label":"Foo","type":"text","default":"bar"}],
                     "panels":[{"id":"main","title":"测试面板","entry":"ui/index.html"}]}
                """.trimIndent(),
                "main.js" to """
                    AICT.registerPanelHandler("main", function (action, data, ctx) {
                      if (action === "echo") { return JSON.stringify({ got: data.x || 0, foo: ctx.config.foo }); }
                      return { ok: true };
                    });
                """.trimIndent(),
                "ui/index.html" to "<html><head><title>p</title></head><body><h1>panel</h1><script src=\"panel.js\"></script></body></html>",
                "ui/panel.js" to "console.log('panel loaded');",
            ),
        )
        vm.installPluginBytes(zip)
        waitUntil { vm.state.value.plugins.any { it.id == pid } }

        val file = vm.pluginPanelFile(pid, "main")
        assertTrue(file != null)
        val url = server.panelUrl(pid, "main", file!!)
        val path = URI.create(url).rawPath
        val res = get(path)
        assertEquals(200, res.statusCode())
        assertTrue(res.body().contains("window.__AICT_PANEL"))
        assertTrue(res.body().contains("/web/panel-bridge.js"))
        assertTrue(res.headers().firstValue("Content-Security-Policy").orElse("").contains("default-src 'self'"))

        val asset = get(URI.create(url).rawPath.substringBeforeLast('/') + "/panel.js")
        assertEquals(200, asset.statusCode())
        assertTrue(asset.body().contains("panel loaded"))

        // 鉴权：缺少或错误的 token 应被拒绝
        assertEquals(403, get("/api/panel/config?pluginId=$pid&panelId=main").statusCode())
        assertEquals(403, get("/api/panel/config?pluginId=$pid&panelId=main&token=wrong").statusCode())
        assertEquals(403, postJson("/api/panel/call", """{"pluginId":"$pid","panelId":"main","action":"echo","dataJson":"{}"}""").statusCode())
        assertEquals(403, get("/plugin/wrongtoken/$pid/main/index.html").statusCode())

        val token = server.token
        // 配置
        val cfg = get("/api/panel/config?pluginId=$pid&panelId=main&token=$token")
        assertEquals(200, cfg.statusCode())
        assertTrue(cfg.body().contains("\"foo\":\"bar\""))

        // 存储读写删
        val setRes = postJson("/api/panel/storage/set", """{"token":"$token","pluginId":"$pid","panelId":"main","key":"k1","value":"v1"}""")
        assertEquals(200, setRes.statusCode())
        val getRes = get("/api/panel/storage/get?pluginId=$pid&panelId=main&key=k1&token=$token")
        assertEquals(200, getRes.statusCode())
        assertEquals("v1", getRes.body())
        val missing = get("/api/panel/storage/get?pluginId=$pid&panelId=main&key=nope&token=$token")
        assertEquals(204, missing.statusCode())
        val rmRes = postJson("/api/panel/storage/remove", """{"token":"$token","pluginId":"$pid","panelId":"main","key":"k1"}""")
        assertEquals(200, rmRes.statusCode())
        assertEquals(204, get("/api/panel/storage/get?pluginId=$pid&panelId=main&key=k1&token=$token").statusCode())

        // 调用面板处理器
        val call = postJson(
            "/api/panel/call",
            """{"token":"$token","pluginId":"$pid","panelId":"main","action":"echo","dataJson":"{\"x\":42}"}""",
        )
        assertEquals(200, call.statusCode())
        assertTrue(call.body().contains("\"ok\":true"))
        assertTrue(call.body().contains("got"))
        assertTrue(call.body().contains("42"))

        // 路径越权访问
        val trav = get("/plugin/$token/$pid/main/..%2F..%2Fplugin.json")
        assertTrue(trav.statusCode() == 403 || trav.statusCode() == 404)
        assertFalse(trav.body().contains("\"schemaVersion\""))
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

    private fun waitUntil(timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(20)
        }
        assertTrue("等待条件超时", cond())
    }
}
