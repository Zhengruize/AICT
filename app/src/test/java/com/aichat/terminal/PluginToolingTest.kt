package com.aichat.terminal

import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ToolCallMode
import com.aichat.terminal.tools.ToolSpec
import com.aichat.terminal.tools.Tooling
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginToolingTest {
    private val model = ModelConfig(id = "m", name = "M")
    private val pluginTool = ToolSpec(
        name = "plugin_com_aict_test_echo_word_count",
        description = "字数统计",
        parameters = JsonObject(emptyMap()),
    )

    @Test
    fun bothModeExposesPluginToolDirectlyAndViaSdk() {
        val settings = AppSettings(toolCallMode = ToolCallMode.BOTH)
        val tools = Tooling.specs(settings, model, searchAvailable = false, extraTools = listOf(pluginTool))
        assertTrue(tools.any { it.name == pluginTool.name })
        val sdk = Tooling.sdkToolNames(settings, model, false, extraNames = setOf(pluginTool.name))
        assertTrue(pluginTool.name in sdk)
        val guidance = Tooling.guidance(tools, sdkEnabled = true, sdkTools = sdk)
        assertTrue(guidance.contains("aict.call"))
        assertTrue(guidance.contains(pluginTool.name))
    }

    @Test
    fun jsOnlyModeHidesPluginToolFromDirectButAllowsSdkCall() {
        val settings = AppSettings(toolCallMode = ToolCallMode.JS_ONLY)
        val tools = Tooling.specs(settings, model, searchAvailable = false, extraTools = listOf(pluginTool))
        assertFalse(tools.any { it.name == pluginTool.name })
        assertTrue(tools.any { it.name == Tooling.RUN_JS })
        val sdk = Tooling.sdkToolNames(settings, model, false, extraNames = setOf(pluginTool.name))
        assertTrue(pluginTool.name in sdk)
        val guidance = Tooling.guidance(tools, true, sdk)
        assertTrue(guidance.contains("aict.call"))
    }

    @Test
    fun directOnlyModeDisablesSdkButKeepsPluginTool() {
        val settings = AppSettings(toolCallMode = ToolCallMode.DIRECT_ONLY)
        val tools = Tooling.specs(settings, model, searchAvailable = false, extraTools = listOf(pluginTool))
        assertTrue(tools.any { it.name == pluginTool.name })
        val sdk = Tooling.sdkToolNames(settings, model, false, extraNames = setOf(pluginTool.name))
        assertTrue(sdk.isEmpty())
        val guidance = Tooling.guidance(tools, sdkEnabled = false, sdkTools = sdk)
        assertFalse(guidance.contains("aict.call"))
    }
}
