package com.aichat.terminal

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.ThemeMode
import com.aichat.terminal.data.ToolAsset
import com.aichat.terminal.data.ToolRun
import com.aichat.terminal.data.Usage
import com.aichat.terminal.ui.components.AssistantTurnItem
import com.aichat.terminal.ui.components.MessageItem
import com.aichat.terminal.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 校验工具卡片、过程文字卡片默认折叠，点击后可展开。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CollapsibleCardsTest {

    @get:Rule
    val rule = createComposeRule()

    private fun exists(text: String): Boolean =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun assetAndWorkflowCardsAreCollapsedByDefault() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="200" height="120" viewBox="0 0 200 120"><rect width="200" height="120" fill="#ffffff"/><text x="20" y="60" font-size="20">测试图</text></svg>"""
        val asset = ToolAsset(id = "svg_001_01", kind = "svg", title = "测试图", svg = svg, summary = "说明文字")
        val msg = ChatMessage(
            role = Role.ASSISTANT,
            content = "正式答复",
            processText = "这是过程文字内容ABC",
            toolRuns = listOf(
                ToolRun(
                    id = "r1",
                    name = "draw-svg",
                    arguments = "{}",
                    status = "done",
                    resultText = "已生成",
                    asset = asset,
                ),
                ToolRun(
                    id = "r2",
                    name = "draft",
                    arguments = """{"content":"草稿正文XYZ"}""",
                    status = "done",
                    resultText = "草稿已创建",
                ),
                ToolRun(
                    id = "r3",
                    name = "reply",
                    arguments = "{}",
                    status = "done",
                    resultText = "已发布最终答复",
                ),
            ),
        )
        rule.setContent {
            AppTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
                Surface {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        MessageItem(
                            msg = msg,
                            streaming = false,
                            phase = StreamPhase.IDLE,
                            isLast = false,
                            onRegenerate = {},
                            assets = mapOf(asset.id to asset),
                        )
                    }
                }
            }
        }
        rule.waitForIdle()

        // 折叠状态：卡片标题可见，图片与展开后的内容不可见
        assertEquals(true, exists("绘制 SVG · 测试图"))
        assertEquals(true, exists("svg_001_01"))
        assertEquals(true, exists("过程文字"))
        assertEquals(true, exists("打草稿"))
        assertEquals(true, exists("给出答复"))
        assertEquals(0, rule.onAllNodesWithContentDescription("测试图").fetchSemanticsNodes().size)
        assertEquals(false, exists("这是过程文字内容ABC"))
        assertEquals(false, exists("草稿正文XYZ"))

        // 展开过程文字
        rule.onNode(hasText("过程文字") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertEquals(true, exists("这是过程文字内容ABC"))

        // 展开草稿卡片
        rule.onNode(hasText("打草稿") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertEquals(true, exists("草稿正文XYZ"))

        // 展开素材卡片：图片节点出现
        rule.onNode(hasText("绘制 SVG · 测试图") and hasClickAction()).performClick()
        rule.waitUntil(timeoutMillis = 8_000) {
            rule.onAllNodesWithContentDescription("测试图").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(true, rule.onAllNodesWithContentDescription("测试图").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun assistantTurnGroupsRoundsAndOrdersSteps() {
        val first = ChatMessage(
            role = Role.ASSISTANT,
            reasoning = "先思考一下",
            processText = "我先写草稿",
            toolRuns = listOf(
                ToolRun(id = "d1", name = "draft", arguments = """{"content":"草稿"}""", status = "done", resultText = "草稿已创建"),
            ),
            usage = Usage(inputTokens = 10, outputTokens = 5, totalTokens = 15),
            modelId = "test-model",
        )
        val second = ChatMessage(
            role = Role.ASSISTANT,
            reasoning = "再检查一下",
            content = "最终答复正文",
            toolRuns = listOf(
                ToolRun(id = "r1", name = "reply", arguments = "{}", status = "done", resultText = "已发布最终答复"),
            ),
            usage = Usage(inputTokens = 20, outputTokens = 4, totalTokens = 24, reasoningTokens = 2, cachedTokens = 3),
            modelId = "test-model",
        )
        rule.setContent {
            AppTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
                Surface {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        AssistantTurnItem(
                            messages = listOf(first, second),
                            streamingMessageId = null,
                            phase = StreamPhase.IDLE,
                            isLastTurn = true,
                            onRegenerate = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()

        // 一整轮只保留一份总结：合计 token、一次复制/重新生成、一个模型名
        assertEquals(true, exists("最终答复正文"))
        assertEquals(1, rule.onAllNodesWithContentDescription("复制回复").fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodesWithContentDescription("重新生成").fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodesWithText("test-model").fetchSemanticsNodes().size)
        assertEquals(true, exists("↑ 30 · ↓ 9 · 思考 2 · 缓存命中 3 · 共 39 tokens"))

        // 每轮内部按执行顺序：思考 → 过程文字 → 工具卡片 → 最终答复
        val reasoningNodes = rule.onAllNodesWithText("思考过程", substring = true).fetchSemanticsNodes()
        assertEquals(2, reasoningNodes.size)
        val process = rule.onAllNodesWithText("过程文字", substring = true).fetchSemanticsNodes().first()
        val draft = rule.onAllNodesWithText("打草稿", substring = true).fetchSemanticsNodes().first()
        val reply = rule.onAllNodesWithText("给出答复", substring = true).fetchSemanticsNodes().first()
        val answer = rule.onAllNodesWithText("最终答复正文", substring = true).fetchSemanticsNodes().first()
        assertTrue(reasoningNodes[0].boundsInRoot.top < process.boundsInRoot.top)
        assertTrue(process.boundsInRoot.top < draft.boundsInRoot.top)
        assertTrue(draft.boundsInRoot.top < reasoningNodes[1].boundsInRoot.top)
        assertTrue(reasoningNodes[1].boundsInRoot.top < reply.boundsInRoot.top)
        assertTrue(reply.boundsInRoot.top < answer.boundsInRoot.top)
    }
}
