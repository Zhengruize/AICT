package com.aichat.terminal.tools.plugin

/** 插件弹出的对话框类型。 */
enum class PluginDialogType(val key: String) {
    INFO("info"),
    CONFIRM("confirm"),
    INPUT("input"),
    SELECT("select"),
    MULTI_SELECT("multiSelect"),
    ASK("ask");

    companion object {
        fun parse(raw: String?): PluginDialogType? = when (raw?.trim()?.lowercase()) {
            "info", "alert", "message", "notice" -> INFO
            "confirm", "yesno", "yes_no" -> CONFIRM
            "input", "text", "prompt" -> INPUT
            "select", "single", "singleSelect", "radio", "choose" -> SELECT
            "multiselect", "multi", "multi_select", "checkbox" -> MULTI_SELECT
            "ask", "question", "askuser", "ask_user" -> ASK
            else -> null
        }
    }
}

data class PluginDialogOption(
    val id: String,
    val label: String,
    val description: String = "",
)

/** 一次插件对话框请求（由宿主渲染原生 Material 3 对话框）。 */
data class PluginDialogSpec(
    val pluginId: String,
    val pluginName: String,
    val type: PluginDialogType,
    val title: String,
    val message: String = "",
    val confirmText: String = "",
    val cancelText: String = "",
    val options: List<PluginDialogOption> = emptyList(),
    val defaultValue: String = "",
    val placeholder: String = "",
    val allowCustom: Boolean = false,
    val customLabel: String = "其他（自定义回答）",
    val multiline: Boolean = false,
    val danger: Boolean = false,
    val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    companion object {
        const val DEFAULT_TIMEOUT_MS = 120_000L
        const val MIN_TIMEOUT_MS = 5_000L
        const val MAX_TIMEOUT_MS = 300_000L
    }
}

/** 用户在对话框上的回答。 */
data class PluginDialogAnswer(
    val confirmed: Boolean = false,
    val cancelled: Boolean = false,
    val timedOut: Boolean = false,
    val selected: List<String> = emptyList(),
    val customText: String = "",
    val input: String = "",
)

/** 正在等待用户响应的对话框（挂在 AppUiState，由根节点全局渲染）。 */
data class PluginDialogRequest(
    val id: String,
    val spec: PluginDialogSpec,
)
