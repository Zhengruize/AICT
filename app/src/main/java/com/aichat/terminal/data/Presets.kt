package com.aichat.terminal.data

object Presets {
    const val AGNES_ID = "agnes-cn"
    const val DEEPSEEK_ID = "deepseek"
    const val AGNES_BASE = "https://api.agnes-ai.cn/v1"
    const val DEEPSEEK_BASE = "https://api.deepseek.com/v1"

    const val SEARCH_DEEPSEEK_ID = "deepseek-search"
    const val SEARCH_TAVILY_ID = "tavily"
    const val DEEPSEEK_SEARCH_BASE = "https://api.deepseek.com/v1/tools/search"
    const val TAVILY_SEARCH_BASE = "https://api.tavily.com/search"

    /** 当前配置结构版本：2 起包含联网搜索配置与新版 DeepSeek 模型 */
    const val CONFIG_VERSION = 2

    fun agnesModels(): List<ModelConfig> = listOf(
        ModelConfig(
            id = "agnes-3.0-flash",
            name = "Agnes 3.0 Flash",
            vision = true,
            video = true,
            reasoning = true,
            contextWindow = 512_000,
            maxOutput = 65_536,
        ),
        ModelConfig(
            id = "agnes-2.5-pro",
            name = "Agnes 2.5 Pro",
            vision = true,
            reasoning = true,
            contextWindow = 1_000_000,
            maxOutput = 65_536,
        ),
        ModelConfig(
            id = "agnes-2.5-flash",
            name = "Agnes 2.5 Flash",
            vision = true,
            reasoning = true,
            contextWindow = 512_000,
            maxOutput = 65_536,
        ),
    )

    /**
     * 依据 DeepSeek 官方模型页（2026-12）：
     * deepseek-flash → DeepSeek-V4.1-Flash，1M 上下文 / 384K 输出，支持思考模式与图像理解；
     * deepseek-v4-pro → DeepSeek-V4-Pro，1M 上下文 / 384K 输出，支持思考模式，不支持图像。
     * 旧的 deepseek-chat / deepseek-reasoner 别名已于 2026-07-24 停用。
     */
    fun deepseekModels(): List<ModelConfig> = listOf(
        ModelConfig(
            id = "deepseek-flash",
            name = "DeepSeek V4.1 Flash",
            vision = true,
            reasoning = true,
            contextWindow = 1_000_000,
            maxOutput = 393_216,
        ),
        ModelConfig(
            id = "deepseek-v4-pro",
            name = "DeepSeek V4 Pro",
            reasoning = true,
            contextWindow = 1_000_000,
            maxOutput = 393_216,
        ),
    )

    /** 首次启动时的联网搜索服务（API Key 需用户填写；DeepSeek 搜索可复用 DeepSeek 提供商的 Key） */
    fun defaultSearchProviders(): List<SearchProviderConfig> = listOf(
        SearchProviderConfig(
            id = SEARCH_DEEPSEEK_ID,
            kind = SearchProviderKind.DEEPSEEK,
            name = "DeepSeek 搜索",
            baseUrl = DEEPSEEK_SEARCH_BASE,
            maxResults = 5,
        ),
        SearchProviderConfig(
            id = SEARCH_TAVILY_ID,
            kind = SearchProviderKind.TAVILY,
            name = "Tavily",
            baseUrl = TAVILY_SEARCH_BASE,
            maxResults = 5,
        ),
    )

    fun defaultSearchProviderId(): String = SEARCH_DEEPSEEK_ID

    /**
     * 旧版本配置升级（幂等）：
     * 1. 内置 DeepSeek 提供商里的 deepseek-chat / deepseek-reasoner 替换为 deepseek-flash / deepseek-v4-pro
     *    （保留用户在原模型上设置的参数 JSON 与其它自定义模型），并映射当前选中的模型；
     * 2. 补齐联网搜索服务列表，并保证 searchProviderId 有效。
     */
    fun migrateConfig(cfg: StoredConfig): StoredConfig {
        var providers = cfg.providers
        var settings = cfg.settings
        if (cfg.version < 2) {
            providers = providers.map { p ->
                if (p.id == DEEPSEEK_ID && p.builtin && p.models.any { it.id == "deepseek-chat" || it.id == "deepseek-reasoner" }) {
                    val defaults = deepseekModels()
                    val flash = defaults.first { it.id == "deepseek-flash" }
                    val pro = defaults.first { it.id == "deepseek-v4-pro" }
                    val replaced = ArrayList<ModelConfig>()
                    for (m in p.models) {
                        when (m.id) {
                            "deepseek-chat" -> replaced.add(flash.copy(params = m.params))
                            "deepseek-reasoner" -> replaced.add(pro.copy(params = m.params))
                            else -> if (replaced.none { it.id == m.id }) replaced.add(m)
                        }
                    }
                    p.copy(models = replaced)
                } else {
                    p
                }
            }
            if (settings.currentProviderId == DEEPSEEK_ID) {
                settings = when (settings.currentModelId) {
                    "deepseek-chat" -> settings.copy(currentModelId = "deepseek-flash")
                    "deepseek-reasoner" -> settings.copy(currentModelId = "deepseek-v4-pro")
                    else -> settings
                }
            }
        }
        val defaults = defaultSearchProviders()
        val existing = cfg.searchProviders
        val merged = defaults.map { d -> existing.firstOrNull { it.id == d.id } ?: d } +
            existing.filter { e -> defaults.none { it.id == e.id } }
        val searchId = settings.searchProviderId?.takeIf { id -> merged.any { it.id == id } }
            ?: merged.firstOrNull()?.id
        return cfg.copy(
            version = CONFIG_VERSION,
            providers = providers,
            settings = settings.copy(searchProviderId = searchId),
            searchProviders = merged,
        )
    }

    /** 首次启动时的预置提供商 */
    fun defaultProviders(): List<ProviderConfig> = listOf(
        ProviderConfig(
            id = AGNES_ID,
            name = "Agnes CN",
            protocol = ApiProtocol.OPENAI_CHAT,
            baseUrl = AGNES_BASE,
            builtin = true,
            models = agnesModels(),
        ),
        ProviderConfig(
            id = DEEPSEEK_ID,
            name = "DeepSeek",
            protocol = ApiProtocol.OPENAI_CHAT,
            baseUrl = DEEPSEEK_BASE,
            builtin = true,
            models = deepseekModels(),
        ),
    )

    fun defaultProviderId(): String = AGNES_ID
    fun defaultModelId(): String = "agnes-3.0-flash"

    data class ProviderTemplate(
        val key: String,
        val name: String,
        val description: String,
        val protocol: ApiProtocol,
        val baseUrl: String,
        val models: List<ModelConfig>,
        val builtinId: String? = null,
    )

    val templates: List<ProviderTemplate> = listOf(
        ProviderTemplate(
            key = AGNES_ID,
            name = "Agnes CN（中国站）",
            description = "api.agnes-ai.cn · 预置 agnes-3.0-flash / 2.5-pro / 2.5-flash",
            protocol = ApiProtocol.OPENAI_CHAT,
            baseUrl = AGNES_BASE,
            models = agnesModels(),
            builtinId = AGNES_ID,
        ),
        ProviderTemplate(
            key = DEEPSEEK_ID,
            name = "DeepSeek",
            description = "api.deepseek.com · deepseek-flash / deepseek-v4-pro（1M 上下文）",
            protocol = ApiProtocol.OPENAI_CHAT,
            baseUrl = DEEPSEEK_BASE,
            models = deepseekModels(),
            builtinId = DEEPSEEK_ID,
        ),
        ProviderTemplate(
            key = "openai-chat",
            name = "OpenAI Chat Completions 兼容",
            description = "任意 /chat/completions 兼容服务（OpenAI、中转站、vLLM…）",
            protocol = ApiProtocol.OPENAI_CHAT,
            baseUrl = "https://api.openai.com/v1",
            models = emptyList(),
        ),
        ProviderTemplate(
            key = "openai-responses",
            name = "OpenAI Responses",
            description = "使用 /responses 端点",
            protocol = ApiProtocol.OPENAI_RESPONSES,
            baseUrl = "https://api.openai.com/v1",
            models = emptyList(),
        ),
        ProviderTemplate(
            key = "anthropic",
            name = "Anthropic Messages",
            description = "Claude 官方 API 或 Anthropic 兼容网关",
            protocol = ApiProtocol.ANTHROPIC,
            baseUrl = "https://api.anthropic.com/v1",
            models = listOf(
                ModelConfig(
                    id = "claude-sonnet-4-5",
                    name = "Claude Sonnet 4.5",
                    vision = true,
                    pdf = true,
                    reasoning = true,
                    contextWindow = 200_000,
                    maxOutput = 64_000,
                ),
                ModelConfig(
                    id = "claude-opus-4-1",
                    name = "Claude Opus 4.1",
                    vision = true,
                    pdf = true,
                    reasoning = true,
                    contextWindow = 200_000,
                    maxOutput = 32_000,
                ),
                ModelConfig(
                    id = "claude-haiku-4-5",
                    name = "Claude Haiku 4.5",
                    vision = true,
                    pdf = true,
                    reasoning = true,
                    contextWindow = 200_000,
                    maxOutput = 64_000,
                ),
            ),
        ),
        ProviderTemplate(
            key = "openrouter",
            name = "OpenRouter",
            description = "openrouter.ai/api/v1 · 聚合多家模型",
            protocol = ApiProtocol.OPENAI_CHAT,
            baseUrl = "https://openrouter.ai/api/v1",
            models = emptyList(),
        ),
        ProviderTemplate(
            key = "ollama",
            name = "Ollama（本地）",
            description = "http://127.0.0.1:11434/v1 · 本机运行的模型",
            protocol = ApiProtocol.OPENAI_CHAT,
            baseUrl = "http://127.0.0.1:11434/v1",
            models = emptyList(),
        ),
    )
}

object CapabilityInference {
    private val NON_VISION = listOf("text-embedding", "whisper", "tts", "dall-e", "moderation")

    private fun tokens(s: String): Set<String> =
        s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()

    /** 依据模型 ID 粗略推断能力，用户可在模型编辑里随时覆盖 */
    fun infer(modelId: String, protocol: ApiProtocol): ModelConfig {
        val s = modelId.lowercase()
        val t = tokens(s)

        val isClaude = s.contains("claude")
        val isAgnes = s.contains("agnes")
        val isGpt4oFamily = s.contains("gpt-4o") || s.contains("gpt-4.1") || s.contains("gpt-4.5") || s.contains("gpt-5") || s.contains("chatgpt-4o")
        val isDeepSeek = s.startsWith("deepseek")
        // DeepSeek V4.1 Flash / V4 Flash（已被路由到 V4.1 Flash）支持图像，Pro 与旧别名不支持
        val isDeepSeekVision = isDeepSeek && s.contains("flash")
        val isDeepSeekThinking = isDeepSeek && (s.contains("flash") || s.contains("v4-pro") || s.contains("reasoner") || s.contains("v4"))

        val hasVisionToken = t.any {
            it == "vl" || it == "vision" || it == "omni" || it == "multimodal" || it == "pixtral" || it == "internvl" || it == "llava" || it == "llava-onevision"
        }
        val vision = !NON_VISION.any { s.contains(it) } && (
            hasVisionToken || isClaude || isAgnes || isGpt4oFamily || isDeepSeekVision ||
                t.any { it == "o3" || it == "o4" } || s.contains("gpt-4-turbo") || s.contains("gpt-4-vision") ||
                s.contains("gemini") || s.contains("glm-4v") || s.contains("glm-4.5v") || s.contains("glm-4.6v") ||
                s.contains("kimi-latest") || s.contains("llama-4") || s.contains("llama-3.2") ||
                s.contains("doubao") && (s.contains("vision") || s.contains("1.5") || s.contains("1.6")) ||
                s.contains("step-1v") || s.contains("step-1o") || s.contains("yi-vision") || s.contains("minicpm-v") ||
                s.contains("qwen") && s.contains("omni")
            )

        val reasoning = t.any { it == "o1" || it == "o3" || it == "o4" || it == "r1" || it == "qwq" } ||
            isDeepSeekThinking ||
            s.contains("gpt-5") || s.contains("reasoner") || s.contains("thinking") || s.contains("reasoning") ||
            (isClaude && (s.contains("3-7") || s.contains("sonnet-4") || s.contains("opus-4") || s.contains("haiku-4"))) ||
            (isAgnes && (s.contains("2.5") || s.contains("3.0"))) ||
            s.contains("qwen3") || s.contains("glm-z1") || s.contains("glm-4.5") || s.contains("glm-4.6") ||
            s.contains("kimi-k2") || s.contains("grok-3-mini") || s.contains("grok-4") || s.contains("magistral") ||
            s.contains("minimax-m1") || s.contains("minimax-m2") || s.contains("ernie-x1") || s.contains("seed-oss") || s.contains("step-3")

        val pdf = vision && (isClaude || isGpt4oFamily || s.contains("gemini"))

        val audio = protocol != ApiProtocol.ANTHROPIC && (s.contains("audio") || s.contains("omni"))

        val contextWindow = when {
            s.contains("gemini") -> 1_000_000
            isClaude -> 200_000
            isDeepSeek -> 1_000_000
            isGpt4oFamily -> 128_000
            else -> null
        }

        val maxOutput = when {
            isClaude -> 64_000
            isDeepSeek -> 393_216
            else -> null
        }

        return ModelConfig(
            id = modelId,
            vision = vision,
            pdf = pdf,
            audio = audio,
            video = false,
            reasoning = reasoning,
            contextWindow = contextWindow,
            maxOutput = maxOutput,
        )
    }
}
