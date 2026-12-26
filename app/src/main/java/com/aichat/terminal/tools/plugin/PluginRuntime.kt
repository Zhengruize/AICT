package com.aichat.terminal.tools.plugin

import com.aichat.terminal.plugin.sdk.AictDexPlugin
import com.aichat.terminal.plugin.sdk.DexPluginHost
import dalvik.system.DexClassLoader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

internal data class DiscoveredTool(
    val id: String,
    val title: String,
    val description: String,
    val parametersJson: String,
)

internal data class RuntimeDiscovery(
    val tools: List<DiscoveredTool> = emptyList(),
    val providers: List<PluginProviderPreset> = emptyList(),
    val hooks: List<String> = emptyList(),
    val protocols: List<PluginProtocolPreset> = emptyList(),
    val actions: List<PluginActionPreset> = emptyList(),
    val themes: List<PluginThemePreset> = emptyList(),
    val categories: List<PluginCategoryPreset> = emptyList(),
    val ipcChannels: List<String> = emptyList(),
    val ipcEvents: List<String> = emptyList(),
)

/** 运行期与宿主交互的能力集合（网络白名单、配置、私有存储、日志/提示、注册收集）。 */
internal interface RuntimeHost {
    fun configJson(): String
    fun http(requestJson: String): String
    fun storageGet(key: String): String?
    fun storageSet(key: String, value: String)
    fun storageRemove(key: String)
    fun log(message: String)
    fun notify(message: String)
    /** 通用宿主 API（返回 {"ok":true,"result":...} 或 {"ok":false,"error":...} JSON 信封）。 */
    fun hostCall(method: String, argsJson: String): String
    /** 全开放 Java 互操作模式下注入脚本作用域的 Java 对象（默认无）。 */
    fun javaObjects(): Map<String, Any> = emptyMap()
}

internal interface PluginRuntime {
    val runtimeLabel: String
    fun describe(): Result<RuntimeDiscovery>
    fun invokeTool(toolId: String, argsJson: String): Result<String>
    fun invokeHook(name: String, ctxJson: String): Result<String?>
    fun invokePanel(panelId: String, action: String, dataJson: String): Result<String?>
    fun invokeProtocol(protocolId: String, action: String, dataJson: String): Result<String>
    fun invokeAction(actionId: String, ctxJson: String): Result<String>
    fun invokeCategory(categoryId: String, entryId: String, dataJson: String): Result<String>
    /** 插件间通信：调用本插件导出的具名通道；ctxJson 含 {channel, args, from, sessionId, timestamp}。 */
    fun invokeIpcChannel(channel: String, ctxJson: String): Result<String>
    fun close()
}

private val runtimeJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
}

/** 把注册阶段的 JSON 元数据解析为内部结构；JS 与 DEX 两种运行时共用。 */
internal class DiscoveryCollector {
    val tools = LinkedHashMap<String, DiscoveredTool>()
    val providers = LinkedHashMap<String, PluginProviderPreset>()
    val hooks = LinkedHashSet<String>()
    val protocols = LinkedHashMap<String, PluginProtocolPreset>()
    val actions = LinkedHashMap<String, PluginActionPreset>()
    val themes = LinkedHashMap<String, PluginThemePreset>()
    val categories = LinkedHashMap<String, PluginCategoryPreset>()
    val ipcChannels = LinkedHashSet<String>()
    val ipcEvents = LinkedHashSet<String>()

    fun registerTool(metaJson: String) {
        val obj = runCatching { runtimeJson.parseToJsonElement(metaJson).jsonObject }.getOrNull() ?: return
        val id = obj.strOf("id").trim()
        if (id.isEmpty()) return
        val title = obj.strOf("title").ifBlank { id }
        val description = obj.strOf("description")
        val parameters = obj["parameters"]?.toString() ?: """{"type":"object","properties":{}}"""
        tools[id] = DiscoveredTool(id, title, description, parameters)
    }

    fun registerProvider(providerJson: String) {
        val preset = runCatching {
            val obj = runtimeJson.parseToJsonElement(providerJson).jsonObject
            // 作者把模型 params 写成对象/数组时，转为 JSON 字符串以匹配模型结构
            val modelsEl = obj["models"]
            val normalized = if (modelsEl is JsonArray) {
                val fixed = modelsEl.map { item ->
                    val mo = item as? JsonObject
                    val p = mo?.get("params")
                    if (mo != null && p != null && p !is kotlinx.serialization.json.JsonPrimitive) {
                        JsonObject(mo + ("params" to kotlinx.serialization.json.JsonPrimitive(p.toString())))
                    } else {
                        item
                    }
                }
                JsonObject(obj + ("models" to JsonArray(fixed)))
            } else {
                obj
            }
            runtimeJson.decodeFromJsonElement(PluginProviderPreset.serializer(), normalized)
        }.getOrNull() ?: return
        if (preset.id.isBlank()) return
        val clean = preset.copy(
            id = preset.id.trim(),
            name = preset.name.ifBlank { preset.id.trim() },
            protocol = preset.protocol.trim().lowercase().ifBlank { "openai-chat" },
            models = preset.models.filter { it.id.isNotBlank() },
        )
        providers[clean.id] = clean
    }

    fun registerHook(name: String) {
        val n = name.trim()
        if (n.isNotEmpty()) hooks.add(n)
    }

    fun registerIpcChannel(name: String) {
        val n = name.trim()
        if (n.isNotEmpty()) ipcChannels.add(n)
    }

    fun registerIpcEvent(name: String) {
        val n = name.trim()
        if (n.isNotEmpty()) ipcEvents.add(n)
    }

    fun registerProtocol(metaJson: String) {
        val obj = runCatching { runtimeJson.parseToJsonElement(metaJson).jsonObject }.getOrNull() ?: return
        val id = obj.strOf("id").trim()
        if (id.isEmpty()) return
        protocols[id] = PluginProtocolPreset(
            id = id,
            name = obj.strOf("name").ifBlank { id },
            description = obj.strOf("description"),
        )
    }

    fun registerAction(metaJson: String) {
        val obj = runCatching { runtimeJson.parseToJsonElement(metaJson).jsonObject }.getOrNull() ?: return
        val id = obj.strOf("id").trim()
        if (id.isEmpty()) return
        val placement = obj.strOf("placement").lowercase().ifBlank { "settings" }
        actions[id] = PluginActionPreset(
            id = id,
            title = obj.strOf("title").ifBlank { id },
            description = obj.strOf("description"),
            placement = if (placement == "chat") "chat" else "settings",
        )
    }

    fun registerTheme(metaJson: String) {
        val obj = runCatching { runtimeJson.parseToJsonElement(metaJson).jsonObject }.getOrNull() ?: return
        val id = obj.strOf("id").trim()
        if (id.isEmpty()) return
        themes[id] = PluginThemePreset(
            id = id,
            name = obj.strOf("name").ifBlank { id },
            primary = obj.strOf("primary").trim(),
            secondary = obj.strOf("secondary").trim(),
            background = obj.strOf("background").trim(),
        )
    }

    fun registerCategory(metaJson: String) {
        val obj = runCatching { runtimeJson.parseToJsonElement(metaJson).jsonObject }.getOrNull() ?: return
        val id = obj.strOf("id").trim().take(40)
        if (id.isEmpty()) return
        val entries = ArrayList<PluginCategoryEntry>()
        (obj["entries"] as? JsonArray)?.forEachIndexed { idx, el ->
            if (entries.size >= 50) return@forEachIndexed
            val entry = when (el) {
                is JsonPrimitive -> {
                    val s = el.contentOrNull?.trim().orEmpty()
                    if (s.isEmpty()) null else PluginCategoryEntry(id = s.take(60), title = s.take(80))
                }
                is JsonObject -> {
                    val eid = el.strOf("id").trim().ifBlank { "entry" + (idx + 1) }.take(60)
                    val title = el.strOf("title").trim().ifBlank { eid }.take(80)
                    PluginCategoryEntry(
                        id = eid,
                        title = title,
                        subtitle = el.strOf("subtitle").trim().take(160),
                        description = el.strOf("description").trim().take(400),
                        badge = el.strOf("badge").trim().take(40),
                    )
                }
                else -> null
            } ?: return@forEachIndexed
            if (entries.none { it.id == entry.id }) entries.add(entry)
        }
        categories[id] = PluginCategoryPreset(
            id = id,
            title = obj.strOf("title").trim().take(40).ifBlank { id },
            subtitle = obj.strOf("subtitle").trim().take(120),
            description = obj.strOf("description").trim().take(400),
            panel = obj.strOf("panel").trim().take(60),
            entries = entries,
        )
    }
}

private fun JsonObject.strOf(key: String): String = this[key]?.let { el ->
    (el as? JsonPrimitive)?.contentOrNull ?: el.toString()
}.orEmpty()

internal fun DiscoveryCollector.toRuntimeDiscovery(): RuntimeDiscovery = RuntimeDiscovery(
    tools = tools.values.toList(),
    providers = providers.values.toList(),
    hooks = hooks.toList(),
    protocols = protocols.values.toList(),
    actions = actions.values.toList(),
    themes = themes.values.toList(),
    categories = categories.values.toList(),
    ipcChannels = ipcChannels.toList(),
    ipcEvents = ipcEvents.toList(),
)

/**
 * JS 插件运行时：持有常驻引擎（单线程 + 持久作用域）。
 * - 首次 describe 执行一次入口脚本并收集注册元数据；
 * - 之后工具 / 钩子 / 面板 / 协议 / 动作 / 分类 / 事件调用复用同一作用域，顶层变量与函数跨调用保持；
 * - 调用按提交顺序串行执行；超时后引擎自动重建作用域。
 */
internal class PluginJsRuntimeInstance(
    private val entryFile: File,
    private val host: RuntimeHost,
    private val allowJava: Boolean = false,
) : PluginRuntime {
    override val runtimeLabel = "JS"

    private val lifecycle = Any()
    private var engine: PluginJsEngine? = null

    @Volatile
    private var describeCollector: DiscoveryCollector? = null

    private val bridge = PluginHostBridge { method, argsJson ->
        when (method) {
            "registerTool" -> {
                describeCollector?.registerTool(argsJson)
                "ok"
            }
            "registerProvider" -> {
                describeCollector?.registerProvider(argsJson)
                "ok"
            }
            "registerHook" -> {
                val name = runCatching { runtimeJson.parseToJsonElement(argsJson).jsonObject.strOf("name") }.getOrDefault("")
                describeCollector?.registerHook(name)
                "ok"
            }
            "registerProtocol" -> {
                describeCollector?.registerProtocol(argsJson)
                "ok"
            }
            "registerAction" -> {
                describeCollector?.registerAction(argsJson)
                "ok"
            }
            "registerTheme" -> {
                describeCollector?.registerTheme(argsJson)
                "ok"
            }
            "registerCategory" -> {
                describeCollector?.registerCategory(argsJson)
                "ok"
            }
            "registerIpcChannel" -> {
                val name = runCatching { runtimeJson.parseToJsonElement(argsJson).jsonObject.strOf("name") }.getOrDefault("")
                describeCollector?.registerIpcChannel(name)
                "ok"
            }
            "registerIpcEvent" -> {
                val name = runCatching { runtimeJson.parseToJsonElement(argsJson).jsonObject.strOf("name") }.getOrDefault("")
                describeCollector?.registerIpcEvent(name)
                "ok"
            }
            "getConfig" -> host.configJson()
            "http" -> host.http(argsJson)
            "storageGet" -> {
                val key = runCatching { runtimeJson.parseToJsonElement(argsJson).jsonObject.strOf("key") }.getOrDefault("")
                val v = host.storageGet(key)
                if (v == null) "null" else JsonPrimitive(v).toString()
            }
            "storageSet" -> {
                val obj = runCatching { runtimeJson.parseToJsonElement(argsJson).jsonObject }.getOrNull()
                val key = obj?.strOf("key").orEmpty()
                val value = obj?.strOf("value").orEmpty()
                if (key.isNotEmpty()) host.storageSet(key, value)
                "ok"
            }
            "storageRemove" -> {
                val key = runCatching { runtimeJson.parseToJsonElement(argsJson).jsonObject.strOf("key") }.getOrDefault("")
                if (key.isNotEmpty()) host.storageRemove(key)
                "ok"
            }
            "log" -> {
                val msg = runCatching { runtimeJson.parseToJsonElement(argsJson).jsonObject.strOf("message") }.getOrDefault("")
                host.log(msg)
                "ok"
            }
            "notify" -> {
                val msg = runCatching { runtimeJson.parseToJsonElement(argsJson).jsonObject.strOf("message") }.getOrDefault("")
                host.notify(msg)
                "ok"
            }
            "host" -> {
                val obj = runCatching { runtimeJson.parseToJsonElement(argsJson).jsonObject }.getOrNull()
                val m = obj?.strOf("method").orEmpty()
                val args = obj?.get("args")?.toString() ?: "{}"
                if (m.isEmpty()) """{"ok":false,"error":"host 缺少 method"}""" else host.hostCall(m, args)
            }
            else -> """{"ok":false,"error":"未知宿主方法：$method"}"""
        }
    }

    private fun engineOrNull(): Result<PluginJsEngine> = synchronized(lifecycle) {
        engine?.let { return Result.success(it) }
        if (!entryFile.isFile) return Result.failure(IllegalStateException("找不到 JS 入口文件：${entryFile.name}"))
        val script = runCatching { entryFile.readText(Charsets.UTF_8) }.getOrElse { return Result.failure(it) }
        val obj = if (allowJava) host.javaObjects() else emptyMap()
        val created = runCatching { PluginJsEngine(script, allowJava, obj, bridge) }.getOrElse { return Result.failure(it) }
        engine = created
        Result.success(created)
    }

    private fun parseEnvelope(raw: String): Result<String> {
        val obj = runCatching { runtimeJson.parseToJsonElement(raw).jsonObject }.getOrElse {
            return Result.failure(IllegalStateException("插件返回了无法解析的结果：${raw.take(200)}"))
        }
        val ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull ?: false
        if (!ok) {
            return Result.failure(IllegalStateException(obj.strOf("error").ifBlank { "插件执行失败" }))
        }
        return Result.success(obj.strOf("result"))
    }

    override fun describe(): Result<RuntimeDiscovery> {
        val collector = DiscoveryCollector()
        describeCollector = collector
        val res = try {
            engineOrNull().fold(
                onSuccess = { it.call("describe", "{}", 8_000L) },
                onFailure = { Result.failure(it) },
            )
        } finally {
            describeCollector = null
        }
        return res.map { collector.toRuntimeDiscovery() }
    }

    private fun invoke(mode: String, payloadJson: String, timeoutMs: Long = 25_000L): Result<String> =
        engineOrNull().fold(
            onSuccess = { e ->
                e.call(mode, payloadJson, timeoutMs).fold(
                    onSuccess = { raw -> parseEnvelope(raw) },
                    onFailure = { Result.failure(it) },
                )
            },
            onFailure = { Result.failure(it) },
        )

    override fun invokeTool(toolId: String, argsJson: String): Result<String> {
        val argsEl = runCatching { runtimeJson.parseToJsonElement(argsJson) }.getOrDefault(JsonObject(emptyMap()))
        val payload = buildJsonObject {
            put("id", toolId)
            put("args", argsEl)
        }.toString()
        return invoke("tool", payload)
    }

    override fun invokeHook(name: String, ctxJson: String): Result<String?> {
        val ctxEl = runCatching { runtimeJson.parseToJsonElement(ctxJson) }.getOrDefault(JsonObject(emptyMap()))
        val payload = buildJsonObject {
            put("name", name)
            put("ctx", ctxEl)
        }.toString()
        return invoke("hook", payload, timeoutMs = 15_000L).map { raw ->
            if (raw == "null" || raw.isBlank()) null else raw
        }
    }

    override fun invokePanel(panelId: String, action: String, dataJson: String): Result<String?> {
        val dataEl = runCatching { runtimeJson.parseToJsonElement(dataJson) }.getOrDefault(JsonObject(emptyMap()))
        val payload = buildJsonObject {
            put("panelId", panelId)
            put("action", action)
            put("data", dataEl)
        }.toString()
        return invoke("panel", payload).map { raw ->
            if (raw == "null" || raw.isBlank()) null else raw
        }
    }

    override fun invokeProtocol(protocolId: String, action: String, dataJson: String): Result<String> {
        val dataEl = runCatching { runtimeJson.parseToJsonElement(dataJson) }.getOrDefault(JsonObject(emptyMap()))
        val payload = buildJsonObject {
            put("protocolId", protocolId)
            put("action", action)
            put("data", dataEl)
        }.toString()
        return invoke("protocol", payload, timeoutMs = 45_000L)
    }

    override fun invokeAction(actionId: String, ctxJson: String): Result<String> {
        val ctxEl = runCatching { runtimeJson.parseToJsonElement(ctxJson) }.getOrDefault(JsonObject(emptyMap()))
        val payload = buildJsonObject {
            put("id", actionId)
            put("ctx", ctxEl)
        }.toString()
        return invoke("action", payload, timeoutMs = 60_000L)
    }

    override fun invokeCategory(categoryId: String, entryId: String, dataJson: String): Result<String> {
        val dataEl = runCatching { runtimeJson.parseToJsonElement(dataJson) }.getOrDefault(JsonObject(emptyMap()))
        val payload = buildJsonObject {
            put("categoryId", categoryId)
            put("entryId", entryId)
            put("data", dataEl)
        }.toString()
        return invoke("category", payload, timeoutMs = 60_000L)
    }

    override fun invokeIpcChannel(channel: String, ctxJson: String): Result<String> {
        val ctxEl = runCatching { runtimeJson.parseToJsonElement(ctxJson) }.getOrDefault(JsonObject(emptyMap()))
        val payload = buildJsonObject {
            put("channel", channel)
            put("ctx", ctxEl)
        }.toString()
        return invoke("ipc", payload, timeoutMs = 25_000L)
    }

    override fun close() {
        val old = synchronized(lifecycle) {
            engine.also { engine = null }
        }
        runCatching { old?.close() }
    }
}

/**
 * DEX 插件运行时：DexClassLoader 加载 classes.dex，通过 AictDexPlugin 接口调用插件。
 * 所有调用在插件专属单线程执行器上串行执行，并带超时保护（超时后隔离旧工作线程并重置插件实例）。
 */
internal class PluginDexRuntimeInstance(
    private val dir: File,
    private val manifest: PluginManifest,
    private val host: RuntimeHost,
) : PluginRuntime {
    override val runtimeLabel = "DEX"

    private class WorkerState {
        var loader: DexClassLoader? = null
        var instance: AictDexPlugin? = null
        var collector: DiscoveryCollector? = null
    }

    private val lifecycle = Any()
    private var generation = AtomicInteger(0)
    private var executor: ExecutorService? = null
    private var worker: WorkerState? = null

    private class HostAdapter(
        private val collector: DiscoveryCollector,
        private val host: RuntimeHost,
    ) : DexPluginHost {
        override fun registerTool(metaJson: String) = collector.registerTool(metaJson)
        override fun registerProvider(metaJson: String) = collector.registerProvider(metaJson)
        override fun registerHook(name: String) = collector.registerHook(name)
        override fun getConfig(): String = host.configJson()
        override fun getStorage(key: String): String? = host.storageGet(key)
        override fun setStorage(key: String, value: String) = host.storageSet(key, value)
        override fun removeStorage(key: String) = host.storageRemove(key)
        override fun http(requestJson: String): String = host.http(requestJson)
        override fun log(message: String) = host.log(message)
        override fun notify(message: String) = host.notify(message)
        override fun call(method: String, argsJson: String): String = host.hostCall(method, argsJson ?: "{}")
        override fun registerProtocol(metaJson: String) = collector.registerProtocol(metaJson)
        override fun registerAction(metaJson: String) = collector.registerAction(metaJson)
        override fun registerTheme(metaJson: String) = collector.registerTheme(metaJson)
        override fun registerCategory(metaJson: String) = collector.registerCategory(metaJson)
        override fun registerIpcChannel(name: String) = collector.registerIpcChannel(name)
        override fun registerIpcEvent(name: String) = collector.registerIpcEvent(name)
        override fun emit(event: String, payloadJson: String): String =
            host.hostCall("ipc.emit", buildJsonObject {
                put("event", event)
                put("payload", runCatching { runtimeJson.parseToJsonElement(payloadJson.ifBlank { "{}" }) }
                    .getOrDefault(JsonObject(emptyMap())))
            }.toString())
        override fun callPlugin(pluginId: String, channel: String, argsJson: String): String =
            host.hostCall("plugins.call", buildJsonObject {
                put("pluginId", pluginId)
                put("channel", channel)
                put("args", runCatching { runtimeJson.parseToJsonElement(argsJson.ifBlank { "{}" }) }
                    .getOrDefault(JsonObject(emptyMap())))
            }.toString())
    }

    private fun ensureRegistered(ws: WorkerState): Pair<AictDexPlugin, DiscoveryCollector> {
        var plugin = ws.instance
        if (plugin == null) {
            val dex = File(dir, "classes.dex")
            if (!dex.isFile) throw IllegalStateException("DEX 插件缺少 classes.dex")
            if (manifest.entry.isBlank()) throw IllegalStateException("plugin.json 缺少 entry 类名")
            val optDir = File(dir, ".odex").apply { mkdirs() }
            val cl = DexClassLoader(dir.absolutePath, optDir.absolutePath, null, AictDexPlugin::class.java.classLoader)
            val obj = cl.loadClass(manifest.entry).getDeclaredConstructor().newInstance()
            plugin = obj as? AictDexPlugin
                ?: throw IllegalStateException("入口类 ${manifest.entry} 未实现 AictDexPlugin 接口")
            ws.loader = cl
            ws.instance = plugin
        }
        val p = plugin!!
        val col = ws.collector ?: DiscoveryCollector().also { c ->
            p.onRegister(HostAdapter(c, host))
            ws.collector = c
        }
        return p to col
    }

    private fun <T> withWorker(timeoutMs: Long, block: (AictDexPlugin, DiscoveryCollector) -> T): Result<T> {
        val pair = synchronized(lifecycle) {
            if (executor == null || worker == null) {
                val ws = WorkerState()
                val gen = generation.incrementAndGet()
                executor = Executors.newSingleThreadExecutor { r ->
                    Thread(r, "aict-plugin-dex-$gen").apply { isDaemon = true }
                }
                worker = ws
            }
            executor!! to worker!!
        }
        val (exec, ws) = pair
        val future = try {
            exec.submit(Callable<T> {
                val (p, c) = ensureRegistered(ws)
                block(p, c)
            })
        } catch (e: RejectedExecutionException) {
            return Result.failure(IllegalStateException("插件运行时已关闭"))
        }
        val effective = timeoutMs.coerceIn(500L, 120_000L)
        return try {
            Result.success(future.get(effective, TimeUnit.MILLISECONDS))
        } catch (e: TimeoutException) {
            future.cancel(true)
            synchronized(lifecycle) {
                if (worker === ws) {
                    executor?.let { runCatching { it.shutdownNow() } }
                    executor = null
                    worker = null
                }
            }
            Result.failure(IllegalStateException("插件 DEX 执行超时（超过 ${effective / 1000.0} 秒）"))
        } catch (e: ExecutionException) {
            val cause = e.cause ?: e
            Result.failure(IllegalStateException(cause.message ?: cause.javaClass.simpleName))
        } catch (e: CancellationException) {
            Result.failure(IllegalStateException("插件调用已取消"))
        } catch (e: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            Result.failure(IllegalStateException("插件调用被取消"))
        }
    }

    override fun describe(): Result<RuntimeDiscovery> =
        withWorker(15_000L) { _, c -> c.toRuntimeDiscovery() }

    override fun invokeTool(toolId: String, argsJson: String): Result<String> =
        withWorker(30_000L) { plugin, _ -> plugin.onInvoke("tool", toolId, argsJson.ifBlank { "{}" }) ?: "" }

    override fun invokeHook(name: String, ctxJson: String): Result<String?> =
        withWorker(15_000L) { plugin, _ ->
            val raw = plugin.onInvoke("hook", name, ctxJson.ifBlank { "{}" })
            if (raw.isNullOrBlank() || raw == "null") null else raw
        }

    override fun invokePanel(panelId: String, action: String, dataJson: String): Result<String?> =
        withWorker(25_000L) { plugin, _ ->
            val raw = plugin.onInvoke("panel", "$panelId/$action", dataJson.ifBlank { "{}" })
            if (raw.isNullOrBlank() || raw == "null") null else raw
        }

    override fun invokeProtocol(protocolId: String, action: String, dataJson: String): Result<String> =
        withWorker(45_000L) { plugin, _ ->
            plugin.onInvoke("protocol", "$protocolId/$action", dataJson.ifBlank { "{}" }) ?: ""
        }

    override fun invokeAction(actionId: String, ctxJson: String): Result<String> =
        withWorker(60_000L) { plugin, _ ->
            plugin.onInvoke("action", actionId, ctxJson.ifBlank { "{}" }) ?: ""
        }

    override fun invokeCategory(categoryId: String, entryId: String, dataJson: String): Result<String> =
        withWorker(60_000L) { plugin, _ ->
            plugin.onInvoke("category", "$categoryId/$entryId", dataJson.ifBlank { "{}" }) ?: ""
        }

    override fun invokeIpcChannel(channel: String, ctxJson: String): Result<String> =
        withWorker(25_000L) { plugin, _ ->
            plugin.onInvoke("ipc", channel, ctxJson.ifBlank { "{}" }) ?: ""
        }

    override fun close() {
        val oldExec: ExecutorService?
        val oldWorker: WorkerState?
        synchronized(lifecycle) {
            oldExec = executor
            oldWorker = worker
            executor = null
            worker = null
        }
        if (oldExec != null) {
            runCatching {
                val f = oldExec.submit { runCatching { oldWorker?.instance?.onUnload() } }
                f.get(1_500, TimeUnit.MILLISECONDS)
            }
            runCatching { oldExec.shutdownNow() }
        }
    }
}
