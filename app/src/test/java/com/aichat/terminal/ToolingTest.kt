package com.aichat.terminal

import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.SearchMode
import com.aichat.terminal.data.ToolCallMode
import com.aichat.terminal.tools.AssetRefs
import com.aichat.terminal.tools.ChartSeries
import com.aichat.terminal.tools.ChartSpec
import com.aichat.terminal.tools.Diagrams
import com.aichat.terminal.tools.FlowEdge
import com.aichat.terminal.tools.FlowNode
import com.aichat.terminal.tools.FlowSpec
import com.aichat.terminal.tools.Tooling
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolingTest {

    private fun names(settings: AppSettings, model: ModelConfig, search: Boolean) =
        Tooling.specs(settings, model, search).map { it.name }

    @Test
    fun specsRespectSettingsAndVision() {
        val vision = ModelConfig(id = "v", vision = true)
        val textOnly = ModelConfig(id = "t", vision = false)

        val all = names(AppSettings(searchMode = SearchMode.AUTO), vision, true)
        assertTrue(all.containsAll(listOf("websearch", "draw-svg", "draw-chart", "draw-flow", "view-assets", "run_js")))
        assertTrue(all.containsAll(listOf("draft", "read_draft", "edit_draft", "add_assets", "reply")))

        // 禁止搜索 → 不提供 websearch
        val off = names(AppSettings(searchMode = SearchMode.OFF), vision, true)
        assertFalse("websearch" in off)

        // 搜索 Key 不可用 → 不提供 websearch
        val noKey = names(AppSettings(searchMode = SearchMode.AUTO), vision, false)
        assertFalse("websearch" in noKey)

        // 非视觉模型 → 不提供 view-assets，但其它绘图工具仍可用
        val noVision = names(AppSettings(), textOnly, false)
        assertFalse("view-assets" in noVision)
        assertTrue("draw-chart" in noVision)

        // 用户关闭某个工具 → 不出现在工具列表
        val custom = AppSettings(
            searchMode = SearchMode.OFF,
            toolDrawSvg = false,
            toolDrawChart = false,
            toolDrawFlow = true,
            toolViewAssets = true,
            toolRunJs = false,
        )
        val customNames = names(custom, vision, true)
        assertFalse("draw-svg" in customNames)
        assertFalse("draw-chart" in customNames)
        assertTrue("draw-flow" in customNames)
        assertTrue("view-assets" in customNames)
        assertFalse("run_js" in customNames)

        // 指导语只包含已启用的工具
        val guidance = Tooling.guidance(Tooling.specs(custom, vision, true))
        assertTrue(guidance.contains("draw-flow"))
        assertFalse(guidance.contains("draw-svg"))
        assertTrue(guidance.contains("reply"))
        assertTrue(guidance.contains("add_assets"))
        assertFalse(guidance.contains("run_js"))
        assertTrue(Tooling.guidance(emptyList()).isEmpty())

        // 仅开启 run_js：计算器可用，且仍附带草稿工作流
        val calculatorOnly = AppSettings(
            searchMode = SearchMode.OFF,
            toolDrawSvg = false,
            toolDrawChart = false,
            toolDrawFlow = false,
            toolViewAssets = false,
            toolRunJs = true,
        )
        val calcNames = names(calculatorOnly, textOnly, false)
        assertTrue("run_js" in calcNames)
        assertTrue("draft" in calcNames)
        assertTrue("reply" in calcNames)
        val calcGuidance = Tooling.guidance(Tooling.specs(calculatorOnly, textOnly, false))
        assertTrue(calcGuidance.contains("run_js"))
        assertTrue(calcGuidance.contains("计算"))

        // 所有工具关闭 → 连草稿工作流工具也不提供，退回普通对话
        val none = AppSettings(
            searchMode = SearchMode.OFF,
            toolDrawSvg = false,
            toolDrawChart = false,
            toolDrawFlow = false,
            toolViewAssets = false,
            toolRunJs = false,
            toolAskUser = false,
            toolRecallContext = false,
        )
        assertTrue(names(none, vision, false).isEmpty())
        // 仅关闭 ask_user：其它工具照常，ask_user 不出现
        val noAsk = AppSettings(toolAskUser = false)
        assertFalse("ask_user" in names(noAsk, vision, true))
        // 历史上下文回看默认提供，可单独关闭；并加入 run_js SDK 可用名单
        assertTrue(Tooling.RECALL_CONTEXT in names(AppSettings(searchMode = SearchMode.OFF), vision, false))
        val noRecall = AppSettings(searchMode = SearchMode.OFF, toolRecallContext = false)
        assertFalse(Tooling.RECALL_CONTEXT in names(noRecall, vision, false))
        assertFalse(Tooling.RECALL_CONTEXT in Tooling.sdkToolNames(noRecall, vision, false))
        assertTrue(Tooling.RECALL_CONTEXT in Tooling.sdkToolNames(AppSettings(searchMode = SearchMode.OFF), vision, false))
        val guidanceAll = Tooling.guidance(Tooling.specs(AppSettings(searchMode = SearchMode.OFF), vision, false))
        assertTrue(guidanceAll.contains("recall_context"))
    }

    @Test
    fun assetIdsFollowSessionRoundFormat() {
        assertEquals("svg_001_01", AssetRefs.formatId("svg", 1, 1))
        assertEquals("chart_002_01", AssetRefs.formatId("chart", 2, 1))
        assertEquals("flow_004_03", AssetRefs.formatId("flow", 4, 3))
        assertEquals("svg_012_10", AssetRefs.formatId("svg", 12, 10))
        val marker = AssetRefs.marker("小猫[草图]", "svg_001_01")
        assertEquals("![小猫［草图］](asset://svg_001_01)", marker)
        assertEquals(listOf("svg_001_01"), AssetRefs.extractIds("前文\n\n$marker\n\n后文"))
    }

    @Test
    fun chartSvgSupportsAllTypesAndValidatesInput() {
        val labels = listOf("一月", "二月", "三月")
        val series = listOf(ChartSeries("销量", listOf(12.0, 34.5, 21.0)), ChartSeries("成本", listOf(5.0, 8.0, 9.5)))
        listOf("bar", "line", "area").forEach { type ->
            val svg = Diagrams.buildChartSvg(ChartSpec(type, "月度趋势 <test>", labels, series, "月份", "万元")).getOrThrow()
            assertTrue(svg.startsWith("<svg"))
            assertTrue(svg.contains("月度趋势 &lt;test&gt;"))
            assertTrue(svg.contains("一月"))
            assertTrue(svg.contains("销量"))
        }
        listOf("pie", "doughnut", "donut").forEach { type ->
            val svg = Diagrams.buildChartSvg(
                ChartSpec(type, "占比", listOf("A", "B", "C"), listOf(ChartSeries("份额", listOf(50.0, 30.0, 20.0)))),
            ).getOrThrow()
            assertTrue(svg.contains("path"))
            assertTrue(svg.contains("50.0%"))
        }
        // 数据长度不一致 / 未知类型 / 负数饼图 都返回失败
        assertTrue(Diagrams.buildChartSvg(ChartSpec("bar", "", labels, listOf(ChartSeries("x", listOf(1.0))))).isFailure)
        assertTrue(Diagrams.buildChartSvg(ChartSpec("radar", "", labels, series)).isFailure)
        assertTrue(
            Diagrams.buildChartSvg(
                ChartSpec("pie", "", labels, listOf(ChartSeries("x", listOf(-1.0, 2.0, 3.0)))),
            ).isFailure,
        )
    }

    @Test
    fun flowSvgSupportsDirectionsAndShapes() {
        val nodes = listOf(
            FlowNode("start", "开始", "start"),
            FlowNode("q", "有缓存?", "diamond"),
            FlowNode("a", "读取缓存", "box"),
            FlowNode("b", "请求接口", "round"),
            FlowNode("end", "结束", "end"),
        )
        val edges = listOf(
            FlowEdge("start", "q"),
            FlowEdge("q", "a", "是"),
            FlowEdge("q", "b", "否"),
            FlowEdge("a", "end"),
            FlowEdge("b", "end"),
        )
        val td = Diagrams.buildFlowSvg(FlowSpec("请求流程", "TD", nodes, edges)).getOrThrow()
        assertTrue(td.contains("请求流程"))
        assertTrue(td.contains("有缓存?"))
        assertTrue(td.contains("<polygon"))
        assertTrue(td.contains("marker-end"))
        assertTrue(td.contains("是"))

        val lr = Diagrams.buildFlowSvg(FlowSpec("横向", "LR", nodes, edges)).getOrThrow()
        assertTrue(lr.contains("横向"))
        assertTrue(lr.contains("开始"))

        // 引用不存在的节点 → 失败
        assertTrue(
            Diagrams.buildFlowSvg(FlowSpec("", "TD", nodes, listOf(FlowEdge("start", "ghost")))).isFailure,
        )
        // 重复 id → 失败
        assertTrue(
            Diagrams.buildFlowSvg(
                FlowSpec("", "TD", listOf(FlowNode("a", "A"), FlowNode("a", "B")), emptyList()),
            ).isFailure,
        )
    }

    @Test
    fun toolCallModesControlExposureAndSdk() {
        val vision = ModelConfig(id = "v", vision = true)

        // 仅 JS 调用：只下发 run_js；绘图与草稿工作流只能通过 SDK 调用
        val jsOnly = AppSettings(searchMode = SearchMode.AUTO, toolCallMode = ToolCallMode.JS_ONLY)
        val jsSpecs = Tooling.specs(jsOnly, vision, true)
        assertEquals(listOf("run_js"), jsSpecs.map { it.name })
        val jsSdk = Tooling.sdkToolNames(jsOnly, vision, true)
        assertTrue(
            jsSdk.containsAll(
                listOf("draw-svg", "draw-chart", "draw-flow", "draft", "read_draft", "edit_draft", "add_assets", "reply"),
            ),
        )
        assertFalse("websearch" in jsSdk)
        assertFalse("view-assets" in jsSdk)
        val jsGuidance = Tooling.guidance(jsSpecs, sdkEnabled = true, sdkTools = jsSdk)
        assertTrue(jsGuidance.contains("aict SDK"))
        assertTrue(jsGuidance.contains("全部通过 run_js 内的 aict SDK"))
        assertFalse(jsGuidance.contains("调用 websearch 检索"))
        // 关闭 run_js 后没有可直接调用的工具 → 退回普通对话
        assertTrue(Tooling.specs(jsOnly.copy(toolRunJs = false), vision, true).isEmpty())
        // SDK 随工具开关收缩
        val noSvg = Tooling.sdkToolNames(jsOnly.copy(toolDrawSvg = false, toolDrawChart = false), vision, true)
        assertFalse("draw-svg" in noSvg)
        assertTrue("draw-flow" in noSvg)

        // 仅一般调用：直接工具照常下发，但不提供 SDK
        val directOnly = AppSettings(searchMode = SearchMode.AUTO, toolCallMode = ToolCallMode.DIRECT_ONLY)
        val directNames = names(directOnly, vision, true)
        assertTrue(directNames.containsAll(listOf("websearch", "draw-svg", "run_js", "draft", "reply")))
        assertTrue(Tooling.sdkToolNames(directOnly, vision, true).isEmpty())
        val directGuidance = Tooling.guidance(
            Tooling.specs(directOnly, vision, true),
            sdkEnabled = false,
            sdkTools = emptySet(),
        )
        assertFalse(directGuidance.contains("aict"))
        assertTrue(directGuidance.contains("答复工作流"))

        // 两者皆允许（默认）：直接工具与 SDK 同时可用
        val both = AppSettings(toolCallMode = ToolCallMode.BOTH)
        assertTrue(names(both, vision, true).containsAll(listOf("draw-svg", "run_js", "reply")))
        assertTrue(Tooling.sdkToolNames(both, vision, true).contains("draw-chart"))
    }
}
