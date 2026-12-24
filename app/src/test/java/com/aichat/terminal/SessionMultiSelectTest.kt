package com.aichat.terminal

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.ChatSession
import com.aichat.terminal.data.Repository
import com.aichat.terminal.data.Role
import org.junit.Assert.assertFalse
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

/** 会话列表：Markdown 预览剥格式符；长按进入多选 → 全选 → 批量删除。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SessionMultiSelectTest {
    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(ClearAppDataRule())
        .around(SeedSessionsRule())
        .around(composeRule)

    private val rule get() = composeRule
    private val repo = Repository(RuntimeEnvironment.getApplication())

    private fun exists(text: String): Boolean =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitText(text: String, timeout: Long = 10_000) {
        rule.waitUntil(timeoutMillis = timeout) { exists(text) }
        assertTrue("Expected text not found: $text", exists(text))
    }

    @Test
    fun longPressSelectsAndBatchDeletes() {
        waitText("会话一")
        waitText("会话二")

        // 预览应剥离 Markdown 格式符（** 与 ## 不出现），保留正文
        waitText("加粗预览")
        assertFalse("预览不应包含 ** 标记", exists("**加粗预览"))
        assertFalse("预览不应包含 ## 标题标记", exists("## 标题"))
        assertFalse("预览不应包含图片语法", exists("!["))

        // 长按第一张卡片进入多选
        rule.onNodeWithText("会话一").performTouchInput { longClick() }
        waitText("已选 1 项")

        // 全选
        rule.onNode(hasText("全选") and hasClickAction()).performClick()
        waitText("已选 2 项")

        // 批量删除并确认
        rule.onNode(hasText("删除") and hasClickAction()).performClick()
        waitText("将永久删除选中的 2 个会话")
        rule.onNode(hasText("删除") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()

        waitText("还没有会话")
        rule.waitForIdle()
        assertTrue("批量删除后磁盘应无会话", repo.listSessions().isEmpty())
    }
}

/** 在启动 Activity 前预置两个带 Markdown 预览的会话。 */
class SeedSessionsRule : ExternalResource() {
    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        val repo = Repository(app)
        val items = listOf(
            "会话一" to "这是 **加粗预览** 文本\n![示意图](asset://svg_001_01)",
            "会话二" to "## 标题\n普通内容",
        )
        items.forEach { (title, content) ->
            repo.saveSession(
                ChatSession(
                    title = title,
                    messages = listOf(
                        ChatMessage(role = Role.USER, content = content),
                        ChatMessage(role = Role.ASSISTANT, content = content),
                    ),
                ),
            )
        }
    }
}
