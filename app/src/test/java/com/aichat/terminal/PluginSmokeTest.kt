package com.aichat.terminal

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 设置 → 插件管理 → 一键安装示例插件 → 查看详情，验证插件包与界面链路。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PluginSmokeTest {
    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(ClearAppDataRule()).around(composeRule)

    private val rule get() = composeRule

    private fun exists(text: String): Boolean =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitText(text: String, timeout: Long = 15_000) {
        rule.waitUntil(timeoutMillis = timeout) { exists(text) }
        assertTrue("Expected text not found: $text", exists(text))
    }

    private fun clickFirst(text: String) {
        val nodes = rule.onAllNodesWithText(text, substring = true)
        assertTrue("No node found for click: $text", nodes.fetchSemanticsNodes().isNotEmpty())
        nodes[0].performClick()
        rule.waitForIdle()
    }

    private fun clickExact(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performClick()
        rule.waitForIdle()
    }

    @Test
    fun installSampleToolboxFromPluginScreenAndOpenDetail() {
        rule.waitUntil(timeoutMillis = 10_000) { exists("开始新对话") || exists("新对话") }
        rule.waitForIdle()
        clickExact("设置")
        waitText("插件管理")
        rule.onNode(hasText("插件管理", substring = true) and hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
        waitText("导入插件 (.zip)")
        clickExact("示例插件")
        waitText("示例插件")

        // 安装内置的文字工具箱示例（assets/sample-plugins/aict.sample.toolbox.zip）
        clickFirst("文字工具箱")
        waitText("文字工具箱  v1.0.0", timeout = 15_000)
        waitText("2 个工具")
        waitText("2 个工作流钩子")
        waitText("1 个面板")

        // 打开详情页：应显示配置表单、工具、提供商、钩子、面板与日志
        clickFirst("查看详情与配置")
        rule.waitForIdle()
        waitText("插件配置")
        waitText("字数统计")
        waitText("文本转换")
        waitText("工作流钩子")
        waitText("界面面板")
        rule.onNode(hasText("插件日志", substring = true)).performScrollTo()
        rule.waitForIdle()
        waitText("插件日志")
        waitText("插件动作")
        waitText("主题预设")

        // 进入统一的权限与功能矩阵界面
        rule.onNode(hasText("逐项开关权限与功能") and hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
        waitText("插件权限与功能")
        waitText("功能开关")
        waitText("Java 互操作")
        waitText("DEX 原生代码")
    }
}
