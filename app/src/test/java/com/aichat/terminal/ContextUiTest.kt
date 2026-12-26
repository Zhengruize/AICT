package com.aichat.terminal

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextInput
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ChatSession
import com.aichat.terminal.data.Repository
import com.aichat.terminal.data.Role
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 会话搜索与上下文管理面板的 Compose UI 冒烟测试。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContextUiTest {
    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(ClearAppDataRule())
        .around(SeedContextSessionsRule())
        .around(composeRule)

    private val rule get() = composeRule

    private fun exists(text: String): Boolean =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitText(text: String, timeout: Long = 10_000) {
        try {
            rule.waitUntil(timeoutMillis = timeout) { exists(text) }
        } catch (e: Throwable) {
            val tree = runCatching { rule.onRoot().printToString(maxDepth = 12) }.getOrElse { "dump failed: $it" }
            throw AssertionError("Expected text not found: $text\n$tree", e)
        }
        assertTrue("Expected text not found: $text", exists(text))
    }

    @Test
    fun searchChatsAndOpenHit() {
        waitText("数学几何")
        waitText("周末旅行")

        // 打开搜索栏并输入关键词
        rule.onNodeWithContentDescription("搜索对话").performClick()
        rule.waitForIdle()
        waitText("搜索对话标题与内容")
        // 空查询时直接展示全部对话，不再是一整页空白
        waitText("全部对话")
        waitText("数学几何")
        waitText("周末旅行")
        rule.onNode(hasSetTextAction()).performTextInput("三角形")

        waitText("命中", timeout = 12_000)
        waitText("数学几何")
        rule.waitUntil(timeoutMillis = 5_000) { !exists("周末旅行") }
        assertTrue("应显示命中说明", exists("命中 1 条消息"))

        // 点击命中卡片打开会话
        rule.onNodeWithText("数学几何").performClick()
        waitText("输入消息…", timeout = 10_000)
    }

    @Test
    fun contextDialogShowsBudgetAndSummaryActions() {
        waitText("上下文测试对话")
        rule.onNodeWithText("上下文测试对话").performClick()
        waitText("输入消息…", timeout = 10_000)

        // 会话菜单 → 上下文与压缩
        rule.onNodeWithContentDescription("更多").performClick()
        rule.waitForIdle()
        waitText("上下文与压缩")
        rule.onNodeWithText("上下文与压缩").performScrollTo().performClick()

        waitText("上下文管理")
        waitText("预计输入")
        waitText("系统提示词")
        waitText("自动压缩")
        waitText("上下文摘要")
        waitText("尚未生成摘要")
        // 8 轮会话，默认保留最近 6 轮 → 可压缩更早 2 轮（4 条消息）
        waitText("立即压缩上下文（4 条历史）")
        assertTrue("应展示模型窗口", exists("模型窗口"))
    }

    @Test
    fun contextSettingsPageSelectsSummaryModelAndRestoresDefaults() {
        waitText("数学几何")

        rule.onNode(hasText("设置") and hasClickAction()).performClick()
        rule.waitForIdle()
        waitText("上下文与压缩")
        rule.onNodeWithText("上下文与压缩").performScrollTo().performClick()
        rule.waitForIdle()

        // 独立设置页：预算、压缩策略、摘要模型、规则说明
        waitText("当前模型预算")
        waitText("压缩策略")
        waitText("自动压缩上下文")
        waitText("保留最近轮数")
        waitText("软阈值")
        waitText("硬阈值")
        waitText("摘要模型")
        waitText("预算规则")
        waitText("跟随当前模型")

        // 摘要模型选择器：列出提供商内模型，支持搜索与跨提供商选择
        rule.onNodeWithText("选择").performScrollTo().performClick()
        rule.waitForIdle()
        waitText("选择摘要模型")
        waitText("跟随当前模型")
        rule.onNode(hasSetTextAction()).performTextInput("deepseek-v4-pro")
        rule.waitForIdle()
        waitText("DeepSeek V4 Pro")
        rule.onNodeWithText("DeepSeek V4 Pro").performClick()
        rule.waitForIdle()
        waitText("DeepSeek · DeepSeek V4 Pro")
        waitText("DeepSeek V4 Pro")

        // 恢复默认设置 → 跟随当前模型
        rule.onNodeWithText("恢复默认设置").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        waitText("跟随当前模型")
    }
}

/** 启动 Activity 前预置搜索与上下文面板测试用会话。 */
class SeedContextSessionsRule : ExternalResource() {
    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        val repo = Repository(app)
        repo.saveSession(
            ChatSession(
                title = "数学几何",
                messages = listOf(
                    ChatMessage(role = Role.USER, content = "如何求三角形的面积？"),
                    ChatMessage(role = Role.ASSISTANT, content = "可以用底乘高除以二"),
                ),
            ),
        )
        repo.saveSession(
            ChatSession(
                title = "周末旅行",
                messages = listOf(
                    ChatMessage(role = Role.USER, content = "周末去爬山怎么样"),
                    ChatMessage(role = Role.ASSISTANT, content = "听起来不错"),
                ),
            ),
        )
        val msgs = ArrayList<ChatMessage>()
        for (i in 1..8) {
            msgs.add(ChatMessage(role = Role.USER, content = "第 $i 轮问题"))
            msgs.add(ChatMessage(role = Role.ASSISTANT, content = "第 $i 轮回答"))
        }
        repo.saveSession(ChatSession(title = "上下文测试对话", messages = msgs))
    }
}
