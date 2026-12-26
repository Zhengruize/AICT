package com.aichat.terminal

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ChatSession
import com.aichat.terminal.data.ContextMeta
import com.aichat.terminal.data.ContextSummary
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.Presets
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.Repository
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.SearchMode
import com.aichat.terminal.data.SearchProviderConfig
import com.aichat.terminal.data.SearchProviderKind
import com.aichat.terminal.data.SearchResult
import com.aichat.terminal.data.SecretStore
import com.aichat.terminal.data.SessionMeta
import com.aichat.terminal.data.SessionSearchHit
import com.aichat.terminal.data.StoredConfig
import com.aichat.terminal.data.SummaryModelTarget
import com.aichat.terminal.data.resolveSummaryModel
import com.aichat.terminal.data.ToolAsset
import com.aichat.terminal.data.ToolCall
import com.aichat.terminal.data.ToolCallMode
import com.aichat.terminal.data.ToolRun
import com.aichat.terminal.data.Usage
import com.aichat.terminal.data.WebSearchData
import com.aichat.terminal.data.attachmentLabel
import com.aichat.terminal.data.newId
import com.aichat.terminal.data.supports
import com.aichat.terminal.context.ContextEngine
import com.aichat.terminal.context.ContextEngine.ContextReport
import com.aichat.terminal.context.ContextEngine.ContextStats
import com.aichat.terminal.net.ApiClient
import com.aichat.terminal.net.ChatRequest
import com.aichat.terminal.net.SearchClient
import com.aichat.terminal.net.StreamEvent
import com.aichat.terminal.tools.AssetRefs
import com.aichat.terminal.tools.ChartSeries
import com.aichat.terminal.tools.JsRunner
import com.aichat.terminal.tools.JsToolBridge
import com.aichat.terminal.tools.ChartSpec
import com.aichat.terminal.tools.Diagrams
import com.aichat.terminal.tools.FlowEdge
import com.aichat.terminal.tools.FlowNode
import com.aichat.terminal.tools.FlowSpec
import com.aichat.terminal.tools.SvgRenderer
import com.aichat.terminal.tools.Tooling
import com.aichat.terminal.tools.ToolSpec
import com.aichat.terminal.tools.plugin.BeforeToolHookResult
import com.aichat.terminal.tools.plugin.PendingPluginInstall
import com.aichat.terminal.tools.plugin.PluginAppHost
import com.aichat.terminal.tools.plugin.PluginDialogAnswer
import com.aichat.terminal.tools.plugin.PluginDialogOption
import com.aichat.terminal.tools.plugin.PluginDialogRequest
import com.aichat.terminal.tools.plugin.PluginDialogSpec
import com.aichat.terminal.tools.plugin.PluginDialogType
import com.aichat.terminal.tools.plugin.PluginInfo
import com.aichat.terminal.tools.plugin.PluginManager
import com.aichat.terminal.tools.arr
import com.aichat.terminal.tools.bool
import com.aichat.terminal.tools.int
import com.aichat.terminal.tools.parseArgs
import com.aichat.terminal.tools.rawStr
import com.aichat.terminal.tools.str
import com.aichat.terminal.util.Media
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import java.io.File
import java.util.concurrent.ConcurrentHashMap

sealed interface Route {
    data class Tabs(val tab: Tab) : Route
    data class Chat(val sessionId: String) : Route
    data class ProviderEdit(val providerId: String) : Route
    data class SearchProviderEdit(val searchId: String) : Route
    data object About : Route
    data object ContextSettings : Route
    data object Plugins : Route
    data class PluginDetail(val pluginId: String) : Route
    data class PluginPanel(val pluginId: String, val panelId: String) : Route
    data object PluginPermissions : Route
    data object PluginDocs : Route
}

enum class Tab { CHATS, PROVIDERS, SETTINGS }

enum class StreamPhase { IDLE, SEARCHING, WAITING, THINKING, ANSWERING }

data class AppUiState(
    val ready: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val providers: List<ProviderConfig> = emptyList(),
    val searchProviders: List<SearchProviderConfig> = emptyList(),
    val sessions: List<SessionMeta> = emptyList(),
    val session: ChatSession? = null,
    val route: Route = Route.Tabs(Tab.CHATS),
    val plugins: List<PluginInfo> = emptyList(),
    /** 「提供商」页顶部切换条当前分类：models / search / plugin:<pluginId>:<categoryId> */
    val providersCategory: String = "models",
    val pendingPluginInstall: PendingPluginInstall? = null,
    /** 插件通过 ui.dialog / ui.ask 弹出的阻塞式对话框（根节点全局渲染） */
    val pluginDialog: PluginDialogRequest? = null,
    /** 正在手动画/自动生成上下文摘要（压缩中） */
    val contextCompacting: Boolean = false,
    val streamingSessionId: String? = null,
    val streamingMessageId: String? = null,
    val phase: StreamPhase = StreamPhase.IDLE,
)

private data class InitResult(
    val providers: List<ProviderConfig>,
    val searchProviders: List<SearchProviderConfig>,
    val settings: AppSettings,
    val metas: List<SessionMeta>,
    val plugins: List<PluginInfo>,
)

private fun findModel(
    providers: List<ProviderConfig>,
    providerId: String?,
    modelId: String?,
): Pair<ProviderConfig, ModelConfig>? {
    val p = providers.firstOrNull { it.id == providerId } ?: return null
    val m = p.models.firstOrNull { it.id == modelId } ?: return null
    return p to m
}

/** 单次提问内工具循环轮次的可调范围（默认值见 AppSettings.maxToolRounds） */
const val MIN_TOOL_ROUNDS = 1
const val MAX_TOOL_ROUNDS_LIMIT = 100

/** draft 模式下未按工作流发布答复时的自动重试次数范围（默认值见 AppSettings.draftReplyRetries） */
const val MIN_DRAFT_REPLY_RETRIES = 0
const val MAX_DRAFT_REPLY_RETRIES = 10

/** 一次生成过程中跨工具轮次共享的状态：当前轮次、本轮素材序号、草稿与已发布的答复。 */
private class ToolRoundState(
    var round: Int = 0,
    var assetSeq: Int = 0,
    var draft: String? = null,
    var reply: String? = null,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Repository(app)
    private val secrets = SecretStore(app)
    private val pluginManager = PluginManager(app)
    private val pluginJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
    }
    private val pluginToolCallDepth = java.util.concurrent.atomic.AtomicInteger(0)
    private val pluginDialogWaiters = ConcurrentHashMap<String, CompletableDeferred<PluginDialogAnswer>>()
    /** 插件观察事件的有序单线程队列：按提交顺序串行分发，跨协程也不会乱序 */
    private val pluginEventExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "aict-plugin-events").apply { isDaemon = true }
    }
    /** 当前生成轮次等待用户回答（ask_user / 插件对话框）的累计耗时，不计入工作过程用时 */
    @Volatile
    private var activeUserWaitCounter: java.util.concurrent.atomic.AtomicLong? = null

    private val _state = MutableStateFlow(AppUiState())
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val keyCache = mutableMapOf<String, String>()
    private val searchKeyCache = mutableMapOf<String, String>()
    private val saveMutex = Mutex()
    private var streamJob: Job? = null
    private var activeCall: Call? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var lastAutoSaveAt = 0L

    init {
        pluginManager.onToast = { msg -> _events.tryEmit(msg) }
        pluginManager.appHost = object : PluginAppHost {
            override fun handlePluginHost(method: String, argsJson: String): String =
                handlePluginHostApi(method, argsJson)

            override fun javaObjects(): Map<String, Any> = mapOf("__aict_app" to this@AppViewModel)
        }
        viewModelScope.launch {
            val init = withContext(Dispatchers.IO) {
                runCatching { pluginManager.loadAll() }
                val raw = repo.loadConfig()
                val cfg = raw?.let { Presets.migrateConfig(it) }
                val loadedProviders = cfg?.providers?.takeIf { it.isNotEmpty() } ?: Presets.defaultProviders()
                val loadedSearch = cfg?.searchProviders?.takeIf { it.isNotEmpty() } ?: Presets.defaultSearchProviders()
                val providers = mergePluginProviders(loadedProviders, pluginManager.pluginProviders())
                var s = cfg?.settings ?: AppSettings(
                    currentProviderId = Presets.defaultProviderId(),
                    currentModelId = Presets.defaultModelId(),
                    searchProviderId = Presets.defaultSearchProviderId(),
                )
                if (loadedSearch.none { it.id == s.searchProviderId }) {
                    s = s.copy(searchProviderId = loadedSearch.firstOrNull()?.id)
                }
                if (findModel(providers, s.currentProviderId, s.currentModelId) == null) {
                    val first = providers.firstOrNull { it.enabled && it.models.isNotEmpty() }
                        ?: providers.firstOrNull { it.models.isNotEmpty() }
                    s = s.copy(
                        currentProviderId = first?.id,
                        currentModelId = first?.models?.firstOrNull()?.id,
                    )
                }
                val finalCfg = StoredConfig(
                    version = Presets.CONFIG_VERSION,
                    providers = providers,
                    settings = s,
                    searchProviders = loadedSearch,
                )
                if (raw == null || finalCfg != raw) {
                    runCatching { repo.saveConfig(finalCfg) }
                }
                InitResult(providers, loadedSearch, s, repo.sessionMetas(), pluginManager.plugins.value)
            }
            _state.update {
                it.copy(
                    ready = true,
                    providers = init.providers,
                    searchProviders = init.searchProviders,
                    settings = init.settings,
                    sessions = init.metas,
                    plugins = init.plugins,
                )
            }
        }
        viewModelScope.launch {
            pluginManager.plugins.collect { list ->
                if (_state.value.ready) syncPluginState(list)
            }
        }
    }

    /** 合并用户提供商与已启用插件注册的提供商预设（插件提供商保留用户对“启用”开关的调整）。 */
    private fun mergePluginProviders(current: List<ProviderConfig>, presets: List<ProviderConfig>): List<ProviderConfig> {
        val user = current.filter { it.pluginId.isBlank() }
        val oldById = current.filter { it.pluginId.isNotBlank() }.associateBy { it.id }
        val plugin = presets.map { p -> oldById[p.id]?.let { p.copy(enabled = it.enabled) } ?: p }
        return user + plugin
    }

    private fun syncPluginState(list: List<PluginInfo>) {
        val st = _state.value
        if (!st.ready) {
            _state.update { it.copy(plugins = list) }
            return
        }
        val providers = mergePluginProviders(st.providers, pluginManager.pluginProviders())
        var settings = st.settings
        if (findModel(providers, settings.currentProviderId, settings.currentModelId) == null) {
            val first = providers.firstOrNull { it.enabled && it.models.isNotEmpty() }
                ?: providers.firstOrNull { it.models.isNotEmpty() }
            settings = settings.copy(
                currentProviderId = first?.id.orEmpty(),
                currentModelId = first?.models?.firstOrNull()?.id.orEmpty(),
            )
        }
        val changed = providers != st.providers || settings != st.settings
        _state.update { it.copy(plugins = list, providers = providers, settings = settings) }
        if (changed) persistConfig()
    }

    // ---------------- 基础 ----------------

    fun toast(message: String) {
        _events.tryEmit(message)
    }

    fun apiKey(providerId: String): String =
        keyCache.getOrPut(providerId) { runCatching { secrets.get(providerId) }.getOrDefault("") }

    fun keyConfigured(providerId: String): Boolean = apiKey(providerId).isNotBlank()

    private fun explicitSearchKey(id: String): String =
        searchKeyCache.getOrPut(id) { runCatching { secrets.get("search:$id") }.getOrDefault("") }

    /** 是否为搜索服务单独填写过 API Key（不含复用 DeepSeek 提供商 Key 的情况） */
    fun hasOwnSearchKey(id: String): Boolean = explicitSearchKey(id).isNotBlank()

    /** 搜索服务单独保存的 API Key（不包含复用回退） */
    fun ownSearchKey(id: String): String = explicitSearchKey(id)

    /**
     * 实际用于搜索的 API Key：搜索服务自己的 Key 优先；
     * DeepSeek 搜索未单独填写时，复用 DeepSeek 提供商的 Key。
     */
    fun searchKey(p: SearchProviderConfig): String {
        val own = explicitSearchKey(p.id)
        if (own.isNotBlank()) return own
        return if (p.kind == SearchProviderKind.DEEPSEEK) apiKey(Presets.DEEPSEEK_ID) else ""
    }

    fun searchKeyConfigured(p: SearchProviderConfig): Boolean = searchKey(p).isNotBlank()

    fun currentSearchProvider(): SearchProviderConfig? {
        val st = _state.value
        return st.searchProviders.firstOrNull { it.id == st.settings.searchProviderId }
            ?: st.searchProviders.firstOrNull()
    }

    fun currentSelection(): Pair<ProviderConfig, ModelConfig>? {
        val st = _state.value
        return findModel(st.providers, st.settings.currentProviderId, st.settings.currentModelId)
    }

    // ---------------- 配置持久化 ----------------

    private fun persistConfig() {
        val st = _state.value
        val cfg = StoredConfig(
            version = Presets.CONFIG_VERSION,
            providers = st.providers,
            settings = st.settings,
            searchProviders = st.searchProviders,
        )
        viewModelScope.launch(Dispatchers.IO) {
            saveMutex.withLock { runCatching { repo.saveConfig(cfg) } }
        }
    }

    private fun persistSession(session: ChatSession) {
        viewModelScope.launch(Dispatchers.IO) {
            saveMutex.withLock { runCatching { repo.saveSession(session) } }
        }
    }

    private suspend fun persistSessionNow(session: ChatSession) {
        withContext(Dispatchers.IO) {
            saveMutex.withLock { runCatching { repo.saveSession(session) } }
        }
    }

    private fun maybeAutoSave() {
        val now = System.currentTimeMillis()
        if (now - lastAutoSaveAt < 1500) return
        lastAutoSaveAt = now
        val s = _state.value.session ?: return
        persistSession(s)
    }

    private fun refreshSessions() {
        viewModelScope.launch {
            val metas = withContext(Dispatchers.IO) { runCatching { repo.sessionMetas() }.getOrDefault(emptyList()) }
            _state.update { it.copy(sessions = metas) }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        _state.update { it.copy(settings = transform(it.settings)) }
        persistConfig()
    }

    // ---------------- 导航 ----------------

    fun selectTab(tab: Tab) {
        _state.update { it.copy(route = Route.Tabs(tab)) }
    }

    /** 切换「提供商」页顶部的分类（models / search / plugin:<插件id>:<分类id>）。 */
    fun selectProvidersCategory(category: String) {
        _state.update {
            if (it.route is Route.Tabs && (it.route as Route.Tabs).tab == Tab.PROVIDERS) {
                it.copy(providersCategory = category)
            } else {
                it.copy(route = Route.Tabs(Tab.PROVIDERS), providersCategory = category)
            }
        }
    }

    fun back() {
        when (val r = _state.value.route) {
            is Route.Chat -> leaveChat()
            is Route.ProviderEdit -> _state.update { it.copy(route = Route.Tabs(Tab.PROVIDERS)) }
            is Route.SearchProviderEdit -> _state.update { it.copy(route = Route.Tabs(Tab.PROVIDERS), providersCategory = "search") }
            is Route.About -> _state.update { it.copy(route = Route.Tabs(Tab.SETTINGS)) }
            is Route.ContextSettings -> _state.update { it.copy(route = Route.Tabs(Tab.SETTINGS)) }
            is Route.Plugins -> _state.update { it.copy(route = Route.Tabs(Tab.SETTINGS)) }
            is Route.PluginDetail -> _state.update { it.copy(route = Route.Plugins) }
            is Route.PluginPanel -> _state.update { it.copy(route = Route.PluginDetail(r.pluginId)) }
            is Route.PluginPermissions -> _state.update { it.copy(route = Route.Plugins) }
            is Route.PluginDocs -> _state.update { it.copy(route = Route.Plugins) }
            is Route.Tabs -> if (r.tab != Tab.CHATS) _state.update { it.copy(route = Route.Tabs(Tab.CHATS)) }
        }
    }

    private fun leaveChat() {
        val job = streamJob
        if (job != null && !job.isCompleted && _state.value.streamingSessionId == _state.value.session?.id) {
            stopGeneration()
            viewModelScope.launch {
                runCatching { job.join() }
                _state.update { it.copy(route = Route.Tabs(Tab.CHATS), session = null) }
                refreshSessions()
            }
        } else {
            _state.update { it.copy(route = Route.Tabs(Tab.CHATS), session = null) }
            refreshSessions()
        }
    }

    fun openProviderEdit(providerId: String) {
        _state.update { it.copy(route = Route.ProviderEdit(providerId)) }
    }

    fun openAbout() {
        _state.update { it.copy(route = Route.About) }
    }

    fun openContextSettings() {
        _state.update { it.copy(route = Route.ContextSettings) }
    }

    // ---------------- 插件管理 ----------------

    fun openPlugins() {
        _state.update { it.copy(route = Route.Plugins) }
    }

    fun openPluginDocs() {
        _state.update { it.copy(route = Route.PluginDocs) }
    }

    fun openPluginPermissions() {
        _state.update { it.copy(route = Route.PluginPermissions) }
    }

    /** 应用插件注册的主题预设主色到应用自定义主题色。 */
    fun applyPluginTheme(hex: String) {
        val raw = hex.trim().removePrefix("#")
        if (!Regex("^[0-9a-fA-F]{6}$").matches(raw)) {
            toast("主题色格式需为 #RRGGBB")
            return
        }
        val color = (0xFF000000L or raw.toLong(16)).toULong().toLong()
        updateSettings { it.copy(customColorEnabled = true, customColor = color) }
        toast("已应用插件主题色 #${raw.uppercase()}")
    }

    fun openPluginDetail(pluginId: String) {
        _state.update { it.copy(route = Route.PluginDetail(pluginId)) }
    }

    fun openPluginPanel(pluginId: String, panelId: String) {
        _state.update { it.copy(route = Route.PluginPanel(pluginId, panelId)) }
    }

    private fun readZipBytes(uri: Uri): ByteArray {
        val resolver = getApplication<Application>().contentResolver
        return resolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > PluginManager.MAX_ZIP_BYTES) {
                    throw IllegalArgumentException("zip 超过 ${PluginManager.MAX_ZIP_BYTES / 1024 / 1024} MB 上限")
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: throw IllegalArgumentException("无法读取所选文件")
    }

    /** 读取所选 zip 并解析清单，弹出权限确认对话框（暂不安装）。 */
    fun inspectPluginUri(uri: Uri) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = readZipBytes(uri)
                    val manifest = pluginManager.inspectZip(bytes).getOrThrow()
                    PendingPluginInstall(manifest, bytes)
                }
            }
            res.fold(
                onSuccess = { pending -> _state.update { it.copy(pendingPluginInstall = pending) } },
                onFailure = { e -> toast("读取插件失败：${e.message ?: "格式不正确"}") },
            )
        }
    }

    fun cancelPluginInstall() {
        _state.update { it.copy(pendingPluginInstall = null) }
    }

    /** 用户确认权限后安装暂存的插件 zip。 */
    fun confirmPluginInstall() {
        val pending = _state.value.pendingPluginInstall ?: return
        _state.update { it.copy(pendingPluginInstall = null) }
        launchInstallPlugin(pending.zipBytes)
    }

    /** 直接安装 zip 字节（测试 / 确认后调用）。 */
    fun installPluginBytes(bytes: ByteArray) {
        launchInstallPlugin(bytes)
    }

    private fun launchInstallPlugin(bytes: ByteArray) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { pluginManager.installFromBytes(bytes) }
            res.fold(
                onSuccess = { info ->
                    syncPluginState(pluginManager.plugins.value)
                    val warn = info.error?.let { "（初始化失败：$it）" }.orEmpty()
                    toast("已安装插件：${info.manifest.name} v${info.manifest.version}$warn")
                },
                onFailure = { e -> toast("安装失败：${e.message ?: "未知错误"}") },
            )
        }
    }

    fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { pluginManager.setEnabled(pluginId, enabled) }
            res.fold(
                onSuccess = {
                    syncPluginState(pluginManager.plugins.value)
                    val name = pluginManager.pluginInfo(pluginId)?.manifest?.name ?: pluginId
                    toast(if (enabled) "已启用插件：$name" else "已停用插件：$name")
                },
                onFailure = { e -> toast("操作失败：${e.message ?: "未知错误"}") },
            )
        }
    }

    fun uninstallPlugin(pluginId: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { pluginManager.uninstall(pluginId) }
            res.fold(
                onSuccess = {
                    syncPluginState(pluginManager.plugins.value)
                    val r = _state.value.route
                    if (r is Route.PluginDetail && r.pluginId == pluginId || r is Route.PluginPanel && r.pluginId == pluginId) {
                        _state.update { it.copy(route = Route.Plugins) }
                    }
                    toast("已卸载插件")
                },
                onFailure = { e -> toast("卸载失败：${e.message ?: "未知错误"}") },
            )
        }
    }

    fun savePluginConfig(pluginId: String, values: Map<String, String>) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                var acc: Result<Unit> = Result.success(Unit)
                for ((key, value) in values) {
                    val r = pluginManager.updateConfig(pluginId, key, value)
                    if (r.isFailure) {
                        acc = r
                        break
                    }
                }
                acc
            }
            res.fold(
                onSuccess = {
                    syncPluginState(pluginManager.plugins.value)
                    toast("已保存插件配置")
                },
                onFailure = { e -> toast("保存失败：${e.message ?: "未知错误"}") },
            )
        }
    }

    private fun pluginHostOk(result: JsonElement? = null): String = buildJsonObject {
        put("ok", true)
        if (result != null) put("result", result)
    }.toString()

    private fun pluginHostErr(message: String): String = buildJsonObject {
        put("ok", false)
        put("error", message)
    }.toString()

    /** 插件宿主 API（JS AICT.host / DEX host.call）：应用设置、提供商、搜索、会话、工具与界面主题。 */
    private fun handlePluginHostApi(method: String, argsJson: String): String {
        return try {
            val args = runCatching { pluginJson.parseToJsonElement(argsJson).jsonObject }
                .getOrDefault(JsonObject(emptyMap()))
            fun str(key: String): String = args[key]?.let { el ->
                (el as? JsonPrimitive)?.contentOrNull ?: el.toString()
            }.orEmpty()
            when (method) {
                "app.info" -> {
                    val st = _state.value
                    pluginHostOk(buildJsonObject {
                        put("versionName", "5.1.1")
                        put("packageName", getApplication<Application>().packageName)
                        put("sdkInt", android.os.Build.VERSION.SDK_INT)
                        put("filesDir", getApplication<Application>().filesDir.absolutePath)
                        put("pluginsDir", File(getApplication<Application>().filesDir, "plugins").absolutePath)
                        put("currentProviderId", st.settings.currentProviderId ?: "")
                        put("currentModelId", st.settings.currentModelId ?: "")
                        put("pluginCount", st.plugins.size)
                    })
                }
                "settings.get" -> pluginHostOk(pluginJson.encodeToJsonElement(AppSettings.serializer(), _state.value.settings))
                "settings.update" -> {
                    val cur = pluginJson.encodeToJsonElement(AppSettings.serializer(), _state.value.settings).jsonObject
                    val merged = JsonObject(LinkedHashMap<String, JsonElement>().apply {
                        putAll(cur)
                        putAll(args)
                    })
                    val normalized = LinkedHashMap<String, JsonElement>().apply {
                        putAll(merged)
                        // 允许插件传小写主题模式（dark / light / system）
                        (merged["themeMode"] as? JsonPrimitive)?.contentOrNull?.let { m ->
                            val up = m.trim().uppercase()
                            if (up in setOf("SYSTEM", "LIGHT", "DARK")) put("themeMode", JsonPrimitive(up))
                        }
                    }
                    var updated = pluginJson.decodeFromJsonElement(AppSettings.serializer(), JsonObject(normalized))
                    updated = updated.copy(maxToolRounds = updated.maxToolRounds.coerceIn(MIN_TOOL_ROUNDS, MAX_TOOL_ROUNDS_LIMIT))
                    updateSettings { updated }
                    pluginHostOk(pluginJson.encodeToJsonElement(AppSettings.serializer(), _state.value.settings))
                }
                "providers.list" -> {
                    val arr = buildJsonArray {
                        _state.value.providers.forEach { add(pluginJson.encodeToJsonElement(ProviderConfig.serializer(), it)) }
                    }
                    pluginHostOk(arr)
                }
                "providers.add", "providers.update" -> {
                    var p = if (method == "providers.update") {
                        val id = str("id")
                        val existing = _state.value.providers.firstOrNull { it.id == id }
                            ?: return pluginHostErr("提供商不存在：$id")
                        val cur = pluginJson.encodeToJsonElement(ProviderConfig.serializer(), existing).jsonObject
                        val merged = JsonObject(LinkedHashMap<String, JsonElement>().apply {
                            putAll(cur)
                            putAll(args)
                            put("id", JsonPrimitive(id))
                        })
                        pluginJson.decodeFromJsonElement(ProviderConfig.serializer(), merged)
                    } else {
                        val withId = if (args["id"] == null || args["id"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) {
                            JsonObject(args + ("id" to JsonPrimitive("plugin-" + newId().take(8))))
                        } else args
                        val decoded = pluginJson.decodeFromJsonElement(ProviderConfig.serializer(), withId)
                        if (_state.value.providers.any { it.id == decoded.id }) decoded.copy(id = decoded.id + "-" + newId().take(4)) else decoded
                    }
                    val apiKey = args["apiKey"]?.let { (it as? JsonPrimitive)?.contentOrNull }
                    saveProvider(p.copy(builtin = false), apiKey)
                    val saved = _state.value.providers.firstOrNull { it.id == p.id } ?: p
                    pluginHostOk(pluginJson.encodeToJsonElement(ProviderConfig.serializer(), saved))
                }
                "providers.remove" -> {
                    val id = str("id")
                    if (id.isBlank()) return pluginHostErr("缺少 id")
                    hostRemoveProvider(id)
                    pluginHostOk()
                }
                "providers.setApiKey" -> {
                    val id = str("id")
                    if (id.isBlank()) return pluginHostErr("缺少 id")
                    val key = str("key")
                    runCatching { secrets.put(id, key) }
                    keyCache[id] = key
                    pluginHostOk()
                }
                "providers.getApiKey" -> pluginHostOk(JsonPrimitive(apiKey(str("id"))))
                "providers.setCurrent" -> {
                    val pid = str("providerId")
                    val mid = str("modelId")
                    if (findModel(_state.value.providers, pid, mid) == null) return pluginHostErr("提供商或模型不存在")
                    selectModel(pid, mid)
                    pluginHostOk()
                }
                "search.list" -> {
                    val arr = buildJsonArray {
                        _state.value.searchProviders.forEach { add(pluginJson.encodeToJsonElement(SearchProviderConfig.serializer(), it)) }
                    }
                    pluginHostOk(arr)
                }
                "search.add", "search.update" -> {
                    val withId = if (args["id"] == null || args["id"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) {
                        JsonObject(args + ("id" to JsonPrimitive("plugin-search-" + newId().take(8))))
                    } else args
                    val normalizedSearch = LinkedHashMap<String, JsonElement>().apply {
                        putAll(withId)
                        (withId["kind"] as? JsonPrimitive)?.contentOrNull?.let { k ->
                            val up = k.trim().uppercase()
                            if (up == "DEEPSEEK" || up == "TAVILY") put("kind", JsonPrimitive(up))
                        }
                    }
                    var sp = pluginJson.decodeFromJsonElement(SearchProviderConfig.serializer(), JsonObject(normalizedSearch))
                    val apiKey = args["apiKey"]?.let { (it as? JsonPrimitive)?.contentOrNull }
                    if (apiKey != null) {
                        runCatching { secrets.put("search:${sp.id}", apiKey) }
                        searchKeyCache[sp.id] = apiKey
                    }
                    val list = if (_state.value.searchProviders.any { it.id == sp.id }) {
                        _state.value.searchProviders.map { if (it.id == sp.id) sp else it }
                    } else _state.value.searchProviders + sp
                    _state.update { it.copy(searchProviders = list) }
                    persistConfig()
                    pluginHostOk(pluginJson.encodeToJsonElement(SearchProviderConfig.serializer(), sp))
                }
                "search.remove" -> {
                    val id = str("id")
                    val list = _state.value.searchProviders.filterNot { it.id == id }
                    runCatching { secrets.remove("search:$id") }
                    searchKeyCache.remove(id)
                    var settings = _state.value.settings
                    if (settings.searchProviderId == id) settings = settings.copy(searchProviderId = list.firstOrNull()?.id)
                    _state.update { it.copy(searchProviders = list, settings = settings) }
                    persistConfig()
                    pluginHostOk()
                }
                "search.setApiKey" -> {
                    val id = str("id")
                    val key = str("key")
                    runCatching { secrets.put("search:$id", key) }
                    searchKeyCache[id] = key
                    pluginHostOk()
                }
                "search.setCurrent" -> {
                    val id = str("id")
                    if (_state.value.searchProviders.none { it.id == id }) return pluginHostErr("搜索服务不存在")
                    updateSettings { it.copy(searchProviderId = id) }
                    pluginHostOk()
                }
                "sessions.list" -> {
                    val sessions = runCatching { repo.listSessions() }.getOrDefault(emptyList())
                    val arr = buildJsonArray {
                        sessions.forEach { sess ->
                            add(pluginJson.encodeToJsonElement(ChatSession.serializer(), sess))
                        }
                    }
                    pluginHostOk(arr)
                }
                "sessions.get" -> {
                    val id = str("id")
                    val live = _state.value.session?.takeIf { it.id == id }
                    val sess = live ?: runCatching { repo.loadSession(id) }.getOrNull()
                        ?: return pluginHostErr("会话不存在：$id")
                    pluginHostOk(pluginJson.encodeToJsonElement(ChatSession.serializer(), sess))
                }
                "sessions.create" -> {
                    val base = ChatSession()
                    val cur = pluginJson.encodeToJsonElement(ChatSession.serializer(), base).jsonObject
                    val merged = JsonObject(LinkedHashMap<String, JsonElement>().apply {
                        putAll(cur)
                        putAll(args)
                    })
                    var sess = pluginJson.decodeFromJsonElement(ChatSession.serializer(), merged)
                    if (sess.id.isBlank()) sess = sess.copy(id = newId())
                    sess = sess.copy(createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis())
                    runBlocking(Dispatchers.IO) { saveMutex.withLock { runCatching { repo.saveSession(sess) } } }
                    refreshSessions()
                    pluginHostOk(pluginJson.encodeToJsonElement(ChatSession.serializer(), sess))
                }
                "sessions.update" -> {
                    val id = str("id")
                    val existing = _state.value.session?.takeIf { it.id == id }
                        ?: runCatching { repo.loadSession(id) }.getOrNull()
                        ?: return pluginHostErr("会话不存在：$id")
                    val cur = pluginJson.encodeToJsonElement(ChatSession.serializer(), existing).jsonObject
                    val merged = JsonObject(LinkedHashMap<String, JsonElement>().apply {
                        putAll(cur)
                        putAll(args)
                        put("id", JsonPrimitive(id))
                    })
                    val updated = pluginJson.decodeFromJsonElement(ChatSession.serializer(), merged)
                        .copy(id = id, updatedAt = System.currentTimeMillis())
                    runBlocking(Dispatchers.IO) { saveMutex.withLock { runCatching { repo.saveSession(updated) } } }
                    if (_state.value.session?.id == id) _state.update { it.copy(session = updated) }
                    refreshSessions()
                    pluginHostOk(pluginJson.encodeToJsonElement(ChatSession.serializer(), updated))
                }
                "sessions.remove" -> {
                    val id = str("id")
                    runBlocking(Dispatchers.IO) { runCatching { repo.deleteSession(id) } }
                    _state.update { st ->
                        if (st.session?.id == id) {
                            st.copy(
                                session = null,
                                route = if (st.route is Route.Chat) Route.Tabs(Tab.CHATS) else st.route,
                            )
                        } else st
                    }
                    refreshSessions()
                    pluginHostOk()
                }
                "tools.list" -> {
                    val st = _state.value
                    val pair = currentSelection()
                    val model = pair?.second ?: ModelConfig(id = "", name = "")
                    val sess = st.session
                    val sessionSettings = st.settings.copy(
                        searchMode = sess?.searchMode ?: st.settings.searchMode,
                        toolDrawSvg = sess?.toolDrawSvg ?: true,
                        toolDrawChart = sess?.toolDrawChart ?: true,
                        toolDrawFlow = sess?.toolDrawFlow ?: true,
                        toolViewAssets = sess?.toolViewAssets ?: true,
                        toolRunJs = sess?.toolRunJs ?: true,
                        toolAskUser = sess?.toolAskUser ?: true,
                        toolRecallContext = sess?.toolRecallContext ?: true,
                        toolCallMode = sess?.toolCallMode ?: ToolCallMode.BOTH,
                    )
                    val pluginSpecs = pluginManager.pluginToolSpecsUnsafe().map { t ->
                        val params = runCatching { pluginJson.parseToJsonElement(t.parametersJson).jsonObject }
                            .getOrElse { JsonObject(emptyMap()) }
                        ToolSpec(t.exposedName, t.description.ifBlank { t.title }, params)
                    }
                    val specs = Tooling.specs(
                        sessionSettings, model, searchAvailable = true, extraTools = pluginSpecs,
                        requireDraftMode = sess?.requireDraftMode ?: true,
                    )
                    val arr = buildJsonArray {
                        specs.forEach { spec ->
                            add(buildJsonObject {
                                put("name", spec.name)
                                put("description", spec.description)
                                put("parameters", spec.parameters)
                            })
                        }
                    }
                    pluginHostOk(arr)
                }
                "tools.call" -> {
                    val name = str("name")
                    if (name.isBlank()) return pluginHostErr("缺少工具名 name")
                    val argsEl = args["arguments"] ?: JsonObject(emptyMap())
                    val argsStr = when (argsEl) {
                        is JsonPrimitive -> argsEl.contentOrNull ?: "{}"
                        else -> argsEl.toString()
                    }
                    if (pluginToolCallDepth.get() >= 8) return pluginHostErr("工具调用嵌套过深（上限 8 层）")
                    val pair = currentSelection() ?: return pluginHostErr("尚未选择模型")
                    val st = _state.value
                    val sess = st.session
                    val sessionSettings = st.settings.copy(
                        searchMode = sess?.searchMode ?: st.settings.searchMode,
                        toolDrawSvg = sess?.toolDrawSvg ?: true,
                        toolDrawChart = sess?.toolDrawChart ?: true,
                        toolDrawFlow = sess?.toolDrawFlow ?: true,
                        toolViewAssets = sess?.toolViewAssets ?: true,
                        toolRunJs = sess?.toolRunJs ?: true,
                        toolAskUser = sess?.toolAskUser ?: true,
                        toolRecallContext = sess?.toolRecallContext ?: true,
                        toolCallMode = sess?.toolCallMode ?: ToolCallMode.BOTH,
                    )
                    pluginToolCallDepth.incrementAndGet()
                    val result = try {
                        runBlocking(Dispatchers.IO) {
                            val state = ToolRoundState(round = 1, assetSeq = 0)
                            val callId = "plugin_" + newId().take(10)
                            executeTool(
                                ToolCall(id = callId, name = name, arguments = argsStr.ifBlank { "{}" }),
                                callId,
                                pair.second,
                                sessionSettings,
                                state,
                                requireDraftMode = sess?.requireDraftMode ?: true,
                                sessionId = sess?.id,
                            )
                        }
                    } finally {
                        pluginToolCallDepth.decrementAndGet()
                    }
                    if (result.status == "error") {
                        pluginHostErr(result.error ?: result.resultText.ifBlank { "工具执行失败" })
                    } else {
                        pluginHostOk(JsonPrimitive(result.resultText))
                    }
                }
                "plugins.list" -> {
                    val arr = buildJsonArray {
                        _state.value.plugins.forEach { info ->
                            add(buildJsonObject {
                                put("id", info.id)
                                put("name", info.manifest.name)
                                put("version", info.manifest.version)
                                put("runtime", info.manifest.runtime)
                                put("enabled", info.enabled)
                                put("error", info.error ?: "")
                            })
                        }
                    }
                    pluginHostOk(arr)
                }
                "plugins.install" -> {
                    val raw = str("path").trim()
                    if (raw.isEmpty()) return pluginHostErr("缺少参数 path")
                    val f = File(raw)
                    if (!f.isFile) return pluginHostErr("文件不存在：${f.absolutePath}")
                    if (f.length() > PluginManager.MAX_ZIP_BYTES) {
                        return pluginHostErr("zip 超过 ${PluginManager.MAX_ZIP_BYTES / 1024 / 1024} MB 上限")
                    }
                    val bytes = f.readBytes()
                    val manifest = pluginManager.inspectZip(bytes).getOrElse {
                        return pluginHostErr("插件包校验失败：${it.message ?: "格式不正确"}")
                    }
                    _state.update { it.copy(pendingPluginInstall = PendingPluginInstall(manifest, bytes)) }
                    pluginHostOk(buildJsonObject {
                        put("status", "pending_confirmation")
                        put("message", "已弹出插件安装确认对话框，需要用户在应用中点击同意后才会安装")
                        put("manifest", buildJsonObject {
                            put("id", manifest.id)
                            put("name", manifest.name)
                            put("version", manifest.version)
                            put("runtime", manifest.runtime)
                            put("permissions", buildJsonArray {
                                manifest.permissions.forEach { add(JsonPrimitive(it)) }
                            })
                        })
                    })
                }
                "ui.dialog", "ui.ask" -> {
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        return pluginHostErr("不能在主线程阻塞等待对话框，请从插件的后台/JS 线程调用")
                    }
                    val spec = parsePluginDialogSpec(method, args).getOrElse {
                        return pluginHostErr(it.message ?: "对话框参数不合法")
                    }
                    val finalAnswer = try {
                        runBlocking { awaitPluginDialog(spec) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return pluginHostErr(e.message ?: "对话框显示失败")
                    }
                    pluginHostOk(pluginDialogAnswerJson(spec, finalAnswer))
                }
                "ui.setThemeColor" -> {
                    val raw = str("color").trim()
                    if (!Regex("^#?[0-9a-fA-F]{6}$").matches(raw)) return pluginHostErr("颜色需为 #RRGGBB 格式")
                    val hex = raw.removePrefix("#")
                    val color = (0xFF000000L or hex.toLong(16)).toULong().toLong()
                    updateSettings { it.copy(customColorEnabled = true, customColor = color) }
                    pluginHostOk(JsonPrimitive("#" + hex.uppercase()))
                }
                else -> pluginHostErr("未知宿主方法：$method")
            }
        } catch (e: Exception) {
            pluginHostErr(e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * 通用阻塞式对话框：挂到全局状态等待用户响应，返回回答或超时。
     * 同一时刻只允许一个对话框；协程被取消（如 ViewModel 销毁）时会被移除。
     */
    private suspend fun awaitPluginDialog(spec: PluginDialogSpec): PluginDialogAnswer {
        if (pluginDialogWaiters.isNotEmpty() || _state.value.pluginDialog != null) {
            throw IllegalStateException("已有对话框正在等待用户响应，请先处理后再弹出新的对话框")
        }
        val reqId = newId()
        val gate = CompletableDeferred<PluginDialogAnswer>()
        pluginDialogWaiters[reqId] = gate
        _state.update { it.copy(pluginDialog = PluginDialogRequest(reqId, spec)) }
        val waitStart = System.currentTimeMillis()
        return try {
            withTimeoutOrNull(spec.timeoutMs) { gate.await() }
                ?: PluginDialogAnswer(confirmed = false, cancelled = true, timedOut = true)
        } finally {
            val waited = (System.currentTimeMillis() - waitStart).coerceAtLeast(0L)
            activeUserWaitCounter?.addAndGet(waited)
            pluginDialogWaiters.remove(reqId)
            _state.update { st -> if (st.pluginDialog?.id == reqId) st.copy(pluginDialog = null) else st }
        }
    }

    /** 用户在插件对话框上点击按钮 / 提交后唤醒等待中的插件调用。 */
    fun respondPluginDialog(requestId: String, answer: PluginDialogAnswer) {
        _state.update { st -> if (st.pluginDialog?.id == requestId) st.copy(pluginDialog = null) else st }
        pluginDialogWaiters.remove(requestId)?.complete(answer)
    }

    /** 关闭/取消对话框（等同于用户点了取消）。 */
    fun cancelPluginDialog(requestId: String) {
        respondPluginDialog(requestId, PluginDialogAnswer(confirmed = false, cancelled = true))
    }

    override fun onCleared() {
        pluginDialogWaiters.values.forEach { it.complete(PluginDialogAnswer(confirmed = false, cancelled = true)) }
        pluginDialogWaiters.clear()
        runCatching { pluginEventExecutor.shutdownNow() }
        super.onCleared()
    }

    /** 非阻塞提交观察事件（onUserMessage / onSessionCreate 等）：进入单线程有序队列。 */
    private fun enqueuePluginEvent(event: String, ctxJson: String) {
        runCatching {
            pluginEventExecutor.execute {
                runCatching { pluginManager.dispatchObserveHooks(event, ctxJson) }
            }
        }
    }

    /** 等待观察事件完成（onReply / onContextBuild / onError / onSessionDelete）：仍经过有序队列，保证事件顺序。 */
    private suspend fun dispatchPluginEventAwait(event: String, ctxJson: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                val future = pluginEventExecutor.submit {
                    runCatching { pluginManager.dispatchObserveHooks(event, ctxJson) }
                }
                future.get()
            }
        }
    }

    private fun parsePluginDialogSpec(method: String, args: JsonObject): Result<PluginDialogSpec> {
        fun text(vararg keys: String): String {
            for (k in keys) {
                val el = args[k] ?: continue
                val v = (el as? JsonPrimitive)?.contentOrNull ?: continue
                if (v.isNotEmpty()) return v
            }
            return ""
        }
        fun flag(key: String): Boolean? {
            val p = args[key] as? JsonPrimitive ?: return null
            return if (p.isString) {
                val c = p.content.trim().lowercase()
                when (c) {
                    "true", "1", "yes", "on" -> true
                    "false", "0", "no", "off" -> false
                    else -> null
                }
            } else {
                p.booleanOrNull
            }
        }
        val explicitType = text("type", "kind", "variant")
        val type = if (method == "ui.ask") PluginDialogType.ASK else {
            PluginDialogType.parse(explicitType.ifBlank { "info" })
                ?: return Result.failure(IllegalArgumentException("不支持的对话框类型：$explicitType（可用：info / confirm / input / select / multiSelect / ask）"))
        }
        val options = ArrayList<PluginDialogOption>()
        val seenIds = HashSet<String>()
        val rawOptions = args["options"] as? JsonArray
        rawOptions?.forEachIndexed { idx, el ->
            if (options.size >= 30) return@forEachIndexed
            val opt = when (el) {
                is JsonPrimitive -> {
                    val label = el.contentOrNull?.trim().orEmpty()
                    if (label.isEmpty()) null else PluginDialogOption(id = label.take(100), label = label.take(200))
                }
                is JsonObject -> {
                    fun field(vararg keys: String): String {
                        for (k in keys) {
                            val v = (el[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                            if (v.isNotEmpty()) return v
                        }
                        return ""
                    }
                    val id = field("id", "value", "key").ifBlank { "opt" + (idx + 1) }.take(100)
                    val label = field("label", "text", "title", "name").ifBlank { id }.take(200)
                    val desc = field("description", "desc", "hint").take(300)
                    PluginDialogOption(id, label, desc)
                }
                else -> null
            } ?: return@forEachIndexed
            if (!seenIds.add(opt.id)) return@forEachIndexed
            options.add(opt)
        }
        val allowCustom = flag("allowCustom") ?: (type == PluginDialogType.ASK)
        if ((type == PluginDialogType.SELECT || type == PluginDialogType.MULTI_SELECT || type == PluginDialogType.ASK) &&
            options.isEmpty() && !allowCustom
        ) {
            return Result.failure(IllegalArgumentException("${type.key} 类型需要提供非空的 options 数组，或允许自定义输入（allowCustom:true）"))
        }
        val question = text("question", "message", "prompt", "body", "description")
        val message = when (type) {
            PluginDialogType.ASK -> question
            else -> text("message", "body", "question", "description", "prompt")
        }
        val defaultTitle = when (type) {
            PluginDialogType.INFO -> "提示"
            PluginDialogType.CONFIRM -> "请确认"
            PluginDialogType.INPUT -> "请输入"
            PluginDialogType.SELECT, PluginDialogType.MULTI_SELECT -> "请选择"
            PluginDialogType.ASK -> "插件向你提问"
        }
        val defaultConfirm = when (type) {
            PluginDialogType.INFO -> "知道了"
            PluginDialogType.ASK -> "提交回答"
            else -> "确定"
        }
        val defaultCancel = "取消"
        val timeoutMs = (args["timeoutMs"] as? JsonPrimitive)?.contentOrNull?.trim()?.toDoubleOrNull()?.toLong()
            ?.coerceIn(PluginDialogSpec.MIN_TIMEOUT_MS, PluginDialogSpec.MAX_TIMEOUT_MS)
            ?: PluginDialogSpec.DEFAULT_TIMEOUT_MS
        val pluginId = text("_pluginId")
        val pluginName = text("_pluginName").ifBlank { pluginId }.ifBlank { "插件" }
        val spec = PluginDialogSpec(
            pluginId = pluginId,
            pluginName = pluginName,
            type = type,
            title = text("title").trim().take(120).ifBlank { defaultTitle },
            message = message.take(4000),
            confirmText = text("confirmText", "okText", "confirmLabel").trim().take(40).ifBlank { defaultConfirm },
            cancelText = text("cancelText", "cancelLabel").trim().take(40).ifBlank { defaultCancel },
            options = options,
            defaultValue = text("defaultValue", "initialValue", "default").take(2000),
            placeholder = text("placeholder", "hint").take(200),
            allowCustom = allowCustom,
            customLabel = text("customLabel", "customOptionLabel").trim().take(80).ifBlank { "其他（自定义回答）" },
            multiline = flag("multiline") ?: false,
            danger = flag("danger") ?: false,
            timeoutMs = timeoutMs,
        )
        return Result.success(spec)
    }

    private fun pluginDialogAnswerJson(spec: PluginDialogSpec, ans: PluginDialogAnswer): JsonObject {
        val custom = ans.customText.trim()
        // 单选 / 提问：自定义文本优先，此时忽略预设选项（与界面行为一致）；多选保留所选项并附加自定义文本
        val rawSelected = if (custom.isNotEmpty() && (spec.type == PluginDialogType.SELECT || spec.type == PluginDialogType.ASK)) {
            emptyList()
        } else {
            ans.selected.toSet()
        }
        val selected = spec.options.filter { it.id in rawSelected }.map { it.id }
        val labels = spec.options.filter { it.id in rawSelected }.map { it.label }
        val input = ans.input
        val answerText = when (spec.type) {
            PluginDialogType.ASK -> custom.ifEmpty { labels.firstOrNull().orEmpty() }
            PluginDialogType.INPUT -> input
            PluginDialogType.SELECT -> custom.ifEmpty { labels.firstOrNull().orEmpty() }
            PluginDialogType.MULTI_SELECT -> {
                val joined = labels.joinToString("、")
                when {
                    custom.isNotEmpty() && joined.isNotEmpty() -> joined + "；" + custom
                    custom.isNotEmpty() -> custom
                    else -> joined
                }
            }
            else -> ""
        }
        val value = when (spec.type) {
            PluginDialogType.INPUT -> input
            PluginDialogType.SELECT, PluginDialogType.ASK -> custom.ifEmpty { selected.firstOrNull().orEmpty() }
            PluginDialogType.MULTI_SELECT -> if (custom.isNotEmpty()) custom else selected.joinToString(",")
            else -> ""
        }
        val confirmed = ans.confirmed && !ans.cancelled && !ans.timedOut
        return buildJsonObject {
            put("confirmed", confirmed)
            put("answered", confirmed)
            put("cancelled", ans.cancelled || ans.timedOut)
            put("timedOut", ans.timedOut)
            put("value", value)
            put("text", answerText)
            put("input", input)
            put("customText", custom)
            put("choice", selected.firstOrNull().orEmpty())
            put("selected", buildJsonArray { selected.forEach { add(JsonPrimitive(it)) } })
            put("labels", buildJsonArray { labels.forEach { add(JsonPrimitive(it)) } })
        }
    }

    private fun mergeModelParams(base: String, overrideJson: String): String {
        val b = runCatching { pluginJson.parseToJsonElement(base).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        val o = runCatching { pluginJson.parseToJsonElement(overrideJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        return JsonObject(LinkedHashMap<String, JsonElement>().apply {
            putAll(b)
            putAll(o)
        }).toString()
    }

    private fun hostRemoveProvider(providerId: String) {
        runCatching { secrets.remove(providerId) }
        keyCache.remove(providerId)
        val providers = _state.value.providers.filterNot { it.id == providerId }
        var settings = _state.value.settings
        if (settings.currentProviderId == providerId) {
            val first = providers.firstOrNull { it.enabled && it.models.isNotEmpty() }
                ?: providers.firstOrNull { it.models.isNotEmpty() }
            settings = settings.copy(
                currentProviderId = first?.id.orEmpty(),
                currentModelId = first?.models?.firstOrNull()?.id.orEmpty(),
            )
        }
        _state.update { it.copy(providers = providers, settings = settings) }
        persistConfig()
    }

    /** 权限矩阵：授予/关闭单个权限（java/dex 等会重新加载插件运行时）。 */
    fun setPluginPermission(pluginId: String, key: String, granted: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { pluginManager.setPermission(pluginId, key, granted) }
            res.fold(
                onSuccess = {
                    syncPluginState(pluginManager.plugins.value)
                    toast("已${if (granted) "授予" else "关闭"}权限：${com.aichat.terminal.tools.plugin.pluginPermissionTitle(key)}")
                },
                onFailure = { e -> toast("修改权限失败：${e.message ?: "未知错误"}") },
            )
        }
    }

    fun resetPluginGrants(pluginId: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { pluginManager.resetGrants(pluginId) }
            res.fold(
                onSuccess = {
                    syncPluginState(pluginManager.plugins.value)
                    toast("已恢复清单默认权限")
                },
                onFailure = { e -> toast("恢复失败：${e.message ?: "未知错误"}") },
            )
        }
    }

    /** 权限矩阵：开启/关闭某个功能项（工具、钩子、面板、提供商、协议、动作、主题）。 */
    fun setPluginFeatureEnabled(pluginId: String, kind: String, featureId: String, enabled: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { pluginManager.setFeatureEnabled(pluginId, kind, featureId, enabled) }
            res.fold(
                onSuccess = {
                    syncPluginState(pluginManager.plugins.value)
                },
                onFailure = { e -> toast("修改功能开关失败：${e.message ?: "未知错误"}") },
            )
        }
    }

    /** 执行插件注册的界面动作（聊天栏 / 插件详情按钮）。 */
    fun runPluginAction(pluginId: String, actionId: String) {
        viewModelScope.launch {
            val st = _state.value
            val sess = st.session
            val ctx = buildJsonObject {
                put("sessionId", sess?.id ?: "")
                put("sessionTitle", sess?.title ?: "")
                put("lastUserText", sess?.messages?.lastOrNull { it.role == Role.USER }?.content ?: "")
                put("currentProviderId", st.settings.currentProviderId ?: "")
                put("currentModelId", st.settings.currentModelId ?: "")
            }.toString()
            val res = withContext(Dispatchers.IO) { pluginManager.executeAction(pluginId, actionId, ctx) }
            res.fold(
                onSuccess = { out -> if (out.isNotBlank()) toast(out.take(400)) },
                onFailure = { e -> toast("动作执行失败：${e.message ?: "未知错误"}") },
            )
        }
    }

    fun pluginPanelFile(pluginId: String, panelId: String): File? = pluginManager.panelFile(pluginId, panelId)

    /** 面板 WebView 调用插件注册的 JS 处理器；返回 {"ok":true,"result":"..."} 或 {"ok":false,"error":"..."} JSON。 */
    fun pluginPanelInvoke(pluginId: String, panelId: String, action: String, dataJson: String): String {
        return pluginManager.invokePanel(pluginId, panelId, action, dataJson).fold(
            onSuccess = { result ->
                buildJsonObject {
                    put("ok", true)
                    put("result", result ?: "")
                }.toString()
            },
            onFailure = { e ->
                buildJsonObject {
                    put("ok", false)
                    put("error", e.message ?: "面板处理器执行失败")
                }.toString()
            },
        )
    }

    /**
     * 点击「提供商」页插件自定义分类中的条目：调用插件 onEntry(entryId, ctx)。
     * 插件返回 JSON 时可带 message（提示）或 panel/openPanel（打开对应插件面板）；返回纯文本则直接提示。
     */
    fun runPluginCategoryEntry(pluginId: String, categoryId: String, entryId: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { pluginManager.invokeCategory(pluginId, categoryId, entryId, "{}") }
                    .getOrElse { Result.failure(it) }
            }
            res.onSuccess { raw ->
                val text = raw.trim()
                val obj = runCatching { pluginJson.parseToJsonElement(text).jsonObject }.getOrNull()
                val panel = ((obj?.get("panel") ?: obj?.get("openPanel")) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val message = ((obj?.get("message")) as? JsonPrimitive)?.contentOrNull?.trim()
                    ?: if (obj == null) text else ""
                if (panel.isNotEmpty()) openPluginPanel(pluginId, panel)
                if (message.isNotEmpty()) toast(message)
            }.onFailure { e ->
                toast("插件分类操作失败：${e.message ?: "未知错误"}")
            }
        }
    }

    fun pluginPanelConfigJson(pluginId: String): String = pluginManager.panelGetConfigJson(pluginId)
    fun pluginPanelStorageGet(pluginId: String, key: String): String? = pluginManager.panelStorageGet(pluginId, key)
    fun pluginPanelStorageSet(pluginId: String, key: String, value: String) = pluginManager.panelStorageSet(pluginId, key, value)
    fun pluginPanelStorageRemove(pluginId: String, key: String) = pluginManager.panelStorageRemove(pluginId, key)
    fun pluginPanelLog(pluginId: String, message: String) = pluginManager.panelLog(pluginId, message)
    fun pluginPanelNotify(message: String) = pluginManager.panelNotify(message)

    fun openSearchProviders() {
        _state.update { it.copy(route = Route.Tabs(Tab.PROVIDERS), providersCategory = "search") }
    }

    fun openSearchProviderEdit(searchId: String) {
        _state.update { it.copy(route = Route.SearchProviderEdit(searchId)) }
    }

    /** 从会话页 / 设置页进入联网搜索管理（会正确结束当前会话的流式输出） */
    fun openSearchProvidersFromChat() {
        val st = _state.value
        val target: Route = Route.Tabs(Tab.PROVIDERS)
        if (st.route !is Route.Chat) {
            _state.update { it.copy(route = target, providersCategory = "search") }
            return
        }
        val job = streamJob
        if (job != null && !job.isCompleted && st.streamingSessionId == st.session?.id) {
            stopGeneration()
            viewModelScope.launch {
                runCatching { job.join() }
                _state.update { it.copy(route = target, session = null, providersCategory = "search") }
                refreshSessions()
            }
        } else {
            _state.update { it.copy(route = target, session = null, providersCategory = "search") }
            refreshSessions()
        }
    }

    /** 从会话页直接跳到某个 Tab（会正确结束当前会话的流式输出） */
    fun openTabFromChat(tab: Tab) {
        val st = _state.value
        if (st.route !is Route.Chat) {
            _state.update { it.copy(route = Route.Tabs(tab)) }
            return
        }
        val job = streamJob
        if (job != null && !job.isCompleted && st.streamingSessionId == st.session?.id) {
            stopGeneration()
            viewModelScope.launch {
                runCatching { job.join() }
                _state.update { it.copy(route = Route.Tabs(tab), session = null) }
                refreshSessions()
            }
        } else {
            _state.update { it.copy(route = Route.Tabs(tab), session = null) }
            refreshSessions()
        }
    }

    suspend fun loadSessionPrompt(id: String): String = withContext(Dispatchers.IO) {
        runCatching { repo.loadSession(id)?.systemPrompt ?: "" }.getOrDefault("")
    }

    suspend fun loadSessionRequireDraftMode(id: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { repo.loadSession(id)?.requireDraftMode ?: true }.getOrDefault(true)
    }

    /** 从会话页直接打开某个提供商的编辑页（会正确结束当前会话的流式输出） */
    fun openProviderEditFromChat(providerId: String) {
        val st = _state.value
        if (st.route !is Route.Chat) {
            _state.update { it.copy(route = Route.ProviderEdit(providerId)) }
            return
        }
        val job = streamJob
        if (job != null && !job.isCompleted && st.streamingSessionId == st.session?.id) {
            stopGeneration()
            viewModelScope.launch {
                runCatching { job.join() }
                _state.update { it.copy(route = Route.ProviderEdit(providerId), session = null) }
                refreshSessions()
            }
        } else {
            _state.update { it.copy(route = Route.ProviderEdit(providerId), session = null) }
            refreshSessions()
        }
    }

    // ---------------- 会话 ----------------

    fun newSession() {
        // 空对话只在内存中存在：发送首条消息后才落盘并出现在会话列表，避免留下 0 条消息的空会话
        val session = ChatSession()
        _state.update { it.copy(route = Route.Chat(session.id), session = session) }
    }

    fun openSession(id: String) {
        viewModelScope.launch {
            val s = withContext(Dispatchers.IO) { runCatching { repo.loadSession(id) }.getOrNull() }
            if (s == null) {
                toast("会话不存在或已损坏")
                refreshSessions()
                return@launch
            }
            _state.update { it.copy(route = Route.Chat(id), session = s) }
        }
    }

    fun deleteSession(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { repo.deleteSession(id) } }
            _state.update { st ->
                if (st.session?.id == id) st.copy(session = null, route = Route.Tabs(Tab.CHATS)) else st
            }
            refreshSessions()
            val ctx = buildJsonObject { put("sessionId", id) }.toString()
            dispatchPluginEventAwait("onSessionDelete", ctx)
            toast("会话已删除")
        }
    }

    /** 批量删除选中的会话（列表多选模式）。 */
    fun deleteSessions(ids: Set<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ids.forEach { id -> runCatching { repo.deleteSession(id) } }
            }
            _state.update { st ->
                if (st.session?.id in ids) st.copy(session = null, route = Route.Tabs(Tab.CHATS)) else st
            }
            refreshSessions()
            ids.forEach { id ->
                val ctx = buildJsonObject { put("sessionId", id) }.toString()
                enqueuePluginEvent("onSessionDelete", ctx)
            }
            toast("已删除 ${ids.size} 个会话")
        }
    }

    fun renameSession(id: String, title: String) {
        val t = title.trim().ifBlank { "新对话" }
        viewModelScope.launch {
            val cur = _state.value.session
            if (cur != null && cur.id == id) {
                val updated = cur.copy(title = t, updatedAt = System.currentTimeMillis())
                _state.update { it.copy(session = updated) }
                persistSessionNow(updated)
            } else {
                withContext(Dispatchers.IO) {
                    val s = repo.loadSession(id) ?: return@withContext
                    saveMutex.withLock { runCatching { repo.saveSession(s.copy(title = t, updatedAt = System.currentTimeMillis())) } }
                }
            }
            refreshSessions()
        }
    }

    /** 更新当前会话的会话级设置（搜索模式、工具开关等）并立即持久化 */
    fun updateCurrentSession(transform: (ChatSession) -> ChatSession) {
        val cur = _state.value.session ?: return
        val updated = transform(cur)
        if (updated == cur) return
        _state.update { if (it.session?.id == cur.id) it.copy(session = updated) else it }
        viewModelScope.launch {
            persistSessionNow(updated)
            refreshSessions()
        }
    }

    /** 保存系统提示词与当前会话的 draft 模式开关：sessionId 为空时只更新全局 */
    fun savePrompts(sessionId: String?, sessionPrompt: String, globalPrompt: String, requireDraftMode: Boolean = true) {
        _state.update { it.copy(settings = it.settings.copy(globalSystemPrompt = globalPrompt)) }
        persistConfig()
        if (sessionId != null) {
            viewModelScope.launch {
                val cur = _state.value.session
                if (cur != null && cur.id == sessionId) {
                    val updated = cur.copy(
                        systemPrompt = sessionPrompt,
                        requireDraftMode = requireDraftMode,
                        updatedAt = System.currentTimeMillis(),
                    )
                    _state.update { it.copy(session = updated) }
                    persistSessionNow(updated)
                } else {
                    withContext(Dispatchers.IO) {
                        val s = repo.loadSession(sessionId) ?: return@withContext
                        saveMutex.withLock {
                            runCatching {
                                repo.saveSession(
                                    s.copy(
                                        systemPrompt = sessionPrompt,
                                        requireDraftMode = requireDraftMode,
                                        updatedAt = System.currentTimeMillis(),
                                    ),
                                )
                            }
                        }
                    }
                }
                refreshSessions()
            }
        }
        toast("系统提示词已保存")
    }

    fun clearMessages() {
        val s = _state.value.session ?: return
        if (_state.value.streamingSessionId == s.id) stopGeneration()
        val updated = s.copy(
            messages = emptyList(),
            contextSummary = null,
            contextMeta = ContextMeta(),
            updatedAt = System.currentTimeMillis(),
        )
        _state.update { it.copy(session = updated) }
        persistSession(updated)
        refreshSessions()
    }

    // ---------------- 模型选择 ----------------

    fun selectModel(providerId: String, modelId: String) {
        updateSettings { it.copy(currentProviderId = providerId, currentModelId = modelId) }
    }

    // ---------------- 联网搜索管理 ----------------

    fun saveSearchProvider(provider: SearchProviderConfig, apiKey: String?) {
        if (apiKey != null) {
            val k = apiKey.trim()
            runCatching { secrets.put("search:${provider.id}", k) }
            searchKeyCache[provider.id] = k
        }
        val list = _state.value.searchProviders.map { if (it.id == provider.id) provider else it }
        _state.update { it.copy(searchProviders = list) }
        persistConfig()
    }

    /** 切换当前搜索服务：只改变选择并提示，不校验 Key，也不改变「联网搜索」开关 */
    fun selectSearchProvider(id: String) {
        val sp = _state.value.searchProviders.firstOrNull { it.id == id } ?: return
        updateSettings { it.copy(searchProviderId = id) }
        toast("已切换搜索服务：${sp.name}")
    }

    /** 新增一个自定义搜索服务（选择 DeepSeek / Tavily 兼容接口），写入列表后打开编辑页。 */
    fun addSearchProvider(kind: SearchProviderKind): String {
        val st = _state.value
        val baseName = if (kind == SearchProviderKind.DEEPSEEK) "自定义搜索" else "自定义 Tavily"
        var name = baseName
        var n = 2
        while (st.searchProviders.any { it.name == name }) {
            name = "$baseName $n"
            n++
        }
        val id = "search_${kind.name.lowercase()}_" + newId().take(6)
        val sp = SearchProviderConfig(
            id = id,
            kind = kind,
            name = name,
            baseUrl = if (kind == SearchProviderKind.DEEPSEEK) Presets.DEEPSEEK_SEARCH_BASE else Presets.TAVILY_SEARCH_BASE,
            maxResults = 5,
        )
        _state.update {
            it.copy(
                searchProviders = it.searchProviders + sp,
                route = Route.SearchProviderEdit(id),
                providersCategory = "search",
            )
        }
        persistConfig()
        return id
    }

    /** 删除自定义搜索服务（至少保留一个）；若删的是当前使用项则自动切换到第一个。 */
    fun deleteSearchProvider(id: String): Boolean {
        val st = _state.value
        if (st.searchProviders.size <= 1) {
            toast("至少保留一个搜索服务")
            return false
        }
        if (st.searchProviders.none { it.id == id }) return false
        val list = st.searchProviders.filterNot { it.id == id }
        runCatching { secrets.remove("search:$id") }
        searchKeyCache.remove(id)
        var settings = st.settings
        if (settings.searchProviderId == id) settings = settings.copy(searchProviderId = list.first().id)
        _state.update { it.copy(searchProviders = list, settings = settings) }
        persistConfig()
        toast("搜索服务已删除")
        return true
    }

    suspend fun testSearch(provider: SearchProviderConfig, apiKey: String, query: String): Result<List<SearchResult>> =
        SearchClient.search(provider, apiKey.trim(), query)

    // ---------------- 提供商管理 ----------------

    fun saveProvider(provider: ProviderConfig, apiKey: String?) {
        if (apiKey != null) {
            val k = apiKey.trim()
            runCatching { secrets.put(provider.id, k) }
            keyCache[provider.id] = k
        }
        val st = _state.value
        val exists = st.providers.any { it.id == provider.id }
        val providers = if (exists) {
            st.providers.map { if (it.id == provider.id) provider else it }
        } else {
            st.providers + provider
        }
        var settings = st.settings
        if (findModel(providers, settings.currentProviderId, settings.currentModelId) == null) {
            val first = providers.firstOrNull { it.enabled && it.models.isNotEmpty() }
                ?: providers.firstOrNull { it.models.isNotEmpty() }
            settings = settings.copy(currentProviderId = first?.id, currentModelId = first?.models?.firstOrNull()?.id)
        } else if (exists && !provider.enabled && settings.currentProviderId == provider.id) {
            // 禁用了当前正在使用的提供商：切到其它可用的
            val first = providers.firstOrNull { it.enabled && it.id != provider.id && it.models.isNotEmpty() }
            if (first != null) {
                settings = settings.copy(currentProviderId = first.id, currentModelId = first.models.firstOrNull()?.id)
            }
        }
        _state.update { it.copy(providers = providers, settings = settings) }
        persistConfig()
    }

    fun deleteProvider(providerId: String) {
        runCatching { secrets.remove(providerId) }
        keyCache.remove(providerId)
        val providers = _state.value.providers.filterNot { it.id == providerId }
        var settings = _state.value.settings
        if (settings.currentProviderId == providerId) {
            val first = providers.firstOrNull { it.enabled && it.models.isNotEmpty() }
            settings = settings.copy(currentProviderId = first?.id, currentModelId = first?.models?.firstOrNull()?.id)
        }
        _state.update { it.copy(providers = providers, settings = settings) }
        persistConfig()
        _state.update { it.copy(route = Route.Tabs(Tab.PROVIDERS)) }
        toast("已删除提供商")
    }

    /** 由模板创建提供商，返回新建（或已存在的内置）提供商 id */
    fun addProviderFromTemplate(t: Presets.ProviderTemplate): String {
        val st = _state.value
        if (t.builtinId != null && st.providers.any { it.id == t.builtinId }) return t.builtinId
        var id = t.key
        if (st.providers.any { it.id == id }) id = t.key + "-" + newId().take(4)
        var name = t.name
        var n = 2
        while (st.providers.any { it.name == name }) {
            name = "${t.name} $n"
            n++
        }
        val p = ProviderConfig(
            id = id,
            name = name,
            protocol = t.protocol,
            baseUrl = t.baseUrl,
            models = t.models,
            builtin = false,
        )
        _state.update { it.copy(providers = it.providers + p) }
        persistConfig()
        return id
    }

    fun updateModel(providerId: String, model: ModelConfig) {
        val id = model.id.trim()
        if (id.isBlank()) return
        val normalized = model.copy(id = id)
        val providers = _state.value.providers.map { p ->
            if (p.id != providerId) p else {
                val exists = p.models.any { it.id == normalized.id }
                p.copy(models = if (exists) p.models.map { if (it.id == normalized.id) normalized else it } else p.models + normalized)
            }
        }
        _state.update { it.copy(providers = providers) }
        persistConfig()
    }

    fun deleteModel(providerId: String, modelId: String) {
        val providers = _state.value.providers.map { p ->
            if (p.id != providerId) p else p.copy(models = p.models.filterNot { it.id == modelId })
        }
        var settings = _state.value.settings
        if (settings.currentProviderId == providerId && settings.currentModelId == modelId) {
            val p = providers.firstOrNull { it.id == providerId }
            settings = settings.copy(
                currentModelId = p?.models?.firstOrNull()?.id,
                currentProviderId = if (p?.models?.firstOrNull() != null) providerId else null,
            )
        }
        _state.update { it.copy(providers = providers, settings = settings) }
        persistConfig()
    }

    fun updateModelParams(providerId: String, modelId: String, params: String) {
        val providers = _state.value.providers.map { p ->
            if (p.id != providerId) p else p.copy(models = p.models.map { if (it.id == modelId) it.copy(params = params) else it })
        }
        _state.update { it.copy(providers = providers) }
        persistConfig()
        toast("参数已保存")
    }

    suspend fun fetchRemoteModels(
        protocol: ApiProtocol,
        baseUrl: String,
        apiKey: String,
        headers: Map<String, String> = emptyMap(),
    ): Result<List<String>> {
        val p = ProviderConfig(id = "temp", name = "temp", protocol = protocol, baseUrl = baseUrl, headers = headers)
        return ApiClient.fetchModels(p, apiKey.trim())
    }

    // ---------------- 附件 ----------------

    suspend fun importAttachment(kind: AttachmentType, uri: Uri): Result<Attachment> {
        val ctx = getApplication<Application>()
        return withContext(Dispatchers.IO) {
            when (kind) {
                AttachmentType.IMAGE -> Media.importImage(ctx, uri, repo.attachmentsDir)
                AttachmentType.PDF -> Media.importPdf(ctx, uri, repo.attachmentsDir)
                AttachmentType.AUDIO -> Media.importAudio(ctx, uri, repo.attachmentsDir)
                AttachmentType.VIDEO -> Media.importVideo(ctx, uri, repo.attachmentsDir)
                AttachmentType.TEXT -> Media.importText(ctx, uri, repo.attachmentsDir)
            }
        }
    }

    suspend fun importRecording(file: File, durationMs: Long): Result<Attachment> =
        withContext(Dispatchers.IO) { Media.importRecording(file, repo.attachmentsDir, durationMs) }

    // ---------------- 发送 / 生成 ----------------

    fun send(text: String, attachments: List<Attachment>): Boolean {
        val st = _state.value
        val session = st.session ?: return false
        if (st.streamingSessionId == session.id) {
            toast("正在生成中，请稍候")
            return false
        }
        val textTrim = text.trim()
        if (textTrim.isEmpty() && attachments.isEmpty()) return false
        val pair = findModel(st.providers, st.settings.currentProviderId, st.settings.currentModelId)
        if (pair == null) {
            toast("请先选择模型")
            return false
        }
        val (provider, model) = pair
        val key = apiKey(provider.id)
        if (key.isBlank()) {
            toast("请先为「${provider.name}」设置 API Key")
            return false
        }
        val bad = attachments.firstOrNull { !model.supports(it.type, provider.protocol) }
        if (bad != null) {
            toast("当前模型不支持发送${attachmentLabel(bad)}，可切换模型或在模型设置中开启该能力")
            return false
        }
        val useSearch = session.searchMode == SearchMode.FORCE && textTrim.isNotEmpty()
        if (useSearch) {
            val sp = currentSearchProvider()
            if (sp == null) {
                toast("请先在 提供商 → 搜索 中配置搜索服务")
                return false
            }
            if (searchKey(sp).isBlank()) {
                toast("「${sp.name}」尚未设置 API Key，请先在 提供商 → 搜索 中配置")
                return false
            }
        }

        val now = System.currentTimeMillis()
        val userMsg = ChatMessage(
            role = Role.USER,
            content = textTrim,
            attachments = attachments,
            createdAt = now,
            modelId = model.id,
            providerName = provider.name,
            webSearchRequested = useSearch,
        )
        val isDefaultTitle = session.title == "新对话" || session.title.isBlank()
        val title = if (isDefaultTitle) {
            (textTrim.ifBlank { attachments.firstOrNull()?.let { attachmentLabel(it) } ?: "新对话" })
                .replace('\n', ' ').take(28)
        } else {
            session.title
        }
        val updated = session.copy(title = title, messages = session.messages + userMsg, updatedAt = now)
        _state.update { it.copy(session = updated) }
        val firstMessage = session.messages.isEmpty()
        val userHookCtx = buildJsonObject {
            put("sessionId", updated.id)
            put("messageId", userMsg.id)
            put("text", textTrim)
        }.toString()
        enqueuePluginEvent("onUserMessage", userHookCtx)
        if (firstMessage) {
            val ctx = buildJsonObject { put("sessionId", updated.id); put("title", updated.title) }.toString()
            enqueuePluginEvent("onSessionCreate", ctx)
        }
        startGeneration(updated, provider, model, key, useSearch)
        if (isDefaultTitle && st.settings.aiGenerateTitle) {
            val seedTitle = title
            viewModelScope.launch {
                runCatching { streamJob?.join() }
                val latest = _state.value.session?.takeIf { it.id == updated.id }
                    ?: withContext(Dispatchers.IO) { runCatching { repo.loadSession(updated.id) }.getOrNull() }
                if (latest != null && latest.title == seedTitle) {
                    val generated = requestTitle(provider, model, key, sessionTranscript(latest)).getOrNull()
                    if (!generated.isNullOrBlank()) applyTitleIfCurrent(updated.id, seedTitle, generated)
                }
            }
        }
        return true
    }

    /**
     * 长按用户消息：以修改后的内容创建分支会话并重新生成。
     * 新会话复制该消息之前的全部历史与系统提示词，原会话保持不变。
     */
    fun editAndBranch(sessionId: String, messageId: String, newText: String): Boolean {
        val st = _state.value
        val session = st.session?.takeIf { it.id == sessionId } ?: return false
        if (st.streamingSessionId == session.id) {
            toast("正在生成中，请稍候")
            return false
        }
        val index = session.messages.indexOfFirst { it.id == messageId }
        if (index < 0) return false
        val orig = session.messages[index]
        if (orig.role != Role.USER) return false
        val trimmed = newText.trim()
        if (trimmed.isEmpty() && orig.attachments.isEmpty()) return false
        val pair = findModel(st.providers, st.settings.currentProviderId, st.settings.currentModelId)
        if (pair == null) {
            toast("请先选择模型")
            return false
        }
        val (provider, model) = pair
        val key = apiKey(provider.id)
        if (key.isBlank()) {
            toast("请先为「${provider.name}」设置 API Key")
            return false
        }
        val bad = orig.attachments.firstOrNull { !model.supports(it.type, provider.protocol) }
        if (bad != null) {
            toast("当前模型不支持发送${attachmentLabel(bad)}，请切换模型后再试")
            return false
        }
        var useSearch = session.searchMode == SearchMode.FORCE && trimmed.isNotEmpty()
        if (useSearch) {
            val sp = currentSearchProvider()
            if (sp == null || searchKey(sp).isBlank()) {
                useSearch = false
                toast("联网搜索服务未配置 Key，分支将不使用强制搜索")
            }
        }
        val now = System.currentTimeMillis()
        val editedUser = orig.copy(content = trimmed, createdAt = now, webSearchRequested = useSearch)
        val titleBody = trimmed.ifBlank { attachmentLabel(orig.attachments.first()) }
            .replace('\n', ' ')
            .take(22)
        val covered = ContextEngine.alignedCoveredCount(session.messages, session.contextSummary)
        val branch = ChatSession(
            title = "分支 · $titleBody",
            systemPrompt = session.systemPrompt,
            createdAt = now,
            updatedAt = now,
            messages = session.messages.take(index) + editedUser,
            searchMode = session.searchMode,
            toolDrawSvg = session.toolDrawSvg,
            toolDrawChart = session.toolDrawChart,
            toolDrawFlow = session.toolDrawFlow,
            toolViewAssets = session.toolViewAssets,
            toolRunJs = session.toolRunJs,
            toolAskUser = session.toolAskUser,
            toolRecallContext = session.toolRecallContext,
            toolCallMode = session.toolCallMode,
            requireDraftMode = session.requireDraftMode,
            // 摘要只在其覆盖范围完全落在分支保留的前缀内时沿用
            contextSummary = session.contextSummary?.takeIf { covered in 1..index },
            contextMeta = session.contextMeta.copy(droppedMessageIds = emptyList()),
        )
        _state.update { it.copy(route = Route.Chat(branch.id), session = branch) }
        persistSession(branch)
        startGeneration(branch, provider, model, key, useSearch)
        refreshSessions()
        return true
    }

    fun regenerate() {
        val st = _state.value
        val session = st.session ?: return
        if (st.streamingSessionId == session.id) return
        val msgs = session.messages
        if (msgs.isEmpty()) return
        val lastUserIdx = msgs.indexOfLast { it.role == Role.USER }
        if (lastUserIdx < 0) {
            toast("没有可重新生成的用户消息")
            return
        }
        val remaining = msgs.take(lastUserIdx + 1)
        val pair = findModel(st.providers, st.settings.currentProviderId, st.settings.currentModelId)
        if (pair == null) {
            toast("请先选择模型")
            return
        }
        val (provider, model) = pair
        val key = apiKey(provider.id)
        if (key.isBlank()) {
            toast("请先为「${provider.name}」设置 API Key")
            return
        }
        val bad = remaining.flatMap { it.attachments }.firstOrNull { !model.supports(it.type, provider.protocol) }
        if (bad != null) {
            toast("当前模型不支持对话历史中的${attachmentLabel(bad)}，请切换模型")
            return
        }
        val lastUser = remaining.last()
        val useSearch = session.searchMode == SearchMode.FORCE && lastUser.content.isNotBlank()
        if (useSearch) {
            val sp = currentSearchProvider()
            if (sp == null || searchKey(sp).isBlank()) {
                toast("联网搜索服务尚未设置 API Key，请先在 提供商 → 搜索 中配置")
                return
            }
        }
        val covered = ContextEngine.alignedCoveredCount(session.messages, session.contextSummary)
        val keepSummary = session.contextSummary?.takeIf { covered in 1..lastUserIdx }
        val base = session.copy(
            messages = remaining,
            contextSummary = keepSummary,
            contextMeta = if (keepSummary == null) ContextMeta() else session.contextMeta.copy(droppedMessageIds = emptyList()),
            updatedAt = System.currentTimeMillis(),
        )
        _state.update { it.copy(session = base) }
        startGeneration(base, provider, model, key, useSearch)
    }

    private fun startGeneration(
        sessionBefore: ChatSession,
        provider: ProviderConfig,
        model: ModelConfig,
        key: String,
        forceSearch: Boolean = false,
    ) {
        val settings = _state.value.settings
        val sp = currentSearchProvider()
        val searchAvailable = sessionBefore.searchMode != SearchMode.OFF && sp != null && searchKey(sp).isNotBlank()
        val sessionSettings = settings.copy(
            searchMode = sessionBefore.searchMode,
            toolDrawSvg = sessionBefore.toolDrawSvg,
            toolDrawChart = sessionBefore.toolDrawChart,
            toolDrawFlow = sessionBefore.toolDrawFlow,
            toolViewAssets = sessionBefore.toolViewAssets,
            toolRunJs = sessionBefore.toolRunJs,
            toolAskUser = sessionBefore.toolAskUser,
            toolRecallContext = sessionBefore.toolRecallContext,
            toolCallMode = sessionBefore.toolCallMode,
        )
        // 已启用插件注册的工具：在非“仅 JS”模式直接下发给模型，在所有允许 JS 的模式下也可经 aict.call 调用
        val pluginToolSpecs = buildPluginToolSpecs()
        val requireDraftMode = sessionBefore.requireDraftMode
        val tools = Tooling.specs(
            sessionSettings, model, searchAvailable, pluginToolSpecs,
            requireDraftMode = requireDraftMode,
        )
        // 仅在勾选「要求遵从 draft 模式」且本会话有可用工具时，才执行草稿 → 答复工作流
        val hasWorkflow = requireDraftMode && tools.isNotEmpty()
        val maxToolRounds = settings.maxToolRounds.coerceIn(MIN_TOOL_ROUNDS, MAX_TOOL_ROUNDS_LIMIT)
        val draftRetryLimit = settings.draftReplyRetries.coerceIn(MIN_DRAFT_REPLY_RETRIES, MAX_DRAFT_REPLY_RETRIES)
        val sdkEnabled = sessionSettings.toolCallMode != ToolCallMode.DIRECT_ONLY
        val sdkTools = Tooling.sdkToolNames(
            sessionSettings, model, searchAvailable, pluginToolSpecs.map { it.name }.toSet(),
            requireDraftMode = requireDraftMode,
        )
        val toolGuidance = Tooling.guidance(tools, sdkEnabled, sdkTools, requireDraftMode)
        val basePrompt = sessionBefore.systemPrompt.ifBlank { settings.globalSystemPrompt }.trim()
        var systemPrompt = basePrompt
        if (toolGuidance.isNotBlank()) {
            systemPrompt = if (systemPrompt.isBlank()) toolGuidance else systemPrompt + "\n\n" + toolGuidance
        }
        val lastUserText = sessionBefore.messages.lastOrNull { it.role == Role.USER }?.content.orEmpty().trim()
        val forcedSearch = forceSearch && lastUserText.isNotEmpty() && sp != null && searchKey(sp).isNotBlank()
        val searchQuery = lastUserText.replace(Regex("\\s+"), " ").take(380)

        stopRequested = false
        lastAutoSaveAt = 0L
        val turnWaitCounter = java.util.concurrent.atomic.AtomicLong(0L)
        activeUserWaitCounter = turnWaitCounter
        // 上下文诊断：记录本次生成最近一次请求的估算、丢弃与真实输入 token，收尾时写回 contextMeta
        var lastContextStats: ContextStats? = null
        var lastDroppedIds: List<String> = emptyList()
        var lastRequestInputTokens = 0
        streamJob?.cancel()
        streamJob = viewModelScope.launch {
            var lastAssistantId: String? = null
            val toolState = ToolRoundState()
            try {
                // 插件 beforeRequest 钩子：每次提问前按上下文向系统提示词追加指令（工作流扩展）
                val hookCtx = buildJsonObject {
                    put("sessionId", sessionBefore.id)
                    put("providerId", provider.id)
                    put("modelId", model.id)
                    put("providerName", provider.name)
                    put("userText", lastUserText)
                    put("lastUserText", lastUserText)
                    put("messageCount", sessionBefore.messages.size)
                    put("systemPrompt", systemPrompt)
                }.toString()
                val pluginHook = withContext(Dispatchers.IO) { pluginManager.applyBeforeRequestHooks(hookCtx) }
                val promptBase = pluginHook.systemPromptOverride?.takeIf { it.isNotBlank() } ?: systemPrompt
                val effectiveSystemPrompt = when {
                    pluginHook.systemPromptAppend.isBlank() -> promptBase
                    promptBase.isBlank() -> pluginHook.systemPromptAppend
                    else -> promptBase + "\n\n" + pluginHook.systemPromptAppend
                }
                // beforeRequest 也可返回 params 对象合并进模型参数（仅本次提问生效，不改设置）
                val requestModel = pluginHook.paramsOverrideJson?.let { p ->
                    runCatching { model.copy(params = mergeModelParams(model.params, p)) }.getOrDefault(model)
                } ?: model
                // 轮数在整个会话内累计：每条助手消息对应一次模型调用，素材编号因此在本会话内唯一
                var round = sessionBefore.messages.count { it.role == Role.ASSISTANT }
                var toolRound = 0
                var firstRound = true
                while (true) {
                    round++
                    toolRound++
                    toolState.round = round
                    toolState.assetSeq = 0
                    val roundText = StringBuilder()
                    val latestSession = _state.value.session?.takeIf { it.id == sessionBefore.id } ?: sessionBefore
                    val assistant = ChatMessage(
                        role = Role.ASSISTANT,
                        content = "",
                        modelId = model.id,
                        providerName = provider.name,
                        search = if (firstRound && forcedSearch && sp != null) {
                            WebSearchData(providerId = sp.id, providerName = sp.name, query = searchQuery)
                        } else null,
                    )
                    lastAssistantId = assistant.id
                    val withAssistant = latestSession.copy(
                        messages = latestSession.messages + assistant,
                        updatedAt = System.currentTimeMillis(),
                    )
                    _state.update { s ->
                        if (s.session?.id == sessionBefore.id) {
                            s.copy(
                                session = withAssistant,
                                streamingSessionId = sessionBefore.id,
                                streamingMessageId = assistant.id,
                                phase = if (assistant.search != null) StreamPhase.SEARCHING else StreamPhase.WAITING,
                            )
                        } else s
                    }
                    persistSession(withAssistant)

                    var roundSystemPrompt = effectiveSystemPrompt
                    if (firstRound && assistant.search != null && sp != null) {
                        val startedAt = System.currentTimeMillis()
                        val res = SearchClient.search(
                            provider = sp,
                            apiKey = searchKey(sp),
                            query = searchQuery,
                            oriQuestion = lastUserText.take(1000),
                        ) { call -> activeCall = call }
                        activeCall = null
                        val elapsed = System.currentTimeMillis() - startedAt
                        if (stopRequested) return@launch
                        res.onSuccess { list ->
                            updateAssistant(sessionBefore.id, assistant.id) { m ->
                                m.copy(search = m.search?.copy(results = list, durationMs = elapsed))
                            }
                            val ctx = SearchClient.buildContext(searchQuery, list, sp.name)
                            if (ctx.isNotBlank()) {
                                roundSystemPrompt = buildString {
                                    if (effectiveSystemPrompt.isNotBlank()) append(effectiveSystemPrompt).append("\n\n")
                                    append(ctx)
                                }
                            }
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            updateAssistant(sessionBefore.id, assistant.id) { m ->
                                m.copy(search = m.search?.copy(error = e.message ?: "搜索失败", durationMs = elapsed))
                            }
                        }
                        maybeAutoSave()
                        _state.update { s ->
                            if (s.streamingSessionId == sessionBefore.id) s.copy(phase = StreamPhase.WAITING) else s
                        }
                    }
                    if (stopRequested) return@launch

                    val baseHistory = withAssistant.messages.dropLast(1)
                    var calls: List<ToolCall> = emptyList()
                    var failed = false
                    val protocolAdapter = if (provider.pluginProtocolId.isNotBlank()) pluginManager.protocolAdapterFor(provider) else null
                    if (provider.pluginProtocolId.isNotBlank() && protocolAdapter == null) {
                        val msg = "插件自定义协议「${provider.pluginProtocolId}」不可用：插件已停用、未授予 providers 权限，或该协议/提供商在权限矩阵中被关闭"
                        updateAssistant(sessionBefore.id, assistant.id) { m -> m.copy(error = msg) }
                        dispatchPluginError(sessionBefore.id, "protocol", msg, provider, model)
                        break
                    }
                    val workflowViaSdk = hasWorkflow && tools.none { it.name == Tooling.REPLY }
                    var draftRetryCount = 0
                    var draftRetryText: String? = null
                    var draftRetryNudge: String? = null
                    var carriedUsage: Usage? = null
                    // draft 模式下模型未调用工具/ reply 时：自动携带上一次文字提示它补 draft → reply（可在设置中调重试次数），
                    // 超过重试次数后降级为普通答复，避免正文被藏进 processText。
                    while (true) {
                        calls = emptyList()
                        failed = false
                        var failureMessage: String? = null
                        // 上下文管理：摘要覆盖 → 保留最近 N 轮 → 软阈值瘦身 → 硬阈值摘要/整轮裁剪
                        val contextNow = _state.value.session?.takeIf { it.id == sessionBefore.id } ?: latestSession
                        val ctxResult = buildRequestContext(
                            session = contextNow,
                            provider = provider,
                            model = requestModel,
                            apiKey = key,
                            history = baseHistory,
                            settings = settings,
                            systemPrompt = roundSystemPrompt,
                            tools = tools,
                        )
                        val ctxPlan = ctxResult.plan
                        lastContextStats = ctxPlan.stats
                        lastDroppedIds = ctxPlan.droppedMessageIds
                        if (stopRequested) break
                        // onContextBuild：观察本次请求的预算、瘦身、裁剪与摘要结果（只读，不阻断）
                        dispatchContextBuildHook(sessionBefore.id, provider, requestModel, ctxPlan, baseHistory.size)
                        if (ctxPlan.stats.blocked != null) {
                            val blocked = ctxPlan.stats.blocked
                            updateAssistant(sessionBefore.id, assistant.id) { m -> m.copy(error = blocked) }
                            dispatchPluginError(sessionBefore.id, "context", blocked, provider, requestModel)
                            failed = true
                            break
                        }
                        val requestSystemPrompt = buildString {
                            append(roundSystemPrompt)
                            if (ctxPlan.systemSuffix.isNotBlank()) {
                                if (isNotBlank()) append("\n\n")
                                append(ctxPlan.systemSuffix)
                            }
                        }
                        val requestHistory = buildList {
                            addAll(ctxPlan.history)
                            if (draftRetryNudge != null) {
                                draftRetryText?.takeIf { it.isNotBlank() }?.let {
                                    add(ChatMessage(role = Role.ASSISTANT, content = it))
                                }
                                add(ChatMessage(role = Role.USER, content = draftRetryNudge!!))
                            }
                        }
                        ApiClient.streamChat(
                            ChatRequest(
                                provider = provider,
                                model = requestModel,
                                apiKey = key,
                                systemPrompt = requestSystemPrompt,
                                history = requestHistory,
                                tools = tools,
                                customProtocol = protocolAdapter,
                            ),
                        ) { call -> activeCall = call }.collect { ev ->
                            when (ev) {
                                is StreamEvent.Text -> {
                                    if (hasWorkflow) {
                                        // 工作流模式下，reply 之前的普通文字只作为过程记录（默认折叠展示）
                                        roundText.append(ev.delta)
                                        val snapshot = roundText.toString()
                                        updateAssistant(sessionBefore.id, assistant.id) { m ->
                                            if (m.processText == snapshot) m else m.copy(processText = snapshot)
                                        }
                                    } else {
                                        updateAssistant(sessionBefore.id, assistant.id) { m -> m.copy(content = m.content + ev.delta) }
                                    }
                                    if (_state.value.phase != StreamPhase.ANSWERING) {
                                        _state.update { s -> if (s.streamingSessionId == sessionBefore.id) s.copy(phase = StreamPhase.ANSWERING) else s }
                                    }
                                    maybeAutoSave()
                                }
                                is StreamEvent.Reasoning -> {
                                    updateAssistant(sessionBefore.id, assistant.id) { m -> m.copy(reasoning = m.reasoning + ev.delta) }
                                    _state.update { s ->
                                        if (s.streamingSessionId == sessionBefore.id && s.phase == StreamPhase.WAITING) s.copy(phase = StreamPhase.THINKING) else s
                                    }
                                    maybeAutoSave()
                                }
                                is StreamEvent.UsageUpdate -> {
                                    if (ev.usage.inputTokens > 0) lastRequestInputTokens = ev.usage.inputTokens
                                    updateAssistant(sessionBefore.id, assistant.id) { m ->
                                        m.copy(usage = addUsage(carriedUsage, ev.usage))
                                    }
                                }
                                is StreamEvent.ToolCalls -> {
                                    calls = ev.calls
                                    updateAssistant(sessionBefore.id, assistant.id) { m -> m.copy(toolCalls = ev.calls) }
                                    maybeAutoSave()
                                }
                                is StreamEvent.Done -> Unit
                                is StreamEvent.Failure -> {
                                    failed = true
                                    failureMessage = ev.message
                                    updateAssistant(sessionBefore.id, assistant.id) { m -> m.copy(error = ev.message) }
                                }
                            }
                        }
                        activeCall = null

                        if (failed && !stopRequested) {
                            dispatchPluginError(
                                sessionBefore.id, "model", failureMessage ?: "模型请求失败",
                                provider, requestModel,
                            )
                        }
                        if (stopRequested || failed) break
                        if (calls.isNotEmpty()) break
                        if (!hasWorkflow) break
                        val attemptText = roundText.toString().trim().ifBlank { draftRetryText.orEmpty() }.trim()
                        if (draftRetryCount < draftRetryLimit) {
                            draftRetryCount++
                            draftRetryText = attemptText
                            draftRetryNudge = buildDraftRetryNudge(workflowViaSdk, attemptText.isNotBlank())
                            carriedUsage = _state.value.session?.messages?.firstOrNull { it.id == assistant.id }?.usage ?: carriedUsage
                            updateAssistant(sessionBefore.id, assistant.id) { m ->
                                m.copy(processText = "", reasoning = "", toolCalls = emptyList(), usage = carriedUsage)
                            }
                            roundText.setLength(0)
                            _state.update { s ->
                                if (s.streamingSessionId == sessionBefore.id) s.copy(phase = StreamPhase.WAITING) else s
                            }
                            continue
                        }
                        // 重试耗尽：有正文就降级为正式答复并提示；空正文则报错
                        val draftFallbackMsg: String
                        if (attemptText.isNotBlank()) {
                            draftFallbackMsg = if (draftRetryCount > 0) {
                                "模型未按 draft 模式调用 reply（已自动重试 $draftRetryCount 次），已将普通文字降级为正式答复"
                            } else {
                                "模型未按 draft 模式调用 reply，已将普通文字降级为正式答复"
                            }
                            updateAssistant(sessionBefore.id, assistant.id) { m ->
                                m.copy(
                                    content = attemptText,
                                    processText = "",
                                    error = draftFallbackMsg,
                                )
                            }
                        } else {
                            draftFallbackMsg = if (draftRetryCount > 0) {
                                "模型未按工作流发布最终答复（未调用 reply 或 aict.reply），已自动重试 $draftRetryCount 次"
                            } else {
                                "模型未按工作流发布最终答复（未调用 reply 或 aict.reply），本轮已中止"
                            }
                            updateAssistant(sessionBefore.id, assistant.id) { m ->
                                m.copy(error = draftFallbackMsg)
                            }
                        }
                        dispatchPluginError(sessionBefore.id, "draft", draftFallbackMsg, provider, requestModel)
                        break
                    }
                    if (stopRequested || failed) break
                    if (calls.isEmpty()) break
                    if (toolRound > maxToolRounds) {
                        val roundsMsg = "已达到最大工具调用轮次（$maxToolRounds），停止继续调用；" +
                            "可在 设置 → 工具调用 中调大上限"
                        updateAssistant(sessionBefore.id, assistant.id) { m -> m.copy(error = roundsMsg) }
                        dispatchPluginError(sessionBefore.id, "tool_rounds", roundsMsg, provider, requestModel)
                        break
                    }

                    // 执行本轮工具调用；若同一轮里同时调用了 reply 与其他工具，先执行其他工具，最后执行 reply
                    var published = false
                    val orderedCalls = calls.sortedBy { if (it.name == Tooling.REPLY) 1 else 0 }
                    for (c in orderedCalls) {
                        if (stopRequested) break
                        val callId = c.id.ifBlank { newId() }
                        val pendingArgs = runCatching { parseArgs(c.arguments) }.getOrDefault(JsonObject(emptyMap()))
                        val pending = ToolRun(
                            id = callId,
                            name = c.name,
                            arguments = c.arguments,
                            status = "running",
                            search = if (c.name == Tooling.WEBSEARCH) {
                                WebSearchData(
                                    providerId = sp?.id.orEmpty(),
                                    providerName = sp?.name.orEmpty(),
                                    query = pendingArgs.str("query"),
                                )
                            } else null,
                        )
                        updateAssistant(sessionBefore.id, assistant.id) { m ->
                            m.copy(toolRuns = m.toolRuns.filterNot { it.id == callId } + pending)
                        }
                        maybeAutoSave()
                        // 插件 beforeTool 钩子：可改写工具参数，或 skip=true 直接替换结果（可拦截/覆盖内置工具）
                        val beforeHook = withContext(Dispatchers.IO) {
                            runCatching { pluginManager.applyBeforeToolHooks(c.name, c.arguments) }
                                .getOrElse { BeforeToolHookResult(argumentsJson = c.arguments) }
                        }
                        val effectiveArgs = beforeHook.argumentsJson ?: c.arguments
                        val effectiveCall = if (effectiveArgs != c.arguments) c.copy(arguments = effectiveArgs) else c
                        // run_js 内通过 SDK 调用的工具也会生成子运行；先即时写入消息，便于后续工具找到新素材
                        val extraRuns = ArrayList<ToolRun>()
                        val rawRun = if (beforeHook.skip) {
                            ToolRun(
                                id = callId,
                                name = c.name,
                                arguments = effectiveArgs,
                                status = "done",
                                resultText = beforeHook.result ?: "",
                            )
                        } else {
                            executeTool(
                                effectiveCall, callId, model, sessionSettings, toolState,
                                requireDraftMode = requireDraftMode, extraRuns = extraRuns,
                                sessionId = sessionBefore.id,
                            ) { sub ->
                                updateAssistant(sessionBefore.id, assistant.id) { m ->
                                    if (m.toolRuns.any { it.id == sub.id }) m else m.copy(toolRuns = m.toolRuns + sub)
                                }
                            }
                        }
                        // 插件 afterTool 钩子：在工具结果送回模型前按顺序改写文本
                        val run = if (rawRun.status == "done" && rawRun.name != Tooling.REPLY) {
                            val hooked = withContext(Dispatchers.IO) {
                                runCatching { pluginManager.applyAfterToolHooks(rawRun.name, rawRun.arguments, rawRun.resultText) }
                                    .getOrDefault(rawRun.resultText)
                            }
                            if (hooked != rawRun.resultText) rawRun.copy(resultText = hooked) else rawRun
                        } else {
                            rawRun
                        }
                        updateAssistant(sessionBefore.id, assistant.id) { m ->
                            val known = m.toolRuns.mapTo(HashSet()) { it.id }
                            m.copy(
                                toolRuns = m.toolRuns.map { if (it.id == run.id) run else it } +
                                    extraRuns.filterNot { it.id in known },
                            )
                        }
                        if (run.status == "error") {
                            runCatching {
                                dispatchPluginError(
                                    sessionBefore.id, "tool",
                                    run.error ?: run.resultText.ifBlank { "工具执行失败" },
                                    provider, requestModel, toolName = run.name,
                                )
                            }
                        }
                        maybeAutoSave()
                        val live = _state.value.session
                        if (live != null && live.id == sessionBefore.id) persistSessionNow(live)
                        if (toolState.reply != null && (c.name == Tooling.REPLY || c.name == Tooling.RUN_JS)) {
                            // reply（包括在 run_js 内通过 aict.reply() 调用）之后立即结束 agent 循环：直接把草稿作为正式答复
                            updateAssistant(sessionBefore.id, assistant.id) { m -> m.copy(content = toolState.reply.orEmpty()) }
                            val replyCtx = buildJsonObject {
                                put("sessionId", sessionBefore.id)
                                put("content", toolState.reply.orEmpty())
                            }.toString()
                            dispatchPluginEventAwait("onReply", replyCtx)
                            published = true
                            break
                        }
                    }
                    if (stopRequested) break
                    if (published) break
                    firstRound = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val genMsg = "生成失败：${e.message ?: e.javaClass.simpleName}"
                lastAssistantId?.let { id ->
                    updateAssistant(sessionBefore.id, id) { m -> m.copy(error = genMsg) }
                }
                runCatching { dispatchPluginError(sessionBefore.id, "generation", genMsg, provider, model) }
            } finally {
                withContext(NonCancellable) {
                    finishGeneration(
                        sessionBefore.id,
                        lastAssistantId.orEmpty(),
                        turnWaitCounter.get(),
                        lastContextStats,
                        lastDroppedIds,
                        lastRequestInputTokens,
                    )
                }
                if (activeUserWaitCounter === turnWaitCounter) activeUserWaitCounter = null
            }
        }
    }

    // ---------------- 上下文管理 ----------------

    private fun buildPluginToolSpecs(): List<ToolSpec> = pluginManager.pluginToolSpecs().map { t ->
        val params = runCatching { Json.parseToJsonElement(t.parametersJson).jsonObject }
            .getOrElse { Json.parseToJsonElement("""{"type":"object","properties":{}}""").jsonObject }
        val desc = if (t.description.isBlank()) t.title
        else if (t.description.startsWith(t.title)) t.description
        else "${t.title}：${t.description}"
        ToolSpec(name = t.exposedName, description = desc, parameters = params)
    }

    /** 汇总当前会话的工具定义与系统提示词（与 startGeneration 相同的组装规则，供上下文诊断使用）。 */
    private fun sessionToolsAndPrompt(session: ChatSession, model: ModelConfig, settings: AppSettings): Pair<List<ToolSpec>, String> {
        val sp = currentSearchProvider()
        val searchAvailable = session.searchMode != SearchMode.OFF && sp != null && searchKey(sp).isNotBlank()
        val sessionSettings = settings.copy(
            searchMode = session.searchMode,
            toolDrawSvg = session.toolDrawSvg,
            toolDrawChart = session.toolDrawChart,
            toolDrawFlow = session.toolDrawFlow,
            toolViewAssets = session.toolViewAssets,
            toolRunJs = session.toolRunJs,
            toolAskUser = session.toolAskUser,
            toolRecallContext = session.toolRecallContext,
            toolCallMode = session.toolCallMode,
        )
        val pluginToolSpecs = buildPluginToolSpecs()
        val tools = Tooling.specs(
            sessionSettings, model, searchAvailable, pluginToolSpecs,
            requireDraftMode = session.requireDraftMode,
        )
        val sdkEnabled = sessionSettings.toolCallMode != ToolCallMode.DIRECT_ONLY
        val sdkTools = Tooling.sdkToolNames(
            sessionSettings, model, searchAvailable, pluginToolSpecs.map { it.name }.toSet(),
            requireDraftMode = session.requireDraftMode,
        )
        val guidance = Tooling.guidance(tools, sdkEnabled, sdkTools, session.requireDraftMode)
        val basePrompt = session.systemPrompt.ifBlank { settings.globalSystemPrompt }.trim()
        val systemPrompt = when {
            guidance.isBlank() -> basePrompt
            basePrompt.isBlank() -> guidance
            else -> basePrompt + "\n\n" + guidance
        }
        return tools to systemPrompt
    }

    /** 摘要模型解析：为空跟随当前模型；可指定其他提供商的模型；指定项失效时回退当前模型。 */
    private fun summaryTargetFor(provider: ProviderConfig, model: ModelConfig, settings: AppSettings): SummaryModelTarget =
        resolveSummaryModel(_state.value.providers, settings, provider, model)
            ?: SummaryModelTarget(provider, model, false)

    private data class RequestContextResult(val plan: ContextEngine.ContextPlan)

    /**
     * 为一次模型请求准备上下文：规划 → 需要时生成滚动摘要（写回会话，原文不动）→ 重新规划 → 必要时硬裁剪。
     */
    private suspend fun buildRequestContext(
        session: ChatSession,
        provider: ProviderConfig,
        model: ModelConfig,
        apiKey: String,
        history: List<ChatMessage>,
        settings: AppSettings,
        systemPrompt: String,
        tools: List<ToolSpec>,
    ): RequestContextResult {
        var summary = session.contextSummary
        var plan = ContextEngine.plan(
            messages = history,
            summary = summary,
            model = model,
            settings = settings,
            systemPrompt = systemPrompt,
            tools = tools,
            allowDrop = false,
        )
        var attempts = 0
        while (plan.needsSummary && attempts < 2) {
            attempts++
            val covered = ContextEngine.alignedCoveredCount(history, summary)
            val target = plan.summarizableUntil
            if (target <= covered || target > history.size) break
            val batch = history.subList(covered, target)
            var summaryTarget = summaryTargetFor(provider, model, settings)
            var summaryKey = if (summaryTarget.provider.id == provider.id) {
                apiKey
            } else {
                this.apiKey(summaryTarget.provider.id)
            }
            // 指定的摘要提供商没配 Key / 不可用时回退当前模型，保证自动压缩不中断
            if (summaryKey.isBlank()) {
                summaryTarget = SummaryModelTarget(provider, model, false)
                summaryKey = apiKey
            }
            val generated = generateContextSummary(
                summaryTarget.provider, summaryTarget.model, summaryKey, summary?.text, batch,
            )
            if (generated.isNullOrBlank()) break
            val newSummary = ContextSummary(
                coveredUntilMessageId = history[target - 1].id,
                coveredCount = target,
                text = generated,
                tokens = ContextEngine.estimateTextTokens(generated),
                model = summaryTarget.model.id,
                updatedAt = System.currentTimeMillis(),
            )
            val latest = _state.value.session?.takeIf { it.id == session.id } ?: session
            val updated = latest.copy(
                contextSummary = newSummary,
                contextMeta = latest.contextMeta.copy(compactedRounds = latest.contextMeta.compactedRounds + 1),
                updatedAt = System.currentTimeMillis(),
            )
            _state.update { st -> if (st.session?.id == session.id) st.copy(session = updated) else st }
            persistSessionNow(updated)
            summary = newSummary
            plan = ContextEngine.plan(
                messages = history,
                summary = summary,
                model = model,
                settings = settings,
                systemPrompt = systemPrompt,
                tools = tools,
                allowDrop = false,
            )
        }
        if (plan.needsSummary) {
            // 摘要失败或达尝试次数上限：降级为瘦身 + 整轮裁剪，保证请求仍可发出
            plan = ContextEngine.plan(
                messages = history,
                summary = summary,
                model = model,
                settings = settings,
                systemPrompt = systemPrompt,
                tools = tools,
                allowDrop = true,
            )
        }
        return RequestContextResult(plan)
    }

    /** 调用摘要模型生成/滚动更新会话纪要；失败返回 null（调用方降级为硬裁剪）。 */
    private suspend fun generateContextSummary(
        provider: ProviderConfig,
        model: ModelConfig,
        apiKey: String,
        previousSummary: String?,
        batch: List<ChatMessage>,
    ): String? = withContext(Dispatchers.IO) {
        // 摘要输入按摘要模型窗口做保守限制，避免摘要请求自身超窗
        val summaryWindow = (model.contextWindow?.takeIf { it > 0 } ?: ContextEngine.DEFAULT_CONTEXT_WINDOW)
        val reserve = (model.maxOutput?.takeIf { it > 0 } ?: 2_048).coerceAtMost(summaryWindow / 3)
        val maxChars = ((summaryWindow - reserve - 1_024) * 0.8).toInt()
            .coerceIn(2_000, ContextEngine.SUMMARY_INPUT_MAX_CHARS)
        val batchText = ContextEngine.renderForSummary(batch, maxChars)
        if (batchText.isBlank()) return@withContext null
        val prompt = ContextEngine.buildSummaryPrompt(previousSummary, batchText)
        val sb = StringBuilder()
        val res = runCatching {
            withTimeoutOrNull(90_000L) {
                ApiClient.streamChat(
                    ChatRequest(
                        provider = provider,
                        model = model,
                        apiKey = apiKey,
                        systemPrompt = ContextEngine.SUMMARY_SYSTEM_PROMPT,
                        history = listOf(ChatMessage(role = Role.USER, content = prompt)),
                        tools = emptyList(),
                    ),
                ) { call -> activeCall = call }.collect { ev ->
                    when (ev) {
                        is StreamEvent.Text -> sb.append(ev.delta)
                        is StreamEvent.Failure -> error(ev.message)
                        else -> Unit
                    }
                }
            }
        }
        activeCall = null
        if (res.isFailure) return@withContext null
        ContextEngine.cleanSummaryOutput(sb.toString()).ifBlank { null }
    }

    /** 当前会话的上下文诊断报告（只读，不触发摘要请求）。 */
    fun contextReport(): ContextReport? {
        val st = _state.value
        val session = st.session ?: return null
        val settings = st.settings
        val (provider, model) = findModel(st.providers, settings.currentProviderId, settings.currentModelId) ?: return null
        val (tools, systemPrompt) = sessionToolsAndPrompt(session, model, settings)
        val plan = ContextEngine.plan(
            messages = session.messages,
            summary = session.contextSummary,
            model = model,
            settings = settings,
            systemPrompt = systemPrompt,
            tools = tools,
            allowDrop = false,
        )
        val covered = ContextEngine.alignedCoveredCount(session.messages, session.contextSummary)
        val target = ContextEngine.summaryTargetCount(
            session.messages,
            covered,
            ContextEngine.keepRecentRounds(settings),
        )
        return ContextReport(
            stats = plan.stats,
            summary = session.contextSummary,
            compactedRounds = session.contextMeta.compactedRounds,
            lastInputTokens = session.contextMeta.lastInputTokens,
            summaryModelName = summaryTargetFor(provider, model, settings).let { t ->
                if (t.explicit && t.provider.id != provider.id) "${t.provider.name} · ${t.model.displayName}"
                else t.model.displayName
            },
            autoCompact = settings.contextAutoCompact,
            keepRounds = ContextEngine.keepRecentRounds(settings),
            canCompact = target > covered,
            compactableMessages = (target - covered).coerceAtLeast(0),
            needsSummary = plan.needsSummary,
        )
    }

    /** 手动压缩当前会话：保留最近 N 轮原文，把更早且尚未摘要的轮次压缩为纪要。 */
    fun compactContext() {
        val st = _state.value
        val session = st.session ?: return
        if (st.streamingSessionId == session.id) {
            toast("正在生成中，请稍候")
            return
        }
        if (st.contextCompacting) return
        val pair = findModel(st.providers, st.settings.currentProviderId, st.settings.currentModelId)
        if (pair == null) {
            toast("请先选择模型")
            return
        }
        val (provider, model) = pair
        val settings = st.settings
        val summaryTarget = summaryTargetFor(provider, model, settings)
        val key = apiKey(summaryTarget.provider.id)
        if (key.isBlank()) {
            toast("请先为摘要模型所在的「${summaryTarget.provider.name}」设置 API Key")
            return
        }
        val covered = ContextEngine.alignedCoveredCount(session.messages, session.contextSummary)
        val keep = ContextEngine.keepRecentRounds(settings)
        val target = ContextEngine.summaryTargetCount(session.messages, covered, keep)
        if (target <= covered) {
            toast("当前没有可压缩的更早对话（保留最近 $keep 轮原文）")
            return
        }
        _state.update { it.copy(contextCompacting = true) }
        viewModelScope.launch {
            val res = runCatching {
                compactSessionContext(session.id, summaryTarget.provider, summaryTarget.model, key, target)
            }
            _state.update { it.copy(contextCompacting = false) }
            res.fold(
                onSuccess = {
                    val savedTokens = ContextEngine.estimateHistoryTokens(
                        session.messages.subList(covered, target),
                    ) - (it?.tokens ?: 0)
                    toast("已压缩 ${target - covered} 条历史消息为摘要（约节省 $savedTokens tokens，原文仍保留）")
                },
                onFailure = { e ->
                    toast("压缩失败：${e.message ?: "摘要模型未返回内容"}")
                },
            )
        }
    }

    private suspend fun compactSessionContext(
        sessionId: String,
        summaryProvider: ProviderConfig,
        summaryModel: ModelConfig,
        apiKey: String,
        target: Int,
    ): ContextSummary {
        val cur = _state.value.session?.takeIf { it.id == sessionId }
            ?: withContext(Dispatchers.IO) { repo.loadSession(sessionId) }
            ?: throw IllegalStateException("会话不存在")
        val messages = cur.messages
        val covered = ContextEngine.alignedCoveredCount(messages, cur.contextSummary)
        if (target <= covered || target > messages.size) throw IllegalStateException("没有可压缩的历史")
        val batch = messages.subList(covered, target)
        val text = generateContextSummary(summaryProvider, summaryModel, apiKey, cur.contextSummary?.text, batch)
            ?: throw IllegalStateException("摘要模型未返回内容")
        val newSummary = ContextSummary(
            coveredUntilMessageId = messages[target - 1].id,
            coveredCount = target,
            text = text,
            tokens = ContextEngine.estimateTextTokens(text),
            model = summaryModel.id,
            updatedAt = System.currentTimeMillis(),
        )
        val latest = _state.value.session?.takeIf { it.id == sessionId } ?: cur
        val updated = latest.copy(
            contextSummary = newSummary,
            contextMeta = latest.contextMeta.copy(compactedRounds = latest.contextMeta.compactedRounds + 1),
            updatedAt = System.currentTimeMillis(),
        )
        _state.update { st -> if (st.session?.id == sessionId) st.copy(session = updated) else st }
        persistSessionNow(updated)
        return newSummary
    }

    /** 编辑或清空当前会话的上下文摘要（传 null/空白表示清空，之后重新发送完整历史）。 */
    fun updateContextSummary(newText: String?) {
        val st = _state.value
        val s = st.session ?: return
        if (st.streamingSessionId == s.id) {
            toast("正在生成中，请稍候")
            return
        }
        val trimmed = newText?.trim().orEmpty()
        val newSummary = if (trimmed.isEmpty()) {
            null
        } else {
            (s.contextSummary ?: ContextSummary()).copy(
                text = trimmed,
                tokens = ContextEngine.estimateTextTokens(trimmed),
                updatedAt = System.currentTimeMillis(),
            )
        }
        val updated = s.copy(
            contextSummary = newSummary,
            contextMeta = if (newSummary == null) {
                s.contextMeta.copy(compactedRounds = 0, droppedMessageIds = emptyList())
            } else {
                s.contextMeta
            },
            updatedAt = System.currentTimeMillis(),
        )
        _state.update { it.copy(session = updated) }
        persistSession(updated)
        refreshSessions()
        toast(if (newSummary == null) "已清空上下文摘要，将重新发送完整历史" else "上下文摘要已更新")
    }

    /** 会话搜索：在标题与消息文本中查找关键词。 */
    suspend fun searchSessions(query: String): List<SessionSearchHit> = withContext(Dispatchers.IO) {
        runCatching { repo.searchSessions(query) }.getOrDefault(emptyList())
    }

    // ---------------- 工具执行 ----------------

    private fun errorRun(callId: String, call: ToolCall, message: String): ToolRun = ToolRun(
        id = callId,
        name = call.name,
        arguments = call.arguments,
        status = "error",
        error = message,
        resultText = "工具执行失败：$message",
    )

    /** 在草稿中按上文/下文定位并插入素材引用行；上下文必须精确匹配。 */
    private fun insertAssetMarker(draft: String, aboveRaw: String, belowRaw: String, marker: String): Result<String> {
        val above = aboveRaw.trim()
        val below = belowRaw.trim()
        val pos: Int
        if (above.isNotEmpty()) {
            var found = -1
            var start = 0
            while (true) {
                val idx = draft.indexOf(above, start)
                if (idx < 0) break
                val end = idx + above.length
                if (below.isEmpty() || matchesAfter(draft, end, below)) {
                    found = end
                    break
                }
                start = idx + 1
            }
            if (found < 0) {
                val detail = if (below.isEmpty()) {
                    "在草稿中找不到上文：「${above.take(60)}」"
                } else {
                    "在草稿中找不到上文「${above.take(60)}」且其后紧接下文「${below.take(60)}」的位置"
                }
                return Result.failure(IllegalArgumentException("$detail；请先调用 read_draft 核对原文后重试"))
            }
            pos = found
        } else {
            val idx = draft.indexOf(below)
            if (idx < 0) {
                return Result.failure(IllegalArgumentException("在草稿中找不到下文：「${below.take(60)}」；请先调用 read_draft 核对原文后重试"))
            }
            pos = idx
        }
        val before = draft.substring(0, pos).trimEnd()
        val after = draft.substring(pos).trimStart()
        val sb = StringBuilder()
        if (before.isNotEmpty()) {
            sb.append(before)
            sb.append("\n\n")
        }
        sb.append(marker)
        if (after.isNotEmpty()) {
            sb.append("\n\n")
            sb.append(after)
        }
        return Result.success(sb.toString())
    }

    /** 判断 start 之后（跳过空白与已有素材引用行）是否紧接 below 文本。 */
    private fun matchesAfter(draft: String, start: Int, below: String): Boolean {
        var i = start
        while (true) {
            while (i < draft.length && draft[i].isWhitespace()) i++
            val m = AssetRefs.MARKER_RE.matchAt(draft, i)
            if (m != null) {
                i = m.range.last + 1
                continue
            }
            break
        }
        return draft.startsWith(below, i)
    }

    private fun currentUserText(): String =
        _state.value.session?.messages?.lastOrNull { it.role == Role.USER }?.content.orEmpty()

    private fun findAsset(assetId: String): ToolAsset? {
        if (assetId.isBlank()) return null
        val msgs = _state.value.session?.messages ?: return null
        for (m in msgs.asReversed()) {
            for (r in m.toolRuns.asReversed()) {
                val a = r.asset
                if (a != null && a.id == assetId) return a
            }
        }
        return null
    }

    private fun parseChartSpec(args: JsonObject): Result<ChartSpec> = runCatching {
        val labels = args.arr("labels")?.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
            ?: throw IllegalArgumentException("labels 不能为空")
        val seriesArr = args.arr("series") ?: throw IllegalArgumentException("series 不能为空")
        val series = seriesArr.mapIndexed { idx, el ->
            val o = el as? JsonObject ?: throw IllegalArgumentException("series[$idx] 必须是对象")
            val name = o.str("name").ifBlank { "系列${idx + 1}" }
            val values = o.arr("values")?.map { v ->
                (v as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
                    ?: throw IllegalArgumentException("series[$idx].values 包含非数字")
            } ?: throw IllegalArgumentException("series[$idx].values 不能为空")
            ChartSeries(name, values)
        }
        ChartSpec(
            type = args.str("chart_type"),
            title = args.str("title"),
            labels = labels,
            series = series,
            xLabel = args.str("x_label"),
            yLabel = args.str("y_label"),
            stacked = args.bool("stacked"),
        )
    }

    private fun parseFlowSpec(args: JsonObject): Result<FlowSpec> = runCatching {
        val nodesArr = args.arr("nodes") ?: throw IllegalArgumentException("nodes 不能为空")
        val nodes = nodesArr.mapIndexed { idx, el ->
            val o = el as? JsonObject ?: throw IllegalArgumentException("nodes[$idx] 必须是对象")
            val id = o.str("id").ifBlank { throw IllegalArgumentException("nodes[$idx].id 不能为空") }
            FlowNode(id = id, label = o.str("label").ifBlank { id }, shape = o.str("shape").ifBlank { "box" })
        }
        val edgesArr = args.arr("edges") ?: throw IllegalArgumentException("edges 不能为空")
        val edges = edgesArr.mapIndexed { idx, el ->
            val o = el as? JsonObject ?: throw IllegalArgumentException("edges[$idx] 必须是对象")
            val from = o.str("from").ifBlank { throw IllegalArgumentException("edges[$idx].from 不能为空") }
            val to = o.str("to").ifBlank { throw IllegalArgumentException("edges[$idx].to 不能为空") }
            FlowEdge(from = from, to = to, label = o.str("label"))
        }
        FlowSpec(
            title = args.str("title"),
            direction = args.str("direction").ifBlank { "TD" },
            nodes = nodes,
            edges = edges,
        )
    }

    /** 累加两次请求的 token 用量（draft 重试时保留前面尝试的消耗）。 */
    private fun addUsage(a: Usage?, b: Usage?): Usage? {
        if (a == null) return b
        if (b == null) return a
        return Usage(
            inputTokens = a.inputTokens + b.inputTokens,
            outputTokens = a.outputTokens + b.outputTokens,
            totalTokens = a.totalTokens + b.totalTokens,
            reasoningTokens = a.reasoningTokens + b.reasoningTokens,
            cachedTokens = a.cachedTokens + b.cachedTokens,
        )
    }

    /** draft 模式下模型未调用工具/reply 时追加的校验提示（仅进入本次请求历史，不落盘）。 */
    private fun buildDraftRetryNudge(viaSdk: Boolean, hasDraftText: Boolean): String {
        val how = if (viaSdk) "在 run_js 内先调用 aict.draft({content}) 写入完整答复，再调用 aict.reply() 发布"
        else "先调用 draft 工具写入完整答复（需要插图时再调用 add_assets），最后调用 reply 工具发布"
        return buildString {
            append("【系统自动校验：上一条回复未完成 draft 模式】\n")
            append(if (hasDraftText) {
                "你刚才直接输出了普通文字，但没有调用工具发布，用户看不到这段文字。请立即${how}；可以直接沿用上一条回复的文字，不要只回复说明。"
            } else {
                "你刚才没有调用工具发布任何可展示的答复。请立即${how}。"
            })
        }
    }

    // ---------------- 插件观察钩子：上下文 / 错误 ----------------

    /** onContextBuild：每次请求完成上下文预算规划后触发（只读观察：预算、分区 token、瘦身、裁剪、摘要状态）。 */
    private suspend fun dispatchContextBuildHook(
        sessionId: String,
        provider: ProviderConfig,
        model: ModelConfig,
        plan: ContextEngine.ContextPlan,
        messageCount: Int,
    ) {
        val st = plan.stats
        val ctx = buildJsonObject {
            put("sessionId", sessionId)
            put("providerId", provider.id)
            put("modelId", model.id)
            put("providerName", provider.name)
            put("messageCount", messageCount)
            put("totalRounds", st.totalRounds)
            put("sentRounds", st.sentRounds)
            put("summarizedMessages", st.summarizedMessages)
            put("droppedRounds", st.droppedRounds)
            put("droppedMessages", st.droppedMessages)
            put("contextWindow", st.contextWindow)
            put("reservedOutput", st.reservedOutput)
            put("safetyMargin", st.safetyMargin)
            put("inputBudget", st.inputBudget)
            put("softLimit", st.softLimit)
            put("hardLimit", st.hardLimit)
            put("systemTokens", st.systemTokens)
            put("toolsTokens", st.toolsTokens)
            put("summaryTokens", st.summaryTokens)
            put("historyTokens", st.historyTokens)
            put("totalTokens", st.totalTokens)
            put("slimmed", st.slimmed)
            put("degradedAttachments", st.degradedAttachments)
            put("removedImages", st.removedImages)
            put("truncatedToolRuns", st.truncatedToolRuns)
            put("needsSummary", plan.needsSummary)
            put("summaryFailed", st.summaryFailed)
            put("droppedMessageIds", buildJsonArray { plan.droppedMessageIds.forEach { add(JsonPrimitive(it)) } })
            put("blocked", st.blocked ?: "")
        }.toString()
        dispatchPluginEventAwait("onContextBuild", ctx)
    }

    /** onError：模型请求失败 / 工具失败 / 上下文拦截 / 协议或 draft 工作流出错时触发（只读观察，不阻断流程）。 */
    private suspend fun dispatchPluginError(
        sessionId: String,
        stage: String,
        message: String,
        provider: ProviderConfig? = null,
        model: ModelConfig? = null,
        toolName: String? = null,
    ) {
        val ctx = buildJsonObject {
            put("sessionId", sessionId)
            put("stage", stage)
            put("message", message)
            if (provider != null) {
                put("providerId", provider.id)
                put("providerName", provider.name)
            }
            if (model != null) put("modelId", model.id)
            if (toolName != null) put("toolName", toolName)
        }.toString()
        dispatchPluginEventAwait("onError", ctx)
    }

    private suspend fun executeTool(
        call: ToolCall,
        callId: String,
        model: ModelConfig,
        settings: AppSettings,
        state: ToolRoundState,
        requireDraftMode: Boolean = true,
        sessionId: String? = null,
        extraRuns: MutableList<ToolRun>? = null,
        onSubRun: ((ToolRun) -> Unit)? = null,
    ): ToolRun {
        val args = parseArgs(call.arguments)
        return try {
            when (call.name) {
                Tooling.WEBSEARCH -> {
                    val query = args.str("query").ifBlank { currentUserText().take(200) }
                    val sp = currentSearchProvider()
                    if (sp == null) return errorRun(callId, call, "未配置搜索服务，请在 提供商 → 搜索 中配置")
                    if (query.isBlank()) return errorRun(callId, call, "query 不能为空")
                    val started = System.currentTimeMillis()
                    val res = SearchClient.search(
                        provider = sp,
                        apiKey = searchKey(sp),
                        query = query,
                        oriQuestion = currentUserText().take(1000),
                    ) { c -> activeCall = c }
                    activeCall = null
                    val elapsed = System.currentTimeMillis() - started
                    res.fold(
                        onSuccess = { list ->
                            val data = WebSearchData(
                                providerId = sp.id,
                                providerName = sp.name,
                                query = query,
                                results = list,
                                durationMs = elapsed,
                            )
                            val ctx = SearchClient.buildContext(query, list, sp.name)
                            ToolRun(
                                id = callId,
                                name = call.name,
                                arguments = call.arguments,
                                status = "done",
                                search = data,
                                resultText = ctx.ifBlank { "没有搜索到相关结果。" },
                            )
                        },
                        onFailure = { e ->
                            if (e is CancellationException) throw e
                            ToolRun(
                                id = callId,
                                name = call.name,
                                arguments = call.arguments,
                                status = "error",
                                error = e.message ?: "搜索失败",
                                resultText = "搜索失败：${e.message ?: "未知错误"}",
                                search = WebSearchData(
                                    providerId = sp.id,
                                    providerName = sp.name,
                                    query = query,
                                    error = e.message ?: "搜索失败",
                                    durationMs = elapsed,
                                ),
                            )
                        },
                    )
                }

                Tooling.ASK_USER -> {
                    val question = args.str("question").ifBlank { args.str("message") }
                    if (question.isBlank()) return errorRun(callId, call, "question 不能为空")
                    val options = ArrayList<PluginDialogOption>()
                    val seen = HashSet<String>()
                    args.arr("options")?.forEachIndexed { idx, el ->
                        if (options.size >= 30) return@forEachIndexed
                        val opt = when (el) {
                            is JsonPrimitive -> el.contentOrNull?.trim().orEmpty()
                                .takeIf { it.isNotEmpty() }
                                ?.let { PluginDialogOption(id = it.take(100), label = it.take(200)) }
                            is JsonObject -> {
                                fun f(vararg keys: String): String {
                                    for (k in keys) {
                                        val v = (el[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                                        if (v.isNotEmpty()) return v
                                    }
                                    return ""
                                }
                                val id = f("id", "value", "key").ifBlank { "opt" + (idx + 1) }.take(100)
                                val label = f("label", "text", "title", "name").ifBlank { id }.take(200)
                                PluginDialogOption(id, label, f("description", "desc", "hint").take(300))
                            }
                            else -> null
                        } ?: return@forEachIndexed
                        if (seen.add(opt.id)) options.add(opt)
                    }
                    val allowCustom = args["allowCustom"] == null || args.bool("allowCustom")
                    if (options.isEmpty() && !allowCustom) {
                        return errorRun(callId, call, "options 为空时必须允许自定义文本（allowCustom 不能为 false）")
                    }
                    val timeoutSec = (args.int("timeoutSeconds") ?: 120).coerceIn(5, 300)
                    val spec = PluginDialogSpec(
                        pluginId = "",
                        pluginName = "",
                        type = PluginDialogType.ASK,
                        title = args.str("title").ifBlank { "AICT 需要你的回答" }.take(120),
                        message = question.take(4000),
                        confirmText = "提交回答",
                        cancelText = "取消",
                        options = options,
                        allowCustom = allowCustom,
                        placeholder = args.str("placeholder").ifBlank {
                            if (options.isNotEmpty()) "也可以直接输入自定义回答" else "请输入回答"
                        }.take(200),
                        timeoutMs = timeoutSec * 1000L,
                    )
                    val ans = try {
                        // 工具循环可能运行在主线程：务必切到 IO 线程再阻塞等待，避免卡住界面无法渲染对话框
                        withContext(Dispatchers.IO) { runBlocking { awaitPluginDialog(spec) } }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return errorRun(callId, call, e.message ?: "弹出提问对话框失败")
                    }
                    val custom = ans.customText.trim()
                    val rawSelected = if (custom.isNotEmpty()) emptySet() else ans.selected.toSet()
                    val selectedIds = options.filter { it.id in rawSelected }.map { it.id }
                    val labels = options.filter { it.id in rawSelected }.map { it.label }
                    val answerText = custom.ifEmpty { labels.firstOrNull().orEmpty() }
                    val answered = ans.confirmed && !ans.cancelled && !ans.timedOut && answerText.isNotEmpty()
                    val resultJson = buildJsonObject {
                        put("answered", answered)
                        put("cancelled", ans.cancelled || ans.timedOut)
                        put("timedOut", ans.timedOut)
                        put("answer", if (answered) answerText else "")
                        put("choice", if (answered) selectedIds.firstOrNull().orEmpty() else "")
                        put("selected", buildJsonArray { selectedIds.forEach { add(JsonPrimitive(it)) } })
                        put("custom", answered && custom.isNotEmpty())
                        put("question", question)
                        if (!answered) {
                            put(
                                "note",
                                if (ans.timedOut) "等待用户回答超时（${timeoutSec} 秒），用户未回答；不要编造答案，可说明情况或稍后重试。"
                                else "用户取消了回答，未提供答案；不要编造答案，可说明情况或换一种方式询问。",
                            )
                        }
                    }.toString()
                    ToolRun(
                        id = callId,
                        name = call.name,
                        arguments = call.arguments,
                        status = "done",
                        resultText = resultJson,
                    )
                }

                Tooling.DRAW_SVG -> {
                    val raw = args.str("svg")
                    if (raw.isBlank()) return errorRun(callId, call, "svg 参数不能为空")
                    val svg = SvgRenderer.sanitize(raw)
                    val parsed = SvgRenderer.parse(svg)
                    if (parsed.isFailure) return errorRun(callId, call, parsed.exceptionOrNull()?.message ?: "SVG 解析失败")
                    val rendered = SvgRenderer.render(svg, 1000)
                    if (rendered.isFailure) return errorRun(callId, call, rendered.exceptionOrNull()?.message ?: "SVG 渲染失败")
                    val title = args.str("title").ifBlank { "SVG 图" }
                    state.assetSeq += 1
                    val assetId = AssetRefs.formatId("svg", state.round, state.assetSeq)
                    val asset = ToolAsset(
                        id = assetId,
                        kind = "svg",
                        title = title,
                        svg = svg,
                        summary = args.str("description"),
                    )
                    ToolRun(
                        id = callId,
                        name = call.name,
                        arguments = call.arguments,
                        status = "done",
                        asset = asset,
                        resultText = "已生成并展示图片（asset_id=$assetId，标题：$title）。如需检查渲染效果，请调用 view-assets(asset_id='$assetId')；确认后可用 add_assets 将其插入草稿。",
                    )
                }

                Tooling.DRAW_CHART -> {
                    val spec = parseChartSpec(args).getOrElse { return errorRun(callId, call, it.message ?: "图表参数有误") }
                    val svg = Diagrams.buildChartSvg(spec).getOrElse { return errorRun(callId, call, it.message ?: "图表生成失败") }
                    val rendered = SvgRenderer.render(svg, 1000)
                    if (rendered.isFailure) return errorRun(callId, call, rendered.exceptionOrNull()?.message ?: "图表渲染失败")
                    state.assetSeq += 1
                    val assetId = AssetRefs.formatId("chart", state.round, state.assetSeq)
                    val asset = ToolAsset(
                        id = assetId,
                        kind = "chart",
                        title = spec.title.ifBlank { "数据图表" },
                        svg = svg,
                        summary = "${spec.type} · ${spec.labels.size} 个分类 · ${spec.series.size} 组数据",
                    )
                    ToolRun(
                        id = callId,
                        name = call.name,
                        arguments = call.arguments,
                        status = "done",
                        asset = asset,
                        resultText = "已生成并展示图表（asset_id=$assetId，类型：${spec.type}）。如需检查渲染效果，请调用 view-assets(asset_id='$assetId')；确认后可用 add_assets 将其插入草稿。",
                    )
                }

                Tooling.DRAW_FLOW -> {
                    val spec = parseFlowSpec(args).getOrElse { return errorRun(callId, call, it.message ?: "流程图参数有误") }
                    val svg = Diagrams.buildFlowSvg(spec).getOrElse { return errorRun(callId, call, it.message ?: "流程图生成失败") }
                    val rendered = SvgRenderer.render(svg, 1200)
                    if (rendered.isFailure) return errorRun(callId, call, rendered.exceptionOrNull()?.message ?: "流程图渲染失败")
                    state.assetSeq += 1
                    val assetId = AssetRefs.formatId("flow", state.round, state.assetSeq)
                    val asset = ToolAsset(
                        id = assetId,
                        kind = "flow",
                        title = spec.title.ifBlank { "流程图" },
                        svg = svg,
                        summary = "${spec.nodes.size} 个节点 · ${spec.edges.size} 条连线",
                    )
                    ToolRun(
                        id = callId,
                        name = call.name,
                        arguments = call.arguments,
                        status = "done",
                        asset = asset,
                        resultText = "已生成并展示流程图（asset_id=$assetId）。如需检查渲染效果，请调用 view-assets(asset_id='$assetId')；确认后可用 add_assets 将其插入草稿。",
                    )
                }

                Tooling.RECALL_CONTEXT -> {
                    val query = args.str("query")
                    if (query.isBlank()) return errorRun(callId, call, "query 不能为空，请提供要检索的关键词")
                    val limit = (args.int("limit") ?: 4).coerceIn(1, 10)
                    val sid = sessionId ?: _state.value.session?.id
                    val live = _state.value.session
                    val sess = if (live != null && (sid == null || live.id == sid)) live
                    else sid?.let { id -> withContext(Dispatchers.IO) { repo.loadSession(id) } }
                    if (sess == null) return errorRun(callId, call, "当前没有可检索的会话历史")
                    val text = ContextEngine.recall(sess.messages, query, limit)
                    ToolRun(
                        id = callId,
                        name = call.name,
                        arguments = call.arguments,
                        status = "done",
                        resultText = text,
                    )
                }

                Tooling.VIEW_ASSETS -> {
                    if (!model.vision) return errorRun(callId, call, "当前模型不支持视觉输入，无法查看图片")
                    val assetId = args.str("asset_id")
                    val asset = findAsset(assetId)
                        ?: return errorRun(callId, call, "找不到 asset_id='$assetId' 的图片，请使用绘图工具返回的 asset_id")
                    SvgRenderer.renderPngBase64(asset.svg, 1000).fold(
                        onSuccess = { (b64, w, h) ->
                            ToolRun(
                                id = callId,
                                name = call.name,
                                arguments = call.arguments,
                                status = "done",
                                asset = asset,
                                viewingAssetId = asset.id,
                                imagePng = b64,
                                resultText = "已渲染图片「${asset.title}」（asset_id=${asset.id}，${w}x${h}px），渲染结果已作为图片附在本工具结果后。请查看图片并判断是否需要调整（如需重画，可再次调用对应绘图工具；确认无误后可用 add_assets 插入草稿）。",
                            )
                        },
                        onFailure = { e -> errorRun(callId, call, "渲染失败：${e.message ?: "未知错误"}") },
                    )
                }

                Tooling.RUN_JS -> {
                    val code = args.rawStr("code")
                    if (code.isBlank()) return errorRun(callId, call, "code 不能为空，请提供要执行的 JavaScript 代码")
                    val sdkRuns: MutableList<ToolRun> = java.util.Collections.synchronizedList(ArrayList())
                    // 仅一般调用模式：run_js 只作计算器，不安装 aict SDK；其它模式按会话开关限制可用工具
                    val pluginToolNames = pluginManager.pluginToolSpecs().map { it.exposedName }.toSet()
                    val sdkAllowed = Tooling.sdkToolNames(
                        settings, model, searchAvailable = false, extraNames = pluginToolNames,
                        requireDraftMode = requireDraftMode,
                    )
                    val bridge = if (sdkAllowed.isEmpty()) {
                        null
                    } else {
                        // SDK 调用与直接工具调用共用 executeTool：参数、素材编号规则与结果文本完全一致
                        JsToolBridge { toolName, paramsJson ->
                            if (toolName !in sdkAllowed) {
                                return@JsToolBridge buildJsonObject {
                                    put("ok", false)
                                    put("error", "本会话未启用工具「$toolName」或当前调用方式不允许通过 SDK 调用")
                                }.toString()
                            }
                            val subId = "sdk_" + newId()
                            val subCall = ToolCall(id = subId, name = toolName, arguments = paramsJson)
                            val subRun = runBlocking {
                                executeTool(subCall, subId, model, settings, state, requireDraftMode = requireDraftMode, sessionId = sessionId)
                            }
                            sdkRuns.add(subRun)
                            onSubRun?.invoke(subRun)
                            if (subRun.status == "error") {
                                buildJsonObject {
                                    put("ok", false)
                                    put("error", subRun.error ?: subRun.resultText.ifBlank { "工具执行失败" })
                                }.toString()
                            } else {
                                buildJsonObject {
                                    put("ok", true)
                                    put("result", subRun.resultText)
                                }.toString()
                            }
                        }
                    }
                    val res = withContext(Dispatchers.IO) {
                        JsRunner.run(code, bridge = bridge, allowedToolNames = sdkAllowed)
                    }
                    extraRuns?.addAll(sdkRuns.toList())
                    res.fold(
                        onSuccess = { out ->
                            val created = sdkRuns.mapNotNull { it.asset }
                            val summary = if (created.isNotEmpty()) {
                                "\n（本次 run_js 内通过 SDK 生成了 ${created.size} 个素材：" +
                                    created.joinToString("、") { "${it.id}（${it.title.ifBlank { it.kind }}）" } + "）"
                            } else {
                                ""
                            }
                            ToolRun(
                                id = callId,
                                name = call.name,
                                arguments = call.arguments,
                                status = "done",
                                resultText = (if (out.isBlank()) {
                                    "JS 已执行，但没有输出（可用 print() / console.log() 输出结果，或把结果写成最后一个表达式）。"
                                } else {
                                    "JS 执行结果：\n$out"
                                }) + summary,
                            )
                        },
                        onFailure = { e -> errorRun(callId, call, e.message ?: "JS 执行失败") },
                    )
                }

                Tooling.DRAFT -> {
                    val content = args.rawStr("content").trim()
                    if (content.isBlank()) return errorRun(callId, call, "content 不能为空，请写入完整的草稿正文")
                    val overwritten = state.draft != null
                    state.draft = content
                    ToolRun(
                        id = callId,
                        name = call.name,
                        arguments = call.arguments,
                        status = "done",
                        resultText = (if (overwritten) "已覆盖原草稿" else "草稿已创建") +
                            "（${content.length} 字符）。可调用 add_assets 插入素材、edit_draft 修改、read_draft 核对，完成后调用 reply 发布。",
                    )
                }

                Tooling.READ_DRAFT -> {
                    val draft = state.draft
                    if (draft.isNullOrBlank()) return errorRun(callId, call, "草稿尚不存在，请先调用 draft 创建草稿")
                    ToolRun(
                        id = callId,
                        name = call.name,
                        arguments = call.arguments,
                        status = "done",
                        resultText = "当前草稿（${draft.length} 字符）：\n<<<DRAFT\n$draft\nDRAFT>>>",
                    )
                }

                Tooling.EDIT_DRAFT -> {
                    val draft = state.draft
                    if (draft.isNullOrBlank()) return errorRun(callId, call, "草稿不存在：edit_draft 仅在草稿已存在时可用，请先调用 draft 创建草稿")
                    val oldStr = args.rawStr("old_string")
                    val newStr = args.rawStr("new_string")
                    if (oldStr.isEmpty()) return errorRun(callId, call, "old_string 不能为空")
                    val replaceAll = args.bool("replace_all")
                    var count = 0
                    var from = 0
                    while (true) {
                        val idx = draft.indexOf(oldStr, from)
                        if (idx < 0) break
                        count++
                        from = idx + oldStr.length.coerceAtLeast(1)
                    }
                    when {
                        count == 0 -> return errorRun(callId, call, "未找到与 old_string 精确匹配的原文，请先调用 read_draft 核对当前草稿后重试")
                        count > 1 && !replaceAll -> return errorRun(callId, call, "old_string 在草稿中出现 $count 次，请提供更长上下文使其唯一，或设置 replace_all=true")
                    }
                    val updated = if (replaceAll) draft.replace(oldStr, newStr) else draft.replaceFirst(oldStr, newStr)
                    state.draft = updated
                    val replaced = if (replaceAll) count else 1
                    ToolRun(
                        id = callId,
                        name = call.name,
                        arguments = call.arguments,
                        status = "done",
                        resultText = "草稿已修改（替换 $replaced 处，当前 ${updated.length} 字符）。可调用 read_draft 核对，完成后调用 reply 发布。",
                    )
                }

                Tooling.ADD_ASSETS -> {
                    val draft = state.draft
                    if (draft.isNullOrBlank()) return errorRun(callId, call, "草稿尚不存在，请先调用 draft 创建草稿后再用 add_assets 插入素材")
                    val assetId = args.str("asset_id")
                    if (assetId.isBlank()) return errorRun(callId, call, "asset_id 不能为空，请使用绘图工具返回的素材编号（如 svg_001_01）")
                    val asset = findAsset(assetId)
                        ?: return errorRun(callId, call, "找不到素材编号 '$assetId'，请使用绘图工具返回的素材编号（如 svg_001_01）")
                    val marker = AssetRefs.marker(asset.title, asset.id)
                    if (draft.contains(marker)) {
                        return errorRun(callId, call, "素材 $assetId 已在草稿中；如需调整位置，请先用 edit_draft 删除原位置")
                    }
                    val above = args.str("above")
                    val below = args.str("below")
                    if (above.isEmpty() && below.isEmpty()) {
                        return errorRun(callId, call, "缺少位置上下文：请提供 above（上文）和/或 below（下文）至少一个")
                    }
                    val inserted = insertAssetMarker(draft, above, below, marker)
                    inserted.fold(
                        onSuccess = { updated ->
                            state.draft = updated
                            ToolRun(
                                id = callId,
                                name = call.name,
                                arguments = call.arguments,
                                status = "done",
                                resultText = "已将素材 $assetId 插入草稿" +
                                    (if (above.isNotEmpty()) "（上文：${above.take(40)}）" else "") +
                                    (if (below.isNotEmpty()) "（下文：${below.take(40)}）" else "") +
                                    "。可调用 read_draft 核对，完成后调用 reply 发布。",
                            )
                        },
                        onFailure = { e -> errorRun(callId, call, e.message ?: "插入素材失败") },
                    )
                }

                Tooling.REPLY -> {
                    val draft = state.draft
                    if (draft.isNullOrBlank()) return errorRun(callId, call, "草稿不存在或为空，请先调用 draft 写草稿，再调用 reply 发布")
                    state.reply = draft
                    ToolRun(
                        id = callId,
                        name = call.name,
                        arguments = call.arguments,
                        status = "done",
                        resultText = "已发布最终答复，本轮工具循环结束。",
                    )
                }

                else -> {
                    if (!pluginManager.isPluginTool(call.name)) return errorRun(callId, call, "未知工具：${call.name}")
                    val res = withContext(Dispatchers.IO) { pluginManager.executeTool(call.name, call.arguments) }
                    res.fold(
                        onSuccess = { out ->
                            ToolRun(
                                id = callId,
                                name = call.name,
                                arguments = call.arguments,
                                status = "done",
                                resultText = out.ifBlank { "插件工具执行完成（无输出）" },
                            )
                        },
                        onFailure = { e ->
                            errorRun(callId, call, "插件工具执行失败：${e.message ?: "未知错误"}")
                        },
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorRun(callId, call, e.message ?: "工具执行失败")
        }
    }

    fun stopGeneration() {
        stopRequested = true
        runCatching { activeCall?.cancel() }
        streamJob?.cancel()
    }

    private fun updateAssistant(sessionId: String, messageId: String, transform: (ChatMessage) -> ChatMessage) {
        _state.update { st ->
            val s = st.session
            if (s != null && s.id == sessionId) {
                st.copy(
                    session = s.copy(
                        messages = s.messages.map { if (it.id == messageId) transform(it) else it },
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            } else {
                st
            }
        }
    }

    private fun finalizeMessage(m: ChatMessage): ChatMessage {
        if (m.id.isEmpty()) return m
        var x = m
        if (stopRequested) x = x.copy(stopped = true)
        val s = x.search
        if (s != null && s.results.isEmpty() && s.error == null && x.stopped) {
            x = x.copy(search = s.copy(error = "已停止搜索"))
        }
        if (x.content.isBlank() && x.reasoning.isBlank() && x.toolCalls.isEmpty() && x.toolRuns.isEmpty() && x.error == null && !x.stopped) {
            x = x.copy(error = "模型没有返回内容")
        }
        return x
    }

    /** 把整轮工作过程耗时写入该轮最后一条助手消息：从本轮首条助手消息创建时算起，到最后一条消息定稿为止。 */
    private fun stampTurnDuration(
        messages: List<ChatMessage>,
        lastId: String,
        endAt: Long,
        excludedWaitMs: Long = 0L,
    ): List<ChatMessage> {
        val idx = messages.indexOfLast { it.id == lastId }
        if (idx < 0) return messages
        var start = idx
        while (start > 0 && messages[start - 1].role == Role.ASSISTANT) start--
        val elapsed = (endAt - messages[start].createdAt - excludedWaitMs.coerceAtLeast(0L)).coerceAtLeast(1L)
        return messages.mapIndexed { i, m -> if (i == idx) m.copy(turnDurationMs = elapsed) else m }
    }

    private suspend fun finishGeneration(
        sessionId: String,
        messageId: String,
        excludedWaitMs: Long = 0L,
        contextStats: ContextStats? = null,
        droppedIds: List<String> = emptyList(),
        requestInputTokens: Int = 0,
    ) {
        activeCall = null
        val now = System.currentTimeMillis()
        fun withContextMeta(s: ChatSession): ChatSession {
            val meta = s.contextMeta.copy(
                lastEstimateTokens = contextStats?.totalTokens ?: s.contextMeta.lastEstimateTokens,
                lastInputTokens = if (requestInputTokens > 0) requestInputTokens else s.contextMeta.lastInputTokens,
                droppedMessageIds = droppedIds,
            )
            return s.copy(contextMeta = meta)
        }
        val live = _state.value.session?.takeIf { it.id == sessionId }
        if (live != null) {
            val finalized = live.messages.map { if (it.id == messageId) finalizeMessage(it) else it }
            val msgs = stampTurnDuration(finalized, messageId, now, excludedWaitMs)
            val updated = withContextMeta(live.copy(messages = msgs, updatedAt = now))
            _state.update { s ->
                if (s.session?.id == sessionId) {
                    s.copy(
                        session = updated,
                        streamingSessionId = null,
                        streamingMessageId = null,
                        phase = StreamPhase.IDLE,
                    )
                } else {
                    s
                }
            }
            persistSessionNow(updated)
        } else {
            withContext(Dispatchers.IO) {
                saveMutex.withLock {
                    val disk = repo.loadSession(sessionId)
                    if (disk != null) {
                        val finalized = disk.messages.map { if (it.id == messageId) finalizeMessage(it) else it }
                        val msgs = stampTurnDuration(finalized, messageId, now, excludedWaitMs)
                        runCatching { repo.saveSession(withContextMeta(disk.copy(messages = msgs, updatedAt = now))) }
                    }
                }
            }
            _state.update { s ->
                if (s.streamingSessionId == sessionId) {
                    s.copy(streamingSessionId = null, streamingMessageId = null, phase = StreamPhase.IDLE)
                } else {
                    s
                }
            }
        }
        refreshSessions()
    }

    // ---------------- AI 生成会话标题 ----------------

    private fun sessionTranscript(session: ChatSession): String {
        val lines = session.messages
            .filter { it.role == Role.USER || (it.role == Role.ASSISTANT && it.content.isNotBlank()) }
            .takeLast(8)
            .map { m ->
                val who = if (m.role == Role.USER) "用户" else "助手"
                val body = m.content.replace(Regex("\\s+"), " ").trim().take(300)
                "$who：$body"
            }
            .filter { it.substringAfter("：").isNotBlank() }
        return if (lines.isEmpty()) {
            session.messages.lastOrNull { it.role == Role.USER }?.content.orEmpty().take(500)
        } else lines.joinToString("\n")
    }

    private fun cleanGeneratedTitle(raw: String): String {
        var t = raw.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        listOf("会话标题：", "会话标题:", "标题：", "标题:").forEach { prefix ->
            if (t.startsWith(prefix)) t = t.removePrefix(prefix).trim()
        }
        t = t.trim('"', '\'', '“', '”', '‘', '’', '《', '》', '【', '】', '`', '*', '「', '」').trim()
        t = t.replace(Regex("\\s+"), " ")
        return t.take(24)
    }

    private suspend fun requestTitle(
        provider: ProviderConfig,
        model: ModelConfig,
        key: String,
        transcript: String,
    ): Result<String> {
        if (transcript.isBlank()) return Result.failure(IllegalStateException("当前会话还没有可总结的消息"))
        // 插件 generateTitle 钩子可完全接管标题生成（不需要 API Key）
        pluginManager.generateTitleWithPlugins(transcript, null)?.let { return Result.success(it) }
        if (key.isBlank()) return Result.failure(IllegalStateException("请先配置模型 API Key"))
        return runCatching {
            val protocolAdapter = if (provider.pluginProtocolId.isNotBlank()) pluginManager.protocolAdapterFor(provider) else null
            val req = ChatRequest(
                provider = provider,
                model = model,
                apiKey = key,
                customProtocol = protocolAdapter,
                systemPrompt = "你是会话标题生成器。根据对话内容生成一个简洁的中文标题，概括主题，不超过 16 个汉字；只输出标题本身，不要引号、书名号、编号、标点或任何解释。",
                history = listOf(
                    ChatMessage(
                        role = Role.USER,
                        content = "请为以下对话生成一个会话标题：\n\n$transcript",
                    ),
                ),
            )
            val sb = StringBuilder()
            var failure: String? = null
            ApiClient.streamChat(req) { }.collect { ev ->
                when (ev) {
                    is StreamEvent.Text -> sb.append(ev.delta)
                    is StreamEvent.Failure -> failure = ev.message
                    else -> {}
                }
            }
            if (failure != null) throw IllegalStateException(failure)
            val cleaned = cleanGeneratedTitle(sb.toString())
            if (cleaned.isBlank()) throw IllegalStateException("模型没有返回标题")
            cleaned
        }
    }

    /** 在编辑会话标题对话框中手动触发：用当前模型基于会话内容生成标题 */
    suspend fun generateSessionTitle(sessionId: String): Result<String> {
        val session = _state.value.session?.takeIf { it.id == sessionId }
            ?: withContext(Dispatchers.IO) { runCatching { repo.loadSession(sessionId) }.getOrNull() }
            ?: return Result.failure(IllegalStateException("会话不存在"))
        val transcript = sessionTranscript(session)
        pluginManager.generateTitleWithPlugins(transcript, sessionId)?.let { return Result.success(it) }
        val st = _state.value
        val pair = findModel(st.providers, st.settings.currentProviderId, st.settings.currentModelId)
            ?: return Result.failure(IllegalStateException("请先选择模型"))
        val key = apiKey(pair.first.id)
        if (key.isBlank()) return Result.failure(IllegalStateException("请先为「${pair.first.name}」设置 API Key"))
        return requestTitle(pair.first, pair.second, key, transcript)
    }

    private suspend fun applyTitleIfCurrent(sessionId: String, expectedOld: String, newTitle: String) {
        val cur = _state.value.session
        if (cur != null && cur.id == sessionId) {
            if (cur.title != expectedOld) return
            val updated = cur.copy(title = newTitle, updatedAt = System.currentTimeMillis())
            _state.update { if (it.session?.id == sessionId) it.copy(session = updated) else it }
            persistSessionNow(updated)
            refreshSessions()
        } else {
            withContext(Dispatchers.IO) {
                saveMutex.withLock {
                    val s = repo.loadSession(sessionId) ?: return@withLock
                    if (s.title != expectedOld) return@withLock
                    runCatching { repo.saveSession(s.copy(title = newTitle, updatedAt = System.currentTimeMillis())) }
                }
            }
            refreshSessions()
        }
    }

    // ---------------- 导出 / 导入 ----------------

    suspend fun exportJson(sessionId: String?): String = withContext(Dispatchers.IO) {
        val sessions = if (sessionId == null) {
            repo.listSessions()
        } else {
            val live = _state.value.session?.takeIf { it.id == sessionId }
            listOfNotNull(live ?: runCatching { repo.loadSession(sessionId) }.getOrNull())
        }
        repo.exportSessions(sessions)
    }

    /** 导出选中的多个会话为一个 JSON 包。 */
    suspend fun exportSelectedJson(ids: Set<String>): String = withContext(Dispatchers.IO) {
        val sessions = ids.mapNotNull { id -> runCatching { repo.loadSession(id) }.getOrNull() }
        repo.exportSessions(sessions)
    }

    suspend fun importJson(text: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val imported = repo.importSessions(text)
            refreshSessions()
            imported.size
        }
    }

    fun clearAllSessions() {
        if (streamJob?.isActive == true) stopGeneration()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { repo.deleteAllSessions() } }
            _state.update { it.copy(sessions = emptyList(), session = null, route = Route.Tabs(Tab.CHATS)) }
            toast("已清除所有会话")
        }
    }
}
