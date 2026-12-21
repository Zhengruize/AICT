package com.aichat.terminal.tools.plugin

/** 自定义协议适配器：由插件注册的协议在宿主发包 / 收流式事件时回调。 */
interface PluginProtocolAdapter {
    /** 返回 JSON：{"url","method","headers":{},"body":"...","stream":true|false} */
    fun buildRequest(ctxJson: String): Result<String>

    /** 处理一条 SSE data（或整段非流式响应由 onResponse 处理）；返回 {"events":[...]} 的 JSON 字符串。 */
    fun onEvent(stateJson: String, eventData: String): Result<String>

    /** 处理非流式完整响应体；返回 {"events":[...], "state":...} 的 JSON 字符串。 */
    fun onResponse(stateJson: String, body: String): Result<String>

    fun currentState(): String
    fun close() {}
}

data class BeforeRequestHookResult(
    val systemPromptAppend: String = "",
    val systemPromptOverride: String? = null,
    val paramsOverrideJson: String? = null,
)

data class BeforeToolHookResult(
    val argumentsJson: String? = null,
    val skip: Boolean = false,
    val result: String? = null,
)

/** AppViewModel 向插件管理器提供的应用级宿主能力（返回 {"ok":true,"result":...} JSON 信封）。 */
interface PluginAppHost {
    fun handlePluginHost(method: String, argsJson: String): String
    /** 全开放 Java 互操作模式下额外注入的 Java 对象。 */
    fun javaObjects(): Map<String, Any> = emptyMap()
}
