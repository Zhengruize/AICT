package com.aichat.terminal.data

import kotlinx.serialization.Serializable
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

@Serializable
enum class ApiProtocol(
    val label: String,
    val fullName: String,
    val defaultModelListNote: String,
    val endpoint: String,
) {
    OPENAI_CHAT("Chat", "OpenAI Chat Completions", "POST /chat/completions", "/chat/completions"),
    OPENAI_RESPONSES("Responses", "OpenAI Responses", "POST /responses", "/responses"),
    ANTHROPIC("Messages", "Anthropic Messages", "POST /messages", "/messages"),
}

@Serializable
data class ModelConfig(
    val id: String,
    val name: String = "",
    /** 图片输入 */
    val vision: Boolean = false,
    /** PDF 文档输入 */
    val pdf: Boolean = false,
    /** 音频输入（input_audio），Anthropic 协议不支持 */
    val audio: Boolean = false,
    /** 原生视频输入（Chat Completions 的 video_url），仅部分模型/协议支持 */
    val video: Boolean = false,
    /** 推理 / 思考模型 */
    val reasoning: Boolean = false,
    val contextWindow: Int? = null,
    val maxOutput: Int? = null,
    /** 原始 JSON 参数对象，请求时原样合并进请求体 */
    val params: String = "{}",
) {
    val displayName: String get() = name.ifBlank { id }
}

fun ModelConfig.supports(type: AttachmentType, protocol: ApiProtocol): Boolean = when (type) {
    AttachmentType.IMAGE -> vision
    AttachmentType.PDF -> pdf
    AttachmentType.AUDIO -> audio && protocol != ApiProtocol.ANTHROPIC
    AttachmentType.VIDEO -> video && protocol == ApiProtocol.OPENAI_CHAT
    AttachmentType.TEXT -> true
}

/** 每项: (名称, 是否支持) */
fun ModelConfig.capabilityFlags(protocol: ApiProtocol): List<Pair<String, Boolean>> = listOf(
    "图片" to supports(AttachmentType.IMAGE, protocol),
    "PDF" to supports(AttachmentType.PDF, protocol),
    "音频" to supports(AttachmentType.AUDIO, protocol),
    "视频" to supports(AttachmentType.VIDEO, protocol),
    "推理" to reasoning,
)

@Serializable
data class ProviderConfig(
    val id: String,
    val name: String,
    val protocol: ApiProtocol = ApiProtocol.OPENAI_CHAT,
    val baseUrl: String = "",
    val enabled: Boolean = true,
    /** 额外请求头 */
    val headers: Map<String, String> = emptyMap(),
    val models: List<ModelConfig> = emptyList(),
    val builtin: Boolean = false,
    /** 由插件注册的提供商预设所属插件 id；普通提供商为空 */
    val pluginId: String = "",
    /** 插件自定义协议 id（非空时由插件协议适配器负责请求与流解析，protocol 字段仅作回退显示） */
    val pluginProtocolId: String = "",
) {
    val protocolEndpoint: String
        get() = protocol.endpoint
}

@Serializable
enum class AttachmentType { IMAGE, PDF, AUDIO, VIDEO, TEXT }

@Serializable
data class Attachment(
    val id: String = newId(),
    val type: AttachmentType,
    val name: String = "",
    val mime: String = "",
    /** 本地附件文件路径（TEXT 类型可为空，内容在 text 中） */
    val path: String = "",
    val text: String? = null,
    val sizeBytes: Long = 0,
    val durationMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
)

@Serializable
data class Usage(
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val totalTokens: Int = 0,
    val reasoningTokens: Int = 0,
    val cachedTokens: Int = 0,
) {
    val isEmpty: Boolean get() = inputTokens == 0 && outputTokens == 0 && totalTokens == 0
}

@Serializable
enum class Role { USER, ASSISTANT }

@Serializable
data class ChatMessage(
    val id: String = newId(),
    val role: Role,
    val content: String = "",
    val reasoning: String = "",
    /** 助手消息：调用 reply 之前模型输出的普通文字（界面默认折叠展示） */
    val processText: String = "",
    val attachments: List<Attachment> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val modelId: String = "",
    val providerName: String = "",
    val usage: Usage? = null,
    val error: String? = null,
    val stopped: Boolean = false,
    /** 用户消息：发送这一轮时是否强制联网搜索 */
    val webSearchRequested: Boolean = false,
    /** 助手消息：本轮强制联网搜索的检索词、来源与错误信息 */
    val search: WebSearchData? = null,
    /** 助手消息：模型在本轮请求的工具调用 */
    val toolCalls: List<ToolCall> = emptyList(),
    /** 助手消息：本轮工具执行记录（含生成的图表与 view-assets 图像） */
    val toolRuns: List<ToolRun> = emptyList(),
    /** 助手消息：整轮工作过程耗时（毫秒），在该轮结束时写入最后一条助手消息 */
    val turnDurationMs: Long = 0,
)

/** 上下文摘要：自动/手动把更早的消息压缩成的可追溯纪要（原文仍完整保存在本地会话中） */
@Serializable
data class ContextSummary(
    /** 摘要覆盖到的最后一条消息 id（含） */
    val coveredUntilMessageId: String = "",
    /** 摘要覆盖的消息条数（从头开始连续计数，消息 id 失效时回退使用） */
    val coveredCount: Int = 0,
    val text: String = "",
    val tokens: Int = 0,
    val model: String = "",
    val updatedAt: Long = 0,
)

/** 上下文诊断信息：最近一次请求的估算、真实用量与裁剪记录 */
@Serializable
data class ContextMeta(
    val lastEstimateTokens: Int = 0,
    val lastInputTokens: Int = 0,
    val compactedRounds: Int = 0,
    val droppedMessageIds: List<String> = emptyList(),
)

@Serializable
data class ChatSession(
    val id: String = newId(),
    val title: String = "新对话",
    val systemPrompt: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val messages: List<ChatMessage> = emptyList(),
    /** 会话级联网搜索模式（禁止 / 按需 / 强制） */
    val searchMode: SearchMode = SearchMode.AUTO,
    /** 会话级工具开关：决定本会话中模型可使用哪些工具 */
    val toolDrawSvg: Boolean = true,
    val toolDrawChart: Boolean = true,
    val toolDrawFlow: Boolean = true,
    val toolViewAssets: Boolean = true,
    /** 会话级工具开关：run_js 计算器 */
    val toolRunJs: Boolean = true,
    /** 会话级工具开关：原生问用户工具 ask_user（阻塞式对话框，预设选项 + 自定义文本） */
    val toolAskUser: Boolean = true,
    /** 会话级工具开关：历史上下文回看 recall_context（从本地原文按关键词检索片段） */
    val toolRecallContext: Boolean = true,
    /** 会话级工具调用方式：两者皆允许 / 仅 JS（run_js 内 SDK）/ 仅一般调用 */
    val toolCallMode: ToolCallMode = ToolCallMode.BOTH,
    /** 是否要求最终答复必须走 draft → reply 工作流（默认勾选；关闭时普通文本直接作为答复） */
    val requireDraftMode: Boolean = true,
    /** 更早对话的压缩纪要（不改变原文） */
    val contextSummary: ContextSummary? = null,
    /** 上下文诊断与裁剪记录 */
    val contextMeta: ContextMeta = ContextMeta(),
)

@Serializable
data class SessionMeta(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messageCount: Int,
    val tokens: Int,
    val preview: String,
)

/** 会话级工具调用方式：两者皆允许 / 仅 JS 调用（run_js + aict SDK）/ 仅一般调用（关闭 SDK） */
@Serializable
enum class ToolCallMode(val label: String, val title: String, val desc: String) {
    BOTH("两者", "两者皆允许", "工具既可被直接调用，也可在 run_js 内通过 aict SDK 调用（默认）"),
    JS_ONLY("仅 JS", "仅 JS 调用", "只把 run_js 发给模型；绘图与草稿工作流工具只能在 JS 内通过 aict 调用"),
    DIRECT_ONLY("仅一般", "仅一般调用", "只允许常规工具调用；run_js 仅作计算器，不提供 aict SDK"),
}

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
enum class SearchMode(val label: String) {
    OFF("禁止"),
    AUTO("按需"),
    FORCE("强制"),
}

@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    /** 使用自定义主题色（覆盖动态取色） */
    val customColorEnabled: Boolean = false,
    /** 自定义主色 ARGB（如 0xFF6750A4） */
    val customColor: Long = 0xFF6750A4,
    val globalSystemPrompt: String = "",
    val currentProviderId: String? = null,
    val currentModelId: String? = null,
    /** 联网搜索模式：禁止 / 按需（工具调用）/ 强制（先搜索再回答） */
    val searchMode: SearchMode = SearchMode.AUTO,
    /** 当前使用的搜索服务 id（DeepSeek 搜索 / Tavily） */
    val searchProviderId: String? = null,
    /** 工具开关（旧版全局字段，仅用于兼容历史配置；实际以会话级设置为准） */
    val toolDrawSvg: Boolean = true,
    val toolDrawChart: Boolean = true,
    val toolDrawFlow: Boolean = true,
    val toolViewAssets: Boolean = true,
    /** 旧版全局字段，仅用于兼容；实际以会话级设置为准 */
    val toolRunJs: Boolean = true,
    /** 会话级工具开关：原生问用户工具 ask_user（阻塞式对话框，预设选项 + 自定义文本） */
    val toolAskUser: Boolean = true,
    /** 会话级工具开关：历史上下文回看 recall_context */
    val toolRecallContext: Boolean = true,
    val toolCallMode: ToolCallMode = ToolCallMode.BOTH,
    /** 首次提问后由 AI 自动生成会话标题 */
    val aiGenerateTitle: Boolean = true,
    /** 单次提问内最多连续执行多少轮工具调用（1–100，默认 20），可在 设置 → 工具调用 调整 */
    val maxToolRounds: Int = 20,
    /** draft 模式下模型未调用 reply 时的自动重试次数（0–10，默认 3），可在 设置 → 工具调用 调整 */
    val draftReplyRetries: Int = 3,
    /** 上下文管理：超过硬阈值时自动把更早对话摘要压缩（软阈值先瘦身旧图片与工具结果） */
    val contextAutoCompact: Boolean = true,
    /** 上下文管理：始终完整保留的最近轮数（2–12，默认 6） */
    val contextKeepRecentRounds: Int = 6,
    /** 上下文管理：软阈值（可用输入预算的比例，默认 0.75），超过后瘦身旧附件/图像/工具结果 */
    val contextSoftRatio: Float = 0.75f,
    /** 上下文管理：硬阈值（可用输入预算的比例，默认 0.90），超过后摘要或整轮裁剪 */
    val contextHardRatio: Float = 0.90f,
    /** 上下文摘要使用的模型 id（空 = 跟随当前模型） */
    val contextSummaryModel: String = "",
    /** 上下文摘要使用的提供商 id（空 = 当前提供商；旧配置仅有模型 id 时仍按当前提供商解析） */
    val contextSummaryProviderId: String = "",
)

/** 上下文摘要实际使用的模型解析结果。 */
data class SummaryModelTarget(
    val provider: ProviderConfig,
    val model: ModelConfig,
    /** true = 用户显式指定；false = 跟随当前模型或指定项失效后的回退 */
    val explicit: Boolean,
)

/**
 * 解析摘要模型：
 * - `contextSummaryModel` 为空 → 跟随当前模型；
 * - 指定了 `contextSummaryProviderId` → 在该提供商内按 id 或名称查找；
 * - 仅指定模型 id（旧配置/手动写入）→ 在当前提供商内查找；
 * - 找不到时回退到当前模型，保证摘要不会因配置失效而中断。
 */
fun resolveSummaryModel(
    providers: List<ProviderConfig>,
    settings: AppSettings,
    currentProvider: ProviderConfig? = null,
    currentModel: ModelConfig? = null,
): SummaryModelTarget? {
    val curProvider = currentProvider ?: providers.firstOrNull { it.id == settings.currentProviderId } ?: return null
    val curModel = currentModel ?: curProvider.models.firstOrNull { it.id == settings.currentModelId }
        ?: curProvider.models.firstOrNull() ?: return null
    val wantedModel = settings.contextSummaryModel.trim()
    if (wantedModel.isEmpty()) return SummaryModelTarget(curProvider, curModel, false)
    val wantedProviderId = settings.contextSummaryProviderId.trim()
    val provider = if (wantedProviderId.isEmpty()) curProvider else providers.firstOrNull { it.id == wantedProviderId }
    val model = provider?.models?.firstOrNull { it.id == wantedModel || it.name == wantedModel }
    return if (provider != null && model != null) SummaryModelTarget(provider, model, true)
    else SummaryModelTarget(curProvider, curModel, false)
}

@Serializable
data class StoredConfig(
    val version: Int = 3,
    val providers: List<ProviderConfig> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val searchProviders: List<SearchProviderConfig> = emptyList(),
)

// ---------------- 导出 / 导入 ----------------

@Serializable
data class ExportAttachment(
    val type: AttachmentType,
    val name: String = "",
    val mime: String = "",
    val text: String? = null,
    /** base64 编码的文件内容 */
    val data: String? = null,
    val sizeBytes: Long = 0,
    val durationMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
)

@Serializable
data class ExportMessage(
    val id: String,
    val role: Role,
    val content: String = "",
    val reasoning: String = "",
    val processText: String = "",
    val createdAt: Long = 0,
    val modelId: String = "",
    val providerName: String = "",
    val usage: Usage? = null,
    val stopped: Boolean = false,
    val error: String? = null,
    val attachments: List<ExportAttachment> = emptyList(),
    val webSearchRequested: Boolean = false,
    val search: WebSearchData? = null,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolRuns: List<ToolRun> = emptyList(),
    val turnDurationMs: Long = 0,
)

// ---------------- 工具调用 ----------------

@Serializable
data class ToolCall(
    val id: String = "",
    val name: String = "",
    val arguments: String = "",
)

@Serializable
data class ToolAsset(
    val id: String = newId(),
    val kind: String = "svg",
    val title: String = "",
    val svg: String = "",
    val summary: String = "",
)

@Serializable
data class ToolRun(
    val id: String = newId(),
    val name: String = "",
    val arguments: String = "",
    /** running / done / error */
    val status: String = "done",
    /** 返回给模型的文本结果 */
    val resultText: String = "",
    val error: String? = null,
    val search: WebSearchData? = null,
    val asset: ToolAsset? = null,
    val viewingAssetId: String? = null,
    /** view-assets 渲染出的 PNG（base64），用于回传给视觉模型 */
    val imagePng: String? = null,
)

// ---------------- 联网搜索 ----------------

@Serializable
enum class SearchProviderKind(val label: String) {
    DEEPSEEK("DeepSeek 搜索"),
    TAVILY("Tavily"),
}

@Serializable
data class SearchProviderConfig(
    val id: String,
    val kind: SearchProviderKind,
    val name: String,
    /** 完整的搜索端点 URL */
    val baseUrl: String,
    /** 每次搜索返回的结果条数（1–20） */
    val maxResults: Int = 5,
    /** 额外请求参数 JSON，会原样合并进请求体 */
    val params: String = "{}",
)

@Serializable
data class SearchResult(
    val title: String = "",
    val url: String = "",
    /** 用于界面展示的短摘要 */
    val snippet: String = "",
    /** 用于注入模型上下文的正文/长摘要 */
    val content: String = "",
    val siteName: String = "",
    val publishedDate: String = "",
)

@Serializable
data class WebSearchData(
    val providerId: String = "",
    val providerName: String = "",
    val query: String = "",
    val results: List<SearchResult> = emptyList(),
    val error: String? = null,
    val durationMs: Long = 0,
)

@Serializable
data class ExportSession(
    val id: String,
    val title: String,
    val systemPrompt: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val messages: List<ExportMessage> = emptyList(),
    val searchMode: SearchMode = SearchMode.AUTO,
    val toolDrawSvg: Boolean = true,
    val toolDrawChart: Boolean = true,
    val toolDrawFlow: Boolean = true,
    val toolViewAssets: Boolean = true,
    val toolRunJs: Boolean = true,
    /** 会话级工具开关：原生问用户工具 ask_user（阻塞式对话框，预设选项 + 自定义文本） */
    val toolAskUser: Boolean = true,
    /** 会话级工具开关：历史上下文回看 recall_context */
    val toolRecallContext: Boolean = true,
    val toolCallMode: ToolCallMode = ToolCallMode.BOTH,
    val requireDraftMode: Boolean = true,
    val contextSummary: ContextSummary? = null,
    val contextMeta: ContextMeta = ContextMeta(),
)

@Serializable
data class ExportBundle(
    val format: String = "ai-chat-terminal/export",
    val version: Int = 2,
    val exportedAt: Long = System.currentTimeMillis(),
    val sessions: List<ExportSession> = emptyList(),
)

/** 会话搜索命中项（标题与消息内容全文检索） */
data class SessionSearchHit(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messageCount: Int,
    /** 命中的消息条数 */
    val matchCount: Int,
    val titleMatched: Boolean = false,
    /** 第一条命中内容附近的片段 */
    val snippet: String = "",
)
