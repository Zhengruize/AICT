package com.aichat.terminal.net

import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.ToolCall
import com.aichat.terminal.data.ToolRun
import com.aichat.terminal.data.Usage
import com.aichat.terminal.data.attachmentLabel
import com.aichat.terminal.tools.ToolSpec
import com.aichat.terminal.tools.plugin.PluginProtocolAdapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

sealed interface StreamEvent {
    data class Text(val delta: String) : StreamEvent
    data class Reasoning(val delta: String) : StreamEvent
    data class UsageUpdate(val usage: Usage) : StreamEvent
    data class Done(val finishReason: String? = null) : StreamEvent
    data class ToolCalls(val calls: List<ToolCall>) : StreamEvent
    data class Failure(val message: String, val httpCode: Int? = null) : StreamEvent
}

data class ChatRequest(
    val provider: ProviderConfig,
    val model: ModelConfig,
    val apiKey: String,
    val systemPrompt: String,
    /** 完整历史，包含最后一条待回复的 user 消息；不包含正在生成的 assistant 占位 */
    val history: List<ChatMessage>,
    /** 可用工具（空表示不启用工具调用） */
    val tools: List<ToolSpec> = emptyList(),
    /** 插件自定义协议适配器（非空时由插件负责构建请求与解析响应，忽略 protocol/baseUrl 的默认逻辑） */
    val customProtocol: PluginProtocolAdapter? = null,
)

internal class MutableToolCall {
    var id: String = ""
    val name = StringBuilder()
    val arguments = StringBuilder()

    fun build(): ToolCall = ToolCall(
        id = id.ifBlank { "call_" + java.util.UUID.randomUUID().toString().take(10) },
        name = name.toString(),
        arguments = arguments.toString(),
    )
}

object ApiClient {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // ---------------- URL / 认证 ----------------

    fun normalizeBase(url: String): String {
        var u = url.trim().trimEnd('/')
        for (suffix in listOf("/chat/completions", "/responses", "/messages", "/models")) {
            if (u.endsWith(suffix)) {
                u = u.removeSuffix(suffix)
                break
            }
        }
        return u.trimEnd('/')
    }

    private fun authHeaders(provider: ProviderConfig, apiKey: String): Headers {
        val b = Headers.Builder()
        when (provider.protocol) {
            ApiProtocol.ANTHROPIC -> {
                b.set("x-api-key", apiKey)
                b.set("anthropic-version", "2023-06-01")
            }
            else -> b.set("Authorization", "Bearer $apiKey")
        }
        b.set("Accept", "text/event-stream, application/json")
        provider.headers.forEach { (k, v) ->
            if (k.isNotBlank()) b.set(k.trim(), v)
        }
        return b.build()
    }

    // ---------------- 错误信息 ----------------

    fun extractErrorMessage(body: String): String? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null
        val parsed: String? = runCatching {
            when (val el = json.parseToJsonElement(trimmed)) {
                is JsonObject -> {
                    when (val e = el["error"]) {
                        is JsonObject -> (e["message"] as? JsonPrimitive)?.contentOrNull
                            ?: (e["msg"] as? JsonPrimitive)?.contentOrNull
                            ?: (e["type"] as? JsonPrimitive)?.contentOrNull
                        is JsonPrimitive -> e.contentOrNull
                        else -> (el["message"] as? JsonPrimitive)?.contentOrNull
                            ?: (el["detail"] as? JsonPrimitive)?.contentOrNull
                            ?: (el["msg"] as? JsonPrimitive)?.contentOrNull
                    }
                }
                else -> null
            }
        }.getOrNull()
        if (!parsed.isNullOrBlank()) return parsed
        return trimmed.take(400)
    }

    fun formatHttpError(code: Int, body: String): String {
        val detail = extractErrorMessage(body)
        return if (detail.isNullOrBlank()) "HTTP $code" else "HTTP $code · $detail"
    }

    // ---------------- 拉取模型列表 ----------------

    suspend fun fetchModels(provider: ProviderConfig, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = normalizeBase(provider.baseUrl)
                require(base.isNotBlank()) { "Base URL 不能为空" }
                if (apiKey.isBlank()) throw IllegalStateException("API Key 未设置")
                val req = Request.Builder()
                    .url("$base/models")
                    .headers(authHeaders(provider, apiKey))
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    val text = resp.body.string()
                    if (!resp.isSuccessful) throw IllegalStateException(formatHttpError(resp.code, text))
                    val obj = json.parseToJsonElement(text).jsonObject
                    val arr = (obj["data"] as? JsonArray) ?: (obj["models"] as? JsonArray) ?: JsonArray(emptyList())
                    arr.mapNotNull { el ->
                        val o = el as? JsonObject ?: return@mapNotNull null
                        (o["id"] as? JsonPrimitive)?.contentOrNull ?: (o["name"] as? JsonPrimitive)?.contentOrNull
                    }.map { it.removePrefix("models/") }.distinct().sorted()
                }
            }
        }

    // ---------------- 请求体构建 ----------------

    internal fun parseParams(params: String): JsonObject = runCatching {
        val el = json.parseToJsonElement(params.ifBlank { "{}" })
        if (el is JsonObject) el else JsonObject(emptyMap())
    }.getOrDefault(JsonObject(emptyMap()))

    internal fun mergeParams(body: JsonObject, params: JsonObject, protected: Set<String>): JsonObject {
        if (params.isEmpty()) return body
        val map = body.toMutableMap()
        for ((k, v) in params) {
            if (k in protected) continue
            if (v is JsonNull) continue
            map[k] = v
        }
        return JsonObject(map)
    }

    internal data class Turn(val role: Role, val text: String, val attachments: List<Attachment>)

    internal fun buildTurns(history: List<ChatMessage>): List<Turn> {
        val turns = ArrayList<Turn>()
        for (m in history) {
            if (m.role == Role.ASSISTANT && m.content.isBlank()) continue
            val t = Turn(m.role, m.content, m.attachments)
            if (t.text.isBlank() && t.attachments.isEmpty()) continue
            val last = turns.lastOrNull()
            if (last != null && last.role == t.role) {
                val merged = listOf(last.text, t.text).filter { it.isNotBlank() }.joinToString("\n\n")
                turns[turns.lastIndex] = Turn(t.role, merged, last.attachments + t.attachments)
            } else {
                turns.add(t)
            }
        }
        return turns
    }

    internal fun fileBase64(path: String): String? = runCatching {
        File(path).takeIf { it.exists() }?.readBytes()?.let { Base64.getEncoder().encodeToString(it) }
    }.getOrNull()

    private fun textWithEmbeddedFiles(turn: Turn): String {
        val textFiles = turn.attachments.filter { it.type == AttachmentType.TEXT && !it.text.isNullOrBlank() }
        if (textFiles.isEmpty()) return turn.text
        val sb = StringBuilder(turn.text)
        for (f in textFiles) {
            if (sb.isNotEmpty()) sb.append("\n\n")
            sb.append("<file name=\"").append(f.name.ifBlank { "file.txt" }).append("\">\n")
            sb.append(f.text)
            sb.append("\n</file>")
        }
        return sb.toString()
    }

    private fun audioFormat(a: Attachment): String {
        val mime = a.mime.lowercase()
        val name = a.name.lowercase()
        return when {
            mime.contains("mpeg") || mime.contains("mp3") || name.endsWith(".mp3") -> "mp3"
            else -> "wav"
        }
    }

    private fun mediaMime(a: Attachment, fallback: String): String = a.mime.ifBlank { fallback }

    private fun toolResultContent(run: ToolRun): String =
        run.resultText.ifBlank { run.error?.let { "工具执行失败：$it" } ?: "（无结果）" }

    private fun argsObject(args: String): JsonObject = runCatching {
        val el = json.parseToJsonElement(args.ifBlank { "{}" })
        if (el is JsonObject) el else JsonObject(emptyMap())
    }.getOrDefault(JsonObject(emptyMap()))

    private fun <T> groupUserMessages(
        hist: List<ChatMessage>,
        start: Int,
        build: (text: String, files: List<Attachment>) -> T?,
    ): Pair<Int, List<T>> {
        val texts = ArrayList<String>()
        val files = ArrayList<Attachment>()
        var i = start
        while (i < hist.size && hist[i].role == Role.USER) {
            val u = hist[i]
            if (u.content.isNotBlank()) texts.add(u.content)
            files.addAll(u.attachments)
            i++
        }
        val raw = texts.joinToString("\n\n")
        val text = textWithEmbeddedFiles(Turn(Role.USER, raw, files))
        val msg = build(text, files.filter { it.type != AttachmentType.TEXT })
        return i to listOfNotNull(msg)
    }

    private fun groupAssistantMessages(hist: List<ChatMessage>, start: Int): Pair<Int, String> {
        val sb = StringBuilder()
        var i = start
        while (i < hist.size) {
            val m = hist[i]
            if (m.role != Role.ASSISTANT || m.toolCalls.isNotEmpty()) break
            if (m.content.isNotBlank()) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append(m.content)
            }
            i++
        }
        return i to sb.toString()
    }

    internal fun buildOpenAiChatBody(req: ChatRequest, includeStreamOptions: Boolean): JsonObject {
        val params = parseParams(req.model.params)
        val items = ArrayList<JsonElement>()
        if (req.systemPrompt.isNotBlank()) {
            items.add(buildJsonObject { put("role", "system"); put("content", req.systemPrompt) })
        }
        val hist = req.history
        var i = 0
        while (i < hist.size) {
            val m = hist[i]
            if (m.role == Role.USER) {
                val (next, msgs) = groupUserMessages(hist, i) { text, files ->
                    if (files.isEmpty()) {
                        if (text.isBlank()) null
                        else buildJsonObject { put("role", "user"); put("content", text) }
                    } else {
                        val parts = buildList<JsonElement> {
                            if (text.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", text) })
                            for (a in files) {
                                val b64 = fileBase64(a.path) ?: continue
                                when (a.type) {
                                    AttachmentType.IMAGE -> add(buildJsonObject {
                                        put("type", "image_url")
                                        putJsonObject("image_url") { put("url", "data:${mediaMime(a, "image/jpeg")};base64,$b64") }
                                    })
                                    AttachmentType.PDF -> add(buildJsonObject {
                                        put("type", "file")
                                        putJsonObject("file") {
                                            put("filename", a.name.ifBlank { "document.pdf" })
                                            put("file_data", "data:application/pdf;base64,$b64")
                                        }
                                    })
                                    AttachmentType.AUDIO -> add(buildJsonObject {
                                        put("type", "input_audio")
                                        putJsonObject("input_audio") {
                                            put("data", b64)
                                            put("format", audioFormat(a))
                                        }
                                    })
                                    AttachmentType.VIDEO -> add(buildJsonObject {
                                        put("type", "video_url")
                                        putJsonObject("video_url") { put("url", "data:${mediaMime(a, "video/mp4")};base64,$b64") }
                                    })
                                    AttachmentType.TEXT -> {}
                                }
                            }
                        }
                        if (parts.isEmpty()) null
                        else buildJsonObject { put("role", "user"); put("content", JsonArray(parts)) }
                    }
                }
                items.addAll(msgs)
                i = next
                continue
            }
            if (m.role == Role.ASSISTANT && m.toolCalls.isNotEmpty()) {
                val callsJson = JsonArray(m.toolCalls.mapIndexed { idx, c ->
                    buildJsonObject {
                        put("id", c.id.ifBlank { m.toolRuns.getOrNull(idx)?.id ?: "call_$idx" })
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", c.name)
                            put("arguments", c.arguments.ifBlank { "{}" })
                        }
                    }
                })
                items.add(buildJsonObject {
                    put("role", "assistant")
                    put("content", if (m.content.isBlank()) JsonNull else JsonPrimitive(m.content))
                    put("tool_calls", callsJson)
                })
                for ((idx, c) in m.toolCalls.withIndex()) {
                    val run = m.toolRuns.firstOrNull { it.id == c.id } ?: m.toolRuns.getOrNull(idx) ?: continue
                    val callId = c.id.ifBlank { run.id }
                    items.add(buildJsonObject {
                        put("role", "tool")
                        put("tool_call_id", callId)
                        put("content", toolResultContent(run))
                    })
                    val png = run.imagePng
                    if (!png.isNullOrBlank()) {
                        items.add(buildJsonObject {
                            put("role", "user")
                            put("content", JsonArray(listOf(
                                buildJsonObject { put("type", "text"); put("text", "以下是 view-assets 工具返回的图像渲染结果：") },
                                buildJsonObject {
                                    put("type", "image_url")
                                    putJsonObject("image_url") { put("url", "data:image/png;base64,$png") }
                                },
                            )))
                        })
                    }
                }
                i++
                continue
            }
            val (next, text) = groupAssistantMessages(hist, i)
            if (text.isNotBlank()) {
                items.add(buildJsonObject { put("role", "assistant"); put("content", text) })
            }
            i = next.coerceAtLeast(i + 1)
        }
        var body = buildJsonObject {
            put("model", req.model.id)
            put("messages", JsonArray(items))
            put("stream", true)
            if (includeStreamOptions) {
                putJsonObject("stream_options") { put("include_usage", true) }
            }
            if (req.tools.isNotEmpty()) {
                put("tools", JsonArray(req.tools.map { t ->
                    buildJsonObject {
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", t.name)
                            put("description", t.description)
                            put("parameters", t.parameters)
                        }
                    }
                }))
            }
        }
        body = mergeParams(body, params, setOf("model", "messages", "stream", "tools"))
        return body
    }

    internal fun buildResponsesBody(req: ChatRequest): JsonObject {
        val params = parseParams(req.model.params)
        val items = ArrayList<JsonElement>()
        val hist = req.history
        var i = 0
        while (i < hist.size) {
            val m = hist[i]
            if (m.role == Role.USER) {
                val (next, msgs) = groupUserMessages(hist, i) { text, files ->
                    if (files.isEmpty()) {
                        if (text.isBlank()) null
                        else buildJsonObject { put("role", "user"); put("content", text) }
                    } else {
                        val parts = buildList<JsonElement> {
                            if (text.isNotBlank()) add(buildJsonObject { put("type", "input_text"); put("text", text) })
                            for (a in files) {
                                val b64 = fileBase64(a.path) ?: continue
                                when (a.type) {
                                    AttachmentType.IMAGE -> add(buildJsonObject {
                                        put("type", "input_image")
                                        put("image_url", "data:${mediaMime(a, "image/jpeg")};base64,$b64")
                                    })
                                    AttachmentType.PDF -> add(buildJsonObject {
                                        put("type", "input_file")
                                        put("filename", a.name.ifBlank { "document.pdf" })
                                        put("file_data", "data:application/pdf;base64,$b64")
                                    })
                                    AttachmentType.AUDIO -> add(buildJsonObject {
                                        put("type", "input_audio")
                                        putJsonObject("input_audio") {
                                            put("data", b64)
                                            put("format", audioFormat(a))
                                        }
                                    })
                                    AttachmentType.VIDEO -> {}
                                    AttachmentType.TEXT -> {}
                                }
                            }
                        }
                        if (parts.isEmpty()) null
                        else buildJsonObject { put("role", "user"); put("content", JsonArray(parts)) }
                    }
                }
                items.addAll(msgs)
                i = next
                continue
            }
            if (m.role == Role.ASSISTANT && m.toolCalls.isNotEmpty()) {
                if (m.content.isNotBlank()) {
                    items.add(buildJsonObject { put("role", "assistant"); put("content", m.content) })
                }
                for ((idx, c) in m.toolCalls.withIndex()) {
                    val run = m.toolRuns.firstOrNull { it.id == c.id } ?: m.toolRuns.getOrNull(idx) ?: continue
                    val callId = c.id.ifBlank { run.id }
                    items.add(buildJsonObject {
                        put("type", "function_call")
                        put("call_id", callId)
                        put("name", c.name)
                        put("arguments", c.arguments.ifBlank { "{}" })
                    })
                    items.add(buildJsonObject {
                        put("type", "function_call_output")
                        put("call_id", callId)
                        put("output", toolResultContent(run))
                    })
                    val png = run.imagePng
                    if (!png.isNullOrBlank()) {
                        items.add(buildJsonObject {
                            put("role", "user")
                            put("content", JsonArray(listOf(
                                buildJsonObject { put("type", "input_text"); put("text", "以下是 view-assets 工具返回的图像渲染结果：") },
                                buildJsonObject { put("type", "input_image"); put("image_url", "data:image/png;base64,$png") },
                            )))
                        })
                    }
                }
                i++
                continue
            }
            val (next, text) = groupAssistantMessages(hist, i)
            if (text.isNotBlank()) {
                items.add(buildJsonObject { put("role", "assistant"); put("content", text) })
            }
            i = next.coerceAtLeast(i + 1)
        }
        var body = buildJsonObject {
            if (req.systemPrompt.isNotBlank()) put("instructions", req.systemPrompt)
            put("model", req.model.id)
            put("input", JsonArray(items))
            put("stream", true)
            if (req.tools.isNotEmpty()) {
                put("tools", JsonArray(req.tools.map { t ->
                    buildJsonObject {
                        put("type", "function")
                        put("name", t.name)
                        put("description", t.description)
                        put("parameters", t.parameters)
                    }
                }))
            }
        }
        body = mergeParams(body, params, setOf("model", "input", "stream", "instructions", "tools"))
        return body
    }

    internal fun buildAnthropicBody(req: ChatRequest): JsonObject {
        val params = parseParams(req.model.params)
        val items = ArrayList<JsonElement>()
        val hist = req.history
        var i = 0
        while (i < hist.size) {
            val m = hist[i]
            if (m.role == Role.USER) {
                val (next, msgs) = groupUserMessages(hist, i) { text, files ->
                    if (files.isEmpty()) {
                        if (text.isBlank()) null
                        else buildJsonObject { put("role", "user"); put("content", text) }
                    } else {
                        val blocks = buildList<JsonElement> {
                            for (a in files) {
                                val b64 = fileBase64(a.path) ?: continue
                                when (a.type) {
                                    AttachmentType.IMAGE -> add(buildJsonObject {
                                        put("type", "image")
                                        putJsonObject("source") {
                                            put("type", "base64")
                                            put("media_type", mediaMime(a, "image/jpeg"))
                                            put("data", b64)
                                        }
                                    })
                                    AttachmentType.PDF -> add(buildJsonObject {
                                        put("type", "document")
                                        putJsonObject("source") {
                                            put("type", "base64")
                                            put("media_type", "application/pdf")
                                            put("data", b64)
                                        }
                                    })
                                    else -> {}
                                }
                            }
                            if (text.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", text) })
                        }
                        if (blocks.isEmpty()) null
                        else buildJsonObject { put("role", "user"); put("content", JsonArray(blocks)) }
                    }
                }
                items.addAll(msgs)
                i = next
                continue
            }
            if (m.role == Role.ASSISTANT && m.toolCalls.isNotEmpty()) {
                val contentBlocks = buildList<JsonElement> {
                    if (m.content.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", m.content) })
                    for ((idx, c) in m.toolCalls.withIndex()) {
                        add(buildJsonObject {
                            put("type", "tool_use")
                            put("id", c.id.ifBlank { m.toolRuns.getOrNull(idx)?.id ?: "toolu_$idx" })
                            put("name", c.name)
                            put("input", argsObject(c.arguments))
                        })
                    }
                }
                items.add(buildJsonObject { put("role", "assistant"); put("content", JsonArray(contentBlocks)) })
                val resultBlocks = buildList<JsonElement> {
                    for ((idx, c) in m.toolCalls.withIndex()) {
                        val run = m.toolRuns.firstOrNull { it.id == c.id } ?: m.toolRuns.getOrNull(idx) ?: continue
                        val callId = c.id.ifBlank { run.id }
                        val inner = buildList<JsonElement> {
                            add(buildJsonObject { put("type", "text"); put("text", toolResultContent(run)) })
                            val png = run.imagePng
                            if (!png.isNullOrBlank()) {
                                add(buildJsonObject {
                                    put("type", "image")
                                    putJsonObject("source") {
                                        put("type", "base64")
                                        put("media_type", "image/png")
                                        put("data", png)
                                    }
                                })
                            }
                        }
                        add(buildJsonObject {
                            put("type", "tool_result")
                            put("tool_use_id", callId)
                            put("content", JsonArray(inner))
                        })
                    }
                }
                if (resultBlocks.isNotEmpty()) {
                    items.add(buildJsonObject { put("role", "user"); put("content", JsonArray(resultBlocks)) })
                }
                i++
                continue
            }
            val (next, text) = groupAssistantMessages(hist, i)
            if (text.isNotBlank()) {
                items.add(buildJsonObject { put("role", "assistant"); put("content", text) })
            }
            i = next.coerceAtLeast(i + 1)
        }
        var body = buildJsonObject {
            if (req.systemPrompt.isNotBlank()) put("system", req.systemPrompt)
            put("model", req.model.id)
            put("messages", JsonArray(items))
            put("stream", true)
            put("max_tokens", req.model.maxOutput?.takeIf { it > 0 && it <= 8192 } ?: 4096)
            if (req.tools.isNotEmpty()) {
                put("tools", JsonArray(req.tools.map { t ->
                    buildJsonObject {
                        put("name", t.name)
                        put("description", t.description)
                        put("input_schema", t.parameters)
                    }
                }))
            }
        }
        body = mergeParams(body, params, setOf("model", "messages", "stream", "system", "tools"))
        return body
    }

    // ---------------- 流式请求 ----------------

    fun streamChat(req: ChatRequest, onCall: (Call) -> Unit = {}): Flow<StreamEvent> = flow {
        val custom = req.customProtocol
        if (custom != null) {
            emitAll(customProtocolFlow(req, custom, onCall))
            return@flow
        }
        val provider = req.provider
        val base = normalizeBase(provider.baseUrl)
        if (base.isBlank()) {
            emit(StreamEvent.Failure("Base URL 不能为空，请在提供商设置中填写"))
            return@flow
        }
        if (req.apiKey.isBlank()) {
            emit(StreamEvent.Failure("API Key 未设置，请先在提供商设置中填写"))
            return@flow
        }
        val url = base + provider.protocolEndpoint
        val params = parseParams(req.model.params)

        // 防御性校验：协议不支持的附件类型
        val files = buildTurns(req.history).flatMap { it.attachments }.filter { it.type != AttachmentType.TEXT }
        val bad = when (provider.protocol) {
            ApiProtocol.ANTHROPIC -> files.firstOrNull { it.type == AttachmentType.AUDIO || it.type == AttachmentType.VIDEO }
            ApiProtocol.OPENAI_RESPONSES -> files.firstOrNull { it.type == AttachmentType.VIDEO }
            ApiProtocol.OPENAI_CHAT -> null
        }
        if (bad != null) {
            emit(StreamEvent.Failure("${provider.protocol.fullName} 不支持发送${attachmentLabel(bad)}"))
            return@flow
        }

        val autoStreamOptions = provider.protocol == ApiProtocol.OPENAI_CHAT && !params.containsKey("stream_options")
        var withStreamOptions = autoStreamOptions

        while (true) {
            val body: JsonObject = when (provider.protocol) {
                ApiProtocol.OPENAI_CHAT -> buildOpenAiChatBody(req, withStreamOptions)
                ApiProtocol.OPENAI_RESPONSES -> buildResponsesBody(req)
                ApiProtocol.ANTHROPIC -> buildAnthropicBody(req)
            }
            val request = try {
                Request.Builder()
                    .url(url)
                    .headers(authHeaders(provider, req.apiKey))
                    .post(body.toString().toRequestBody(JSON_MEDIA))
                    .build()
            } catch (e: Exception) {
                emit(StreamEvent.Failure("请求地址无效：$url"))
                return@flow
            }
            val call = http.newCall(request)
            onCall(call)
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val errText = runCatching { resp.body.string() }.getOrDefault("")
                        if (resp.code == 400 && withStreamOptions) {
                            // 部分兼容服务不认识 stream_options：去掉后重试一次
                            withStreamOptions = false
                        } else {
                            emit(StreamEvent.Failure(formatHttpError(resp.code, errText), resp.code))
                            return@flow
                        }
                    } else {
                        when (provider.protocol) {
                            ApiProtocol.OPENAI_CHAT -> consumeChatSse(resp, call)
                            ApiProtocol.OPENAI_RESPONSES -> consumeResponsesSse(resp, call)
                            ApiProtocol.ANTHROPIC -> consumeAnthropicSse(resp, call)
                        }
                        return@flow
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (call.isCanceled()) return@flow
                emit(StreamEvent.Failure("网络请求失败：${e.message ?: e.javaClass.simpleName}"))
                return@flow
            }
        }
    }.flowOn(Dispatchers.IO)

    // ---------------- 插件自定义协议 ----------------

    private fun customProtocolContext(req: ChatRequest): String {
        val p = req.provider
        val m = req.model
        val history = req.history.map { msg ->
            buildJsonObject {
                put("id", msg.id)
                put("role", msg.role.name.lowercase())
                put("content", msg.content)
                if (msg.reasoning.isNotBlank()) put("reasoning", msg.reasoning)
                if (msg.processText.isNotBlank()) put("processText", msg.processText)
                if (msg.attachments.isNotEmpty()) {
                    put("attachments", JsonArray(msg.attachments.map { a ->
                        buildJsonObject {
                            put("type", a.type.name.lowercase())
                            put("name", a.name)
                            put("mime", a.mime)
                            put("path", a.path)
                            if (a.text != null) put("text", a.text)
                        }
                    }))
                }
                if (msg.toolCalls.isNotEmpty()) {
                    put("toolCalls", JsonArray(msg.toolCalls.map { c ->
                        buildJsonObject {
                            put("id", c.id)
                            put("name", c.name)
                            put("arguments", c.arguments)
                        }
                    }))
                }
                if (msg.toolRuns.isNotEmpty()) {
                    put("toolRuns", JsonArray(msg.toolRuns.map { r ->
                        buildJsonObject {
                            put("id", r.id)
                            put("name", r.name)
                            put("arguments", r.arguments)
                            put("status", r.status)
                            put("result", r.resultText)
                            if (r.error != null) put("error", r.error)
                        }
                    }))
                }
            }
        }
        return buildJsonObject {
            put("provider", buildJsonObject {
                put("id", p.id)
                put("name", p.name)
                put("baseUrl", p.baseUrl)
                put("protocol", p.protocol.name.lowercase())
                if (p.headers.isNotEmpty()) {
                    put("headers", JsonObject(p.headers.mapValues { JsonPrimitive(it.value) }))
                }
            })
            put("model", buildJsonObject {
                put("id", m.id)
                put("name", m.displayName)
                put("params", runCatching { json.parseToJsonElement(m.params) }.getOrDefault(JsonObject(emptyMap())))
            })
            put("apiKey", req.apiKey)
            put("systemPrompt", req.systemPrompt)
            put("history", JsonArray(history))
            put("tools", JsonArray(req.tools.map { t ->
                buildJsonObject {
                    put("name", t.name)
                    put("description", t.description)
                    put("parameters", t.parameters)
                }
            }))
        }.toString()
    }

    private fun parsePluginUsage(el: JsonElement?): Usage? {
        val u = el as? JsonObject ?: return null
        fun int(vararg keys: String): Int {
            for (k in keys) {
                (u[k] as? JsonPrimitive)?.intOrNull?.let { return it }
            }
            return 0
        }
        val prompt = int("prompt_tokens", "input_tokens", "inputTokens")
        val completion = int("completion_tokens", "output_tokens", "outputTokens")
        val total = int("total_tokens", "totalTokens").takeIf { it != 0 } ?: (prompt + completion)
        val reasoning = int("reasoning_tokens", "reasoningTokens")
        val cached = int("cached_tokens", "cachedTokens", "cache_read_input_tokens")
        if (prompt == 0 && completion == 0 && total == 0) return null
        return Usage(prompt, completion, total, reasoning, cached)
    }

    private suspend fun FlowCollector<StreamEvent>.emitPluginProtocolEvents(raw: String): Boolean {
        val el = runCatching { json.parseToJsonElement(raw) }.getOrNull()
        val arr: JsonArray = when (el) {
            is JsonArray -> el
            is JsonObject -> (el["events"] as? JsonArray) ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        var done = false
        for (item in arr) {
            val obj = item as? JsonObject ?: continue
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull?.lowercase().orEmpty()
            when (type) {
                "text", "delta" -> {
                    val delta = (obj["delta"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["text"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["content"] as? JsonPrimitive)?.contentOrNull
                    if (!delta.isNullOrEmpty()) emit(StreamEvent.Text(delta))
                }
                "reasoning", "thinking" -> {
                    val delta = (obj["delta"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["text"] as? JsonPrimitive)?.contentOrNull
                    if (!delta.isNullOrEmpty()) emit(StreamEvent.Reasoning(delta))
                }
                "usage" -> {
                    parsePluginUsage(obj["usage"] ?: obj)?.let { emit(StreamEvent.UsageUpdate(it)) }
                }
                "toolcalls", "tool_calls", "toolcall", "tool_call" -> {
                    val callsEl = when {
                        obj["calls"] is JsonArray -> obj["calls"] as JsonArray
                        obj["toolCalls"] is JsonArray -> obj["toolCalls"] as JsonArray
                        obj["tool_calls"] is JsonArray -> obj["tool_calls"] as JsonArray
                        obj["name"] != null -> JsonArray(listOf(obj))
                        else -> JsonArray(emptyList())
                    }
                    val calls = callsEl.mapNotNull { c ->
                        val co = c as? JsonObject ?: return@mapNotNull null
                        val fn = co["function"] as? JsonObject
                        val name = (fn?.get("name") ?: co["name"])?.let { (it as? JsonPrimitive)?.contentOrNull } ?: return@mapNotNull null
                        val args = (fn?.get("arguments") ?: co["arguments"] ?: co["input"])?.let { a ->
                            when (a) {
                                is JsonPrimitive -> a.contentOrNull ?: a.toString()
                                else -> a.toString()
                            }
                        } ?: "{}"
                        val id = (co["id"] as? JsonPrimitive)?.contentOrNull
                            ?: ("call_" + java.util.UUID.randomUUID().toString().take(10))
                        ToolCall(id = id, name = name, arguments = args.ifBlank { "{}" })
                    }
                    if (calls.isNotEmpty()) emit(StreamEvent.ToolCalls(calls))
                }
                "done", "finish", "finished" -> {
                    val reason = (obj["finishReason"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["finish_reason"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["reason"] as? JsonPrimitive)?.contentOrNull
                    done = true
                    emit(StreamEvent.Done(reason))
                }
                "error", "failure" -> {
                    val msg = (obj["message"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["error"] as? JsonPrimitive)?.contentOrNull
                        ?: "插件协议返回错误"
                    done = true
                    emit(StreamEvent.Failure(msg))
                }
                else -> Unit
            }
        }
        return done
    }

    private fun customProtocolFlow(
        req: ChatRequest,
        adapter: PluginProtocolAdapter,
        onCall: (Call) -> Unit,
    ): Flow<StreamEvent> = flow {
        val ctxJson = customProtocolContext(req)
        val builtRaw = adapter.buildRequest(ctxJson).getOrElse { e ->
            emit(StreamEvent.Failure("插件协议构建请求失败：${e.message ?: "未知错误"}"))
            return@flow
        }
        val built = runCatching { json.parseToJsonElement(builtRaw).jsonObject }.getOrElse {
            emit(StreamEvent.Failure("插件协议 buildRequest 未返回合法 JSON 对象"))
            return@flow
        }
        val url = (built["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (url.isBlank()) {
            emit(StreamEvent.Failure("插件协议未返回 url"))
            return@flow
        }
        val method = ((built["method"] as? JsonPrimitive)?.contentOrNull ?: "POST").trim().uppercase()
        val stream = when (val s = built["stream"]) {
            null -> true
            is JsonPrimitive -> s.booleanOrNullCompat() ?: true
            else -> true
        }
        val bodyText = when (val b = built["body"]) {
            null -> null
            is JsonPrimitive -> b.contentOrNull
            else -> b.toString()
        }
        val headersObj = built["headers"] as? JsonObject
        val builder = try {
            Request.Builder().url(url)
        } catch (e: Exception) {
            emit(StreamEvent.Failure("插件协议返回的 url 无效：$url"))
            return@flow
        }
        var contentType = "application/json; charset=utf-8"
        headersObj?.forEach { (k, v) ->
            if (k.isNotBlank()) {
                val value = (v as? JsonPrimitive)?.contentOrNull ?: v.toString()
                if (k.equals("Content-Type", ignoreCase = true)) contentType = value
                runCatching { builder.header(k.trim(), value) }
            }
        }
        val request = try {
            val rb = if (bodyText != null) bodyText.toRequestBody(contentType.toMediaType())
            else if (method in setOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody(null) else null
            builder.method(method, rb).build()
        } catch (e: Exception) {
            emit(StreamEvent.Failure("插件协议构造 HTTP 请求失败：${e.message}"))
            return@flow
        }
        val call = http.newCall(request)
        onCall(call)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errText = runCatching { resp.body.string() }.getOrDefault("")
                    emit(StreamEvent.Failure(formatHttpError(resp.code, errText), resp.code))
                    return@flow
                }
                if (!stream) {
                    val body = runCatching { resp.body.string() }.getOrDefault("")
                    val evRaw = adapter.onResponse(adapter.currentState(), body).getOrElse { e ->
                        emit(StreamEvent.Failure("插件协议解析响应失败：${e.message ?: "未知错误"}"))
                        return@flow
                    }
                    val done = emitPluginProtocolEvents(evRaw)
                    if (!done) emit(StreamEvent.Done())
                } else {
                    val source = resp.body.source()
                    var done = false
                    var sawAnyEvent = false
                    val dataBuf = StringBuilder()
                    suspend fun flush(): Boolean {
                        if (dataBuf.isEmpty()) return false
                        val data = dataBuf.toString()
                        dataBuf.setLength(0)
                        sawAnyEvent = true
                        val evRaw = adapter.onEvent(adapter.currentState(), data).getOrElse { e ->
                            emit(StreamEvent.Failure("插件协议解析事件失败：${e.message ?: "未知错误"}"))
                            return true
                        }
                        return emitPluginProtocolEvents(evRaw)
                    }
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        if (line.isEmpty()) {
                            if (flush()) { done = true; break }
                        } else if (line.startsWith("data:")) {
                            if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                            dataBuf.append(line.removePrefix("data:").trimStart())
                        } else if (line.startsWith(":") || line.startsWith("event:") || line.startsWith("id:") || line.startsWith("retry:")) {
                            // SSE 元数据行忽略
                        } else {
                            // 非标准 SSE：把整行当作一次事件数据
                            sawAnyEvent = true
                            val evRaw = adapter.onEvent(adapter.currentState(), line).getOrElse { e ->
                                emit(StreamEvent.Failure("插件协议解析事件失败：${e.message ?: "未知错误"}"))
                                return@flow
                            }
                            if (emitPluginProtocolEvents(evRaw)) { done = true; break }
                        }
                    }
                    if (!done && dataBuf.isNotEmpty()) {
                        val evRaw = adapter.onEvent(adapter.currentState(), dataBuf.toString()).getOrElse { e ->
                            emit(StreamEvent.Failure("插件协议解析事件失败：${e.message ?: "未知错误"}"))
                            return@flow
                        }
                        if (emitPluginProtocolEvents(evRaw)) done = true
                    }
                    if (!done && sawAnyEvent) emit(StreamEvent.Done())
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!call.isCanceled()) {
                emit(StreamEvent.Failure("插件协议网络请求失败：${e.message ?: e.javaClass.simpleName}"))
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun JsonPrimitive.booleanOrNullCompat(): Boolean? =
        contentOrNull?.lowercase()?.let { when (it) { "true" -> true; "false" -> false; else -> null } }

    // ---------------- Chat Completions SSE ----------------

    internal class ChatStreamState {
        var finish: String? = null
        var usage: Usage? = null
        var done: Boolean = false
        val toolCalls = LinkedHashMap<Int, MutableToolCall>()
    }

    private fun parseChatUsage(u: JsonObject): Usage {
        fun int(k: String): Int = (u[k] as? JsonPrimitive)?.intOrNull ?: 0
        val prompt = int("prompt_tokens").takeIf { it != 0 } ?: int("input_tokens")
        val completion = int("completion_tokens").takeIf { it != 0 } ?: int("output_tokens")
        val total = int("total_tokens").takeIf { it != 0 } ?: (prompt + completion)
        val cached = ((u["prompt_tokens_details"] as? JsonObject)?.get("cached_tokens") as? JsonPrimitive)?.intOrNull ?: 0
        val reasoning = ((u["completion_tokens_details"] as? JsonObject)?.get("reasoning_tokens") as? JsonPrimitive)?.intOrNull ?: 0
        return Usage(prompt, completion, total, reasoning, cached)
    }

    internal fun handleChatPayload(payload: String, st: ChatStreamState): List<StreamEvent> {
        val out = ArrayList<StreamEvent>()
        if (payload == "[DONE]") {
            st.done = true
            return out
        }
        val obj = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return out
        val err = obj["error"]
        if (err != null && err !is JsonNull) {
            out.add(StreamEvent.Failure(extractErrorMessage(payload) ?: "服务返回错误"))
            st.done = true
            return out
        }
        val c0 = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        if (c0 != null) {
            (c0["finish_reason"] as? JsonPrimitive)?.contentOrNull?.let { st.finish = it }
            val delta = c0["delta"] as? JsonObject
            if (delta != null) {
                (delta["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { out.add(StreamEvent.Text(it)) }
                val reasoning = (delta["reasoning_content"] as? JsonPrimitive)?.contentOrNull
                    ?: (delta["reasoning"] as? JsonPrimitive)?.contentOrNull
                reasoning?.takeIf { it.isNotEmpty() }?.let { out.add(StreamEvent.Reasoning(it)) }
                val tcs = delta["tool_calls"] as? JsonArray
                if (tcs != null) {
                    for ((pos, el) in tcs.withIndex()) {
                        val to = el as? JsonObject ?: continue
                        val idx = (to["index"] as? JsonPrimitive)?.intOrNull ?: pos
                        val builder = st.toolCalls.getOrPut(idx) { MutableToolCall() }
                        (to["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { builder.id = it }
                        val fn = to["function"] as? JsonObject
                        (fn?.get("name") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { builder.name.append(it) }
                        (fn?.get("arguments") as? JsonPrimitive)?.contentOrNull?.let { builder.arguments.append(it) }
                    }
                }
            }
            (c0["usage"] as? JsonObject)?.let { st.usage = parseChatUsage(it) }
        }
        (obj["usage"] as? JsonObject)?.let { st.usage = parseChatUsage(it) }
        return out
    }

    private suspend fun FlowCollector<StreamEvent>.consumeChatSse(resp: Response, call: Call) {
        val st = ChatStreamState()
        val data = StringBuilder()
        try {
            val source = resp.body.source()
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (line.isEmpty()) {
                    if (data.isNotEmpty()) {
                        val payload = data.toString().trim()
                        data.clear()
                        for (ev in handleChatPayload(payload, st)) {
                            emit(ev)
                            if (ev is StreamEvent.Failure) return
                        }
                        if (st.done) break
                    }
                    continue
                }
                when {
                    line.startsWith(":") -> {}
                    line.startsWith("data:") -> {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.removePrefix("data:").trimStart())
                    }
                    else -> {}
                }
            }
            if (data.isNotEmpty()) {
                for (ev in handleChatPayload(data.toString().trim(), st)) {
                    emit(ev)
                    if (ev is StreamEvent.Failure) return
                }
            }
            val calls = st.toolCalls.toSortedMap().values.map { it.build() }.filter { it.name.isNotBlank() }
            if (calls.isNotEmpty()) emit(StreamEvent.ToolCalls(calls))
            st.usage?.let { if (!it.isEmpty) emit(StreamEvent.UsageUpdate(it)) }
            emit(StreamEvent.Done(st.finish))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (call.isCanceled()) return
            emit(StreamEvent.Failure("读取流式响应失败：${e.message ?: e.javaClass.simpleName}"))
        }
    }

    // ---------------- Responses SSE ----------------

    internal class ResponsesStreamState {
        var gotText = false
        var gotReasoning = false
        var finish: String? = null
        var usage: Usage? = null
        var done = false
        var callsEmitted = false
        val toolCalls = LinkedHashMap<String, MutableToolCall>()
    }

    private fun collectResponseToolCalls(r: JsonObject, st: ResponsesStreamState) {
        val output = r["output"] as? JsonArray ?: return
        for (el in output) {
            val o = el as? JsonObject ?: continue
            if ((o["type"] as? JsonPrimitive)?.contentOrNull != "function_call") continue
            val key = (o["id"] as? JsonPrimitive)?.contentOrNull
                ?: (o["call_id"] as? JsonPrimitive)?.contentOrNull
                ?: "out${st.toolCalls.size}"
            val b = st.toolCalls.getOrPut(key) { MutableToolCall() }
            (o["call_id"] as? JsonPrimitive)?.contentOrNull?.let { b.id = it }
            (o["name"] as? JsonPrimitive)?.contentOrNull?.let { b.name.setLength(0); b.name.append(it) }
            (o["arguments"] as? JsonPrimitive)?.contentOrNull?.let { b.arguments.setLength(0); b.arguments.append(it) }
        }
    }

    private fun extractResponsesOutput(r: JsonObject): Pair<String, String> {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val output = r["output"] as? JsonArray ?: return "" to ""
        for (item in output) {
            val o = item as? JsonObject ?: continue
            when ((o["type"] as? JsonPrimitive)?.contentOrNull) {
                "message" -> {
                    val content = o["content"] as? JsonArray ?: continue
                    for (c in content) {
                        val co = c as? JsonObject ?: continue
                        val ct = (co["type"] as? JsonPrimitive)?.contentOrNull
                        if (ct == "output_text" || ct == "text") {
                            (co["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                                if (text.isNotEmpty()) text.append("\n")
                                text.append(it)
                            }
                        }
                    }
                }
                "reasoning" -> {
                    (o["summary"] as? JsonArray)?.forEach { s ->
                        val so = s as? JsonObject ?: return@forEach
                        (so["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                            if (reasoning.isNotEmpty()) reasoning.append("\n\n")
                            reasoning.append(it)
                        }
                    }
                    (o["content"] as? JsonArray)?.forEach { c ->
                        val co = c as? JsonObject ?: return@forEach
                        val ct = (co["type"] as? JsonPrimitive)?.contentOrNull
                        if (ct == "reasoning_text" || ct == "text") {
                            (co["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                                if (reasoning.isNotEmpty()) reasoning.append("\n\n")
                                reasoning.append(it)
                            }
                        }
                    }
                }
            }
        }
        return text.toString() to reasoning.toString()
    }

    private fun parseResponsesUsage(r: JsonObject): Usage? {
        val u = r["usage"] as? JsonObject ?: return null
        fun int(k: String): Int = (u[k] as? JsonPrimitive)?.intOrNull ?: 0
        val inp = int("input_tokens").takeIf { it != 0 } ?: int("prompt_tokens")
        val outp = int("output_tokens").takeIf { it != 0 } ?: int("completion_tokens")
        val total = int("total_tokens").takeIf { it != 0 } ?: (inp + outp)
        val cached = ((u["input_tokens_details"] as? JsonObject)?.get("cached_tokens") as? JsonPrimitive)?.intOrNull ?: 0
        val reasoning = ((u["output_tokens_details"] as? JsonObject)?.get("reasoning_tokens") as? JsonPrimitive)?.intOrNull ?: 0
        return Usage(inp, outp, total, reasoning, cached)
    }

    internal fun handleResponsesPayload(eventName: String?, payload: String, st: ResponsesStreamState): List<StreamEvent> {
        val out = ArrayList<StreamEvent>()
        if (payload == "[DONE]") {
            st.done = true
            return out
        }
        val obj = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return out
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: eventName ?: ""
        when (type) {
            "response.output_text.delta" -> {
                (obj["delta"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                    st.gotText = true
                    out.add(StreamEvent.Text(it))
                }
            }
            "response.reasoning_summary_text.delta", "response.reasoning_text.delta" -> {
                (obj["delta"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                    st.gotReasoning = true
                    out.add(StreamEvent.Reasoning(it))
                }
            }
            "response.output_item.added" -> {
                val item = obj["item"] as? JsonObject
                if (item != null && (item["type"] as? JsonPrimitive)?.contentOrNull == "function_call") {
                    val key = (item["id"] as? JsonPrimitive)?.contentOrNull ?: "idx${st.toolCalls.size}"
                    val b = st.toolCalls.getOrPut(key) { MutableToolCall() }
                    (item["call_id"] as? JsonPrimitive)?.contentOrNull?.let { b.id = it }
                    (item["name"] as? JsonPrimitive)?.contentOrNull?.let { b.name.setLength(0); b.name.append(it) }
                    (item["arguments"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { b.arguments.setLength(0); b.arguments.append(it) }
                }
            }
            "response.function_call_arguments.delta" -> {
                val key = (obj["item_id"] as? JsonPrimitive)?.contentOrNull
                if (key != null) {
                    val b = st.toolCalls.getOrPut(key) { MutableToolCall() }
                    (obj["delta"] as? JsonPrimitive)?.contentOrNull?.let { b.arguments.append(it) }
                }
            }
            "response.function_call_arguments.done" -> {
                val key = (obj["item_id"] as? JsonPrimitive)?.contentOrNull
                if (key != null) {
                    val b = st.toolCalls.getOrPut(key) { MutableToolCall() }
                    (obj["arguments"] as? JsonPrimitive)?.contentOrNull?.let { b.arguments.setLength(0); b.arguments.append(it) }
                }
            }
            "response.output_item.done" -> {
                val item = obj["item"] as? JsonObject
                if (item != null && (item["type"] as? JsonPrimitive)?.contentOrNull == "function_call") {
                    val key = (item["id"] as? JsonPrimitive)?.contentOrNull
                        ?: (item["call_id"] as? JsonPrimitive)?.contentOrNull ?: "idx${st.toolCalls.size}"
                    val b = st.toolCalls.getOrPut(key) { MutableToolCall() }
                    (item["call_id"] as? JsonPrimitive)?.contentOrNull?.let { b.id = it }
                    (item["name"] as? JsonPrimitive)?.contentOrNull?.let { b.name.setLength(0); b.name.append(it) }
                    (item["arguments"] as? JsonPrimitive)?.contentOrNull?.let { b.arguments.setLength(0); b.arguments.append(it) }
                }
            }
            "response.completed", "response.done" -> {
                val r = obj["response"] as? JsonObject
                if (r != null) {
                    if (!st.gotText || !st.gotReasoning) {
                        val (t, rs) = extractResponsesOutput(r)
                        if (!st.gotText && t.isNotEmpty()) {
                            st.gotText = true
                            out.add(StreamEvent.Text(t))
                        }
                        if (!st.gotReasoning && rs.isNotEmpty()) {
                            st.gotReasoning = true
                            out.add(StreamEvent.Reasoning(rs))
                        }
                    }
                    parseResponsesUsage(r)?.let { st.usage = it }
                    st.finish = (r["status"] as? JsonPrimitive)?.contentOrNull ?: "completed"
                    collectResponseToolCalls(r, st)
                    val calls = st.toolCalls.values.map { it.build() }.filter { it.name.isNotBlank() }
                    if (calls.isNotEmpty()) {
                        st.callsEmitted = true
                        out.add(StreamEvent.ToolCalls(calls))
                    }
                }
                st.done = true
            }
            "response.incomplete" -> {
                val r = obj["response"] as? JsonObject
                if (r != null) {
                    val (t, rs) = extractResponsesOutput(r)
                    if (!st.gotText && t.isNotEmpty()) {
                        st.gotText = true
                        out.add(StreamEvent.Text(t))
                    }
                    if (!st.gotReasoning && rs.isNotEmpty()) {
                        st.gotReasoning = true
                        out.add(StreamEvent.Reasoning(rs))
                    }
                    parseResponsesUsage(r)?.let { st.usage = it }
                    collectResponseToolCalls(r, st)
                    val calls = st.toolCalls.values.map { it.build() }.filter { it.name.isNotBlank() }
                    if (calls.isNotEmpty()) {
                        st.callsEmitted = true
                        out.add(StreamEvent.ToolCalls(calls))
                    }
                }
                st.finish = "incomplete"
                st.done = true
            }
            "response.failed" -> {
                val r = obj["response"] as? JsonObject
                val msg = ((r?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull
                    ?: extractErrorMessage(payload) ?: "响应失败"
                out.add(StreamEvent.Failure(msg))
                st.done = true
            }
            "error" -> {
                val msg = (obj["message"] as? JsonPrimitive)?.contentOrNull
                    ?: ((obj["error"] as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull
                    ?: extractErrorMessage(payload) ?: "服务返回错误"
                out.add(StreamEvent.Failure(msg))
                st.done = true
            }
            else -> {}
        }
        return out
    }

    private suspend fun FlowCollector<StreamEvent>.consumeResponsesSse(resp: Response, call: Call) {
        val st = ResponsesStreamState()
        var eventName: String? = null
        val data = StringBuilder()
        try {
            val source = resp.body.source()
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (line.isEmpty()) {
                    if (data.isNotEmpty()) {
                        val payload = data.toString().trim()
                        data.clear()
                        val evName = eventName
                        eventName = null
                        for (ev in handleResponsesPayload(evName, payload, st)) {
                            emit(ev)
                            if (ev is StreamEvent.Failure) return
                        }
                        if (st.done) break
                    }
                    continue
                }
                when {
                    line.startsWith(":") -> {}
                    line.startsWith("event:") -> eventName = line.removePrefix("event:").trim()
                    line.startsWith("data:") -> {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.removePrefix("data:").trimStart())
                    }
                    else -> {}
                }
            }
            if (data.isNotEmpty()) {
                for (ev in handleResponsesPayload(eventName, data.toString().trim(), st)) {
                    emit(ev)
                    if (ev is StreamEvent.Failure) return
                }
            }
            if (!st.callsEmitted) {
                val calls = st.toolCalls.values.map { it.build() }.filter { it.name.isNotBlank() }
                if (calls.isNotEmpty()) emit(StreamEvent.ToolCalls(calls))
            }
            st.usage?.let { if (!it.isEmpty) emit(StreamEvent.UsageUpdate(it)) }
            emit(StreamEvent.Done(st.finish))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (call.isCanceled()) return
            emit(StreamEvent.Failure("读取流式响应失败：${e.message ?: e.javaClass.simpleName}"))
        }
    }

    // ---------------- Anthropic Messages SSE ----------------

    internal class AnthropicStreamState {
        var inputTokens = 0
        var cacheRead = 0
        var cacheCreate = 0
        var outputTokens = 0
        var stopReason: String? = null
        var done = false
        val toolCalls = LinkedHashMap<Int, MutableToolCall>()
    }

    internal fun anthropicUsage(st: AnthropicStreamState): Usage {
        val input = st.inputTokens + st.cacheRead + st.cacheCreate
        return Usage(
            inputTokens = input,
            outputTokens = st.outputTokens,
            totalTokens = input + st.outputTokens,
            cachedTokens = st.cacheRead,
        )
    }

    internal fun handleAnthropicPayload(eventName: String?, payload: String, st: AnthropicStreamState): List<StreamEvent> {
        val out = ArrayList<StreamEvent>()
        val obj = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return out
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: eventName ?: ""
        when (type) {
            "message_start" -> {
                val u = (obj["message"] as? JsonObject)?.get("usage") as? JsonObject
                if (u != null) {
                    st.inputTokens = (u["input_tokens"] as? JsonPrimitive)?.intOrNull ?: 0
                    st.cacheRead = (u["cache_read_input_tokens"] as? JsonPrimitive)?.intOrNull ?: 0
                    st.cacheCreate = (u["cache_creation_input_tokens"] as? JsonPrimitive)?.intOrNull ?: 0
                    st.outputTokens = (u["output_tokens"] as? JsonPrimitive)?.intOrNull ?: 0
                    if (st.inputTokens + st.cacheRead + st.cacheCreate > 0) out.add(StreamEvent.UsageUpdate(anthropicUsage(st)))
                }
            }
            "content_block_start" -> {
                val idx = (obj["index"] as? JsonPrimitive)?.intOrNull ?: st.toolCalls.size
                val block = obj["content_block"] as? JsonObject
                if ((block?.get("type") as? JsonPrimitive)?.contentOrNull == "tool_use") {
                    val b = MutableToolCall()
                    (block["id"] as? JsonPrimitive)?.contentOrNull?.let { b.id = it }
                    (block["name"] as? JsonPrimitive)?.contentOrNull?.let { b.name.append(it) }
                    val input = block["input"] as? JsonObject
                    if (input != null && input.isNotEmpty()) b.arguments.append(input.toString())
                    st.toolCalls[idx] = b
                }
            }
            "content_block_delta" -> {
                val delta = obj["delta"] as? JsonObject
                when ((delta?.get("type") as? JsonPrimitive)?.contentOrNull) {
                    "text_delta" -> (delta?.get("text") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { out.add(StreamEvent.Text(it)) }
                    "thinking_delta" -> (delta?.get("thinking") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { out.add(StreamEvent.Reasoning(it)) }
                    "input_json_delta" -> {
                        val idx = (obj["index"] as? JsonPrimitive)?.intOrNull
                        val b = idx?.let { st.toolCalls[it] }
                        val partial = (delta?.get("partial_json") as? JsonPrimitive)?.contentOrNull
                        if (b != null && partial != null) b.arguments.append(partial)
                    }
                    else -> {}
                }
            }
            "message_delta" -> {
                val d = obj["delta"] as? JsonObject
                (d?.get("stop_reason") as? JsonPrimitive)?.contentOrNull?.let { st.stopReason = it }
                val u = obj["usage"] as? JsonObject
                if (u != null) {
                    (u["output_tokens"] as? JsonPrimitive)?.intOrNull?.let { st.outputTokens = it }
                    (u["input_tokens"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.let { st.inputTokens = it }
                    (u["cache_read_input_tokens"] as? JsonPrimitive)?.intOrNull?.let { st.cacheRead = it }
                    (u["cache_creation_input_tokens"] as? JsonPrimitive)?.intOrNull?.let { st.cacheCreate = it }
                    out.add(StreamEvent.UsageUpdate(anthropicUsage(st)))
                }
            }
            "message_stop" -> st.done = true
            "error" -> {
                val err = obj["error"] as? JsonObject
                val msg = (err?.get("message") as? JsonPrimitive)?.contentOrNull ?: "服务返回错误"
                out.add(StreamEvent.Failure(msg))
                st.done = true
            }
            else -> {}
        }
        return out
    }

    private suspend fun FlowCollector<StreamEvent>.consumeAnthropicSse(resp: Response, call: Call) {
        val st = AnthropicStreamState()
        var eventName: String? = null
        val data = StringBuilder()
        try {
            val source = resp.body.source()
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (line.isEmpty()) {
                    if (data.isNotEmpty()) {
                        val payload = data.toString().trim()
                        data.clear()
                        val evName = eventName
                        eventName = null
                        for (ev in handleAnthropicPayload(evName, payload, st)) {
                            emit(ev)
                            if (ev is StreamEvent.Failure) return
                        }
                        if (st.done) break
                    }
                    continue
                }
                when {
                    line.startsWith(":") -> {}
                    line.startsWith("event:") -> eventName = line.removePrefix("event:").trim()
                    line.startsWith("data:") -> {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.removePrefix("data:").trimStart())
                    }
                    else -> {}
                }
            }
            if (data.isNotEmpty()) {
                for (ev in handleAnthropicPayload(eventName, data.toString().trim(), st)) {
                    emit(ev)
                    if (ev is StreamEvent.Failure) return
                }
            }
            val calls = st.toolCalls.toSortedMap().values.map { it.build() }.filter { it.name.isNotBlank() }
            if (calls.isNotEmpty()) emit(StreamEvent.ToolCalls(calls))
            if (st.outputTokens > 0 || st.inputTokens > 0) emit(StreamEvent.UsageUpdate(anthropicUsage(st)))
            emit(StreamEvent.Done(st.stopReason))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (call.isCanceled()) return
            emit(StreamEvent.Failure("读取流式响应失败：${e.message ?: e.javaClass.simpleName}"))
        }
    }
}
