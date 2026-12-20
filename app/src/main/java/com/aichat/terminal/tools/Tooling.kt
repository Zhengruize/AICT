package com.aichat.terminal.tools

import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.SearchMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** 提供给模型调用的工具定义 */
data class ToolSpec(
    val name: String,
    val description: String,
    val parameters: JsonObject,
)

object Tooling {
    const val WEBSEARCH = "websearch"
    const val DRAW_SVG = "draw-svg"
    const val DRAW_CHART = "draw-chart"
    const val DRAW_FLOW = "draw-flow"
    const val VIEW_ASSETS = "view-assets"

    fun specs(
        settings: AppSettings,
        model: ModelConfig,
        searchAvailable: Boolean,
    ): List<ToolSpec> {
        val list = ArrayList<ToolSpec>()
        if (settings.searchMode != SearchMode.OFF && searchAvailable) {
            list.add(websearchSpec())
        }
        if (settings.toolDrawSvg) list.add(drawSvgSpec())
        if (settings.toolDrawChart) list.add(drawChartSpec())
        if (settings.toolDrawFlow) list.add(drawFlowSpec())
        val hasVisualTool = settings.toolDrawSvg || settings.toolDrawChart || settings.toolDrawFlow
        if (settings.toolViewAssets && hasVisualTool && model.vision) {
            list.add(viewAssetsSpec())
        }
        return list
    }

    fun guidance(tools: List<ToolSpec>): String {
        if (tools.isEmpty()) return ""
        val names = tools.map { it.name }
        val sb = StringBuilder()
        sb.append("【工具使用说明】\n")
        sb.append("你可以调用以下工具来更好地完成任务：${names.joinToString("、")}。\n")
        if (WEBSEARCH in names) {
            sb.append("- 当问题涉及最新信息、实时数据、具体事实或你不确定的内容时，调用 websearch 检索；回答中可用 [1] [2] 标注来源。\n")
        }
        if (DRAW_SVG in names || DRAW_CHART in names || DRAW_FLOW in names) {
            sb.append("- 当用户需要图解、可视化、数据图表、流程图或结构示意时，优先调用对应绘图工具生成图片给用户看；不要用纯文字描述代替可绘制的图。\n")
        }
        if (DRAW_CHART in names) {
            sb.append("- 数据图表请调用 draw-chart 传入结构化数据，不要手写 SVG 或 ASCII 图。\n")
        }
        if (DRAW_FLOW in names) {
            sb.append("- 流程图/框图请调用 draw-flow 传入节点与连线，不要手写 SVG。\n")
        }
        if (VIEW_ASSETS in names) {
            sb.append("- 绘图后如需确认渲染效果（文字是否重叠、布局是否合理），调用 view-assets 查看图片，再决定是否用相同 asset_id 重新绘制替换或继续回答。\n")
        }
        sb.append("- 工具结果只对当前轮辅助，不要在最终回答中暴露工具参数 JSON；用自然语言结合图片说明。\n")
        return sb.toString()
    }

    private fun websearchSpec() = ToolSpec(
        name = WEBSEARCH,
        description = "联网搜索网页。当需要最新信息、实时动态、具体事实核查或不确定的内容时调用。返回带编号的网页结果（标题、URL、摘要/正文片段）。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("query") {
                    put("type", "string")
                    put("description", "搜索关键词或问题，尽量简洁明确")
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("query")) })
        },
    )

    private fun drawSvgSpec() = ToolSpec(
        name = DRAW_SVG,
        description = "生成并展示一张 SVG 矢量图给用户。传入完整合法的 SVG 源码（必须包含 <svg> 根元素，建议带 xmlns、width、height、viewBox）。适合示意图、几何图、图标、结构/原理解释图等。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("title") {
                    put("type", "string")
                    put("description", "图片标题（可选）")
                }
                putJsonObject("description") {
                    put("type", "string")
                    put("description", "这张图表达的内容简述（可选）")
                }
                putJsonObject("svg") {
                    put("type", "string")
                    put("description", "完整 SVG 代码，以 <svg ...> 开头、</svg> 结尾。文字使用 <text>，中文字体可写 font-family=\"sans-serif\"。"
                    )
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("svg")) })
        },
    )

    private fun drawChartSpec() = ToolSpec(
        name = DRAW_CHART,
        description = "根据结构化数据生成数据图表并展示给用户（柱状图 bar、折线图 line、面积图 area、饼图 pie、环形图 doughnut）。适合展示统计数据、趋势、占比。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("chart_type") {
                    put("type", "string")
                    put("enum", buildJsonArray {
                        listOf("bar", "line", "area", "pie", "doughnut").forEach { add(JsonPrimitive(it)) }
                    })
                    put("description", "图表类型")
                }
                putJsonObject("title") { put("type", "string"); put("description", "图表标题（可选）") }
                putJsonObject("labels") {
                    put("type", "array")
                    put("items", buildJsonObject { put("type", "string") })
                    put("description", "X 轴分类标签（饼图则为各扇区名称）")
                }
                putJsonObject("series") {
                    put("type", "array")
                    put("description", "数据系列；每项包含 name 与 values，values 长度必须与 labels 一致。饼图只使用第一组数据。")
                    put("items", buildJsonObject {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("name") { put("type", "string") }
                            putJsonObject("values") {
                                put("type", "array")
                                put("items", buildJsonObject { put("type", "number") })
                            }
                        }
                        put("required", buildJsonArray { add(JsonPrimitive("name")); add(JsonPrimitive("values")) })
                    })
                }
                putJsonObject("x_label") { put("type", "string"); put("description", "X 轴名称（可选）") }
                putJsonObject("y_label") { put("type", "string"); put("description", "Y 轴名称（可选）") }
                putJsonObject("stacked") { put("type", "boolean"); put("description", "柱状图是否堆叠（可选）") }
            }
            put("required", buildJsonArray {
                add(JsonPrimitive("chart_type"))
                add(JsonPrimitive("labels"))
                add(JsonPrimitive("series"))
            })
        },
    )

    private fun drawFlowSpec() = ToolSpec(
        name = DRAW_FLOW,
        description = "生成流程图 / 框图 / 架构图并展示给用户。传入节点和带方向的连线，自动完成分层布局绘制。适合流程步骤、系统架构、因果链、决策分支。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("title") { put("type", "string"); put("description", "标题（可选）") }
                putJsonObject("direction") {
                    put("type", "string")
                    put("enum", buildJsonArray { add(JsonPrimitive("TD")); add(JsonPrimitive("LR")) })
                    put("description", "布局方向：TD 从上到下，LR 从左到右（可选，默认 TD）")
                }
                putJsonObject("nodes") {
                    put("type", "array")
                    put("items", buildJsonObject {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("id") { put("type", "string"); put("description", "节点唯一标识") }
                            putJsonObject("label") { put("type", "string"); put("description", "节点文字") }
                            putJsonObject("shape") {
                                put("type", "string")
                                put("enum", buildJsonArray {
                                    listOf("box", "round", "diamond", "circle", "start", "end").forEach { add(JsonPrimitive(it)) }
                                })
                                put("description", "形状：box 矩形（默认）、round 圆角、diamond 判断、circle 圆形、start/end 起止")
                            }
                        }
                        put("required", buildJsonArray { add(JsonPrimitive("id")); add(JsonPrimitive("label")) })
                    })
                }
                putJsonObject("edges") {
                    put("type", "array")
                    put("items", buildJsonObject {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("from") { put("type", "string"); put("description", "起点节点 id") }
                            putJsonObject("to") { put("type", "string"); put("description", "终点节点 id") }
                            putJsonObject("label") { put("type", "string"); put("description", "连线文字（可选）") }
                        }
                        put("required", buildJsonArray { add(JsonPrimitive("from")); add(JsonPrimitive("to")) })
                    })
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("nodes")); add(JsonPrimitive("edges")) })
        },
    )

    private fun viewAssetsSpec() = ToolSpec(
        name = VIEW_ASSETS,
        description = "查看之前由 draw-svg / draw-chart / draw-flow 生成的图片的实际渲染效果，图片会作为视觉输入返回给你。用于检查排版、文字是否重叠或确认绘图正确后再向用户说明。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("asset_id") {
                    put("type", "string")
                    put("description", "要查看的图片资源 id（绘图工具返回的 asset_id）")
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("asset_id")) })
        },
    )
}

// ---------------- 参数解析辅助 ----------------

fun parseArgs(args: String): JsonObject = runCatching {
    val el = kotlinx.serialization.json.Json.parseToJsonElement(args.ifBlank { "{}" })
    if (el is JsonObject) el else JsonObject(emptyMap())
}.getOrDefault(JsonObject(emptyMap()))

fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.let {
    it.contentOrNull?.lowercase() in setOf("true", "1", "yes")
} ?: false

fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
