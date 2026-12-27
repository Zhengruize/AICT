package com.aichat.terminal.gtk

import com.aichat.terminal.AppViewModel
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * 本地 Web 资源与桥接服务（仅绑定 127.0.0.1 随机端口）：
 * - /web/...    打包在 jar 里的聊天/文档前端资源（KaTeX / marked / chat.js 等）
 * - /plugin/... 插件 HTML 面板及其静态资源（注入 AictPanel 桥）
 * - /api/panel/... AictPanel 桥接接口（供面板页面同步 XHR 调用）
 */
class LocalWebServer(private val vm: AppViewModel) : AutoCloseable {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private var server: HttpServer? = null

    /** 面板与面板 API 的访问令牌（仅本进程生成的随机值，拼入面板路径并随桥接请求携带）。 */
    internal val token: String = java.util.UUID.randomUUID().toString().replace("-", "")

    var port: Int = 0
        private set

    fun start() {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex -> handle(ex) }
        s.executor = Executors.newFixedThreadPool(4) { r ->
            Thread(r, "aict-web").apply { isDaemon = true }
        }
        s.start()
        server = s
        port = s.address.port
    }

    val chatUrl: String get() = "http://127.0.0.1:$port/web/chat.html"
    val docsUrl: String get() = "http://127.0.0.1:$port/web/docs.html"

    fun panelUrl(pluginId: String, panelId: String, file: File): String =
        "http://127.0.0.1:$port/plugin/$token/${enc(pluginId)}/${enc(panelId)}/${enc(file.name)}"

    override fun close() {
        runCatching { server?.stop(0) }
        server = null
    }

    private fun enc(s: String): String = URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")

    private fun dec(s: String): String = runCatching { URLDecoder.decode(s, Charsets.UTF_8) }.getOrDefault(s)

    private fun query(ex: HttpExchange): Map<String, String> {
        val raw = ex.requestURI.rawQuery ?: return emptyMap()
        return raw.split('&').mapNotNull { pair ->
            val i = pair.indexOf('=')
            if (i < 0) null
            else dec(pair.substring(0, i)) to dec(pair.substring(i + 1))
        }.toMap()
    }

    private fun bodyJson(ex: HttpExchange): JsonObject = runCatching {
        json.parseToJsonElement(ex.requestBody.readBytes().toString(Charsets.UTF_8)).jsonObject
    }.getOrDefault(JsonObject(emptyMap()))

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun handle(ex: HttpExchange) {
        try {
            val path = ex.requestURI.path
            when {
                path.startsWith("/api/panel/") -> handlePanelApi(ex, path)
                path.startsWith("/plugin/") -> servePanelFile(ex, path)
                path.startsWith("/web/") -> serveResource(ex, path.removePrefix("/web/"))
                path == "/" -> {
                    ex.responseHeaders.add("Location", "/web/chat.html")
                    ex.sendResponseHeaders(302, -1)
                    ex.close()
                }
                else -> sendText(ex, 404, "not found")
            }
        } catch (e: Exception) {
            sendText(ex, 500, e.message ?: "server error")
        }
    }

    private fun handlePanelApi(ex: HttpExchange, path: String) {
        val q = query(ex)
        when (path) {
            "/api/panel/config" -> {
                if (q["token"] != token) return sendText(ex, 403, "forbidden")
                val pid = q["pluginId"].orEmpty()
                if (pid.isEmpty()) return sendText(ex, 400, "缺少 pluginId")
                val cfg = vm.pluginPanelConfigJson(pid)
                sendText(ex, 200, cfg, "application/json; charset=utf-8")
            }
            "/api/panel/storage/get" -> {
                if (q["token"] != token) return sendText(ex, 403, "forbidden")
                val pid = q["pluginId"].orEmpty()
                val key = q["key"].orEmpty()
                val value = vm.pluginPanelStorageGet(pid, key)
                if (value == null) {
                    ex.sendResponseHeaders(204, -1)
                    ex.close()
                } else {
                    sendText(ex, 200, value, "text/plain; charset=utf-8")
                }
            }
            "/api/panel/storage/set" -> {
                val obj = bodyJson(ex)
                if (obj.str("token") != token) return sendText(ex, 403, "forbidden")
                vm.pluginPanelStorageSet(obj.str("pluginId"), obj.str("key"), obj.str("value"))
                sendText(ex, 200, "ok")
            }
            "/api/panel/storage/remove" -> {
                val obj = bodyJson(ex)
                if (obj.str("token") != token) return sendText(ex, 403, "forbidden")
                vm.pluginPanelStorageRemove(obj.str("pluginId"), obj.str("key"))
                sendText(ex, 200, "ok")
            }
            "/api/panel/call" -> {
                val obj = bodyJson(ex)
                if (obj.str("token") != token) return sendText(ex, 403, "forbidden")
                val out = vm.pluginPanelInvoke(
                    obj.str("pluginId"),
                    obj.str("panelId"),
                    obj.str("action"),
                    obj.str("dataJson").ifBlank { "{}" },
                )
                sendText(ex, 200, out, "application/json; charset=utf-8")
            }
            "/api/panel/log" -> {
                val obj = bodyJson(ex)
                if (obj.str("token") != token) return sendText(ex, 403, "forbidden")
                vm.pluginPanelLog(obj.str("pluginId"), obj.str("message"))
                sendText(ex, 200, "ok")
            }
            "/api/panel/notify" -> {
                val obj = bodyJson(ex)
                if (obj.str("token") != token) return sendText(ex, 403, "forbidden")
                vm.pluginPanelNotify(obj.str("message"))
                sendText(ex, 200, "ok")
            }
            else -> sendText(ex, 404, "unknown api")
        }
    }

    private fun servePanelFile(ex: HttpExchange, path: String) {
        val parts = path.removePrefix("/plugin/").split('/', limit = 4)
        if (parts.size < 4) return sendText(ex, 404, "not found")
        if (parts[0] != token) return sendText(ex, 403, "forbidden")
        val pluginId = dec(parts[1])
        val panelId = dec(parts[2])
        val rest = dec(parts[3])
        val panelFile = vm.pluginPanelFile(pluginId, panelId) ?: return sendText(ex, 404, "panel not found")
        val root = panelFile.parentFile?.canonicalFile ?: return sendText(ex, 404, "panel root missing")
        val target = runCatching { File(root, rest).canonicalFile }.getOrNull() ?: return sendText(ex, 400, "bad path")
        if (target.path != root.path && !target.path.startsWith(root.path + File.separator)) {
            return sendText(ex, 403, "forbidden")
        }
        if (!target.isFile) return sendText(ex, 404, "file not found")
        val ext = target.extension.lowercase()
        if (ext == "html" || ext == "htm") {
            val raw = target.readText(Charsets.UTF_8)
            val inject = "<script>window.__AICT_PANEL={pluginId:${jsString(pluginId)},panelId:${jsString(panelId)},token:${jsString(token)}};</script>" +
                "<script src=\"/web/panel-bridge.js\"></script>"
            val html = injectIntoHead(raw, inject)
            sendBytes(
                ex,
                200,
                html.toByteArray(Charsets.UTF_8),
                "text/html; charset=utf-8",
                mapOf(
                    "Content-Security-Policy" to
                        "default-src 'self' data: blob: 'unsafe-inline' 'unsafe-eval'; connect-src 'self'",
                ),
            )
        } else {
            sendBytes(ex, 200, target.readBytes(), contentType(ext), mapOf("Cache-Control" to "no-store"))
        }
    }

    private fun jsString(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun injectIntoHead(html: String, inject: String): String {
        val lower = html.lowercase()
        val headIdx = lower.indexOf("<head")
        if (headIdx >= 0) {
            val close = lower.indexOf('>', headIdx)
            if (close >= 0) return html.substring(0, close + 1) + inject + html.substring(close + 1)
        }
        return inject + html
    }

    private fun serveResource(ex: HttpExchange, name: String) {
        val clean = name.trimStart('/')
        if (clean.contains("..")) return sendText(ex, 403, "forbidden")
        val stream = javaClass.getResourceAsStream("/web/$clean") ?: return sendText(ex, 404, "not found")
        val bytes = stream.use { it.readBytes() }
        val ext = clean.substringAfterLast('.', "").lowercase()
        sendBytes(
            ex,
            200,
            bytes,
            contentType(ext),
            if (ext == "html") {
                mapOf(
                    "Content-Security-Policy" to
                        "default-src 'self' data: blob: 'unsafe-inline' 'unsafe-eval' https: http:; connect-src 'self'",
                    "Cache-Control" to "no-store",
                )
            } else {
                mapOf("Cache-Control" to "no-store")
            },
        )
    }

    private fun contentType(ext: String): String = when (ext) {
        "html", "htm" -> "text/html; charset=utf-8"
        "js", "mjs" -> "text/javascript; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "json" -> "application/json; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "woff2" -> "font/woff2"
        "woff" -> "font/woff"
        "ttf" -> "font/ttf"
        "txt", "md" -> "text/plain; charset=utf-8"
        else -> "application/octet-stream"
    }

    private fun sendText(ex: HttpExchange, code: Int, text: String, contentType: String = "text/plain; charset=utf-8") {
        sendBytes(ex, code, text.toByteArray(Charsets.UTF_8), contentType, emptyMap())
    }

    private fun sendBytes(
        ex: HttpExchange,
        code: Int,
        bytes: ByteArray,
        contentType: String,
        headers: Map<String, String>,
    ) {
        ex.responseHeaders.add("Content-Type", contentType)
        headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
        try {
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        } catch (_: Exception) {
            // 连接被 WebView 关闭时忽略
        } finally {
            ex.close()
        }
    }
}
