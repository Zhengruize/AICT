package com.aichat.terminal

import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.ToolCall
import com.aichat.terminal.data.ToolRun
import com.aichat.terminal.net.ApiClient
import com.aichat.terminal.tools.ToolSpec
import com.aichat.terminal.net.ChatRequest
import com.aichat.terminal.net.StreamEvent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class ApiClientTest {
    private val providerChat = ProviderConfig(
        id = "p",
        name = "P",
        protocol = ApiProtocol.OPENAI_CHAT,
        baseUrl = "https://api.example.com/v1",
    )
    private val providerResp = providerChat.copy(protocol = ApiProtocol.OPENAI_RESPONSES)
    private val providerAnth = providerChat.copy(protocol = ApiProtocol.ANTHROPIC)
    private val model = ModelConfig(id = "test-model")

    private fun req(provider: ProviderConfig, history: List<ChatMessage>, params: String = "{}"): ChatRequest =
        ChatRequest(provider, model.copy(params = params), "sk-test", "You are a test.", history)

    private fun user(content: String, atts: List<Attachment> = emptyList()) =
        ChatMessage(role = Role.USER, content = content, attachments = atts)

    private fun assistant(content: String) = ChatMessage(role = Role.ASSISTANT, content = content)

    private fun tempFile(name: String, bytes: ByteArray): File {
        val f = File.createTempFile("att_", "_$name")
        f.writeBytes(bytes)
        f.deleteOnExit()
        return f
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    @Test
    fun normalizeBaseHandlesSuffixes() {
        assertEquals("https://api.openai.com/v1", ApiClient.normalizeBase("https://api.openai.com/v1/"))
        assertEquals("https://api.openai.com/v1", ApiClient.normalizeBase("https://api.openai.com/v1/chat/completions"))
        assertEquals("https://api.openai.com/v1", ApiClient.normalizeBase("https://api.openai.com/v1/responses"))
        assertEquals("https://api.anthropic.com/v1", ApiClient.normalizeBase("https://api.anthropic.com/v1/messages"))
        assertEquals("https://api.deepseek.com/v1", ApiClient.normalizeBase(" https://api.deepseek.com/v1/models "))
    }

    @Test
    fun chatBodyTextAndParams() {
        val history = listOf(user("hi"), assistant("hello"), user("how are you"))
        val body = ApiClient.buildOpenAiChatBody(
            req(
                providerChat,
                history,
                """{"temperature":0.7,"max_tokens":128,"model":"hack","stream":false,"seed":42,"stream_options":{"include_usage":false}}""",
            ),
            includeStreamOptions = true,
        )
        assertEquals("test-model", body["model"]!!.jsonPrimitive.content)
        assertEquals(true, body["stream"]!!.jsonPrimitive.boolean)
        // params 可以覆盖 stream_options
        assertEquals(false, body["stream_options"]!!.jsonObject["include_usage"]!!.jsonPrimitive.boolean)
        val msgs = body["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(4, msgs.size)
        assertEquals("system", msgs[0]["role"]!!.jsonPrimitive.content)
        assertEquals("You are a test.", msgs[0]["content"]!!.jsonPrimitive.content)
        assertEquals("assistant", msgs[2]["role"]!!.jsonPrimitive.content)
        assertEquals("hello", msgs[2]["content"]!!.jsonPrimitive.content)
        assertEquals(0.7, body["temperature"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(128, body["max_tokens"]!!.jsonPrimitive.int)
        assertEquals(42, body["seed"]!!.jsonPrimitive.int)

        val body2 = ApiClient.buildOpenAiChatBody(req(providerChat, history), includeStreamOptions = true)
        assertEquals(true, body2["stream_options"]!!.jsonObject["include_usage"]!!.jsonPrimitive.boolean)
        val body3 = ApiClient.buildOpenAiChatBody(req(providerChat, history), includeStreamOptions = false)
        assertNull(body3["stream_options"])
        // 无 system prompt 时不生成 system 消息
        val noSys = ChatRequest(providerChat, model, "k", "", history)
        assertEquals(3, ApiClient.buildOpenAiChatBody(noSys, true)["messages"]!!.jsonArray.size)
    }

    @Test
    fun chatBodyMultimodalParts() {
        val img = tempFile("img.jpg", byteArrayOf(1, 2, 3, 4))
        val pdf = tempFile("doc.pdf", byteArrayOf(9, 8, 7))
        val wav = tempFile("rec.wav", byteArrayOf(5, 6))
        val mp4 = tempFile("v.mp4", byteArrayOf(7, 7))
        val atts = listOf(
            Attachment(type = AttachmentType.IMAGE, name = "img.jpg", mime = "image/jpeg", path = img.absolutePath),
            Attachment(type = AttachmentType.PDF, name = "doc.pdf", mime = "application/pdf", path = pdf.absolutePath),
            Attachment(type = AttachmentType.AUDIO, name = "rec.wav", mime = "audio/wav", path = wav.absolutePath),
            Attachment(type = AttachmentType.VIDEO, name = "v.mp4", mime = "video/mp4", path = mp4.absolutePath),
            Attachment(type = AttachmentType.TEXT, name = "note.txt", text = "hello file"),
        )
        val body = ApiClient.buildOpenAiChatBody(req(providerChat, listOf(user("描述这些", atts))), true)
        val msg = body["messages"]!!.jsonArray.map { it.jsonObject }.first { it["role"]!!.jsonPrimitive.content == "user" }
        val parts = msg["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("text", "image_url", "file", "input_audio", "video_url"), parts.map { it["type"]!!.jsonPrimitive.content })
        assertEquals(
            "data:image/jpeg;base64," + b64(byteArrayOf(1, 2, 3, 4)),
            parts[1]["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content,
        )
        assertEquals("doc.pdf", parts[2]["file"]!!.jsonObject["filename"]!!.jsonPrimitive.content)
        assertEquals(
            "data:application/pdf;base64," + b64(byteArrayOf(9, 8, 7)),
            parts[2]["file"]!!.jsonObject["file_data"]!!.jsonPrimitive.content,
        )
        assertEquals("wav", parts[3]["input_audio"]!!.jsonObject["format"]!!.jsonPrimitive.content)
        assertEquals(b64(byteArrayOf(5, 6)), parts[3]["input_audio"]!!.jsonObject["data"]!!.jsonPrimitive.content)
        assertEquals(
            "data:video/mp4;base64," + b64(byteArrayOf(7, 7)),
            parts[4]["video_url"]!!.jsonObject["url"]!!.jsonPrimitive.content,
        )
        val text = parts[0]["text"]!!.jsonPrimitive.content
        assertTrue(text.contains("描述这些"))
        assertTrue(text.contains("<file name=\"note.txt\">"))
        assertTrue(text.contains("hello file"))
    }

    @Test
    fun responsesBodyStructure() {
        val img = tempFile("i.jpg", byteArrayOf(3, 3))
        val pdf = tempFile("a.pdf", byteArrayOf(4, 4))
        val wav = tempFile("s.wav", byteArrayOf(1, 1))
        val history = listOf(
            user("q1"),
            assistant("a1"),
            user(
                "q2",
                listOf(
                    Attachment(type = AttachmentType.IMAGE, path = img.absolutePath, mime = "image/jpeg"),
                    Attachment(type = AttachmentType.PDF, path = pdf.absolutePath, name = "a.pdf"),
                    Attachment(type = AttachmentType.AUDIO, path = wav.absolutePath, name = "s.wav", mime = "audio/wav"),
                ),
            ),
        )
        val body = ApiClient.buildResponsesBody(
            req(providerResp, history, """{"max_output_tokens":256,"reasoning":{"effort":"high","summary":"auto"},"input":"hack"}"""),
        )
        assertEquals("You are a test.", body["instructions"]!!.jsonPrimitive.content)
        assertEquals("test-model", body["model"]!!.jsonPrimitive.content)
        assertEquals(true, body["stream"]!!.jsonPrimitive.boolean)
        assertEquals(256, body["max_output_tokens"]!!.jsonPrimitive.int)
        assertEquals("high", body["reasoning"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
        val input = body["input"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, input.size)
        assertEquals("q1", input[0]["content"]!!.jsonPrimitive.content)
        assertEquals("assistant", input[1]["role"]!!.jsonPrimitive.content)
        assertEquals("a1", input[1]["content"]!!.jsonPrimitive.content)
        val parts = input[2]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("input_text", "input_image", "input_file", "input_audio"), parts.map { it["type"]!!.jsonPrimitive.content })
        assertEquals(
            "data:image/jpeg;base64," + b64(byteArrayOf(3, 3)),
            parts[1]["image_url"]!!.jsonPrimitive.content,
        )
        assertEquals("input_file", parts[2]["type"]!!.jsonPrimitive.content)
        assertEquals("a.pdf", parts[2]["filename"]!!.jsonPrimitive.content)
        assertEquals("wav", parts[3]["input_audio"]!!.jsonObject["format"]!!.jsonPrimitive.content)

        // 没有 system prompt 时不带 instructions
        val noSys = ChatRequest(providerResp, model, "k", "", listOf(user("hi")))
        assertNull(ApiClient.buildResponsesBody(noSys)["instructions"])
    }

    @Test
    fun anthropicBodyStructureAndMerging() {
        val img = tempFile("i.jpg", byteArrayOf(8, 8, 8))
        val history = listOf(
            user("第一条"),
            user("第二条"),
            assistant("回复"),
            user("带图", listOf(Attachment(type = AttachmentType.IMAGE, path = img.absolutePath, mime = "image/jpeg"))),
        )
        val body = ApiClient.buildAnthropicBody(
            req(providerAnth, history, """{"temperature":0.5,"thinking":{"type":"enabled","budget_tokens":2048},"max_tokens":8192}"""),
        )
        assertEquals(8192, body["max_tokens"]!!.jsonPrimitive.int)
        assertEquals("You are a test.", body["system"]!!.jsonPrimitive.content)
        assertEquals("test-model", body["model"]!!.jsonPrimitive.content)
        assertEquals(2048, body["thinking"]!!.jsonObject["budget_tokens"]!!.jsonPrimitive.int)
        val msgs = body["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, msgs.size)
        assertEquals("user", msgs[0]["role"]!!.jsonPrimitive.content)
        assertEquals("第一条\n\n第二条", msgs[0]["content"]!!.jsonPrimitive.content)
        assertEquals("assistant", msgs[1]["role"]!!.jsonPrimitive.content)
        val blocks = (msgs[2]["content"] as JsonArray).map { it.jsonObject }
        assertEquals(2, blocks.size)
        assertEquals("image", blocks[0]["type"]!!.jsonPrimitive.content)
        assertEquals("base64", blocks[0]["source"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("image/jpeg", blocks[0]["source"]!!.jsonObject["media_type"]!!.jsonPrimitive.content)
        assertEquals(b64(byteArrayOf(8, 8, 8)), blocks[0]["source"]!!.jsonObject["data"]!!.jsonPrimitive.content)
        assertEquals("text", blocks[1]["type"]!!.jsonPrimitive.content)

        val body2 = ApiClient.buildAnthropicBody(ChatRequest(providerAnth, model, "k", "", listOf(user("hi"))))
        assertEquals(4096, body2["max_tokens"]!!.jsonPrimitive.int)
        assertNull(body2["system"])
        assertNull(body2["thinking"])
    }

    @Test
    fun chatStreamHandler() {
        val st = ApiClient.ChatStreamState()
        val evs = ArrayList<StreamEvent>()
        evs += ApiClient.handleChatPayload("""{"choices":[{"delta":{"reasoning_content":"先想"}}]}""", st)
        evs += ApiClient.handleChatPayload("""{"choices":[{"delta":{"content":"你好"}}]}""", st)
        evs += ApiClient.handleChatPayload("""{"choices":[{"delta":{},"finish_reason":"stop"}]}""", st)
        evs += ApiClient.handleChatPayload(
            """{"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15,"completion_tokens_details":{"reasoning_tokens":2},"prompt_tokens_details":{"cached_tokens":3}}}""",
            st,
        )
        evs += ApiClient.handleChatPayload("[DONE]", st)
        assertEquals(StreamEvent.Reasoning("先想"), evs[0])
        assertEquals(StreamEvent.Text("你好"), evs[1])
        assertEquals("stop", st.finish)
        assertNotNull(st.usage)
        assertEquals(15, st.usage!!.totalTokens)
        assertEquals(2, st.usage!!.reasoningTokens)
        assertEquals(3, st.usage!!.cachedTokens)
        assertTrue(st.done)

        val st2 = ApiClient.ChatStreamState()
        val err = ApiClient.handleChatPayload("""{"error":{"message":"bad key"}}""", st2)
        assertEquals(StreamEvent.Failure("bad key"), err[0])
        assertTrue(st2.done)

        // 兼容 reasoning 字段与流中意外 JSON
        val st3 = ApiClient.ChatStreamState()
        assertEquals(
            StreamEvent.Reasoning("r"),
            ApiClient.handleChatPayload("""{"choices":[{"delta":{"reasoning":"r"}}]}""", st3)[0],
        )
        assertTrue(ApiClient.handleChatPayload("not-json", st3).isEmpty())
    }

    @Test
    fun responsesStreamHandler() {
        val st = ApiClient.ResponsesStreamState()
        val evs = ArrayList<StreamEvent>()
        evs += ApiClient.handleResponsesPayload(
            "response.reasoning_summary_text.delta",
            """{"type":"response.reasoning_summary_text.delta","delta":"思考A"}""",
            st,
        )
        evs += ApiClient.handleResponsesPayload(
            "response.output_text.delta",
            """{"type":"response.output_text.delta","delta":"答案"}""",
            st,
        )
        evs += ApiClient.handleResponsesPayload(
            "response.completed",
            """{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":20,"output_tokens":9,"total_tokens":29,"output_tokens_details":{"reasoning_tokens":4},"input_tokens_details":{"cached_tokens":2}}}}""",
            st,
        )
        assertEquals(StreamEvent.Reasoning("思考A"), evs[0])
        assertEquals(StreamEvent.Text("答案"), evs[1])
        assertTrue(st.done)
        assertEquals("completed", st.finish)
        assertEquals(29, st.usage!!.totalTokens)
        assertEquals(4, st.usage!!.reasoningTokens)
        assertEquals(2, st.usage!!.cachedTokens)
        assertTrue(st.gotText && st.gotReasoning)
    }

    @Test
    fun responsesFallbackFromCompletedOutput() {
        val st = ApiClient.ResponsesStreamState()
        val payload =
            """{"type":"response.completed","response":{"status":"completed","output":[{"type":"reasoning","summary":[{"type":"summary_text","text":"推理摘要"}],"content":[{"type":"reasoning_text","text":"内部推理"}]},{"type":"message","role":"assistant","content":[{"type":"output_text","text":"完整回答"}]}],"usage":{"input_tokens":5,"output_tokens":7,"total_tokens":12,"prompt_tokens":5,"completion_tokens":7}}}"""
        val evs = ApiClient.handleResponsesPayload(null, payload, st)
        assertEquals(StreamEvent.Text("完整回答"), evs[0])
        assertEquals(StreamEvent.Reasoning("推理摘要\n\n内部推理"), evs[1])
        assertNotNull(st.usage)
        assertEquals(12, st.usage!!.totalTokens)
        assertTrue(st.done)
    }

    @Test
    fun responsesFailedEvent() {
        val st = ApiClient.ResponsesStreamState()
        val evs = ApiClient.handleResponsesPayload(
            "response.failed",
            """{"type":"response.failed","response":{"error":{"message":"quota exceeded"}}}""",
            st,
        )
        assertEquals(StreamEvent.Failure("quota exceeded"), evs[0])
        assertTrue(st.done)
    }

    @Test
    fun anthropicStreamHandler() {
        val st = ApiClient.AnthropicStreamState()
        val evs = ArrayList<StreamEvent>()
        evs += ApiClient.handleAnthropicPayload(
            "message_start",
            """{"type":"message_start","message":{"usage":{"input_tokens":100,"cache_read_input_tokens":20,"cache_creation_input_tokens":5,"output_tokens":1}}}""",
            st,
        )
        evs += ApiClient.handleAnthropicPayload(
            "content_block_delta",
            """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"让我想想"}}""",
            st,
        )
        evs += ApiClient.handleAnthropicPayload(
            "content_block_delta",
            """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"答案"}}""",
            st,
        )
        evs += ApiClient.handleAnthropicPayload(
            "message_delta",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":40}}""",
            st,
        )
        evs += ApiClient.handleAnthropicPayload("message_stop", """{"type":"message_stop"}""", st)

        assertTrue(evs.any { it == StreamEvent.Reasoning("让我想想") })
        assertTrue(evs.any { it == StreamEvent.Text("答案") })
        val last = evs.filterIsInstance<StreamEvent.UsageUpdate>().last().usage
        assertEquals(125, last.inputTokens)
        assertEquals(40, last.outputTokens)
        assertEquals(165, last.totalTokens)
        assertEquals(20, last.cachedTokens)
        assertEquals("end_turn", st.stopReason)
        assertTrue(st.done)

        val st2 = ApiClient.AnthropicStreamState()
        val e = ApiClient.handleAnthropicPayload(
            "error",
            """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""",
            st2,
        )
        assertEquals(StreamEvent.Failure("Overloaded"), e[0])
        assertTrue(st2.done)
    }

    @Test
    fun buildTurnsMergesConsecutiveRoles() {
        val turns = ApiClient.buildTurns(listOf(user("a"), user("b"), assistant("c"), assistant(""), user("d")))
        assertEquals(3, turns.size)
        assertEquals("a\n\nb", turns[0].text)
        assertEquals(Role.ASSISTANT, turns[1].role)
        assertEquals("c", turns[1].text)
        assertEquals("d", turns[2].text)

        val turns2 = ApiClient.buildTurns(listOf(user("x"), assistant(""), user("y")))
        assertEquals(1, turns2.size)
        assertEquals("x\n\ny", turns2[0].text)
    }
    @Test
    fun toolDefinitionsAndToolHistoryBuiltForAllProtocols() {
        val spec = ToolSpec(
            name = "draw-svg",
            description = "draw",
            parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") { putJsonObject("svg") { put("type", "string") } }
            },
        )
        val call = ToolCall(id = "call_1", name = "draw-svg", arguments = """{"svg":"<svg/>"}""")
        val run = ToolRun(
            id = "call_1",
            name = "draw-svg",
            arguments = call.arguments,
            status = "done",
            resultText = "已生成图片",
            imagePng = "iVBORw0KGgo=",
        )
        val history = listOf(
            user("画一张图"),
            ChatMessage(role = Role.ASSISTANT, content = "", toolCalls = listOf(call), toolRuns = listOf(run)),
            user("继续"),
        )
        val request = ChatRequest(providerChat, model, "sk-test", "sys", history, tools = listOf(spec))

        // Chat Completions
        val chat = ApiClient.buildOpenAiChatBody(request, true)
        val chatTools = chat["tools"]!!.jsonArray.map { it.jsonObject }
        assertEquals("function", chatTools[0]["type"]!!.jsonPrimitive.content)
        assertEquals("draw-svg", chatTools[0]["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        val chatMsgs = chat["messages"]!!.jsonArray.map { it.jsonObject }
        val toolCallMsg = chatMsgs.first { it["role"]!!.jsonPrimitive.content == "assistant" }
        assertEquals("draw-svg", toolCallMsg["tool_calls"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        val toolMsg = chatMsgs.first { it["role"]!!.jsonPrimitive.content == "tool" }
        assertEquals("call_1", toolMsg["tool_call_id"]!!.jsonPrimitive.content)
        assertEquals("已生成图片", toolMsg["content"]!!.jsonPrimitive.content)
        // view-assets 图像作为紧随其后的 user 图片消息
        val imageUser = chatMsgs.first { it["role"]!!.jsonPrimitive.content == "user" && it["content"] is JsonArray }
        val imgUrl = imageUser["content"]!!.jsonArray
            .map { it.jsonObject }
            .first { it["type"]!!.jsonPrimitive.content == "image_url" }["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content
        assertTrue(imgUrl.startsWith("data:image/png;base64,"))

        // Responses
        val resp = ApiClient.buildResponsesBody(request.copy(provider = providerResp))
        val respTools = resp["tools"]!!.jsonArray.map { it.jsonObject }
        assertEquals("function", respTools[0]["type"]!!.jsonPrimitive.content)
        assertEquals("draw-svg", respTools[0]["name"]!!.jsonPrimitive.content)
        val input = resp["input"]!!.jsonArray.map { it.jsonObject }
        val fc = input.first { it["type"]?.jsonPrimitive?.content == "function_call" }
        assertEquals("call_1", fc["call_id"]!!.jsonPrimitive.content)
        assertEquals("draw-svg", fc["name"]!!.jsonPrimitive.content)
        val fco = input.first { it["type"]?.jsonPrimitive?.content == "function_call_output" }
        assertEquals("call_1", fco["call_id"]!!.jsonPrimitive.content)
        assertEquals("已生成图片", fco["output"]!!.jsonPrimitive.content)
        assertTrue(input.any { it["content"] is JsonArray && it["content"]!!.jsonArray.any { c -> c.jsonObject["type"]?.jsonPrimitive?.content == "input_image" } })

        // Anthropic
        val anth = ApiClient.buildAnthropicBody(request.copy(provider = providerAnth))
        val anthTools = anth["tools"]!!.jsonArray.map { it.jsonObject }
        assertEquals("draw-svg", anthTools[0]["name"]!!.jsonPrimitive.content)
        assertNotNull(anthTools[0]["input_schema"])
        val anthMsgs = anth["messages"]!!.jsonArray.map { it.jsonObject }
        val assistantUse = anthMsgs.first { m ->
            m["role"]!!.jsonPrimitive.content == "assistant" && m["content"] is JsonArray &&
                m["content"]!!.jsonArray.any { it.jsonObject["type"]!!.jsonPrimitive.content == "tool_use" }
        }
        val toolUse = assistantUse["content"]!!.jsonArray.map { it.jsonObject }.first { it["type"]!!.jsonPrimitive.content == "tool_use" }
        assertEquals("call_1", toolUse["id"]!!.jsonPrimitive.content)
        assertEquals("draw-svg", toolUse["name"]!!.jsonPrimitive.content)
        val toolResultMsg = anthMsgs.first { m ->
            m["role"]!!.jsonPrimitive.content == "user" && m["content"] is JsonArray &&
                m["content"]!!.jsonArray.any { it.jsonObject["type"]!!.jsonPrimitive.content == "tool_result" }
        }
        val tr = toolResultMsg["content"]!!.jsonArray.map { it.jsonObject }.first { it["type"]!!.jsonPrimitive.content == "tool_result" }
        assertEquals("call_1", tr["tool_use_id"]!!.jsonPrimitive.content)
        assertTrue(tr["content"]!!.jsonArray.any { it.jsonObject["type"]!!.jsonPrimitive.content == "image" })
    }

    @Test
    fun streamToolCallParsingForAllProtocols() {
        // Chat Completions delta.tool_calls
        val chatSt = ApiClient.ChatStreamState()
        ApiClient.handleChatPayload(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_a","type":"function","function":{"name":"draw-svg","arguments":"{\"svg\":"}}]}}]}""",
            chatSt,
        )
        ApiClient.handleChatPayload(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"<svg/>\"}"}}]},"finish_reason":"tool_calls"}]}""",
            chatSt,
        )
        val chatCall = chatSt.toolCalls[0]!!.build()
        assertEquals("call_a", chatCall.id)
        assertEquals("draw-svg", chatCall.name)
        assertEquals("""{"svg":"<svg/>"}""", chatCall.arguments)

        // Responses SSE
        val respSt = ApiClient.ResponsesStreamState()
        ApiClient.handleResponsesPayload(
            "response.output_item.added",
            """{"type":"response.output_item.added","item":{"type":"function_call","id":"fc_1","call_id":"call_b","name":"websearch","arguments":""}}""",
            respSt,
        )
        ApiClient.handleResponsesPayload(
            "response.function_call_arguments.delta",
            """{"type":"response.function_call_arguments.delta","item_id":"fc_1","delta":"{\"query\":\"news\"}"}""",
            respSt,
        )
        val respEvents = ApiClient.handleResponsesPayload(
            "response.completed",
            """{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":5,"output_tokens":2,"total_tokens":7},"output":[{"type":"function_call","id":"fc_1","call_id":"call_b","name":"websearch","arguments":"{\"query\":\"news\"}"}]}}""",
            respSt,
        )
        val respCalls = respEvents.filterIsInstance<StreamEvent.ToolCalls>().single().calls
        assertEquals(1, respCalls.size)
        assertEquals("call_b", respCalls[0].id)
        assertEquals("websearch", respCalls[0].name)
        assertEquals("""{"query":"news"}""", respCalls[0].arguments)

        // Anthropic content_block_start + input_json_delta
        val anthSt = ApiClient.AnthropicStreamState()
        ApiClient.handleAnthropicPayload(
            "content_block_start",
            """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_1","name":"draw-chart","input":{}}}""",
            anthSt,
        )
        ApiClient.handleAnthropicPayload(
            "content_block_delta",
            """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"chart_type\":\"bar\""}}""",
            anthSt,
        )
        ApiClient.handleAnthropicPayload(
            "content_block_delta",
            """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":",\"labels\":[\"A\"],\"series\":[]}"}}""",
            anthSt,
        )
        val anthCall = anthSt.toolCalls[1]!!.build()
        assertEquals("toolu_1", anthCall.id)
        assertEquals("draw-chart", anthCall.name)
        assertTrue(anthCall.arguments.contains("\"chart_type\":\"bar\""))
    }

}
