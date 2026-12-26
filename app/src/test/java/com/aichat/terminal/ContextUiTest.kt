package com.aichat.terminal

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
        rule.waitUntil(timeoutMillis = timeout) { exists(text) }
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
        rule.onNodeWithText("上下文与压缩").performClick()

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
