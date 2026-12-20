package com.aichat.terminal

import androidx.compose.ui.graphics.Color
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.CapabilityInference
import com.aichat.terminal.data.ExportAttachment
import com.aichat.terminal.data.ExportBundle
import com.aichat.terminal.data.ExportMessage
import com.aichat.terminal.data.ExportSession
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.Presets
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.SearchProviderKind
import com.aichat.terminal.data.StoredConfig
import com.aichat.terminal.data.Usage
import com.aichat.terminal.data.supports
import com.aichat.terminal.ui.components.MdBlock
import com.aichat.terminal.ui.components.TableAlign
import com.aichat.terminal.ui.components.buildInlineContent
import com.aichat.terminal.ui.components.parseMarkdown
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test
    fun capabilityInference() {
        val dsFlash = CapabilityInference.infer("deepseek-flash", ApiProtocol.OPENAI_CHAT)
        assertTrue(dsFlash.vision)
        assertTrue(dsFlash.reasoning)
        assertEquals(1_000_000, dsFlash.contextWindow)
        assertEquals(393_216, dsFlash.maxOutput)

        val dsPro = CapabilityInference.infer("deepseek-v4-pro", ApiProtocol.OPENAI_CHAT)
        assertTrue(dsPro.reasoning)
        assertFalse(dsPro.vision)

        // 旧别名仍可被推断：deepseek-chat 纯文本，reasoner 具备推理
        val dsChat = CapabilityInference.infer("deepseek-chat", ApiProtocol.OPENAI_CHAT)
        assertFalse(dsChat.vision)
        assertFalse(dsChat.reasoning)

        val dsR = CapabilityInference.infer("deepseek-reasoner", ApiProtocol.OPENAI_CHAT)
        assertTrue(dsR.reasoning)
        assertFalse(dsR.vision)

        val agnes = CapabilityInference.infer("agnes-3.0-flash", ApiProtocol.OPENAI_CHAT)
        assertTrue(agnes.vision)
        assertTrue(agnes.reasoning)

        val claude = CapabilityInference.infer("claude-sonnet-4-5", ApiProtocol.ANTHROPIC)
        assertTrue(claude.vision)
        assertTrue(claude.pdf)
        assertTrue(claude.reasoning)
        assertEquals(200_000, claude.contextWindow)

        val audio = CapabilityInference.infer("gpt-4o-audio-preview", ApiProtocol.OPENAI_CHAT)
        assertTrue(audio.audio)
        assertTrue(audio.vision)
        assertFalse(CapabilityInference.infer("gpt-4o-audio-preview", ApiProtocol.ANTHROPIC).audio)

        val embed = CapabilityInference.infer("text-embedding-3-small", ApiProtocol.OPENAI_CHAT)
        assertFalse(embed.vision)
        assertFalse(embed.reasoning)

        val qwenVl = CapabilityInference.infer("qwen2.5-vl-72b-instruct", ApiProtocol.OPENAI_CHAT)
        assertTrue(qwenVl.vision)
    }

    @Test
    fun presetsContainRequiredProviders() {
        val presets = Presets.defaultProviders()
        val agnes = presets.first { it.id == Presets.AGNES_ID }
        val deepseek = presets.first { it.id == Presets.DEEPSEEK_ID }
        assertEquals("https://api.agnes-ai.cn/v1", agnes.baseUrl)
        assertEquals("https://api.deepseek.com/v1", deepseek.baseUrl)
        assertEquals(ApiProtocol.OPENAI_CHAT, agnes.protocol)
        val flash = agnes.models.first { it.id == "agnes-3.0-flash" }
        assertTrue(flash.vision)
        assertTrue(flash.video)
        assertTrue(flash.reasoning)
        // DeepSeek 预置模型跟随官方当前列表（2026-12）：deepseek-flash / deepseek-v4-pro
        val dsFlash = deepseek.models.first { it.id == "deepseek-flash" }
        assertTrue(dsFlash.vision)
        assertTrue(dsFlash.reasoning)
        assertEquals(1_000_000, dsFlash.contextWindow)
        assertEquals(393_216, dsFlash.maxOutput)
        val dsPro = deepseek.models.first { it.id == "deepseek-v4-pro" }
        assertTrue(dsPro.reasoning)
        assertFalse(dsPro.vision)
        assertFalse(deepseek.models.any { it.id == "deepseek-chat" || it.id == "deepseek-reasoner" })
        assertTrue(Presets.templates.size >= 6)
        assertTrue(Presets.templates.any { it.protocol == ApiProtocol.OPENAI_RESPONSES })
        assertTrue(Presets.templates.any { it.protocol == ApiProtocol.ANTHROPIC })
        // 预置联网搜索服务
        val searches = Presets.defaultSearchProviders()
        assertEquals(2, searches.size)
        assertEquals("https://api.deepseek.com/v1/tools/search", searches.first { it.kind == SearchProviderKind.DEEPSEEK }.baseUrl)
        assertEquals("https://api.tavily.com/search", searches.first { it.kind == SearchProviderKind.TAVILY }.baseUrl)
        assertEquals(Presets.SEARCH_DEEPSEEK_ID, Presets.defaultSearchProviderId())
    }

    @Test
    fun configMigrationUpgradesDeepSeekAndSearch() {
        val old = StoredConfig(
            version = 1,
            providers = listOf(
                ProviderConfig(
                    id = Presets.DEEPSEEK_ID,
                    name = "DeepSeek",
                    protocol = ApiProtocol.OPENAI_CHAT,
                    baseUrl = "https://api.deepseek.com/v1",
                    builtin = true,
                    models = listOf(
                        ModelConfig(id = "deepseek-chat", name = "DeepSeek Chat", params = """{"temperature":0.5}"""),
                        ModelConfig(id = "deepseek-reasoner", name = "DeepSeek Reasoner", reasoning = true),
                        ModelConfig(id = "my-custom-model"),
                    ),
                ),
            ),
            settings = AppSettings(currentProviderId = Presets.DEEPSEEK_ID, currentModelId = "deepseek-chat"),
        )
        val migrated = Presets.migrateConfig(old)
        assertEquals(Presets.CONFIG_VERSION, migrated.version)
        val ds = migrated.providers.first { it.id == Presets.DEEPSEEK_ID }
        val flash = ds.models.first { it.id == "deepseek-flash" }
        assertTrue(flash.vision)
        assertTrue(flash.reasoning)
        assertEquals(1_000_000, flash.contextWindow)
        assertEquals("""{"temperature":0.5}""", flash.params)
        assertTrue(ds.models.any { it.id == "deepseek-v4-pro" && it.reasoning })
        assertTrue(ds.models.any { it.id == "my-custom-model" })
        assertFalse(ds.models.any { it.id == "deepseek-chat" || it.id == "deepseek-reasoner" })
        assertEquals("deepseek-flash", migrated.settings.currentModelId)
        assertEquals(2, migrated.searchProviders.size)
        assertEquals(Presets.SEARCH_DEEPSEEK_ID, migrated.settings.searchProviderId)
        // 幂等
        assertEquals(migrated, Presets.migrateConfig(migrated))
    }

    @Test
    fun attachmentSupportDependsOnProtocol() {
        val m = ModelConfig(id = "m", vision = true, pdf = true, audio = true, video = true)
        assertTrue(m.supports(AttachmentType.IMAGE, ApiProtocol.OPENAI_CHAT))
        assertTrue(m.supports(AttachmentType.PDF, ApiProtocol.ANTHROPIC))
        assertTrue(m.supports(AttachmentType.VIDEO, ApiProtocol.OPENAI_CHAT))
        assertFalse(m.supports(AttachmentType.VIDEO, ApiProtocol.OPENAI_RESPONSES))
        assertFalse(m.supports(AttachmentType.VIDEO, ApiProtocol.ANTHROPIC))
        assertFalse(m.supports(AttachmentType.AUDIO, ApiProtocol.ANTHROPIC))
        assertTrue(m.supports(AttachmentType.AUDIO, ApiProtocol.OPENAI_CHAT))
        assertTrue(m.supports(AttachmentType.TEXT, ApiProtocol.ANTHROPIC))
        val textOnly = ModelConfig(id = "t")
        assertFalse(textOnly.supports(AttachmentType.IMAGE, ApiProtocol.OPENAI_CHAT))
        assertTrue(textOnly.supports(AttachmentType.TEXT, ApiProtocol.OPENAI_CHAT))
    }

    @Test
    fun markdownParsing() {
        val md = "# 标题\n\n段落一\n第二行\n\n- 项目 A\n- 项目 B\n\n> 引用\n\n```kotlin\nval a = 1\nval b = 2\n```\n\n---\n\n结尾"
        val blocks = parseMarkdown(md)
        val h = blocks[0] as MdBlock.Heading
        assertEquals(1, h.level)
        assertEquals("标题", h.text)
        val p = blocks.first { it is MdBlock.Paragraph } as MdBlock.Paragraph
        assertEquals("段落一\n第二行", p.text)
        assertEquals(2, blocks.count { it is MdBlock.ListItem })
        assertEquals("•", (blocks.first { it is MdBlock.ListItem } as MdBlock.ListItem).marker)
        assertEquals(1, blocks.count { it is MdBlock.Quote })
        val code = blocks.first { it is MdBlock.Code } as MdBlock.Code
        assertEquals("kotlin", code.lang)
        assertEquals("val a = 1\nval b = 2", code.code)
        assertTrue(blocks.any { it is MdBlock.Divider })
        assertTrue(blocks.last() is MdBlock.Paragraph)

        // 未闭合的代码块（流式生成中）
        val open = parseMarkdown("```python\nprint(1)")
        assertEquals(1, open.size)
        assertTrue(open[0] is MdBlock.Code)
        assertEquals("print(1)", (open[0] as MdBlock.Code).code)

        // 有序列表 & 多级标题
        val blocks2 = parseMarkdown("## 二级\n1. 第一\n2. 第二")
        assertEquals(2, (blocks2[0] as MdBlock.Heading).level)
        assertEquals("1.", (blocks2[1] as MdBlock.ListItem).marker)
        assertEquals("第二", (blocks2[2] as MdBlock.ListItem).text)

        // 空文本
        assertTrue(parseMarkdown("").isEmpty())
    }

    @Test
    fun markdownTableAndMathParsing() {
        val md = "小结\n\n| 义项 | 说明 | 备注 |\n| --- | :---: | ---: |\n| 家乡、乡里 | 最常见义 | 1 |\n| 通\"向\" | 从前、过去 | \$x^2\$ |"
        val blocks = parseMarkdown(md)
        val t = blocks.filterIsInstance<MdBlock.Table>().single()
        assertEquals(listOf("义项", "说明", "备注"), t.headers)
        assertEquals(listOf(TableAlign.LEFT, TableAlign.CENTER, TableAlign.RIGHT), t.aligns)
        assertEquals(2, t.rows.size)
        assertEquals("通\"向\"", t.rows[1][0])
        assertEquals("从前、过去", t.rows[1][1])

        // 表格后紧跟的正文不能被吞进表格
        val blocks2 = parseMarkdown("| A | B |\n|---|---|\n| 1 | 2 |\n后文")
        assertTrue(blocks2.any { it is MdBlock.Table })
        assertEquals("后文", (blocks2.last() as MdBlock.Paragraph).text)

        // 竖线转义
        val escaped = parseMarkdown("| A | B |\n|---|---|\n| a \\| b | c |")
        val et = escaped.filterIsInstance<MdBlock.Table>().single()
        assertEquals("a | b", et.rows[0][0])

        // 块级公式：独占多行与单行
        val m1 = parseMarkdown("\$\$\n\\frac{a}{b}\n\$\$")
        assertEquals(1, m1.size)
        assertEquals("\\frac{a}{b}", (m1[0] as MdBlock.Math).latex)
        val m2 = parseMarkdown("\$\$E = mc^2\$\$")
        assertEquals("E = mc^2", (m2[0] as MdBlock.Math).latex)
        val m3 = parseMarkdown("\\[\na^2 + b^2 = c^2\n\\]")
        assertEquals("a^2 + b^2 = c^2", (m3[0] as MdBlock.Math).latex)

        // 引用内部递归块：列表、公式
        val q = parseMarkdown("> 引用文字\n> - 项目一\n> \$\$x^2\$\$")
        val quote = q.single() as MdBlock.Quote
        assertTrue(quote.blocks.any { it is MdBlock.Paragraph })
        assertTrue(quote.blocks.any { it is MdBlock.ListItem })
        assertTrue(quote.blocks.any { it is MdBlock.Math })

        // 行内公式：$...$、$$...$$、\(...\)；货币符号不误判
        val inline = buildInlineContent(
            "设 \$x^2 + y^2 = r^2\$，另有 \\(a+b\\) 与 \$\$c d\$\$，价格 \$5 和 \$10，未闭合 \$7",
            Color.Black,
            Color.Gray,
            Color.Black,
        )
        assertEquals(3, inline.math.size)
        assertEquals("x^2 + y^2 = r^2", inline.math[0].second)
        assertEquals("a+b", inline.math[1].second)
        assertEquals("c d", inline.math[2].second)
        assertTrue(inline.text.text.contains("价格 \$5 和 \$10"))
        // 代码块里的 $ 不解析
        val inCode = buildInlineContent("`\$x\$` 与 \$y\$", Color.Black, Color.Gray, Color.Black)
        assertEquals(1, inCode.math.size)
        assertEquals("y", inCode.math[0].second)
    }

    @Test
    fun exportBundleRoundTrip() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
        val bundle = ExportBundle(
            sessions = listOf(
                ExportSession(
                    id = "s1",
                    title = "测试",
                    systemPrompt = "sys",
                    createdAt = 1L,
                    updatedAt = 2L,
                    messages = listOf(
                        ExportMessage(
                            id = "m1",
                            role = Role.USER,
                            content = "hi",
                            attachments = listOf(
                                ExportAttachment(type = AttachmentType.IMAGE, name = "a.jpg", mime = "image/jpeg", data = "AQID"),
                            ),
                        ),
                        ExportMessage(
                            id = "m2",
                            role = Role.ASSISTANT,
                            content = "hello",
                            reasoning = "think",
                            usage = Usage(inputTokens = 1, outputTokens = 2, totalTokens = 3, reasoningTokens = 1, cachedTokens = 0),
                        ),
                    ),
                ),
            ),
        )
        val text = json.encodeToString(bundle)
        val back = json.decodeFromString<ExportBundle>(text)
        assertEquals(bundle, back)
        assertEquals("ai-chat-terminal/export", back.format)
        assertEquals(2, back.sessions[0].messages.size)
        assertEquals("AQID", back.sessions[0].messages[0].attachments[0].data)
    }
}
