package com.aichat.terminal.tools.plugin

import android.content.Context
import android.net.Uri
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.ProviderConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * 插件管理器：负责 zip 包校验/安装、声明式配置、运行时加载、工具/提供商/钩子/面板分发。
 *
 * 插件目录：filesDir/plugins/<id>/（解压内容）
 * 索引：filesDir/plugins/installed.json（启用状态、配置）
 * 私有存储：SharedPreferences("aict_plugin_storage_<id>")
 */
class PluginManager(private val context: Context) {
    companion object {
        const val MAX_ZIP_BYTES = 25 * 1024 * 1024
        const val MAX_EXTRACTED_BYTES = 40 * 1024 * 1024
        const val MAX_ZIP_ENTRIES = 400
        const val MAX_FILE_BYTES = 16 * 1024 * 1024
        const val MAX_HTTP_RESPONSE_CHARS = 400_000
        const val MAX_LOG_LINES = 80
        /** 插件间通信：单次消息（payload/args/result）最大字符数 */
        const val MAX_IPC_PAYLOAD_CHARS = 64 * 1024
        /** 插件间通信：事件队列最大待投递条数 */
        const val MAX_IPC_EVENT_QUEUE = 512
        /** 插件间通信：调用链最大深度 */
        const val MAX_IPC_CALL_DEPTH = 8

        val TOOL_PREFIX = "plugin_"

        /** 宿主版本（与 app/build.gradle.kts 的 versionName 同步；用于插件 minHostVersion 校验） */
        const val HOST_VERSION = "6.0.0"

        /** 插件 id / 工具 id 等转成模型函数名安全字符。 */
        fun sanitizeName(raw: String): String = raw.replace(Regex("[^A-Za-z0-9]"), "_")

        fun exposedToolName(pluginId: String, toolId: String): String =
            TOOL_PREFIX + sanitizeName(pluginId).take(26) + "_" + sanitizeName(toolId).take(32)

        fun pluginProviderId(pluginId: String, presetId: String): String =
            "plugin_" + sanitizeName(pluginId) + "_" + sanitizeName(presetId)

        fun mapProtocol(raw: String): ApiProtocol = when (raw.trim().lowercase()) {
            "openai-responses", "responses" -> ApiProtocol.OPENAI_RESPONSES
            "anthropic", "messages" -> ApiProtocol.ANTHROPIC
            else -> ApiProtocol.OPENAI_CHAT
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    private val rootDir = File(context.filesDir, "plugins")
    private val indexFile = File(rootDir, "installed.json")
    private val lock = Any()
    /** 插件运行时（JS 线程）读取配置与日志时不能等待主锁，否则会与持有主锁的调用线程死锁 */
    private val logLock = Any()
    @Volatile
    private var configCache: Map<String, Map<String, String>> = emptyMap()
    @Volatile
    private var grantsCache: Map<String, PluginGrants> = emptyMap()
    private val states = ArrayList<InstalledPluginState>()
    private val infos = LinkedHashMap<String, PluginInfo>()
    private val runtimes = LinkedHashMap<String, PluginRuntime>()
    private val logs = HashMap<String, ArrayDeque<String>>()
    private val toolRoutes = HashMap<String, Pair<String, String>>()
    /** 插件间通信事件的有序投递队列（与宿主观察事件分离，但不持有主锁） */
    private val ipcEventExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "aict-plugin-ipc-events").apply { isDaemon = true }
    }
    private val ipcEventPending = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    private var pluginToolListCache: List<PluginToolInfo> = emptyList()
    private var loaded = false

    private val _plugins = MutableStateFlow<List<PluginInfo>>(emptyList())
    val plugins: StateFlow<List<PluginInfo>> = _plugins.asStateFlow()

    /** 由 AppViewModel 注入，用于插件调用 notify() 时展示提示。 */
    @Volatile
    var onToast: ((String) -> Unit)? = null

    /** 由 AppViewModel 注入：应用级宿主 API（设置/会话/提供商/工具等）与 Java 互操作对象。 */
    @Volatile
    var appHost: PluginAppHost? = null

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    // ---------------- 索引与加载 ----------------

    private fun readIndex(): List<InstalledPluginState> = runCatching {
        if (!indexFile.isFile) return emptyList()
        json.decodeFromString<PluginIndex>(indexFile.readText(Charsets.UTF_8)).plugins
    }.getOrDefault(emptyList())

    private fun persistIndex() {
        runCatching {
            rootDir.mkdirs()
            indexFile.writeText(json.encodeToString(PluginIndex(states.toList())), Charsets.UTF_8)
        }
    }

    /** 加载所有已安装插件（需在 IO 线程调用）。可重复调用。 */
    fun loadAll() {
        synchronized(lock) {
            rootDir.mkdirs()
            runtimes.values.forEach { runCatching { it.close() } }
            runtimes.clear()
            infos.clear()
            toolRoutes.clear()
            states.clear()
            states.addAll(readIndex().filter { safeId(it.id).isNotEmpty() })
            loaded = true
            for (state in states) {
                val info = buildInfo(state)
                infos[state.id] = info
            }
            publishLocked()
        }
    }

    private fun safeId(id: String): String =
        if (Regex("^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$").matches(id)) id else ""

    private fun ensureLoadedLocked() {
        if (!loaded) {
            rootDir.mkdirs()
            val list = readIndex().filter { safeId(it.id).isNotEmpty() }
            states.addAll(list)
            for (state in states) infos[state.id] = buildInfo(state)
            loaded = true
            publishLocked()
        }
    }

    private fun publishLocked() {
        toolRoutes.clear()
        val grantMap = LinkedHashMap<String, PluginGrants>()
        for (info in infos.values) {
            grantMap[info.id] = info.grants
            if (!info.enabled || info.error != null) continue
            if (!info.permissionGranted("tools")) continue
            for (t in info.tools) {
                if (!info.featureEnabled("tool", t.id)) continue
                toolRoutes[t.exposedName] = info.id to t.id
            }
        }
        grantsCache = grantMap
        pluginToolListCache = infos.values.filter { it.enabled && it.error == null && it.permissionGranted("tools") }
            .flatMap { info -> info.tools.filter { info.featureEnabled("tool", it.id) } }
        _plugins.value = states.mapNotNull { infos[it.id] }
    }

    /** 无锁快照：供插件宿主线程（如 Aict.tools.list）读取，避免与插件调用线程互相等待主锁。 */
    fun pluginToolSpecsUnsafe(): List<PluginToolInfo> = pluginToolListCache

    /** 运行时宿主线程（JS/DEX）判断权限时使用，不获取主锁避免死锁。 */
    private fun hostPermissionGranted(pluginId: String, manifest: PluginManifest, key: String): Boolean {
        val grants = grantsCache[pluginId] ?: PluginGrants()
        return grants.permissions[key] ?: manifest.defaultPermissionGranted(key)
    }

    private fun configMapLocked(manifest: PluginManifest, state: InstalledPluginState): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (f in manifest.settings) {
            if (f.key.isBlank()) continue
            out[f.key] = state.config[f.key] ?: f.default
        }
        return out
    }

    private fun buildInfo(state: InstalledPluginState): PluginInfo {
        val id = state.id
        val dir = File(rootDir, id)
        val grants = state.grants
        grantsCache = grantsCache + (id to grants)
        val manifest = parseManifestFile(File(dir, "plugin.json"))
        if (manifest == null) {
            return PluginInfo(
                manifest = PluginManifest(id = id, name = id, version = "?", description = "清单文件缺失或损坏"),
                enabled = state.enabled,
                config = emptyMap(),
                installedAt = state.installedAt,
                dirPath = dir.absolutePath,
                grants = grants,
                error = "plugin.json 缺失或解析失败，请重新安装",
                logs = logsSnapshot(id),
            )
        }
        val config = configMapLocked(manifest, state)
        configCache = configCache + (id to config)
        runtimes.remove(id)?.let { runCatching { it.close() } }
        if (!state.enabled) {
            return PluginInfo(
                manifest = manifest,
                enabled = false,
                config = config,
                installedAt = state.installedAt,
                dirPath = dir.absolutePath,
                grants = grants,
                logs = logsSnapshot(id),
            )
        }
        val constraintErr = hostCompatibilityError(manifest) ?: dependencyError(manifest, id)
        if (constraintErr != null) {
            appendLogLocked(id, "无法加载：$constraintErr")
            return PluginInfo(
                manifest = manifest,
                enabled = true,
                config = config,
                installedAt = state.installedAt,
                dirPath = dir.absolutePath,
                grants = grants,
                error = constraintErr,
                logs = logsSnapshot(id),
            )
        }
        if (manifest.runtime == "dex" && !(grants.permissions["dex"] ?: manifest.defaultPermissionGranted("dex"))) {
            return PluginInfo(
                manifest = manifest,
                enabled = true,
                config = config,
                installedAt = state.installedAt,
                dirPath = dir.absolutePath,
                grants = grants,
                error = "权限矩阵已关闭「dex」权限，DEX 插件未加载",
                logs = logsSnapshot(id),
            )
        }
        val host = HostImpl(id, manifest)
        val allowJava = grants.permissions["java"] ?: manifest.defaultPermissionGranted("java")
        val runtime = if (manifest.runtime == "dex") {
            PluginDexRuntimeInstance(dir, manifest, host)
        } else {
            PluginJsRuntimeInstance(File(dir, manifest.entry), host, allowJava = allowJava)
        }
        val discovery = runtime.describe()
        if (discovery.isFailure) {
            val err = discovery.exceptionOrNull()?.message ?: "插件初始化失败"
            appendLogLocked(id, "初始化失败：$err")
            runCatching { runtime.close() }
            return PluginInfo(
                manifest = manifest,
                enabled = true,
                config = config,
                installedAt = state.installedAt,
                dirPath = dir.absolutePath,
                grants = grants,
                error = err,
                logs = logsSnapshot(id),
            )
        }
        val d = discovery.getOrThrow()
        runtimes[id] = runtime
        val tools = d.tools.map { t ->
            PluginToolInfo(
                id = t.id,
                exposedName = exposedToolName(id, t.id),
                title = t.title,
                description = t.description,
                parametersJson = t.parametersJson,
            )
        }
        val protocolPresets = d.protocols
        val providers = d.providers.map { preset ->
            val rawProto = preset.protocol.trim()
            val customProto = when {
                rawProto.startsWith("plugin:", ignoreCase = true) -> rawProto.substringAfter(':').trim()
                rawProto.lowercase() in setOf("openai-chat", "chat", "openai-responses", "responses", "anthropic", "messages") -> ""
                protocolPresets.any { it.id == rawProto } -> rawProto
                else -> ""
            }
            ProviderConfig(
                id = pluginProviderId(id, preset.id),
                name = preset.name,
                protocol = if (customProto.isNotEmpty()) ApiProtocol.OPENAI_CHAT else mapProtocol(preset.protocol),
                baseUrl = preset.baseUrl,
                enabled = true,
                headers = preset.headers,
                models = preset.models.map { it.toModelConfig() },
                builtin = false,
                pluginId = id,
                pluginProtocolId = customProto,
            )
        }
        val hooks = d.hooks.map { PluginHookInfo(it, hookDescription(it)) }
        // 导出通道须在清单 provides 中列出；订阅事件须在 consumes.events 中声明（* 或 on* 除外）
        val validChannels = d.ipcChannels.filter { it in manifest.provides }
        val validEvents = d.ipcEvents.filter { ipcConsumesAllows(manifest.consumes.events, it) }
        return PluginInfo(
            manifest = manifest,
            enabled = true,
            config = config,
            installedAt = state.installedAt,
            dirPath = dir.absolutePath,
            grants = grants,
            tools = tools,
            providers = providers,
            hooks = hooks,
            protocols = protocolPresets,
            actions = d.actions,
            themes = d.themes,
            categories = d.categories,
            ipcChannels = validChannels,
            ipcEvents = validEvents,
            logs = logsSnapshot(id),
        )
    }

    /** 宿主版本兼容校验：minHostVersion 超过当前宿主版本则拒绝/标记错误。 */
    private fun hostCompatibilityError(m: PluginManifest): String? {
        val min = m.minHostVersion.trim()
        if (min.isEmpty()) return null
        if (!Regex("^\\d+(\\.\\d+){0,2}$").matches(min)) return "minHostVersion 格式不合法：$min"
        val host = HOST_VERSION
        return if (compareVersions(host, min) < 0) "需要宿主版本 ≥ $min（当前 $host）" else null
    }

    /** 依赖校验：依赖插件必须已安装、启用且满足版本要求。 */
    private fun dependencyError(m: PluginManifest, selfId: String): String? {
        for (raw in m.dependencies) {
            val dep = parsePluginDependency(raw) ?: return "dependencies 项格式不合法：$raw"
            if (dep.id == selfId) return "dependencies 不能依赖自身"
            val st = states.firstOrNull { it.id == dep.id } ?: return "缺少依赖插件 ${dep.id}（请先安装并启用）"
            if (!st.enabled) return "依赖插件 ${dep.id} 已停用"
            val dm = parseManifestFile(File(File(rootDir, dep.id), "plugin.json")) ?: return "依赖插件 ${dep.id} 的清单损坏"
            if (dep.minVersion.isNotEmpty() && compareVersions(dm.version, dep.minVersion) < 0) {
                return "依赖插件 ${dep.id} 版本过低（需要 ≥ ${dep.minVersion}，当前 ${dm.version}）"
            }
        }
        return null
    }

    private fun hookDescription(name: String): String = when (name) {
        "beforeRequest" -> "请求前：可追加/替换系统提示词，或合并模型参数"
        "beforeTool" -> "工具调用前：可改写参数，或跳过执行并直接返回结果"
        "afterTool" -> "工具后：可改写工具返回给模型的结果"
        "generateTitle" -> "标题生成：可自行返回会话标题，覆盖内置标题生成"
        "onUserMessage" -> "事件：用户消息已写入会话后触发"
        "onReply" -> "事件：最终答复发布后触发"
        "onSessionCreate" -> "事件：新建会话后触发"
        "onSessionDelete" -> "事件：删除会话后触发"
        "onContextBuild" -> "事件：每次请求的上下文预算/瘦身/裁剪/摘要规划完成后触发（只读观察）"
        "onError" -> "事件：模型请求失败、工具失败、上下文拦截、协议或 draft 工作流出错时触发（只读观察）"
        else -> "自定义事件/钩子（可通过 AICT.registerHook 监听；V6 跨插件事件需 ipc 权限与 consumes.events 声明）"
    }

    /** 白名单匹配：* 表示全部；否则精确匹配。 */
    private fun ipcConsumesAllows(whitelist: List<String>, value: String): Boolean =
        whitelist.any { it == "*" || it == value }

    private fun parseManifestFile(file: File): PluginManifest? {
        if (!file.isFile) return null
        return runCatching { json.decodeFromString<PluginManifest>(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun appendLogLocked(id: String, message: String) {
        synchronized(logLock) {
            val dq = logs.getOrPut(id) { ArrayDeque() }
            val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            dq.addLast("[$ts] ${message.take(500)}")
            while (dq.size > MAX_LOG_LINES) dq.removeFirst()
        }
    }

    private fun logsSnapshot(id: String): List<String> = synchronized(logLock) {
        logs[id]?.toList().orEmpty()
    }

    /** 把运行期追加的日志同步到对外快照，让插件详情页无需重启即可看到最新日志。 */
    private fun syncLogsPublished(id: String) {
        val info = infos[id] ?: return
        infos[id] = info.copy(logs = logsSnapshot(id))
        _plugins.value = states.mapNotNull { infos[it.id] }
    }

    // ---------------- zip 解析 / 校验 ----------------

    private data class ParsedPackage(val manifest: PluginManifest, val files: Map<String, ByteArray>)

    private fun normalizeEntryName(raw: String): String? {
        if (raw.isBlank()) return null
        val name = raw.replace('\\', '/')
        if (name.startsWith("/")) return null
        if (name.contains('\u0000')) return null
        val segs = name.split('/')
        if (segs.any { it == ".." || it == "." || it == "" }) return null
        if (segs.first().contains(':')) return null
        return name
    }

    private fun normalizeRelPath(raw: String): String? {
        val name = raw.trim().replace('\\', '/')
        if (name.isBlank() || name.startsWith("/") || name.contains("://")) return null
        val segs = name.split('/')
        if (segs.any { it == ".." || it == "." || it == "" || it.contains(':') || it.contains('\u0000') }) return null
        return segs.joinToString("/")
    }

    private fun parsePackage(bytes: ByteArray): Result<ParsedPackage> {
        if (bytes.isEmpty()) return Result.failure(IllegalArgumentException("zip 文件为空"))
        if (bytes.size > MAX_ZIP_BYTES) {
            return Result.failure(IllegalArgumentException("zip 过大（${bytes.size / 1024 / 1024} MB），上限 ${MAX_ZIP_BYTES / 1024 / 1024} MB"))
        }
        val rawFiles = LinkedHashMap<String, ByteArray>()
        var total = 0L
        var count = 0
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    count++
                    if (count > MAX_ZIP_ENTRIES) return Result.failure(IllegalArgumentException("zip 条目过多（上限 $MAX_ZIP_ENTRIES）"))
                    if (entry.isDirectory) continue
                    val name = normalizeEntryName(entry.name)
                        ?: return Result.failure(IllegalArgumentException("zip 包含非法路径：${entry.name}"))
                    if (name == "plugin.json" || name.endsWith(".dex") || name.endsWith(".js") || name.endsWith(".json") || name.count { it == '/' } <= 2) {
                        // 仍限制所有文件大小，防止压缩炸弹
                    }
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = zis.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                        if (out.size() > MAX_FILE_BYTES) {
                            return Result.failure(IllegalArgumentException("zip 内文件过大（${name}），单文件上限 ${MAX_FILE_BYTES / 1024 / 1024} MB"))
                        }
                        if (total > MAX_EXTRACTED_BYTES) {
                            return Result.failure(IllegalArgumentException("zip 解压后过大，上限 ${MAX_EXTRACTED_BYTES / 1024 / 1024} MB"))
                        }
                    }
                    rawFiles[name] = out.toByteArray()
                }
            }
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException("无法读取 zip：${e.message ?: "格式不正确"}"))
        }
        if (rawFiles.isEmpty()) return Result.failure(IllegalArgumentException("zip 为空"))

        val files: MutableMap<String, ByteArray>
        if (rawFiles.containsKey("plugin.json")) {
            files = rawFiles
        } else {
            val candidates = rawFiles.keys.filter { it.endsWith("/plugin.json") && it.count { c -> c == '/' } == 1 }
            if (candidates.size != 1) {
                return Result.failure(IllegalArgumentException("zip 根目录缺少 plugin.json（或请将所有文件放在同一个顶层文件夹内）"))
            }
            val prefix = candidates[0].substringBeforeLast('/') + "/"
            val stripped = LinkedHashMap<String, ByteArray>()
            for ((k, v) in rawFiles) {
                if (k.startsWith(prefix)) stripped[k.removePrefix(prefix)] = v
            }
            files = stripped
        }
        if (!files.containsKey("plugin.json")) return Result.failure(IllegalArgumentException("缺少 plugin.json"))

        val manifestRaw = runCatching { json.decodeFromString<PluginManifest>(files["plugin.json"]!!.toString(Charsets.UTF_8)) }
            .getOrElse { return Result.failure(IllegalArgumentException("plugin.json 解析失败：${it.message?.take(160)}")) }
        val manifest = validateManifest(manifestRaw, files.keys).getOrElse { return Result.failure(it) }
        return Result.success(ParsedPackage(manifest, files))
    }

    private fun validateManifest(m: PluginManifest, fileNames: Set<String>): Result<PluginManifest> {
        if (m.schemaVersion != 1) return Result.failure(IllegalArgumentException("不支持的 schemaVersion=${m.schemaVersion}（当前支持 1）"))
        if (!Regex("^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$").matches(m.id)) {
            return Result.failure(IllegalArgumentException("插件 id 不合法：需 2–64 位字母/数字/._-，且以字母或数字开头"))
        }
        if (m.name.isBlank()) return Result.failure(IllegalArgumentException("plugin.json 缺少 name"))
        if (m.version.isBlank()) return Result.failure(IllegalArgumentException("plugin.json 缺少 version"))
        if (m.permissions.size > 40) return Result.failure(IllegalArgumentException("permissions 过多"))
        if (m.networkDomains.size > 60) return Result.failure(IllegalArgumentException("networkDomains 过多"))
        val runtime = m.runtime.trim().lowercase()
        if (runtime != "js" && runtime != "dex") {
            return Result.failure(IllegalArgumentException("runtime 只能是 js 或 dex（收到 ${m.runtime}）"))
        }
        var entry = m.entry.trim()
        if (runtime == "js") {
            val rel = normalizeRelPath(entry) ?: return Result.failure(IllegalArgumentException("entry 路径不合法：${m.entry}"))
            if (!fileNames.contains(rel)) return Result.failure(IllegalArgumentException("找不到 JS 入口文件：$rel"))
            entry = rel
        } else {
            if (!Regex("^[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+$").matches(entry)) {
                return Result.failure(IllegalArgumentException("DEX entry 必须是完整类名（如 com.example.Plugin）"))
            }
            if (!fileNames.contains("classes.dex")) return Result.failure(IllegalArgumentException("DEX 插件缺少 classes.dex"))
        }
        val settingKeys = HashSet<String>()
        val settings = ArrayList<PluginSettingField>()
        for (f in m.settings) {
            if (!Regex("^[A-Za-z0-9_.-]{1,40}$").matches(f.key)) {
                return Result.failure(IllegalArgumentException("配置字段 key 不合法：${f.key}"))
            }
            if (!settingKeys.add(f.key)) return Result.failure(IllegalArgumentException("配置字段 key 重复：${f.key}"))
            if (f.label.isBlank()) return Result.failure(IllegalArgumentException("配置字段 ${f.key} 缺少 label"))
            val type = f.type.lowercase()
            if (type !in setOf("text", "textarea", "password", "switch", "number", "select")) {
                return Result.failure(IllegalArgumentException("配置字段 ${f.key} 的 type 不支持：${f.type}"))
            }
            if (type == "select" && f.options.isEmpty()) {
                return Result.failure(IllegalArgumentException("select 字段 ${f.key} 需要提供 options"))
            }
            settings.add(f.copy(type = type))
        }
        val panelIds = HashSet<String>()
        val panels = ArrayList<PluginPanelDecl>()
        for (p in m.panels) {
            if (!Regex("^[A-Za-z0-9_.-]{1,40}$").matches(p.id)) {
                return Result.failure(IllegalArgumentException("面板 id 不合法：${p.id}"))
            }
            if (!panelIds.add(p.id)) return Result.failure(IllegalArgumentException("面板 id 重复：${p.id}"))
            val rel = normalizeRelPath(p.entry) ?: return Result.failure(IllegalArgumentException("面板入口路径不合法：${p.entry}"))
            if (!fileNames.contains(rel)) return Result.failure(IllegalArgumentException("找不到面板 HTML 文件：$rel"))
            if (!rel.lowercase().endsWith(".html") && !rel.lowercase().endsWith(".htm")) {
                return Result.failure(IllegalArgumentException("面板入口必须是 .html/.htm 文件：$rel"))
            }
            if (p.title.isBlank()) return Result.failure(IllegalArgumentException("面板 ${p.id} 缺少 title"))
            panels.add(p.copy(entry = rel))
        }
        if (m.minHostVersion.isNotBlank()) {
            val min = m.minHostVersion.trim()
            if (!Regex("^\\d+(\\.\\d+){0,2}$").matches(min)) {
                return Result.failure(IllegalArgumentException("minHostVersion 格式不合法：$min（应为 1 / 1.2 / 1.2.3）"))
            }
            val host = HOST_VERSION
            if (compareVersions(host, min) < 0) {
                return Result.failure(IllegalArgumentException("该插件要求宿主版本 ≥ $min（当前 $host），请先升级 AICT"))
            }
        }
        if (m.dependencies.size > 30) return Result.failure(IllegalArgumentException("dependencies 过多"))
        val depSeen = HashSet<String>()
        for (raw in m.dependencies) {
            val dep = parsePluginDependency(raw)
                ?: return Result.failure(IllegalArgumentException("dependencies 项格式不合法：$raw（应为 插件id 或 插件id>=1.2.0）"))
            if (dep.id == m.id.trim()) return Result.failure(IllegalArgumentException("dependencies 不能依赖自身"))
            if (!depSeen.add(dep.id + ">=" + dep.minVersion)) {
                return Result.failure(IllegalArgumentException("dependencies 重复：$raw"))
            }
        }
        if (m.provides.size > 30) return Result.failure(IllegalArgumentException("provides 通道过多（上限 30）"))
        val channelSeen = HashSet<String>()
        for (ch in m.provides) {
            val c = ch.trim()
            if (!Regex("^[A-Za-z0-9._-]{1,64}$").matches(c)) {
                return Result.failure(IllegalArgumentException("provides 通道名不合法：$ch"))
            }
            if (!channelSeen.add(c)) return Result.failure(IllegalArgumentException("provides 通道重复：$c"))
        }
        if (m.consumes.events.size > 30 || m.consumes.calls.size > 30) {
            return Result.failure(IllegalArgumentException("consumes 声明过多（events/calls 各上限 30）"))
        }
        for (ev in m.consumes.events) {
            val e = ev.trim()
            if (e != "*" && !Regex("^[A-Za-z0-9][A-Za-z0-9._:+-]{0,119}$").matches(e)) {
                return Result.failure(IllegalArgumentException("consumes.events 事件名不合法：$ev"))
            }
        }
        for (call in m.consumes.calls) {
            val c = call.trim()
            if (c != "*" && !Regex("^[A-Za-z0-9][A-Za-z0-9._-]{1,63}/(\\*|[A-Za-z0-9._-]{1,64})$").matches(c)) {
                return Result.failure(IllegalArgumentException("consumes.calls 格式不合法：$call（应为 插件id/通道名 或 插件id/* 或 *）"))
            }
        }
        return Result.success(
            m.copy(
                id = m.id.trim(),
                name = m.name.trim(),
                version = m.version.trim(),
                runtime = runtime,
                entry = entry,
                permissions = m.permissions.map { it.trim() }.filter { it.isNotEmpty() },
                networkDomains = m.networkDomains.map { it.trim().lowercase() }.filter { it.isNotEmpty() },
                settings = settings,
                panels = panels,
                provides = channelSeen.toList(),
                consumes = m.consumes.copy(
                    events = m.consumes.events.map { it.trim() }.filter { it.isNotEmpty() },
                    calls = m.consumes.calls.map { it.trim() }.filter { it.isNotEmpty() },
                ),
            ),
        )
    }

    /** 安装前查看清单（不落盘，供权限确认对话框展示）。 */
    fun inspectZip(bytes: ByteArray): Result<PluginManifest> =
        parsePackage(bytes).map { it.manifest }

    // ---------------- 安装 / 卸载 / 启停 ----------------

    fun installFromUri(uri: Uri): Result<String> {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_ZIP_BYTES) throw IllegalArgumentException("zip 超过 ${MAX_ZIP_BYTES / 1024 / 1024} MB 上限")
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: throw IllegalArgumentException("无法读取所选文件")
        }
        val input = bytes.getOrElse { return Result.failure(it) }
        val r = installFromBytes(input)
        return r.map { it.manifest.name }
    }

    fun installFromBytes(bytes: ByteArray): Result<PluginInfo> = synchronized(lock) {
        ensureLoadedLocked()
        val pkg = parsePackage(bytes).getOrElse { return Result.failure(it) }
        val manifest = pkg.manifest
        val id = manifest.id
        dependencyError(manifest, id)?.let { return Result.failure(IllegalStateException(it)) }
        val dir = File(rootDir, id)
        val tmpDir = File(rootDir, ".tmp_${id}_${System.currentTimeMillis()}")
        runCatching {
            if (tmpDir.exists()) tmpDir.deleteRecursively()
            if (!tmpDir.mkdirs()) throw IllegalStateException("无法创建插件目录")
            val rootPath = tmpDir.canonicalFile
            for ((rel, data) in pkg.files) {
                val target = File(tmpDir, rel)
                if (!target.canonicalPath.startsWith(rootPath.path + File.separator) && target.canonicalFile != rootPath) {
                    throw IllegalArgumentException("非法文件路径：$rel")
                }
                target.parentFile?.mkdirs()
                target.writeBytes(data)
            }
            // 替换旧版本：关闭旧运行时后删除旧目录
            runtimes.remove(id)?.let { runCatching { it.close() } }
            if (dir.exists()) {
                if (!dir.deleteRecursively()) throw IllegalStateException("无法替换旧插件目录")
            }
            if (!tmpDir.renameTo(dir)) throw IllegalStateException("无法写入插件目录")
        }.onFailure { e ->
            runCatching { tmpDir.deleteRecursively() }
            return Result.failure(IllegalStateException("安装失败：${e.message ?: e.javaClass.simpleName}"))
        }

        val existing = states.firstOrNull { it.id == id }
        val oldManifest = infos[id]?.manifest
        // 保留旧配置中仍存在的字段，新字段用默认值
        val keptConfig = existing?.config?.filterKeys { key -> manifest.settings.any { it.key == key } } ?: emptyMap()
        val newState = InstalledPluginState(
            id = id,
            enabled = existing?.enabled ?: true,
            config = if (oldManifest == null) {
                // 新插件也保留先前卸载残留的同名配置没有意义，直接使用默认
                emptyMap()
            } else {
                keptConfig
            },
            installedAt = System.currentTimeMillis(),
            grants = existing?.grants ?: PluginGrants(),
        )
        states.removeAll { it.id == id }
        states.add(newState)
        logs[id] = ArrayDeque()
        appendLogLocked(id, "已安装 v${manifest.version}（${runtimeLabel(manifest)}）")
        val info = buildInfo(newState)
        infos[id] = info
        persistIndex()
        publishLocked()
        Result.success(info)
    }

    private fun runtimeLabel(m: PluginManifest): String = if (m.runtime == "dex") "DEX" else "JS"

    fun installSampleFromBytes(bytes: ByteArray): Result<PluginInfo> = installFromBytes(bytes)

    fun setEnabled(pluginId: String, enabled: Boolean): Result<Unit> = synchronized(lock) {
        ensureLoadedLocked()
        val idx = states.indexOfFirst { it.id == pluginId }
        if (idx < 0) return Result.failure(IllegalArgumentException("插件不存在：$pluginId"))
        val old = states[idx]
        if (old.enabled == enabled) return Result.success(Unit)
        runtimes.remove(pluginId)?.let { runCatching { it.close() } }
        val updated = old.copy(enabled = enabled)
        states[idx] = updated
        appendLogLocked(pluginId, if (enabled) "已启用" else "已停用")
        infos[pluginId] = buildInfo(updated)
        persistIndex()
        publishLocked()
        Result.success(Unit)
    }

    fun uninstall(pluginId: String): Result<Unit> = synchronized(lock) {
        ensureLoadedLocked()
        if (states.none { it.id == pluginId }) return Result.failure(IllegalArgumentException("插件不存在：$pluginId"))
        val dependents = states.filter { it.id != pluginId }.filter { st ->
            val m = infos[st.id]?.manifest ?: parseManifestFile(File(File(rootDir, st.id), "plugin.json"))
            m?.dependencies?.any { parsePluginDependency(it)?.id == pluginId } == true
        }.map { infos[it.id]?.manifest?.name ?: it.id }
        if (dependents.isNotEmpty()) {
            return Result.failure(IllegalStateException("无法卸载：${dependents.joinToString("、")} 依赖该插件，请先卸载或移除依赖"))
        }
        runtimes.remove(pluginId)?.let { runCatching { it.close() } }
        states.removeAll { it.id == pluginId }
        infos.remove(pluginId)
        logs.remove(pluginId)
        runCatching { File(rootDir, pluginId).deleteRecursively() }
        runCatching { File(context.filesDir, "plugin-files/$pluginId").deleteRecursively() }
        runCatching { context.getSharedPreferences(storagePrefsName(pluginId), Context.MODE_PRIVATE).edit().clear().commit() }
        persistIndex()
        publishLocked()
        Result.success(Unit)
    }

    /** 权限矩阵：单独授予/关闭某个权限（会重新加载插件；java/dex 等权限影响运行时构建）。 */
    fun setPermission(pluginId: String, key: String, granted: Boolean): Result<Unit> = synchronized(lock) {
        ensureLoadedLocked()
        val k = key.trim().lowercase()
        if (k !in PLUGIN_PERMISSION_KEYS) return Result.failure(IllegalArgumentException("未知权限：$key"))
        val idx = states.indexOfFirst { it.id == pluginId }
        if (idx < 0) return Result.failure(IllegalArgumentException("插件不存在：$pluginId"))
        val old = states[idx]
        val updated = old.copy(grants = old.grants.copy(permissions = old.grants.permissions + (k to granted)))
        states[idx] = updated
        appendLogLocked(pluginId, "权限「$k」已${if (granted) "授予" else "关闭"}")
        infos[pluginId] = buildInfo(updated)
        persistIndex()
        publishLocked()
        Result.success(Unit)
    }

    /** 权限矩阵：恢复为插件清单声明的默认权限（清空所有显式覆盖与功能关闭项）。 */
    fun resetGrants(pluginId: String): Result<Unit> = synchronized(lock) {
        ensureLoadedLocked()
        val idx = states.indexOfFirst { it.id == pluginId }
        if (idx < 0) return Result.failure(IllegalArgumentException("插件不存在：$pluginId"))
        val updated = states[idx].copy(grants = PluginGrants())
        states[idx] = updated
        appendLogLocked(pluginId, "权限与功能已恢复清单默认")
        infos[pluginId] = buildInfo(updated)
        persistIndex()
        publishLocked()
        Result.success(Unit)
    }

    /** 权限矩阵：单独开启/关闭某个功能项（tool/hook/panel/provider/protocol/action/theme）。 */
    fun setFeatureEnabled(pluginId: String, kind: String, featureId: String, enabled: Boolean): Result<Unit> = synchronized(lock) {
        ensureLoadedLocked()
        val idx = states.indexOfFirst { it.id == pluginId }
        if (idx < 0) return Result.failure(IllegalArgumentException("插件不存在：$pluginId"))
        val old = states[idx]
        val g = old.grants
        fun toggle(list: List<String>): List<String> {
            val set = LinkedHashSet(list)
            if (enabled) set.remove(featureId) else set.add(featureId)
            return set.toList()
        }
        val newGrants = when (kind) {
            "tool" -> g.copy(disabledTools = toggle(g.disabledTools))
            "hook" -> g.copy(disabledHooks = toggle(g.disabledHooks))
            "panel" -> g.copy(disabledPanels = toggle(g.disabledPanels))
            "provider" -> g.copy(disabledProviders = toggle(g.disabledProviders))
            "protocol" -> g.copy(disabledProtocols = toggle(g.disabledProtocols))
            "action" -> g.copy(disabledActions = toggle(g.disabledActions))
            "theme" -> g.copy(disabledThemes = toggle(g.disabledThemes))
            "category" -> g.copy(disabledCategories = toggle(g.disabledCategories))
            "ipcEvent" -> g.copy(disabledIpcEvents = toggle(g.disabledIpcEvents))
            "ipcChannel" -> g.copy(disabledIpcChannels = toggle(g.disabledIpcChannels))
            else -> return Result.failure(IllegalArgumentException("未知功能类型：$kind"))
        }
        val updated = old.copy(grants = newGrants)
        states[idx] = updated
        val info = infos[pluginId] ?: return Result.failure(IllegalStateException("插件未加载"))
        infos[pluginId] = info.copy(grants = newGrants)
        appendLogLocked(pluginId, "功能 $kind/$featureId 已${if (enabled) "开启" else "关闭"}")
        persistIndex()
        publishLocked()
        Result.success(Unit)
    }

    fun updateConfig(pluginId: String, key: String, value: String): Result<Unit> = synchronized(lock) {
        ensureLoadedLocked()
        val idx = states.indexOfFirst { it.id == pluginId }
        if (idx < 0) return Result.failure(IllegalArgumentException("插件不存在：$pluginId"))
        val old = states[idx]
        val info = infos[pluginId] ?: return Result.failure(IllegalStateException("插件信息不可用"))
        if (info.manifest.settings.none { it.key == key }) return Result.failure(IllegalArgumentException("未知配置字段：$key"))
        val updated = old.copy(config = old.config + (key to value))
        states[idx] = updated
        // 配置用于运行时 getConfig，无需重新加载运行时
        val newConfig = configMapLocked(info.manifest, updated)
        configCache = configCache + (pluginId to newConfig)
        infos[pluginId] = info.copy(config = newConfig)
        persistIndex()
        publishLocked()
        Result.success(Unit)
    }

    // ---------------- 运行时宿主实现 ----------------

    private inner class HostImpl(
        private val pluginId: String,
        private val manifest: PluginManifest,
    ) : RuntimeHost {
        override fun configJson(): String {
            val cfg = configCache[pluginId] ?: emptyMap()
            val obj = buildJsonObject {
                for (f in manifest.settings) {
                    val raw = cfg[f.key] ?: f.default
                    when (f.type) {
                        "switch" -> put(f.key, JsonPrimitive(raw.equals("true", ignoreCase = true)))
                        "number" -> {
                            val n = raw.trim().toLongOrNull()
                            if (n != null) put(f.key, JsonPrimitive(n)) else put(f.key, JsonPrimitive(raw))
                        }
                        else -> put(f.key, JsonPrimitive(raw))
                    }
                }
            }
            return obj.toString()
        }

        override fun http(requestJson: String): String = doHttp(pluginId, manifest, requestJson)

        override fun storageGet(key: String): String? {
            if (!hostPermissionGranted(pluginId, manifest, "storage")) return null
            return context.getSharedPreferences(storagePrefsName(pluginId), Context.MODE_PRIVATE).getString(key, null)
        }

        override fun storageSet(key: String, value: String) {
            if (!hostPermissionGranted(pluginId, manifest, "storage")) return
            context.getSharedPreferences(storagePrefsName(pluginId), Context.MODE_PRIVATE).edit().putString(key, value).apply()
        }

        override fun storageRemove(key: String) {
            if (!hostPermissionGranted(pluginId, manifest, "storage")) return
            context.getSharedPreferences(storagePrefsName(pluginId), Context.MODE_PRIVATE).edit().remove(key).apply()
        }

        override fun log(message: String) {
            appendLogLocked(pluginId, message)
        }

        override fun notify(message: String) {
            val cb = onToast
            if (cb != null) cb(message) else appendLogLocked(pluginId, "[notify] $message")
        }

        override fun hostCall(method: String, argsJson: String): String =
            handleHostApi(pluginId, manifest, method, argsJson)

        override fun javaObjects(): Map<String, Any> {
            val map = LinkedHashMap<String, Any>()
            map["__aict_android_context"] = context
            map["__aict_plugin_manager"] = this@PluginManager
            appHost?.let { host ->
                runCatching { map.putAll(host.javaObjects()) }
            }
            return map
        }
    }

    private fun storagePrefsName(pluginId: String) = "aict_plugin_storage_$pluginId"

    private fun networkAllowed(manifest: PluginManifest, host: String): Boolean {
        val domains = manifest.networkDomains.map { it.lowercase() }
        // 未填写 networkDomains 或填写 "*"：只要授予 network 权限即可访问任意域名
        if (domains.isEmpty() || "*" in domains) return true
        return domains.any { d ->
            d == host || (d.startsWith("*.") && (host == d.removePrefix("*.") || host.endsWith("." + d.removePrefix("*."))))
        }
    }

    private fun doHttp(pluginId: String, manifest: PluginManifest, requestJson: String): String {
        fun err(msg: String): String = buildJsonObject {
            put("ok", false)
            put("error", msg)
        }.toString()
        if (!hostPermissionGranted(pluginId, manifest, "network")) {
            return err("未授予 network 权限（可在 设置 → 插件 → 权限与功能 中开启）")
        }
        val obj = runCatching { json.parseToJsonElement(requestJson).jsonObject }.getOrNull()
            ?: return err("http 参数必须是 JSON 对象")
        val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (url.isBlank()) return err("http 缺少 url")
        val uri = runCatching { URI(url) }.getOrNull() ?: return err("url 格式不正确")
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") return err("只支持 http/https 请求")
        val host = uri.host?.lowercase().orEmpty()
        if (host.isBlank()) return err("url 缺少主机名")
        if (!networkAllowed(manifest, host)) {
            val list = manifest.networkDomains.joinToString("、").ifBlank { "（未声明）" }
            return err("域名 $host 不在插件声明的 networkDomains 白名单内：$list")
        }
        val method = obj["method"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase()?.ifBlank { "GET" } ?: "GET"
        if (method !in setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")) return err("不支持的 HTTP 方法：$method")
        val body = obj["body"]?.let { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull
                else -> el.toString()
            }
        }
        val headersObj = obj["headers"] as? JsonObject
        val timeoutMs = obj["timeoutMs"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.coerceIn(1000L, 60_000L) ?: 15_000L
        val builder = Request.Builder().url(url)
        headersObj?.forEach { (k, v) ->
            if (k.isNotBlank() && k.length <= 100) {
                runCatching { builder.header(k.trim(), (v as? JsonPrimitive)?.contentOrNull ?: v.toString()) }
            }
        }
        val reqBody = when {
            body != null -> body.toRequestBody((headersObj?.get("Content-Type")?.jsonPrimitive?.contentOrNull ?: "text/plain; charset=utf-8").toMediaType())
            method in setOf("POST", "PUT", "PATCH") -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        val req = runCatching { builder.method(method, reqBody).build() }.getOrElse { return err("构造请求失败：${it.message}") }
        val call = httpClient.newCall(req)
        // 单次请求使用独立超时客户端（按 timeoutMs）
        val client = if (timeoutMs == 15_000L) httpClient else httpClient.newBuilder()
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
        return runCatching {
            val response = client.newCall(req).execute()
            response.use { resp ->
                val text = resp.peekBody(MAX_HTTP_RESPONSE_CHARS.toLong() + 16).string().take(MAX_HTTP_RESPONSE_CHARS)
                val hdr = buildJsonObject {
                    resp.headers.forEach { (k, v) -> runCatching { put(k, v) } }
                }
                buildJsonObject {
                    put("ok", true)
                    put("status", resp.code)
                    put("body", text)
                    put("headers", hdr)
                }.toString()
            }
        }.getOrElse { e ->
            if (e is java.util.concurrent.TimeoutException) err("请求超时") else err("请求失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ---------------- 通用宿主 API（JS Aict.host / DEX host.call） ----------------

    private fun pluginFilesDir(pluginId: String): File = File(context.filesDir, "plugin-files/$pluginId").apply { mkdirs() }

    private fun resolvePluginFile(pluginId: String, rawPath: String): File {
        val p = rawPath.trim()
        if (p.isEmpty()) throw IllegalArgumentException("path 不能为空")
        if (p.contains('\u0000')) throw IllegalArgumentException("path 含非法字符")
        if (p == "~") return pluginFilesDir(pluginId)
        if (p.startsWith("~/")) return File(pluginFilesDir(pluginId), p.removePrefix("~/"))
        val f = File(p)
        return if (f.isAbsolute) f else File(pluginFilesDir(pluginId), p)
    }

    private fun handleHostApi(pluginId: String, manifest: PluginManifest, method: String, argsJson: String): String {
        fun okEl(v: JsonElement? = null): String = buildJsonObject {
            put("ok", true)
            if (v != null) put("result", v)
        }.toString()
        fun okStr(s: String): String = buildJsonObject {
            put("ok", true)
            put("result", s)
        }.toString()
        fun err(msg: String): String = buildJsonObject {
            put("ok", false)
            put("error", msg)
        }.toString()
        fun allowed(key: String) = hostPermissionGranted(pluginId, manifest, key)
        val args = runCatching { json.parseToJsonElement(argsJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        fun argStr(key: String): String = args[key]?.let { el ->
            (el as? JsonPrimitive)?.contentOrNull ?: el.toString()
        }.orEmpty()

        return when {
            method == "ui.notify" -> {
                val msg = argStr("message")
                val cb = onToast
                if (cb != null) cb(msg) else appendLogLocked(pluginId, "[notify] $msg")
                okEl()
            }
            method.startsWith("files.") -> {
                if (!allowed("filesystem")) return err("未授予 filesystem 权限（可在 设置 → 插件 → 权限与功能 中开启）")
                runCatching {
                    when (method) {
                        "files.read" -> okStr(resolvePluginFile(pluginId, argStr("path")).readText(Charsets.UTF_8))
                        "files.readBase64" -> okStr(Base64.getEncoder().encodeToString(resolvePluginFile(pluginId, argStr("path")).readBytes()))
                        "files.write" -> {
                            val f = resolvePluginFile(pluginId, argStr("path"))
                            f.parentFile?.mkdirs()
                            f.writeText(argStr("content"), Charsets.UTF_8)
                            okEl(JsonPrimitive(f.absolutePath))
                        }
                        "files.append" -> {
                            val f = resolvePluginFile(pluginId, argStr("path"))
                            f.parentFile?.mkdirs()
                            f.appendText(argStr("content"), Charsets.UTF_8)
                            okEl(JsonPrimitive(f.absolutePath))
                        }
                        "files.writeBase64" -> {
                            val f = resolvePluginFile(pluginId, argStr("path"))
                            f.parentFile?.mkdirs()
                            f.writeBytes(Base64.getDecoder().decode(argStr("base64")))
                            okEl(JsonPrimitive(f.absolutePath))
                        }
                        "files.exists" -> okEl(JsonPrimitive(resolvePluginFile(pluginId, argStr("path")).exists()))
                        "files.list" -> {
                            val dir = resolvePluginFile(pluginId, argStr("path").ifBlank { "~" })
                            if (!dir.isDirectory) throw IllegalStateException("不是目录：${dir.absolutePath}")
                            val arr = buildJsonArray {
                                dir.listFiles()?.sortedBy { it.name }?.forEach { f ->
                                    add(buildJsonObject {
                                        put("name", f.name)
                                        put("path", f.absolutePath)
                                        put("isDir", f.isDirectory)
                                        put("size", f.length())
                                        put("lastModified", f.lastModified())
                                    })
                                }
                            }
                            okEl(arr)
                        }
                        "files.delete" -> okEl(JsonPrimitive(resolvePluginFile(pluginId, argStr("path")).deleteRecursively()))
                        "files.mkdirs" -> okEl(JsonPrimitive(resolvePluginFile(pluginId, argStr("path")).mkdirs()))
                        "files.stat" -> {
                            val f = resolvePluginFile(pluginId, argStr("path"))
                            if (!f.exists()) throw IllegalStateException("文件不存在：${f.absolutePath}")
                            okEl(buildJsonObject {
                                put("path", f.absolutePath)
                                put("name", f.name)
                                put("isDir", f.isDirectory)
                                put("isFile", f.isFile)
                                put("size", f.length())
                                put("lastModified", f.lastModified())
                            })
                        }
                        else -> err("未知文件方法：$method")
                    }
                }.getOrElse { e -> err(e.message ?: "文件操作失败") }
            }
            method == "plugins.install" -> {
                if (!allowed("plugins")) return err("未授予 plugins 权限（可在 设置 → 插件 → 权限与功能 中开启）")
                val raw = argStr("path").trim()
                if (raw.isEmpty()) return err("缺少参数 path")
                val root = File(context.filesDir, "plugin-files").canonicalFile
                val f = runCatching { File(raw).canonicalFile }.getOrNull()
                    ?: return err("path 不合法")
                if (!File(raw).isAbsolute || !f.path.startsWith(root.path + File.separator)) {
                    return err("只能安装插件私有目录（files 的 ~/）下生成的 zip")
                }
                if (!f.isFile) return err("文件不存在：${f.absolutePath}")
                val host = appHost ?: return err("应用宿主未就绪")
                host.handlePluginHost(method, argsJson)
            }
            method == "ui.dialog" || method == "ui.ask" -> {
                if (!allowed("ui")) return err("未授予 ui 权限（可在 设置 → 插件 → 权限与功能 中开启）")
                val host = appHost ?: return err("应用宿主未就绪")
                val enriched = runCatching {
                    val base = json.parseToJsonElement(argsJson).jsonObject
                    JsonObject(LinkedHashMap<String, JsonElement>().apply {
                        putAll(base)
                        put("_pluginId", JsonPrimitive(pluginId))
                        put("_pluginName", JsonPrimitive(manifest.name))
                    }).toString()
                }.getOrDefault(argsJson)
                host.handlePluginHost(method, enriched)
            }
            method == "tools.call" -> {
                if (!allowed("tools")) return err("未授予 tools 权限")
                val host = appHost ?: return err("应用宿主未就绪")
                host.handlePluginHost(method, argsJson)
            }
            method == "ipc.emit" -> {
                if (!allowed("ipc")) return err("未授予 ipc 权限（插件间通信）")
                val event = argStr("event").trim()
                if (event.isEmpty() || event.length > 120 || event.startsWith("on")) {
                    return err("ipc.emit 事件名不合法（非空、≤120 字符，且不能以 on 开头保留给宿主事件）")
                }
                val payloadEl = args["payload"] ?: JsonObject(emptyMap())
                val payloadStr = payloadEl.toString()
                if (payloadStr.length > MAX_IPC_PAYLOAD_CHARS) {
                    return err("ipc.emit 载荷过长（上限 ${MAX_IPC_PAYLOAD_CHARS / 1024} KB）")
                }
                val chain = parseIpcChain(args["_chain"]) + "$pluginId#$event"
                if (chain.size > MAX_IPC_CALL_DEPTH) return err("插件间事件链过深（上限 $MAX_IPC_CALL_DEPTH 层）")
                if (chain.count { it == "$pluginId#$event" } > 1) return err("检测到插件间事件循环：$event")
                val ctxJson = buildJsonObject {
                    put("event", event)
                    put("from", pluginId)
                    put("payload", payloadEl)
                    put("timestamp", System.currentTimeMillis())
                    put("_chain", JsonArray(chain.map { JsonPrimitive(it) }))
                }.toString()
                appendLogLocked(pluginId, "ipc.emit $event（${chain.size - 1} 跳）")
                enqueueIpcEvent(event, ctxJson)
                okEl(JsonPrimitive(true))
            }
            method == "plugins.call" -> callPluginChannel(pluginId, manifest, args)
            else -> {
                val requiredPerm = when {
                    method.startsWith("settings.") -> "settings"
                    method.startsWith("providers.") -> "providers"
                    method.startsWith("search.") -> "search"
                    method.startsWith("sessions.") -> "sessions"
                    method.startsWith("tools.") -> "tools"
                    method.startsWith("ui.") -> "ui"
                    method.startsWith("plugins.") -> "plugins"
                    method.startsWith("app.") -> ""
                    else -> ""
                }
                if (requiredPerm.isNotEmpty() && !allowed(requiredPerm)) {
                    return err("未授予 $requiredPerm 权限（可在 设置 → 插件 → 权限与功能 中开启）")
                }
                val host = appHost ?: return err("应用宿主未就绪")
                host.handlePluginHost(method, argsJson)
            }
        }
    }

    // ---------------- 对外能力：工具 / 提供商 / 钩子 / 面板 / 动作 / 协议 ----------------

    fun allPlugins(): List<PluginInfo> = synchronized(lock) {
        ensureLoadedLocked()
        infos.values.toList()
    }

    fun pluginInfo(pluginId: String): PluginInfo? = synchronized(lock) {
        ensureLoadedLocked()
        infos[pluginId]
    }

    /** 已启用、已授权 tools 权限且功能项开启的插件工具元数据（给 Tooling 转成 ToolSpec）。 */
    fun pluginToolSpecs(): List<PluginToolInfo> = synchronized(lock) {
        ensureLoadedLocked()
        infos.values.filter { it.enabled && it.error == null && it.permissionGranted("tools") }
            .flatMap { info -> info.tools.filter { info.featureEnabled("tool", it.id) } }
    }

    fun isPluginTool(exposedName: String): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        toolRoutes.containsKey(exposedName)
    }

    fun executeTool(exposedName: String, argsJson: String): Result<String> {
        // 重要：持有主锁时不能调用插件运行时（JS/DEX），否则插件经宿主 API 回调 tools.call 等会死锁
        val prep = synchronized(lock) {
            ensureLoadedLocked()
            val route = toolRoutes[exposedName]
                ?: return Result.failure(IllegalArgumentException("未知插件工具或该工具已在权限矩阵中关闭：$exposedName"))
            val info = infos[route.first]
            if (info == null || !info.enabled) return Result.failure(IllegalStateException("插件「${route.first}」未启用"))
            if (!info.permissionGranted("tools") || !info.featureEnabled("tool", route.second)) {
                return Result.failure(IllegalStateException("插件「${info.manifest.name}」的工具权限或该工具已被关闭"))
            }
            val runtime = runtimes[route.first] ?: return Result.failure(IllegalStateException("插件「${route.first}」运行时未加载"))
            Triple(route.first, route.second, runtime)
        }
        val res = prep.third.invokeTool(prep.second, argsJson.ifBlank { "{}" })
        synchronized(lock) {
            res.onFailure { e -> appendLogLocked(prep.first, "工具 ${prep.second} 执行失败：${e.message}") }
            syncLogsPublished(prep.first)
        }
        val out = res.getOrNull()
        return if (out != null && out.length > 50_000) {
            Result.success(out.take(50_000) + "\n…（插件输出过长，已截断）")
        } else {
            res
        }
    }

    /** 已启用且授权 providers 权限的插件提供商预设（含权限矩阵提供商/协议功能开关过滤）。 */
    fun pluginProviders(): List<ProviderConfig> = synchronized(lock) {
        ensureLoadedLocked()
        infos.values.filter { it.enabled && it.error == null && it.permissionGranted("providers") }
            .flatMap { info ->
                info.providers.filter { p ->
                    if (!info.featureEnabled("provider", providerPresetLocalId(info, p.id))) return@filter false
                    if (p.pluginProtocolId.isNotBlank()) {
                        info.protocols.any { it.id == p.pluginProtocolId } && info.featureEnabled("protocol", p.pluginProtocolId)
                    } else true
                }
            }
    }

    private fun providerPresetLocalId(info: PluginInfo, providerId: String): String {
        val prefix = "plugin_" + sanitizeName(info.id) + "_"
        return if (providerId.startsWith(prefix)) providerId.removePrefix(prefix) else providerId
    }

    private fun activeHookOwners(hookName: String): List<Pair<PluginInfo, PluginRuntime>> {
        val out = ArrayList<Pair<PluginInfo, PluginRuntime>>()
        for (info in infos.values) {
            if (!info.enabled || info.error != null) continue
            if (!info.permissionGranted("hooks")) continue
            if (info.hooks.none { it.name == hookName }) continue
            if (!info.featureEnabled("hook", hookName)) continue
            val rt = runtimes[info.id] ?: continue
            out.add(info to rt)
        }
        return out
    }

    /** 把 JS 钩子的 {type:"string"|"json",value} 包装与 DEX 的原始返回值统一成 JsonElement。 */
    private fun decodeHookOutput(raw: String?): JsonElement? {
        if (raw.isNullOrBlank() || raw == "null") return null
        val el = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return JsonPrimitive(raw)
        if (el is JsonObject) {
            val type = (el["type"] as? JsonPrimitive)?.contentOrNull
            if (type == "string" || type == "json") {
                val v = el["value"]
                return when {
                    v == null || v is JsonNull -> null
                    v is JsonPrimitive -> v
                    else -> v
                }
            }
        }
        return el
    }

    /** 兼容旧调用：只返回 beforeRequest 钩子追加到系统提示词的文本。 */
    fun collectBeforeRequest(ctxJson: String): String = applyBeforeRequestHooks(ctxJson).systemPromptAppend

    /**
     * beforeRequest 钩子：按插件顺序合并 systemPromptAppend、systemPrompt 替换与 params 合并。
     */
    fun applyBeforeRequestHooks(ctxJson: String): BeforeRequestHookResult {
        val owners = synchronized(lock) {
            ensureLoadedLocked()
            activeHookOwners("beforeRequest")
        }
        val parts = ArrayList<String>()
        var overridePrompt: String? = null
        var mergedParams: JsonObject? = null
        for ((info, runtime) in owners) {
            val raw = runtime.invokeHook("beforeRequest", ctxJson).getOrElse { e ->
                synchronized(lock) { appendLogLocked(info.id, "beforeRequest 钩子失败：${e.message}") }
                null
            }
            synchronized(lock) { syncLogsPublished(info.id) }
            val el = decodeHookOutput(raw) ?: continue
            when (el) {
                is JsonPrimitive -> el.contentOrNull?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
                is JsonObject -> {
                    val append = el["systemPromptAppend"]?.let { a ->
                        when (a) {
                            is JsonPrimitive -> a.contentOrNull
                            else -> a.toString()
                        }
                    }
                    if (!append.isNullOrBlank()) parts.add(append)
                    val sys = el["systemPrompt"]?.let { s -> (s as? JsonPrimitive)?.contentOrNull }
                    if (!sys.isNullOrBlank()) overridePrompt = sys
                    val p = el["params"] as? JsonObject
                    if (p != null) {
                        val merged = LinkedHashMap<String, JsonElement>()
                        mergedParams?.let { merged.putAll(it) }
                        merged.putAll(p)
                        mergedParams = JsonObject(merged)
                    }
                }
                else -> Unit
            }
        }
        return BeforeRequestHookResult(
            systemPromptAppend = parts.joinToString("\n\n"),
            systemPromptOverride = overridePrompt,
            paramsOverrideJson = mergedParams?.toString(),
        )
    }

    /** beforeTool 钩子：可改写工具参数，或 skip=true 直接返回自定义结果（可用来替换内置工具）。 */
    fun applyBeforeToolHooks(toolName: String, argsJson: String): BeforeToolHookResult {
        val owners = synchronized(lock) {
            ensureLoadedLocked()
            activeHookOwners("beforeTool")
        }
        var currentArgs = argsJson.ifBlank { "{}" }
        var skip = false
        var skipResult: String? = null
        for ((info, runtime) in owners) {
            val argsEl = runCatching { json.parseToJsonElement(currentArgs) }.getOrDefault(JsonObject(emptyMap()))
            val ctxObj = buildJsonObject {
                put("tool", toolName)
                put("args", argsEl)
            }
            val raw = runtime.invokeHook("beforeTool", ctxObj.toString()).getOrElse { e ->
                synchronized(lock) { appendLogLocked(info.id, "beforeTool 钩子失败：${e.message}") }
                null
            }
            synchronized(lock) { syncLogsPublished(info.id) }
            val obj = decodeHookOutput(raw) as? JsonObject ?: continue
            (obj["args"] as? JsonObject)?.let { currentArgs = it.toString() }
            val wantSkip = (obj["skip"] as? JsonPrimitive)?.booleanOrNull == true
            if (wantSkip) {
                skip = true
                val r = obj["result"]
                skipResult = when (r) {
                    null, is JsonNull -> ""
                    is JsonPrimitive -> r.contentOrNull ?: r.toString()
                    else -> r.toString()
                }
                synchronized(lock) { appendLogLocked(info.id, "beforeTool 拦截并替换了工具 $toolName 的结果") }
                break
            }
        }
        return BeforeToolHookResult(argumentsJson = currentArgs, skip = skip, result = skipResult)
    }

    /** 工具返回给模型前经过插件 afterTool 钩子改写（按插件加载顺序链式处理）。 */
    fun applyAfterToolHooks(toolName: String, argsJson: String, resultText: String): String {
        val owners = synchronized(lock) {
            ensureLoadedLocked()
            activeHookOwners("afterTool")
        }
        var current = resultText
        for ((info, runtime) in owners) {
            val argsEl = runCatching { json.parseToJsonElement(argsJson) }.getOrDefault(JsonObject(emptyMap()))
            val ctxObj = buildJsonObject {
                put("tool", toolName)
                put("args", argsEl)
                put("result", current)
            }
            val raw = runtime.invokeHook("afterTool", ctxObj.toString()).getOrElse { e ->
                synchronized(lock) { appendLogLocked(info.id, "afterTool 钩子失败：${e.message}") }
                null
            }
            synchronized(lock) { syncLogsPublished(info.id) }
            val transformed = when (val el = decodeHookOutput(raw)) {
                null -> null
                is JsonPrimitive -> el.contentOrNull
                is JsonObject -> el["result"]?.let { r ->
                    when (r) {
                        is JsonPrimitive -> r.contentOrNull ?: r.toString()
                        else -> r.toString()
                    }
                }
                else -> null
            }
            if (transformed != null && transformed != current) {
                synchronized(lock) { appendLogLocked(info.id, "afterTool 改写了工具 $toolName 的结果") }
                current = transformed
            }
        }
        return current
    }

    /** generateTitle 钩子：返回非空标题则覆盖内置标题生成。 */
    fun generateTitleWithPlugins(transcript: String, sessionId: String?): String? {
        val owners = synchronized(lock) {
            ensureLoadedLocked()
            activeHookOwners("generateTitle")
        }
        val ctxObj = buildJsonObject {
            put("transcript", transcript)
            if (!sessionId.isNullOrBlank()) put("sessionId", sessionId)
        }
        for ((info, runtime) in owners) {
            val raw = runtime.invokeHook("generateTitle", ctxObj.toString()).getOrElse { e ->
                synchronized(lock) { appendLogLocked(info.id, "generateTitle 钩子失败：${e.message}") }
                null
            }
            synchronized(lock) { syncLogsPublished(info.id) }
            val el = decodeHookOutput(raw) ?: continue
            val title = when (el) {
                is JsonPrimitive -> el.contentOrNull
                is JsonObject -> (el["title"] ?: el["result"])?.let { it as? JsonPrimitive }?.contentOrNull
                else -> null
            }
            if (!title.isNullOrBlank()) {
                synchronized(lock) { appendLogLocked(info.id, "generateTitle 返回了自定义标题") }
                return title.trim()
            }
        }
        return null
    }

    /** 事件型钩子（onUserMessage / onReply / onSessionCreate / onSessionDelete 等），忽略返回值与失败。 */
    fun dispatchObserveHooks(event: String, ctxJson: String) {
        val owners = synchronized(lock) {
            ensureLoadedLocked()
            activeHookOwners(event)
        }
        for ((info, runtime) in owners) {
            runtime.invokeHook(event, ctxJson).onFailure { e ->
                synchronized(lock) { appendLogLocked(info.id, "$event 钩子失败：${e.message}") }
            }
            synchronized(lock) { syncLogsPublished(info.id) }
        }
    }

    // ---------------- 插件间通信（V6） ----------------

    private fun parseIpcChain(el: JsonElement?): List<String> {
        val arr = el as? JsonArray ?: return emptyList()
        return arr.take(MAX_IPC_CALL_DEPTH + 2).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.map { it.take(160) }
    }

    /** 非阻塞投递自定义事件到单线程有序队列；队列满时丢弃最旧并记录日志。 */
    private fun enqueueIpcEvent(event: String, ctxJson: String) {
        val pending = ipcEventPending.incrementAndGet()
        if (pending > MAX_IPC_EVENT_QUEUE) {
            ipcEventPending.decrementAndGet()
            appendLogLocked("", "ipc.emit $event：事件队列已满（上限 $MAX_IPC_EVENT_QUEUE），丢弃")
            return
        }
        runCatching {
            ipcEventExecutor.execute {
                try {
                    dispatchIpcEvent(event, ctxJson)
                } finally {
                    ipcEventPending.decrementAndGet()
                }
            }
        }.onFailure { ipcEventPending.decrementAndGet() }
    }

    /** 把自定义事件投递给已订阅、已授权 ipc 且开启了对应功能开关的插件；失败只记日志。 */
    private fun dispatchIpcEvent(event: String, ctxJson: String) {
        val owners = synchronized(lock) {
            ensureLoadedLocked()
            activeHookOwners(event).filter { (info, _) ->
                info.permissionGranted("ipc") && info.featureEnabled("ipcEvent", event)
            }
        }
        for ((info, runtime) in owners) {
            runtime.invokeHook(event, ctxJson).onFailure { e ->
                synchronized(lock) { appendLogLocked(info.id, "ipc 事件 $event 处理失败：${e.message}") }
            }
            synchronized(lock) { syncLogsPublished(info.id) }
        }
    }

    /** 点对点调用目标插件导出的具名通道；所有校验在锁内完成，实际调用在锁外执行避免死锁。 */
    private fun callPluginChannel(pluginId: String, manifest: PluginManifest, args: JsonObject): String {
        fun okEl(v: JsonElement? = null): String = buildJsonObject {
            put("ok", true)
            if (v != null) put("result", v)
        }.toString()
        fun err(msg: String): String = buildJsonObject {
            put("ok", false)
            put("error", msg)
        }.toString()
        if (!hostPermissionGranted(pluginId, manifest, "ipc")) return err("未授予 ipc 权限（插件间通信）")
        val targetId = args["pluginId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val channel = args["channel"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val argsEl = args["args"] ?: JsonObject(emptyMap())
        if (targetId.isEmpty() || channel.isEmpty()) return err("plugins.call 需要 pluginId 与 channel")
        val argsStr = argsEl.toString()
        if (argsStr.length > MAX_IPC_PAYLOAD_CHARS) {
            return err("plugins.call 参数过长（上限 ${MAX_IPC_PAYLOAD_CHARS / 1024} KB）")
        }
        val callerInfo = synchronized(lock) { ensureLoadedLocked(); infos[pluginId] }
        val consumes = callerInfo?.manifest?.consumes?.calls.orEmpty()
        if (!ipcCallAllowed(consumes, targetId, channel)) {
            return err("未在 consumes.calls 中声明目标 $targetId/$channel（或 插件id/* / *）")
        }
        val chain = parseIpcChain(args["_chain"])
        val visited = chain.map { it.substringBefore("#") }
        if (chain.size >= MAX_IPC_CALL_DEPTH) return err("插件间调用链过深（上限 $MAX_IPC_CALL_DEPTH 层）")
        if (targetId in visited) {
            // 允许一层自调用（JS 运行时会用临时作用域避免自锁），但禁止 A→B→A 等互调环路
            val selfReentry = targetId == pluginId && visited.count { it == pluginId } <= 1
            if (!selfReentry) return err("检测到插件间循环调用：$targetId")
        }
        val prep = synchronized(lock) {
            ensureLoadedLocked()
            val target = infos[targetId]
                ?: return err("目标插件不存在：$targetId")
            if (!target.enabled || target.error != null) return err("目标插件未启用或加载失败：$targetId")
            if (!target.permissionGranted("ipc")) return err("目标插件未授予 ipc 权限：$targetId")
            if (!target.featureEnabled("ipcChannel", channel)) return err("目标通道已在权限矩阵中关闭：$targetId/$channel")
            if (channel !in target.ipcChannels || channel !in target.manifest.provides) {
                return err("目标插件未导出通道：$targetId/$channel")
            }
            val rt = runtimes[targetId] ?: return err("目标插件运行时未加载：$targetId")
            rt
        }
        val ctxJson = buildJsonObject {
            put("channel", channel)
            put("args", argsEl)
            put("from", pluginId)
            put("timestamp", System.currentTimeMillis())
            put("_chain", JsonArray((chain + pluginId).map { JsonPrimitive(it) }))
        }.toString()
        val res = prep.invokeIpcChannel(channel, ctxJson)
        synchronized(lock) {
            res.onFailure { e ->
                appendLogLocked(pluginId, "plugins.call $targetId/$channel 失败：${e.message}")
                appendLogLocked(targetId, "通道 $channel 被调用失败：${e.message}")
            }
            syncLogsPublished(pluginId)
            syncLogsPublished(targetId)
        }
        val out = res.getOrElse { return err(it.message ?: "插件通道调用失败") }
        if (out.length > MAX_IPC_PAYLOAD_CHARS) return err("plugins.call 返回值过长（上限 ${MAX_IPC_PAYLOAD_CHARS / 1024} KB）")
        val resultEl = runCatching { json.parseToJsonElement(out) }.getOrDefault(JsonPrimitive(out))
        return okEl(resultEl)
    }

    private fun ipcCallAllowed(whitelist: List<String>, targetId: String, channel: String): Boolean =
        whitelist.any { w -> w == "*" || w == "$targetId/*" || w == "$targetId/$channel" }

    fun executeAction(pluginId: String, actionId: String, ctxJson: String): Result<String> {
        val runtime = synchronized(lock) {
            ensureLoadedLocked()
            val info = infos[pluginId] ?: return Result.failure(IllegalArgumentException("插件不存在：$pluginId"))
            if (!info.enabled) return Result.failure(IllegalStateException("插件未启用"))
            if (!info.permissionGranted("ui")) return Result.failure(IllegalStateException("未授予 ui 权限"))
            if (!info.featureEnabled("action", actionId)) return Result.failure(IllegalStateException("该动作已在权限矩阵中关闭"))
            if (info.actions.none { it.id == actionId }) return Result.failure(IllegalArgumentException("未知动作：$actionId"))
            runtimes[pluginId] ?: return Result.failure(IllegalStateException("插件运行时未加载"))
        }
        val res = runtime.invokeAction(actionId, ctxJson.ifBlank { "{}" })
        synchronized(lock) {
            res.onFailure { e -> appendLogLocked(pluginId, "动作 $actionId 执行失败：${e.message}") }
            syncLogsPublished(pluginId)
        }
        return res
    }

    // ---------------- 自定义协议适配器 ----------------

    private inner class ProtocolAdapterImpl(
        private val pluginId: String,
        private val protocolId: String,
        private val runtime: PluginRuntime,
    ) : PluginProtocolAdapter {
        @Volatile
        private var state: String = "{}"

        private fun updateState(raw: String) {
            val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
            val s = obj["state"]
            if (s != null && s !is JsonNull) state = s.toString()
        }

        override fun buildRequest(ctxJson: String): Result<String> {
            val res = runtime.invokeProtocol(protocolId, "build", ctxJson)
            res.onSuccess { updateState(it) }
            res.onFailure { appendLogLocked(pluginId, "协议 $protocolId build 失败：${it.message}") }
            return res
        }

        override fun onEvent(stateJson: String, eventData: String): Result<String> {
            val payload = buildJsonObject {
                put("event", eventData)
                put("state", runCatching { json.parseToJsonElement(stateJson) }.getOrDefault(JsonObject(emptyMap())))
            }.toString()
            val res = runtime.invokeProtocol(protocolId, "event", payload)
            res.onSuccess { updateState(it) }
            res.onFailure { appendLogLocked(pluginId, "协议 $protocolId event 失败：${it.message}") }
            return res
        }

        override fun onResponse(stateJson: String, body: String): Result<String> {
            val payload = buildJsonObject {
                put("body", body)
                put("state", runCatching { json.parseToJsonElement(stateJson) }.getOrDefault(JsonObject(emptyMap())))
            }.toString()
            val res = runtime.invokeProtocol(protocolId, "response", payload)
            res.onSuccess { updateState(it) }
            res.onFailure { appendLogLocked(pluginId, "协议 $protocolId response 失败：${it.message}") }
            return res
        }

        override fun currentState(): String = state
    }

    /** 为使用插件自定义协议的提供商创建适配器；权限/功能开关不满足时返回 null。 */
    fun protocolAdapterFor(provider: ProviderConfig): PluginProtocolAdapter? = synchronized(lock) {
        ensureLoadedLocked()
        val protoId = provider.pluginProtocolId.trim()
        if (protoId.isEmpty()) return null
        val pid = provider.pluginId
        val info = infos[pid] ?: return null
        if (!info.enabled || info.error != null) return null
        if (!info.permissionGranted("providers")) return null
        if (!info.featureEnabled("protocol", protoId)) return null
        if (info.protocols.none { it.id == protoId }) return null
        val runtime = runtimes[pid] ?: return null
        ProtocolAdapterImpl(pid, protoId, runtime)
    }

    // ---------------- 面板 ----------------

    fun panelFile(pluginId: String, panelId: String): File? = synchronized(lock) {
        ensureLoadedLocked()
        val info = infos[pluginId] ?: return null
        if (!info.permissionGranted("ui") || !info.featureEnabled("panel", panelId)) return null
        val panel = info.manifest.panels.firstOrNull { it.id == panelId } ?: return null
        val dir = File(info.dirPath)
        val file = File(dir, panel.entry)
        if (!file.isFile) return null
        val root = dir.canonicalFile
        if (!file.canonicalFile.path.startsWith(root.path + File.separator)) return null
        file
    }

    fun panelHtml(file: File): String = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")

    fun panelGetConfigJson(pluginId: String): String = synchronized(lock) {
        ensureLoadedLocked()
        val info = infos[pluginId] ?: return "{}"
        val obj = buildJsonObject { info.config.forEach { (k, v) -> put(k, v) } }
        obj.toString()
    }

    private fun pluginStorageAllowed(pluginId: String): Boolean {
        val info = infos[pluginId] ?: return false
        return info.permissionGranted("storage")
    }

    fun panelStorageGet(pluginId: String, key: String): String? {
        if (!pluginStorageAllowed(pluginId)) return null
        return context.getSharedPreferences(storagePrefsName(pluginId), Context.MODE_PRIVATE).getString(key, null)
    }

    fun panelStorageSet(pluginId: String, key: String, value: String) {
        if (!pluginStorageAllowed(pluginId)) return
        context.getSharedPreferences(storagePrefsName(pluginId), Context.MODE_PRIVATE).edit().putString(key, value).apply()
    }

    fun panelStorageRemove(pluginId: String, key: String) {
        if (!pluginStorageAllowed(pluginId)) return
        context.getSharedPreferences(storagePrefsName(pluginId), Context.MODE_PRIVATE).edit().remove(key).apply()
    }

    fun panelLog(pluginId: String, message: String) {
        appendLogLocked(pluginId, message)
    }

    fun panelNotify(message: String) {
        val cb = onToast
        if (cb != null) cb(message) else appendLogLocked("", "[notify] $message")
    }

    fun invokePanel(pluginId: String, panelId: String, action: String, dataJson: String): Result<String?> {
        val runtime = synchronized(lock) {
            ensureLoadedLocked()
            val info = infos[pluginId] ?: return Result.failure(IllegalArgumentException("插件不存在：$pluginId"))
            if (!info.enabled) return Result.failure(IllegalStateException("插件未启用"))
            if (!info.permissionGranted("ui")) return Result.failure(IllegalStateException("未授予 ui 权限"))
            if (!info.featureEnabled("panel", panelId)) return Result.failure(IllegalStateException("该面板已在权限矩阵中关闭"))
            runtimes[pluginId] ?: return Result.failure(IllegalStateException("插件运行时未加载"))
        }
        val res = runtime.invokePanel(panelId, action, dataJson.ifBlank { "{}" })
        synchronized(lock) {
            res.onFailure { e -> appendLogLocked(pluginId, "面板处理器 $panelId/$action 失败：${e.message}") }
            syncLogsPublished(pluginId)
        }
        return res
    }

    /** 调用插件在「提供商」页注册的自定义分类条目（onEntry(entryId, ctx)）；需要 ui 权限与分类功能开关开启。 */
    fun invokeCategory(pluginId: String, categoryId: String, entryId: String, dataJson: String = "{}"): Result<String> {
        val runtime = synchronized(lock) {
            ensureLoadedLocked()
            val info = infos[pluginId] ?: return Result.failure(IllegalArgumentException("插件不存在：$pluginId"))
            if (!info.enabled) return Result.failure(IllegalStateException("插件未启用"))
            if (!info.permissionGranted("ui")) return Result.failure(IllegalStateException("未授予 ui 权限"))
            if (!info.featureEnabled("category", categoryId)) return Result.failure(IllegalStateException("该分类已在权限矩阵中关闭"))
            if (info.categories.none { it.id == categoryId }) return Result.failure(IllegalArgumentException("未知分类：$categoryId"))
            runtimes[pluginId] ?: return Result.failure(IllegalStateException("插件运行时未加载"))
        }
        val res = runtime.invokeCategory(categoryId, entryId, dataJson.ifBlank { "{}" })
        synchronized(lock) {
            res.onFailure { e -> appendLogLocked(pluginId, "分类 $categoryId/$entryId 执行失败：${e.message}") }
            syncLogsPublished(pluginId)
        }
        return res
    }

    fun logsOf(pluginId: String): List<String> = logsSnapshot(pluginId)

    fun closeAll() {
        synchronized(lock) {
            runtimes.values.forEach { runCatching { it.close() } }
            runtimes.clear()
        }
        runCatching { ipcEventExecutor.shutdownNow() }
    }
}
