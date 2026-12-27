package com.aichat.terminal.tools.plugin

import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 插件 zip 根目录的 plugin.json 清单。 */
@Serializable
data class PluginManifest(
    @SerialName("schemaVersion") val schemaVersion: Int = 1,
    val id: String = "",
    val name: String = "",
    val version: String = "",
    val author: String = "",
    val description: String = "",
    /** js（默认，Rhino 沙箱）或 dex（classes.dex + onRegister 入口类） */
    val runtime: String = "js",
    /** JS：main.js 相对路径；DEX：实现 AictDexPlugin 的完整类名 */
    val entry: String = "main.js",
    /** 插件声明的权限，安装前展示给用户确认；network 权限受 networkDomains 约束 */
    val permissions: List<String> = emptyList(),
    /** 允许访问的网络域名白名单：精确域名或 *.example.com；"*" 表示任意域名 */
    val networkDomains: List<String> = emptyList(),
    /** 声明式配置表单：应用原生渲染，保存后通过 ctx.config 暴露给插件 */
    val settings: List<PluginSettingField> = emptyList(),
    /** 插件自带 HTML 面板（相对 zip 根目录的本地 HTML 文件） */
    val panels: List<PluginPanelDecl> = emptyList(),
    /** 最低宿主版本（如 5.1.0）；宿主版本低于它时拒绝安装 */
    val minHostVersion: String = "",
    /** 依赖的其他插件：`插件id` 或 `插件id>=1.2.0`；安装与加载时校验 */
    val dependencies: List<String> = emptyList(),
    /** 插件间通信：本插件导出的具名通道白名单（AICT.expose 的通道必须在此列出） */
    val provides: List<String> = emptyList(),
    /** 插件间通信：本插件允许订阅的自定义事件与允许调用的目标通道 */
    val consumes: PluginIpcConsumes = PluginIpcConsumes(),
)

/** 插件间通信的订阅/调用白名单（为空表示不允许；星号表示不限；调用支持「目标插件id + 斜杠 + 星号」）。 */
@Serializable
data class PluginIpcConsumes(
    val events: List<String> = emptyList(),
    val calls: List<String> = emptyList(),
)

@Serializable
data class PluginSettingField(
    val key: String = "",
    val label: String = "",
    /** text / textarea / password / switch / number / select */
    val type: String = "text",
    val description: String = "",
    val placeholder: String = "",
    val default: String = "",
    val options: List<String> = emptyList(),
)

@Serializable
data class PluginPanelDecl(
    val id: String = "",
    val title: String = "",
    val entry: String = "",
)

@Serializable
data class PluginGrants(
    /** 权限 key -> 是否授予；未出现的 key 采用清单默认值（manifest permissions / "*" / 旧规则） */
    val permissions: Map<String, Boolean> = emptyMap(),
    val disabledTools: List<String> = emptyList(),
    val disabledHooks: List<String> = emptyList(),
    val disabledPanels: List<String> = emptyList(),
    val disabledProviders: List<String> = emptyList(),
    val disabledProtocols: List<String> = emptyList(),
    val disabledActions: List<String> = emptyList(),
    val disabledThemes: List<String> = emptyList(),
    val disabledCategories: List<String> = emptyList(),
    /** 插件间通信：被关闭的订阅事件名（ipcEvent） */
    val disabledIpcEvents: List<String> = emptyList(),
    /** 插件间通信：被关闭的导出通道名（ipcChannel） */
    val disabledIpcChannels: List<String> = emptyList(),
)

@Serializable
data class InstalledPluginState(
    val id: String,
    val enabled: Boolean = true,
    val config: Map<String, String> = emptyMap(),
    val installedAt: Long = 0L,
    val grants: PluginGrants = PluginGrants(),
)

@Serializable
data class PluginIndex(val plugins: List<InstalledPluginState> = emptyList())

@Serializable
data class PluginProviderModelPreset(
    val id: String = "",
    val name: String = "",
    val vision: Boolean = false,
    val pdf: Boolean = false,
    val audio: Boolean = false,
    val video: Boolean = false,
    val reasoning: Boolean = false,
    val contextWindow: Int? = null,
    val maxOutput: Int? = null,
    val params: String = "{}",
) {
    fun toModelConfig(): ModelConfig = ModelConfig(
        id = id,
        name = name.ifBlank { id },
        vision = vision,
        pdf = pdf,
        audio = audio,
        video = video,
        reasoning = reasoning,
        contextWindow = contextWindow,
        maxOutput = maxOutput,
        params = params.ifBlank { "{}" },
    )
}

@Serializable
data class PluginProviderPreset(
    val id: String = "",
    val name: String = "",
    /** openai-chat / openai-responses / anthropic */
    val protocol: String = "openai-chat",
    val baseUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val models: List<PluginProviderModelPreset> = emptyList(),
)

@Serializable
data class PluginProtocolPreset(
    val id: String = "",
    val name: String = "",
    val description: String = "",
)

@Serializable
data class PluginActionPreset(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    /** chat：聊天输入栏动作按钮；settings：插件详情 / 设置动作；默认 settings */
    val placement: String = "settings",
)

/** 「提供商」页里插件自定义分类下的一个条目（点击后回调插件 onEntry）。 */
@Serializable
data class PluginCategoryEntry(
    val id: String = "",
    val title: String = "",
    val subtitle: String = "",
    val description: String = "",
    val badge: String = "",
)

/**
 * 插件在「提供商」页顶部切换条里注册的自定义分类：
 * - entries：插件定义的条目列表，点击某项时调用插件 onEntry(entryId, ctx)；
 * - panel：非空时直接把该插件的 HTML 面板嵌入分类页（与 manifest.panels 对应），适合完全自定义的界面。
 */
@Serializable
data class PluginCategoryPreset(
    val id: String = "",
    val title: String = "",
    val subtitle: String = "",
    val description: String = "",
    val panel: String = "",
    val entries: List<PluginCategoryEntry> = emptyList(),
)

@Serializable
data class PluginThemePreset(
    val id: String = "",
    val name: String = "",
    /** #RRGGBB，用于设置 customColor 主色 */
    val primary: String = "",
    val secondary: String = "",
    val background: String = "",
)

/** 运行时发现的一个工具（元数据 + 可调用入口）。 */
data class PluginToolInfo(
    val id: String,
    /** 暴露给模型/run_js 的全局唯一工具名：plugin_<插件>_<工具> */
    val exposedName: String,
    val title: String,
    val description: String,
    val parametersJson: String,
)

data class PluginHookInfo(
    val name: String,
    val description: String,
)

/** 插件管理界面使用的插件信息快照。 */
data class PluginInfo(
    val manifest: PluginManifest,
    val enabled: Boolean,
    val config: Map<String, String>,
    val installedAt: Long,
    val dirPath: String,
    val grants: PluginGrants = PluginGrants(),
    val tools: List<PluginToolInfo> = emptyList(),
    val providers: List<ProviderConfig> = emptyList(),
    val hooks: List<PluginHookInfo> = emptyList(),
    val protocols: List<PluginProtocolPreset> = emptyList(),
    val actions: List<PluginActionPreset> = emptyList(),
    val themes: List<PluginThemePreset> = emptyList(),
    val categories: List<PluginCategoryPreset> = emptyList(),
    /** 插件间通信：describe 阶段登记且通过 provides 校验的导出通道名 */
    val ipcChannels: List<String> = emptyList(),
    /** 插件间通信：describe 阶段登记的自定义事件订阅名（不含宿主保留 on* 事件） */
    val ipcEvents: List<String> = emptyList(),
    val error: String? = null,
    val logs: List<String> = emptyList(),
) {
    val id: String get() = manifest.id
}

/** 权限矩阵中的全部权限 key（顺序即界面顺序）。 */
val PLUGIN_PERMISSION_KEYS: List<String> = listOf(
    "network", "filesystem", "java", "tools", "providers", "hooks",
    "sessions", "settings", "search", "ui", "storage", "core", "plugins", "ipc", "dex",
)

fun pluginPermissionTitle(key: String): String = when (key) {
    "network" -> "网络"
    "filesystem" -> "文件系统"
    "java" -> "Java 互操作"
    "tools" -> "工具"
    "providers" -> "提供商与协议"
    "hooks" -> "工作流钩子"
    "sessions" -> "会话读写"
    "settings" -> "设置读写"
    "search" -> "搜索服务管理"
    "ui" -> "界面扩展"
    "storage" -> "插件私有存储"
    "core" -> "核心功能覆盖"
    "plugins" -> "插件管理"
    "ipc" -> "插件间通信"
    "dex" -> "DEX 原生代码"
    else -> key
}

fun pluginPermissionDesc(key: String): String = when (key) {
    "network" -> "通过 ctx.http 访问网络（manifest 未写 networkDomains 或写 * 时无任何域名限制）"
    "filesystem" -> "通过 ctx.files 读写文件（相对路径在插件私有目录，绝对路径可访问应用有权访问的任意文件）"
    "java" -> "允许 JS 直接访问 Java/Android 类与宿主对象（Rhino Java 互操作，等同任意代码执行）"
    "tools" -> "注册工具并允许模型 / run_js 调用插件工具；也允许使用 tools.call 能力"
    "providers" -> "注册提供商预设、执行自定义协议、读写提供商与 API Key"
    "hooks" -> "执行 beforeRequest / beforeTool / afterTool / generateTitle 与 onContextBuild / onError / 会话事件等钩子"
    "sessions" -> "列出、读取、创建、修改、删除会话与消息"
    "settings" -> "读取与修改应用设置（主题、默认模型、提示词等）"
    "search" -> "读写搜索服务配置与 Key、调用搜索"
    "ui" -> "HTML 面板、对话框与阻塞式提问（ui.dialog / ui.ask）、聊天/设置动作按钮、主题扩展、提供商页自定义分类"
    "storage" -> "读写插件私有键值存储（ctx.storage）"
    "core" -> "覆盖核心行为（标题生成、Markdown 文本钩子等）"
    "plugins" -> "列出已安装插件、暂存并通过安装确认对话框导入新的插件 zip（安装仍需用户点确认）"
    "ipc" -> "通过 ctx.emit 广播事件、AICT.on 订阅其它插件事件、AICT.expose 导出通道、ctx.callPlugin 调用其它插件的具名通道"
    "dex" -> "加载并运行 DEX 原生代码（关闭后 DEX 插件停用）"
    else -> key
}

/** 待确认安装的插件包（UI 显示权限确认对话框期间暂存）；自动计算 zip 的 SHA-256 指纹供确认时展示。 */
class PendingPluginInstall(
    val manifest: PluginManifest,
    val zipBytes: ByteArray,
    val sha256: String = sha256Hex(zipBytes),
)

/** 字节数组的 SHA-256 十六进制指纹（用于插件包来源核对；暂不校验签名）。 */
fun sha256Hex(bytes: ByteArray): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

/** 解析后的插件依赖：id 与可选最低版本（`id>=x.y.z` 或 `id@x.y.z`）。 */
data class PluginDependency(val id: String, val minVersion: String = "")

fun parsePluginDependency(raw: String): PluginDependency? {
    val s = raw.trim()
    if (s.isEmpty()) return null
    val m = Regex("^([A-Za-z0-9][A-Za-z0-9._-]{1,63})(?:\\s*(?:>=|@)\\s*([0-9]+(?:\\.[0-9]+){0,2}))?$").matchEntire(s) ?: return null
    return PluginDependency(m.groupValues[1], m.groupValues[2])
}

/** 比较点分版本号（忽略前缀 v 与非数字后缀）；返回 <0 / 0 / >0。 */
fun compareVersions(a: String, b: String): Int {
    fun numeric(raw: String): List<Int> = raw.trim().removePrefix("v").removePrefix("V")
        .split('.', '-', '+')
        .take(3)
        .map { part -> Regex("^[0-9]+").find(part)?.value?.toIntOrNull() ?: 0 }
    val x = numeric(a)
    val y = numeric(b)
    for (i in 0..2) {
        val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
        if (d != 0) return d
    }
    return 0
}

/** 插件声明的权限 -> 给用户看的说明。 */
fun pluginPermissionLabel(raw: String): String {
    val key = raw.substringBefore(':').trim().lowercase()
    val arg = raw.substringAfter(':', "").trim()
    val suffix = if (arg.isNotEmpty()) "（$arg）" else ""
    return when (key) {
        "network" -> "发起网络请求$suffix"
        "storage" -> "读写本插件的私有存储$suffix"
        "ui" -> "提供配置界面 / HTML 面板 / 自定义分类$suffix"
        "tools" -> "注册工具供模型调用$suffix"
        "providers" -> "注册模型提供商预设$suffix"
        "hooks", "workflow" -> "在请求前 / 工具后注入工作流钩子$suffix"
        "sessions" -> "读写会话与消息$suffix"
        "settings" -> "读取与修改应用设置$suffix"
        "search" -> "管理搜索服务$suffix"
        "core" -> "覆盖核心行为$suffix"
        "plugins" -> "管理插件：列出已安装插件并请求安装新插件（会弹出确认框）$suffix"
        "ipc" -> "与其它插件通信：广播/订阅事件、导出通道与点对点调用$suffix"
        "filesystem", "files" -> "读写文件$suffix"
        "java" -> "直接访问 Java / Android 类与宿主对象（极高风险）$suffix"
        "*" -> "请求全部权限（网络、文件、Java、界面、会话、设置、核心扩展等）$suffix"
        "dex" -> "以原生 DEX 代码在应用进程内运行（高风险）$suffix"
        else -> raw
    }
}

/** 清单是否声明了通配权限 "*"（默认授予全部权限）。 */
fun PluginManifest.requestsAllPermissions(): Boolean =
    permissions.any { it.trim() == "*" || it.trim().lowercase() == "*" }

/** 某权限在未显式覆盖（权限矩阵）时的默认授予值。 */
fun PluginManifest.defaultPermissionGranted(key: String): Boolean {
    val k = key.trim().lowercase()
    if (requestsAllPermissions()) return true
    val declared = permissions.map { it.trim().lowercase() }.toSet()
    return when (k) {
        "storage" -> true
        "network" -> "network" in declared || "http" in declared || networkDomains.isNotEmpty()
        "filesystem" -> "filesystem" in declared || "files" in declared
        "java" -> "java" in declared
        "tools" -> "tools" in declared || "tool" in declared
        "providers" -> "providers" in declared || "provider" in declared
        "hooks" -> "hooks" in declared || "workflow" in declared
        "sessions" -> "sessions" in declared || "session" in declared
        "settings" -> "settings" in declared
        "search" -> "search" in declared
        "ui" -> "ui" in declared || panels.isNotEmpty()
        "core" -> "core" in declared
        "plugins" -> "plugins" in declared
        "ipc" -> "ipc" in declared
        "dex" -> runtime.trim().lowercase() == "dex"
        else -> k in declared
    }
}

/** 结合权限矩阵覆盖后的最终授权结果：显式开关优先于清单默认值。 */
fun PluginInfo.permissionGranted(key: String): Boolean {
    if (!enabled) return false
    return grants.permissions[key] ?: manifest.defaultPermissionGranted(key)
}

/** 权限矩阵中某个功能项（工具/钩子/面板/提供商/协议/动作/主题）是否启用。 */
fun PluginInfo.featureEnabled(kind: String, id: String): Boolean {
    val disabled = when (kind) {
        "tool" -> grants.disabledTools
        "hook" -> grants.disabledHooks
        "panel" -> grants.disabledPanels
        "provider" -> grants.disabledProviders
        "protocol" -> grants.disabledProtocols
        "action" -> grants.disabledActions
        "theme" -> grants.disabledThemes
        "category" -> grants.disabledCategories
        "ipcEvent" -> grants.disabledIpcEvents
        "ipcChannel" -> grants.disabledIpcChannels
        else -> emptyList()
    }
    return id !in disabled
}

/** 聊天输入栏动作引用（界面直接由 state.plugins 派生）。 */
data class PluginActionRef(
    val pluginId: String,
    val pluginName: String,
    val action: PluginActionPreset,
)

