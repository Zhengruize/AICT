package com.aichat.terminal

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.aichat.terminal.data.ThemeMode
import com.aichat.terminal.tools.ChartSeries
import com.aichat.terminal.tools.ChartSpec
import com.aichat.terminal.tools.Diagrams
import com.aichat.terminal.tools.FlowEdge
import com.aichat.terminal.tools.FlowNode
import com.aichat.terminal.tools.FlowSpec
import com.aichat.terminal.tools.SvgRenderer
import com.aichat.terminal.ui.components.MarkdownText
import com.aichat.terminal.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkdownRenderTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun rendersTableQuoteAndMath() {
        val sample = """
在这里，我理解为：

> 乡为身死而不受，今为宫室之美为之。
>
> "乡"=从前（过去那时候）。

- 《孟子·万章下》
- 《史记·陈涉世家》

小结

| 义项 | 说明 |
| --- | --- |
| 家乡、乡里 | 最常见义，名词 |
| 通"向" | 从前、过去 |

行内公式 ${'$'}x^2 + y^2 = r^2${'$'}，块级公式：

$$
\frac{a}{b} = c
$$
        """.trimIndent()

        rule.setContent {
            AppTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
                Surface {
                    SelectionContainer {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                            MarkdownText(sample)
                        }
                    }
                }
            }
        }
        rule.waitForIdle()

        // 表格单元格已拆分为独立文本，不再显示原始管道符
        rule.onNodeWithText("义项").assertExists()
        rule.onNodeWithText("说明").assertExists()
        rule.onNodeWithText("家乡、乡里").assertExists()
        rule.onNodeWithText("最常见义，名词").assertExists()
        assertTrue(
            "Raw table markdown should not be rendered",
            rule.onAllNodesWithText("| 义项 | 说明 |", substring = true).fetchSemanticsNodes().isEmpty(),
        )

        // 引用内部递归解析：列表项与引用文字都在
        rule.onNodeWithText("乡为身死而不受，今为宫室之美为之。", substring = true).assertExists()
        rule.onNodeWithText("《孟子·万章下》", substring = true).assertExists()

        // 行内、块级公式被解析为公式（不再原样显示 $...$ 或 \frac 源码）
        assertTrue(
            "Inline math delimiters should not remain",
            rule.onAllNodesWithText("\$x^2", substring = true).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Inline math should be registered as inline content",
            rule.onAllNodesWithText("x^2 + y^2 = r^2", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "Block math source should not be shown as plain text",
            rule.onAllNodesWithText("\\frac{a}{b} = c", substring = true).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun rendersGeneratedChartFlowAndModelSvgToBitmap() {
        val chart = Diagrams.buildChartSvg(
            ChartSpec(
                type = "bar",
                title = "季度销量",
                labels = listOf("Q1", "Q2", "Q3"),
                series = listOf(ChartSeries("销量", listOf(12.0, 30.0, 21.0))),
            ),
        ).getOrThrow()
        val chartBmp = SvgRenderer.render(chart, 800).getOrThrow()
        assertTrue(chartBmp.width in 100..800)
        assertTrue(chartBmp.height > 100)

        val flow = Diagrams.buildFlowSvg(
            FlowSpec(
                title = "流程",
                direction = "TD",
                nodes = listOf(FlowNode("a", "开始", "start"), FlowNode("b", "处理", "box"), FlowNode("c", "结束", "end")),
                edges = listOf(FlowEdge("a", "b"), FlowEdge("b", "c", "完成")),
            ),
        ).getOrThrow()
        val flowBmp = SvgRenderer.render(flow, 800).getOrThrow()
        assertTrue(flowBmp.width in 100..800)

        val custom = """<svg xmlns="http://www.w3.org/2000/svg" width="200" height="120" viewBox="0 0 200 120"><rect width="200" height="120" fill="#fff"/><circle cx="100" cy="60" r="40" fill="#4C8DFF"/><text x="100" y="105" text-anchor="middle" font-size="14" fill="#111">示意图</text></svg>"""
        val (b64, w, h) = SvgRenderer.renderPngBase64(custom, 400).getOrThrow()
        assertTrue(b64.isNotEmpty())
        assertTrue(w in 100..400)
        assertTrue(h in 100..240)

        // 画布远大于实际内容时，应裁掉四周与角落同色的空白边距
        val padded = """<svg xmlns="http://www.w3.org/2000/svg" width="400" height="300" viewBox="0 0 400 300"><rect width="400" height="300" fill="#ffffff"/><rect x="10" y="10" width="80" height="80" fill="#ff0000"/></svg>"""
        val trimmed = SvgRenderer.render(padded, 400).getOrThrow()
        assertTrue("应裁掉空白边距，实际 ${trimmed.width}x${trimmed.height}", trimmed.width < 250 && trimmed.height < 250)
    }

}
