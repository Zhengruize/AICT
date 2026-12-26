package com.aichat.terminal

import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.resolveSummaryModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 摘要模型解析：跟随当前、跨提供商选择、旧配置兼容与失效回退。 */
class SummaryModelTest {
    private val a = ProviderConfig(
        id = "a",
        name = "提供商 A",
        models = listOf(
            ModelConfig(id = "a-main", name = "A Main", contextWindow = 128_000),
            ModelConfig(id = "a-mini", name = "A Mini", contextWindow = 32_000),
        ),
    )
    private val b = ProviderConfig(
        id = "b",
        name = "提供商 B",
        models = listOf(ModelConfig(id = "b-cheap", name = "B Cheap", contextWindow = 256_000)),
    )
    private val providers = listOf(a, b)
    private val base = AppSettings(currentProviderId = "a", currentModelId = "a-main")

    @Test
    fun followsCurrentModelWhenEmpty() {
        val t = resolveSummaryModel(providers, base)!!
        assertFalse(t.explicit)
        assertEquals("a", t.provider.id)
        assertEquals("a-main", t.model.id)
    }

    @Test
    fun resolvesExplicitModelOnAnotherProvider() {
        val t = resolveSummaryModel(
            providers,
            base.copy(contextSummaryProviderId = "b", contextSummaryModel = "b-cheap"),
        )!!
        assertTrue(t.explicit)
        assertEquals("b", t.provider.id)
        assertEquals("b-cheap", t.model.id)
        assertEquals(256_000, t.model.contextWindow)
    }

    @Test
    fun legacyModelOnlyResolvesWithinCurrentProvider() {
        // 旧配置只有模型 id（无 providerId）
        val inCurrent = resolveSummaryModel(providers, base.copy(contextSummaryModel = "a-mini"))!!
        assertTrue(inCurrent.explicit)
        assertEquals("a", inCurrent.provider.id)
        assertEquals("a-mini", inCurrent.model.id)

        // 指向别的提供商的模型 id 时不会误用，回退当前模型
        val other = resolveSummaryModel(providers, base.copy(contextSummaryModel = "b-cheap"))!!
        assertFalse(other.explicit)
        assertEquals("a-main", other.model.id)
    }

    @Test
    fun fallsBackToCurrentWhenConfiguredMissing() {
        val t = resolveSummaryModel(
            providers,
            base.copy(contextSummaryProviderId = "missing", contextSummaryModel = "x"),
        )!!
        assertFalse(t.explicit)
        assertEquals("a-main", t.model.id)
    }
}
