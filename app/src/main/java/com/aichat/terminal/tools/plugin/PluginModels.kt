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
data class InstalledPluginState(
    val id: String,
    val enabled: Boolean = true,
    val config: Map<String, String> = emptyMap(),
    val installedAt: Long = 0L,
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
    val tools: List<PluginToolInfo> = emptyList(),
    val providers: List<ProviderConfig> = emptyList(),
    val hooks: List<PluginHookInfo> = emptyList(),
    val error: String? = null,
    val logs: List<String> = emptyList(),
) {
    val id: String get() = manifest.id
}

/** 待确认安装的插件包（UI 显示权限确认对话框期间暂存）。 */
class PendingPluginInstall(val manifest: PluginManifest, val zipBytes: ByteArray)

/** 插件声明的权限 -> 给用户看的说明。 */
fun pluginPermissionLabel(raw: String): String {
    val key = raw.substringBefore(':').trim().lowercase()
    val arg = raw.substringAfter(':', "").trim()
    val suffix = if (arg.isNotEmpty()) "（$arg）" else ""
    return when (key) {
        "network" -> "发起网络请求$suffix"
        "storage" -> "读写本插件的私有存储$suffix"
        "ui" -> "提供配置界面 / HTML 面板$suffix"
        "tools" -> "注册工具供模型调用$suffix"
        "providers" -> "注册模型提供商预设$suffix"
        "hooks", "workflow" -> "在请求前 / 工具后注入工作流钩子$suffix"
        "dex" -> "以原生 DEX 代码在应用进程内运行（高风险）$suffix"
        else -> raw
    }
}
