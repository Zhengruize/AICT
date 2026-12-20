package com.aichat.terminal.net

import com.aichat.terminal.data.SearchProviderConfig
import com.aichat.terminal.data.SearchProviderKind
import com.aichat.terminal.data.SearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * 联网搜索客户端：
 * - DeepSeek 搜索 API：POST https://api.deepseek.com/v1/tools/search（Bearer 鉴权）
 * - Tavily Search API：POST https://api.tavily.com/search（Bearer 鉴权）
 */
object SearchClient {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun deepSeekEndpoint(input: String): String {
        val u = input.trim().trimEnd('/')
        if (u.isBlank()) return "https://api.deepseek.com/v1/tools/search"
        return when {
            u.endsWith("/tools/search") -> u
            u.endsWith("/v1") -> "$u/tools/search"
            else -> "$u/v1/tools/search"
        }
    }

    fun tavilyEndpoint(input: String): String {
        val u = input.trim().trimEnd('/')
        if (u.isBlank()) return "https://api.tavily.com/search"
        return if (u.endsWith("/search")) u else "$u/search"
    }

    internal fun buildBody(provider: SearchProviderConfig, query: String, oriQuestion: String?): JsonObject {
        val extra = ApiClient.parseParams(provider.params)
        val count = provider.maxResults.coerceIn(1, 20)
        val base = when (provider.kind) {
            SearchProviderKind.DEEPSEEK -> buildJsonObject {
                put("query", query)
                put("count", count)
                put("need_content", true)
                if (!oriQuestion.isNullOrBlank()) put("ori_question", oriQuestion)
            }
            SearchProviderKind.TAVILY -> buildJsonObject {
                put("query", query)
                put("max_results", count)
                put("search_depth", "basic")
                put("include_answer", false)
                put("include_raw_content", false)
            }
        }
        // 额外参数可覆盖除 query 外的任意字段
        return ApiClient.mergeParams(base, extra, setOf("query"))
    }

    private fun str(o: JsonObject, key: String): String =
        (o[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

    private fun clip(s: String, max: Int): String {
        val t = s.trim()
        return if (t.length > max) t.take(max).trimEnd() + "…" else t
    }

    internal fun hostOf(url: String): String = runCatching {
        (URI(url).host ?: "").removePrefix("www.")
    }.getOrDefault("")

    private fun parseDeepSeekResults(root: JsonObject): List<SearchResult> {
        val arr = root["results"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val url = str(o, "url")
            val title = str(o, "title")
            val snippet = str(o, "snippet")
            val summary = str(o, "summary")
            val content = str(o, "content")
            val site = str(o, "site_name").ifBlank { hostOf(url) }
            val date = str(o, "date")
            if (title.isBlank() && url.isBlank() && summary.isBlank() && snippet.isBlank()) return@mapNotNull null
            SearchResult(
                title = clip(title.ifBlank { site.ifBlank { url } }, 200),
                url = url,
                snippet = clip(summary.ifBlank { snippet }, 600),
                content = clip(content.ifBlank { summary.ifBlank { snippet } }, 2500),
                siteName = site,
                publishedDate = date,
            )
        }
    }

    private fun parseTavilyResults(root: JsonObject): List<SearchResult> {
        val out = ArrayList<SearchResult>()
        val answer = str(root, "answer")
        if (answer.isNotBlank()) {
            out.add(
                SearchResult(
                    title = "综合回答",
                    url = "",
                    snippet = clip(answer, 600),
                    content = clip(answer, 2500),
                    siteName = "Tavily",
                ),
            )
        }
        val arr = root["results"] as? JsonArray ?: return out
        for (el in arr) {
            val o = el as? JsonObject ?: continue
            val url = str(o, "url")
            val title = str(o, "title")
            val content = str(o, "content")
            val date = str(o, "published_date")
            if (title.isBlank() && url.isBlank() && content.isBlank()) continue
            val site = hostOf(url)
            out.add(
                SearchResult(
                    title = clip(title.ifBlank { site.ifBlank { url } }, 200),
                    url = url,
                    snippet = clip(content, 600),
                    content = clip(content, 2500),
                    siteName = site,
                    publishedDate = date,
                ),
            )
        }
        return out
    }

    internal fun parseResults(kind: SearchProviderKind, body: String): List<SearchResult> {
        val root = json.parseToJsonElement(body).jsonObject
        return when (kind) {
            SearchProviderKind.DEEPSEEK -> parseDeepSeekResults(root)
            SearchProviderKind.TAVILY -> parseTavilyResults(root)
        }
    }

    suspend fun search(
        provider: SearchProviderConfig,
        apiKey: String,
        query: String,
        oriQuestion: String? = null,
        onCall: (Call) -> Unit = {},
    ): Result<List<SearchResult>> = withContext(Dispatchers.IO) {
        try {
            if (query.isBlank()) throw IllegalArgumentException("搜索内容不能为空")
            if (apiKey.isBlank()) throw IllegalStateException("API Key 未设置")
            val url = when (provider.kind) {
                SearchProviderKind.DEEPSEEK -> deepSeekEndpoint(provider.baseUrl)
                SearchProviderKind.TAVILY -> tavilyEndpoint(provider.baseUrl)
            }
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${apiKey.trim()}")
                .header("Accept", "application/json")
                .post(buildBody(provider, query, oriQuestion).toString().toRequestBody(JSON_MEDIA))
                .build()
            val call = http.newCall(request)
            onCall(call)
            call.execute().use { resp ->
                val text = resp.body.string()
                if (!resp.isSuccessful) throw IllegalStateException(ApiClient.formatHttpError(resp.code, text))
                Result.success(parseResults(provider.kind, text))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 把搜索结果整理成适合注入 system prompt 的上下文块。
     * 每条结果编号与界面上的来源编号一致（[1]、[2]…），并限制总长度避免占用过多上下文。
     */
    fun buildContext(
        query: String,
        results: List<SearchResult>,
        providerName: String = "",
        maxChars: Int = 9000,
    ): String {
        if (results.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("【联网搜索结果】\n")
        sb.append("以下是针对用户最新问题、刚刚通过")
        if (providerName.isNotBlank()) sb.append("「").append(providerName).append("」")
        sb.append("获取的网页搜索结果，按相关度排序。\n")
        sb.append("回答要求：\n")
        sb.append("1. 优先依据这些搜索结果作答；涉及事实、时间或数据时，请在相应句末标注来源编号，例如 [1]。\n")
        sb.append("2. 如果搜索结果不足以回答问题，或与问题无关，请明确说明，不要编造来源。\n")
        sb.append("3. 不要复述本段说明，直接回答用户。\n")
        sb.append("用户问题：").append(query.replace(Regex("\\s+"), " ").trim().take(500)).append("\n\n")
        var included = 0
        for ((idx, r) in results.withIndex()) {
            val bodyText = r.content.ifBlank { r.snippet }.replace(Regex("\\s+"), " ").trim().take(1600)
            val block = buildString {
                append("[").append(idx + 1).append("] ").append(r.title.ifBlank { "（无标题）" }).append("\n")
                if (r.url.isNotBlank()) append("URL: ").append(r.url).append("\n")
                val meta = listOf(r.siteName, r.publishedDate).filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotEmpty()) append("来源: ").append(meta).append("\n")
                if (bodyText.isNotBlank()) append(bodyText).append("\n")
                append("\n")
            }
            if (included > 0 && sb.length + block.length > maxChars) break
            sb.append(block)
            included++
        }
        return sb.toString().trim()
    }
}
