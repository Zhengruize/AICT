package com.aichat.terminal

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 「提供商」统一页：模型/搜索顶部切换、自定义搜索服务增删、插件自定义分类（含权限/功能开关）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProviderHubTest {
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

    private fun categoryPluginZip(): ByteArray {
        val main = """
            AICT.registerCategory({
              id: "tools",
              title: "工具箱",
              subtitle: "示例分类",
              entries: [
                { id: "upper", title: "大写转换", subtitle: "示例条目", badge: "示例" }
              ],
              onEntry: function (entryId, ctx) {
                if (entryId === "upper") { return { message: "已处理：" + entryId }; }
                return { message: "未知条目：" + entryId };
              }
            });
        """.trimIndent()
        val manifest = """
            {"schemaVersion":1,"id":"com.aict.cattest","name":"分类测试","version":"1.0.0","runtime":"js","entry":"main.js","permissions":["ui","storage"]}
        """.trimIndent()
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((n, c) in listOf("plugin.json" to manifest, "main.js" to main)) {
                zos.putNextEntry(ZipEntry(n)); zos.write(c.toByteArray(Charsets.UTF_8)); zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    @Test
    fun providersHubSwitchSearchAddDeleteAndPluginCategory() {
        rule.waitUntil(timeoutMillis = 10_000) { exists("开始新对话") || exists("新对话") }
        rule.waitForIdle()
        clickExact("提供商")
        waitText("模型")
        waitText("搜索")

        // 1) 切到搜索：预置 DeepSeek 搜索 / Tavily 可见
        clickExact("搜索")
        waitText("DeepSeek 搜索")
        waitText("Tavily")

        // 2) 新增自定义搜索服务（Tavily 协议）
        rule.onNodeWithContentDescription("添加搜索服务").performClick()
        rule.waitForIdle()
        waitText("添加搜索服务")
        waitText("Tavily 接口")
        clickFirst("Tavily 接口")
        waitText("编辑搜索服务")
        clickExact("保存")
        waitText("自定义 Tavily")

        // 3) 删除刚添加的搜索服务
        clickFirst("自定义 Tavily")
        waitText("编辑搜索服务")
        rule.onNode(hasText("删除此搜索服务") and hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
        waitText("删除搜索服务")
        clickExact("删除")
        rule.waitUntil(timeoutMillis = 10_000) { !exists("自定义 Tavily") }
        waitText("DeepSeek 搜索")

        // 4) 安装带自定义分类的插件 → 顶部出现新分类，点击条目回调插件并提示
        val vm = ViewModelProvider(rule.activity)[AppViewModel::class.java]
        rule.runOnIdle { vm.installPluginBytes(categoryPluginZip()) }
        waitText("工具箱", timeout = 15_000)
        rule.waitForIdle()
        assertTrue(vm.state.value.plugins.any { it.id == "com.aict.cattest" })
        clickExact("工具箱")
        waitText("大写转换")
        clickFirst("大写转换")
        waitText("已处理：upper")

        // 5) 权限矩阵关闭分类功能后，顶部切换条不再显示该分类
        vm.setPluginFeatureEnabled("com.aict.cattest", "category", "tools", false)
        rule.waitUntil(timeoutMillis = 10_000) { !exists("工具箱") }
        waitText("模型")
    }
}
