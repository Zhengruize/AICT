package com.aichat.terminal

import com.aichat.terminal.data.SearchProviderConfig
import com.aichat.terminal.data.SearchProviderKind
import com.aichat.terminal.data.SearchResult
import com.aichat.terminal.net.SearchClient
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

class SearchClientTest {

    private val deepSeek = SearchProviderConfig(
        id = "deepseek-search",
        kind = SearchProviderKind.DEEPSEEK,
        name = "DeepSeek 搜索",
        baseUrl = "https://api.deepseek.com/v1/tools/search",
        maxResults = 5,
    )
    private val tavily = SearchProviderConfig(
        id = "tavily",
        kind = SearchProviderKind.TAVILY,
        name = "Tavily",
        baseUrl = "https://api.tavily.com/search",
        maxResults = 5,
    )

    @Test
    fun endpointsAreNormalized() {
        assertEquals("https://api.deepseek.com/v1/tools/search", SearchClient.deepSeekEndpoint(""))
        assertEquals("https://api.deepseek.com/v1/tools/search", SearchClient.deepSeekEndpoint("https://api.deepseek.com"))
        assertEquals("https://api.deepseek.com/v1/tools/search", SearchClient.deepSeekEndpoint("https://api.deepseek.com/v1/"))
        assertEquals("https://api.deepseek.com/v1/tools/search", SearchClient.deepSeekEndpoint("https://api.deepseek.com/v1/tools/search/"))
        assertEquals("https://api.tavily.com/search", SearchClient.tavilyEndpoint(""))
        assertEquals("https://api.tavily.com/search", SearchClient.tavilyEndpoint("https://api.tavily.com"))
        assertEquals("https://api.tavily.com/search", SearchClient.tavilyEndpoint("https://api.tavily.com/search"))
    }

    @Test
    fun bodyBuildsAndExtraParamsMerge() {
        val ds = SearchClient.buildBody(
            deepSeek.copy(maxResults = 7, params = """{"localization":"cn","query":"hack","need_content":false}"""),
            query = "DeepSeek 最新消息",
            oriQuestion = "原始问题",
        )
        assertEquals("DeepSeek 最新消息", ds["query"]!!.jsonPrimitive.content)
        assertEquals(7, ds["count"]!!.jsonPrimitive.int)
        assertEquals(false, ds["need_content"]!!.jsonPrimitive.boolean)
        assertEquals("cn", ds["localization"]!!.jsonPrimitive.content)
        assertEquals("原始问题", ds["ori_question"]!!.jsonPrimitive.content)

        val tv = SearchClient.buildBody(
            tavily.copy(maxResults = 4, params = """{"topic":"news","max_results":3,"search_depth":"advanced"}"""),
            query = "AI news",
            oriQuestion = null,
        )
        assertEquals("AI news", tv["query"]!!.jsonPrimitive.content)
        assertEquals(3, tv["max_results"]!!.jsonPrimitive.int)
        assertEquals("news", tv["topic"]!!.jsonPrimitive.content)
        assertEquals("advanced", tv["search_depth"]!!.jsonPrimitive.content)
    }

    @Test
    fun parseDeepSeekAndTavilyResults() {
        val dsBody = """
            {"results":[{"rerank_score":2.4,"title":"DeepSeek V4 发布","url":"https://example.com/ds",
            "snippet":"短摘要","summary":"长摘要内容","content":"网页正文","site_name":"Example News",
            "date":"2026-12-01T00:00:00+00:00"}]}
        """.trimIndent()
        val ds = SearchClient.parseResults(SearchProviderKind.DEEPSEEK, dsBody)
        assertEquals(1, ds.size)
        assertEquals("DeepSeek V4 发布", ds[0].title)
        assertEquals("https://example.com/ds", ds[0].url)
        assertEquals("长摘要内容", ds[0].snippet)
        assertEquals("网页正文", ds[0].content)
        assertEquals("Example News", ds[0].siteName)
        assertEquals("2026-12-01T00:00:00+00:00", ds[0].publishedDate)
        // 空结果
        assertTrue(SearchClient.parseResults(SearchProviderKind.DEEPSEEK, """{"results":[]}""").isEmpty())

        val tvBody = """
            {"answer":"综合答案","results":[
              {"title":"N1","url":"https://www.example.org/news","content":"新闻内容","published_date":"2026-12-19"},
              {"title":"N2","url":"https://b.com/x","content":"第二条","published_date":null}
            ]}
        """.trimIndent()
        val tv = SearchClient.parseResults(SearchProviderKind.TAVILY, tvBody)
        assertEquals(3, tv.size)
        assertEquals("综合回答", tv[0].title)
        assertEquals("综合答案", tv[0].content)
        assertEquals("example.org", tv[1].siteName)
        assertEquals("2026-12-19", tv[1].publishedDate)
        assertEquals("N2", tv[2].title)
        assertEquals("b.com", tv[2].siteName)
        assertEquals("", tv[2].publishedDate)
    }

    @Test
    fun deepSeekSearchHttpRoundTrip() = runBlocking {
        val auth = AtomicReference("")
        val body = AtomicReference("")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/tools/search") { ex ->
            auth.set(ex.requestHeaders.getFirst("Authorization"))
            body.set(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            val resp = """{"results":[{"title":"T1","url":"https://example.com/a","snippet":"短","summary":"长摘要","content":"正文","site_name":"Example","date":"2026-12-01T00:00:00+00:00"}]}"""
            val bytes = resp.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val provider = deepSeek.copy(baseUrl = "http://127.0.0.1:$port/v1")
            val res = SearchClient.search(provider, "sk-test", "测试查询", "完整问题")
            assertTrue(res.isSuccess)
            val list = res.getOrThrow()
            assertEquals(1, list.size)
            assertEquals("T1", list[0].title)
            assertEquals("Bearer sk-test", auth.get())
            val sent = Json.parseToJsonElement(body.get()).jsonObject
            assertEquals("测试查询", sent["query"]!!.jsonPrimitive.content)
            assertEquals(5, sent["count"]!!.jsonPrimitive.int)
            assertEquals(true, sent["need_content"]!!.jsonPrimitive.boolean)
            assertEquals("完整问题", sent["ori_question"]!!.jsonPrimitive.content)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun tavilySearchHttpRoundTripAndError() = runBlocking {
        val auth = AtomicReference("")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { ex ->
            auth.set(ex.requestHeaders.getFirst("Authorization"))
            ex.requestBody.readBytes()
            val path = ex.requestURI.path
            if (path == "/search") {
                val resp = """{"answer":"综合答案","results":[{"title":"N1","url":"https://www.example.org/news","content":"新闻内容","published_date":"2026-12-19"}]}"""
                val bytes = resp.toByteArray(Charsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        }
        server.start()
        try {
            val port = server.address.port
            val provider = tavily.copy(baseUrl = "http://127.0.0.1:$port")
            val res = SearchClient.search(provider, "tvly-test", "AI news")
            assertTrue(res.isSuccess)
            val list = res.getOrThrow()
            assertEquals(2, list.size)
            assertEquals("Bearer tvly-test", auth.get())
        } finally {
            server.stop(0)
        }

        val errServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        errServer.createContext("/search") { ex ->
            ex.requestBody.readBytes()
            val resp = """{"error":{"message":"Invalid API key"}}"""
            val bytes = resp.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(401, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        errServer.start()
        try {
            val port = errServer.address.port
            val res = SearchClient.search(tavily.copy(baseUrl = "http://127.0.0.1:$port/search"), "bad", "q")
            assertTrue(res.isFailure)
            val msg = res.exceptionOrNull()!!.message.orEmpty()
            assertTrue(msg.contains("HTTP 401"))
            assertTrue(msg.contains("Invalid API key"))
        } finally {
            errServer.stop(0)
        }
    }

    @Test
    fun contextBuilderNumbersSourcesAndLimits() {
        assertTrue(SearchClient.buildContext("q", emptyList()).isEmpty())
        val results = listOf(
            SearchResult(title = "标题A", url = "https://a.com", snippet = "摘要A", content = "正文内容 A"),
            SearchResult(title = "标题B", url = "https://b.com", content = "正文内容 B"),
        )
        val ctx = SearchClient.buildContext("我的问题", results, "DeepSeek 搜索")
        assertTrue(ctx.contains("【联网搜索结果】"))
        assertTrue(ctx.contains("DeepSeek 搜索"))
        assertTrue(ctx.contains("用户问题：我的问题"))
        assertTrue(ctx.contains("[1] 标题A"))
        assertTrue(ctx.contains("URL: https://a.com"))
        assertTrue(ctx.contains("正文内容 A"))
        assertTrue(ctx.contains("[2] 标题B"))
        assertTrue(ctx.contains("正文内容 B"))

        val limited = SearchClient.buildContext(
            "q",
            (1..5).map { SearchResult(title = "T$it", content = "x".repeat(800)) },
            maxChars = 1200,
        )
        assertTrue(limited.contains("[1] T1"))
        assertFalse(limited.contains("[5] T5"))
    }
}
