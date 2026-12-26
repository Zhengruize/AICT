package com.aichat.terminal.tools

import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.SearchMode
import com.aichat.terminal.data.ToolCallMode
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
    const val RUN_JS = "run_js"
    const val ASK_USER = "ask_user"
    const val RECALL_CONTEXT = "recall_context"

    // 草稿工作流工具
    const val DRAFT = "draft"
    const val READ_DRAFT = "read_draft"
    const val EDIT_DRAFT = "edit_draft"
    const val ADD_ASSETS = "add_assets"
    const val REPLY = "reply"

    val WORKFLOW_TOOLS = setOf(DRAFT, READ_DRAFT, EDIT_DRAFT, ADD_ASSETS, REPLY)

    fun specs(
        settings: AppSettings,
        model: ModelConfig,
        searchAvailable: Boolean,
        extraTools: List<ToolSpec> = emptyList(),
        requireDraftMode: Boolean = true,
    ): List<ToolSpec> {
        val list = ArrayList<ToolSpec>()
        val jsOnly = settings.toolCallMode == ToolCallMode.JS_ONLY
        // 仅 JS 调用模式：常规工具不直接下发给模型，只能通过 run_js 内的 aict SDK 调用
        if (!jsOnly) {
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
            // 原生问用户工具：阻塞弹出应用内对话框（预设选项 + 自定义文本），等待用户回答后返回
            if (settings.toolAskUser) list.add(askUserSpec())
            // 历史上下文回看：从本地原文按关键词检索片段（摘要压缩后仍能核对细节）
            if (settings.toolRecallContext) list.add(recallContextSpec())
            // 插件注册的工具（仅在非“仅 JS”模式下直接下发给模型；在“仅 JS”模式只能经 run_js 内的 aict.call 调用）
            if (extraTools.isNotEmpty()) list.addAll(extraTools)
        }
        if (settings.toolRunJs) list.add(runJsSpec())
        // 勾选「要求遵从 draft 模式」且启用任意工具时，附带完整的草稿 → 答复工作流
        if (requireDraftMode && !jsOnly && list.isNotEmpty()) {
            list.add(draftSpec())
            list.add(readDraftSpec())
            list.add(editDraftSpec())
            list.add(addAssetsSpec())
            list.add(replySpec())
        }
        return list
    }

    /**
     * run_js 内 aict SDK 允许调用的工具集合，随会话工具开关变化：
     * 绘图工具按会话开关暴露，草稿工作流在启用了任意工具时自动附带；
     * websearch / view-assets 不在 SDK 内；仅一般调用模式下不安装 SDK。
     */
    fun sdkToolNames(
        settings: AppSettings,
        model: ModelConfig,
        searchAvailable: Boolean,
        extraNames: Set<String> = emptySet(),
        requireDraftMode: Boolean = true,
    ): Set<String> {
        val names = LinkedHashSet<String>()
        if (settings.toolCallMode == ToolCallMode.DIRECT_ONLY) return names
        if (settings.toolDrawSvg) names.add(DRAW_SVG)
        if (settings.toolDrawChart) names.add(DRAW_CHART)
        if (settings.toolDrawFlow) names.add(DRAW_FLOW)
        if (settings.toolAskUser) names.add(ASK_USER)
        if (settings.toolRecallContext) names.add(RECALL_CONTEXT)
        if (requireDraftMode && specs(settings, model, searchAvailable, requireDraftMode = requireDraftMode).isNotEmpty()) {
            names.addAll(WORKFLOW_TOOLS)
        }
        // 插件工具在允许 JS 调用的模式下也可经 aict.call 调用
        names.addAll(extraNames)
        return names
    }

    private val SDK_METHOD_DOCS = linkedMapOf(
        DRAW_SVG to "aict.drawSvg({svg, title?, description?})（也可直接传 SVG 字符串）",
        DRAW_CHART to "aict.drawChart({chart_type, labels, series, ...})",
        DRAW_FLOW to "aict.drawFlow({nodes, edges, ...})",
        DRAFT to "aict.draft({content})（也可直接传字符串）",
        READ_DRAFT to "aict.readDraft()",
        EDIT_DRAFT to "aict.editDraft({old_string, new_string, replace_all?})",
        ADD_ASSETS to "aict.addAssets({asset_id, above?, below?})",
        REPLY to "aict.reply()",
        ASK_USER to "aict.askUser({question, options?, allowCustom?, timeoutSeconds?, title?, placeholder?})（也可 aict.call(\"ask_user\", {...})；返回 JSON 文本，可 JSON.parse 后按 answered/answer 分支处理）",
        RECALL_CONTEXT to "aict.recallContext({query, limit?})（从本地历史原文按关键词检索片段，返回文本）",
    )

    fun guidance(
        tools: List<ToolSpec>,
        sdkEnabled: Boolean = true,
        sdkTools: Set<String> = emptySet(),
        requireDraftMode: Boolean = true,
    ): String {
        if (tools.isEmpty()) return ""
        val names = tools.map { it.name }
        val sdkActive = sdkEnabled && RUN_JS in names && sdkTools.isNotEmpty()
        val sdkOnly = sdkActive && REPLY !in names
        val draftEnabled = requireDraftMode && (REPLY in names || sdkOnly)
        val sb = StringBuilder()
        sb.append("【工具使用说明】\n")
        sb.append("你可以调用以下工具来更好地完成任务：${names.joinToString("、")}。\n")
        if (sdkOnly) {
            val sdkScope = if (requireDraftMode) "绘图、草稿工作流与提问（aict.askUser）" else "绘图与提问（aict.askUser）"
            sb.append("- 本会话只允许通过 JS 调用工具：请调用 run_js，并在脚本里使用全局对象 aict 的 SDK 方法完成${sdkScope}；其它工具不会直接提供。\n")
        }
        if (WEBSEARCH in names) {
            sb.append("- 当问题涉及最新信息、实时数据、具体事实或你不确定的内容时，调用 websearch 检索；回答中可用 [1] [2] 标注来源。\n")
        }
        if (DRAW_SVG in names || DRAW_CHART in names || DRAW_FLOW in names) {
            sb.append("- 当用户需要图解、可视化、数据图表、流程图或结构示意时，优先调用对应绘图工具生成图片素材；不要用纯文字描述代替可绘制的图。\n")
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
        if (ASK_USER in names) {
            sb.append("- 当需要用户补充关键信息、在多个方案中选择、确认偏好或做决定时，调用 ask_user：应用会弹出原生对话框（可带预设选项，也允许用户自定义输入）并阻塞等待回答，结果以 JSON 返回（answered / answer / choice / selected / cancelled / timedOut）。只有 answered=true 时才能使用 answer；cancelled 或 timedOut 表示用户没有回答，不要替用户编造答案，可说明情况或稍后再问。能从上下文或常识推断的简单问题不要问，一次尽量只问一个明确问题。")
            if (sdkActive && ASK_USER in sdkTools) {
                sb.append("需要根据回答走不同处理分支时，可在 run_js 内用 aict.askUser(...) 提问并在同一个脚本里直接分支，省去中间往返。")
            }
            sb.append("\n")
        }
        if (RECALL_CONTEXT in names) {
            sb.append("- 当更早的对话已被摘要压缩，或需要核对本地历史原文里的细节（数值、结论、之前给出的方案）时，调用 recall_context 用关键词检索历史消息，只返回匹配片段，不会把全部旧历史放回上下文；当前上下文中已能看到的内容无需检索。\n")
        }
        if (RUN_JS in names) {
            sb.append("- run_js 是你的计算器：遇到复杂数值计算、大数/小数精度、幂与开方、统计汇总、日期换算、枚举验证、需要精确结果或心算没把握的问题时，优先调用 run_js 执行 JavaScript，不要靠心算硬想。代码里用 print() / console.log() 输出结果，或把结果写成最后一个表达式；可用 Math、JSON、BigInt、Date 等标准对象。单次计算最长 10 秒（等待用户回答期间不计时），不能访问网络/文件/Java，输出上限约 8000 字符。\n")
        }
        if (sdkActive) {
            val docs = SDK_METHOD_DOCS.filterKeys { it in sdkTools }.values.joinToString("、")
            val extra = sdkTools.filterNot { it in SDK_METHOD_DOCS.keys }
            if (ASK_USER in sdkTools) {
                sb.append("- run_js 内可用 aict.askUser({question, options?, allowCustom?, timeoutSeconds?}) 向用户提问并阻塞等待回答；返回 JSON 文本，JSON.parse 后取 answered/answer/choice/selected，再在同一段脚本里按回答走不同分支（例如用户选 A 就执行 A 的处理），省去中间往返。用户思考等待期间不计入 run_js 的 10 秒执行超时。\n")
            }
            val draftHint = if (requireDraftMode) "，也可在同一次 run_js 里完成草稿 → 插图 → 发布" else ""
            sb.append("- run_js 内提供全局 SDK 对象 aict，参数与直接调用对应工具相同，返回值就是该工具的结果文本（失败时抛出 Error）：$docs。适合「用 JS 先算出数据/坐标，再直接生成 SVG / 图表 / 流程图」而不手抄参数${draftHint}；素材编号与直接调用共用同一套规则（如 svg_003_01、chart_003_02）。示例：const pts = xs.map(x => (x * 40 + 200) + ',' + (200 - x * x * 8)).join(' '); print(aict.drawSvg({ title: 'y = x²', svg: `<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"400\" height=\"260\"><polyline points=\"\${pts}\" fill=\"none\" stroke=\"#e53935\"/></svg>` }));。注意：websearch 与 view-assets 不能在 run_js 内调用。\n")
            if (extra.isNotEmpty()) {
                sb.append("- 插件提供的扩展工具可在 run_js 内通过 aict.call(\"工具名\", {参数对象}) 调用（等价于 aict.callTool），可用工具：${extra.joinToString("、")}；返回值同样是结果文本。\n")
            }
        }
        if (requireDraftMode && REPLY in names) {
            sb.append("\n【答复工作流（必须严格遵守）】\n")
            sb.append("- 最终展示给用户的答复只能通过 reply 工具发布。调用 reply 之前你输出的普通文字不会直接作为答复展示（只会作为折叠的过程记录）。\n")
            sb.append("- 标准流程：1) 先用 websearch / draw-* 等工具准备素材；2) 调用 draft 写入完整草稿（Markdown 正式稿，正文不要手写图片语法）；3) 调用 add_assets 把素材按上文/下文精确插入草稿；4) 不确定草稿内容时调用 read_draft 核对；5) 需要修改时调用 edit_draft 做精确匹配替换，只有在需要整体重写时才再次调用 draft 覆盖（不鼓励）；6) 完成后必须调用 reply 发布，reply 之后本轮立即结束，不要再输出任何内容。\n")
            sb.append("- 即使不需要素材，也必须先调用 draft 写完整答复，再调用 reply 发布；不要跳过 reply，否则本轮会被判定为错误。\n")
            sb.append("- draft 的内容就是最终展示给用户的正式答复，请写成完整成品，不要写“我将……”“下面我来……”之类过程描述。\n")
            sb.append("- 素材编号形如 svg_001_01 / chart_002_01 / flow_004_03（前缀_轮数_本轮第几个），由绘图工具返回。add_assets 需要提供 asset_id 与位置上下文：above（插入点紧邻的上文原文）和/或 below（插入点紧邻的下文原文），至少提供一个；不要自己手写素材引用语法。\n")
        } else if (requireDraftMode && sdkOnly) {
            sb.append("\n【答复工作流（必须严格遵守，全部通过 run_js 内的 aict SDK）】\n")
            sb.append("- 工具只能通过 run_js 内的 aict 调用：用 aict.drawSvg / aict.drawChart / aict.drawFlow 准备素材，aict.draft({content}) 写入完整草稿，aict.addAssets({asset_id, above?, below?}) 插入素材，需要时 aict.readDraft() / aict.editDraft({old_string, new_string, replace_all?})，最后必须调用 aict.reply() 发布草稿。\n")
            sb.append("- aict.reply() 之后本轮立即结束，不要再输出任何内容；没有通过 aict.reply() 发布草稿就结束本轮会被判定为错误。\n")
            sb.append("- 即使不需要素材，也必须先 aict.draft 写完整答复，再 aict.reply 发布；草稿内容就是最终展示给用户的正式答复（Markdown 正式稿，不要手写图片语法）。\n")
            sb.append("- 可以在同一次 run_js 里完成「计算 → 生成素材 → 打草稿 → 插素材 → 发布」，用 print() 输出返回结果便于检查素材编号。\n")
        }
        sb.append("- 不要在回复中暴露工具参数 JSON；用自然语言结合图片说明。\n")
        if (draftEnabled) {
            sb.append("\n【draft 模式强制要求（最高优先级，覆盖其它输出格式说明）】\n")
            sb.append("- 本会话已勾选「要求遵从 draft 模式」：任何最终答复都必须先写入草稿再发布。未调用 reply 而直接输出的普通文字只会被当成工作过程，用户看不到，系统会判定未完成并自动重试。\n")
            if (sdkOnly) {
                sb.append("- 必须通过 run_js 内的 aict 完成：aict.draft({content}) 写入完整草稿 → 需要素材时 aict.addAssets({asset_id, above?, below?}) 插入 → 最后必须调用 aict.reply() 发布；aict.reply() 之后本轮立即结束。\n")
            } else {
                sb.append("- 必须调用工具完成：draft({content}) 写入完整草稿 → 需要素材时 add_assets({asset_id, above?, below?}) 插入 → 最后必须调用 reply() 发布；reply 之后本轮立即结束。\n")
            }
            sb.append("- 即使不需要素材、或用户要求简短，也必须先 draft 再 reply，不得跳过，不要直接在普通正文里作答。\n")
        }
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
                    put("description", "要查看的素材编号（绘图工具返回的 asset_id，如 svg_001_01）")
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("asset_id")) })
        },
    )

    private fun recallContextSpec() = ToolSpec(
        name = RECALL_CONTEXT,
        description = "从当前会话的本地历史原文中按关键词检索片段（包括已被摘要压缩的更早对话、助手过程文字与工具结果）。当需要核对早期细节、数值、先前结论或用户早前提到的信息时使用；只返回匹配片段，不会把全部历史放回上下文。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("query") {
                    put("type", "string")
                    put("description", "检索关键词（可多个词，用空格分隔；不区分大小写）")
                }
                putJsonObject("limit") {
                    put("type", "integer")
                    put("description", "最多返回多少条匹配消息（可选，1–10，默认 4）")
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("query")) })
        },
    )

    private fun askUserSpec() = ToolSpec(
        name = ASK_USER,
        description = "向用户提问并阻塞等待回答（应用内原生对话框）：适合需要用户补充关键信息、在多个方案中选择、确认偏好或关键决定时使用。传入 question 与可选 options 预设选项（字符串数组）；allowCustom 控制是否允许用户输入自定义文本（默认 true）。用户回答后返回 JSON：{answered, answer, choice, selected, cancelled, timedOut}。等待超时默认 120 秒（timeoutSeconds 5–300）。不要用它询问可从上下文推断的信息，也不要替用户编造回答。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("question") {
                    put("type", "string")
                    put("description", "要向用户提出的问题（尽量简洁、一次只问一件事）")
                }
                putJsonObject("options") {
                    put("type", "array")
                    put("items", buildJsonObject { put("type", "string") })
                    put("description", "预设选项列表（字符串，可选）；用户可从中选择，也可自定义输入（见 allowCustom）。不要自己额外加“其他”选项")
                }
                putJsonObject("allowCustom") {
                    put("type", "boolean")
                    put("description", "是否允许用户输入自定义文本（可选，默认 true）；设为 false 时用户只能从预设选项中选择")
                }
                putJsonObject("title") {
                    put("type", "string")
                    put("description", "对话框标题（可选，默认“AICT 需要你的回答”）")
                }
                putJsonObject("placeholder") {
                    put("type", "string")
                    put("description", "自定义输入框的占位提示（可选）")
                }
                putJsonObject("timeoutSeconds") {
                    put("type", "integer")
                    put("description", "等待用户回答的超时秒数（可选，默认 120，范围 5–300）；超时返回 timedOut=true")
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("question")) })
        },
    )

    private fun runJsSpec() = ToolSpec(
        name = RUN_JS,
        description = "执行一段 JavaScript（内置 Rhino 引擎）并把输出返回给你，作为精确计算器使用；同时提供 aict SDK（aict.drawSvg / drawChart / drawFlow / draft / readDraft / editDraft / addAssets / reply / askUser），参数与对应工具一致、返回同一份结果文本，可以直接把计算出的坐标/数据拼进 SVG 或生成图表，无需手抄参数；也可用 aict.askUser({question, options}) 弹出原生对话框问用户并阻塞等待回答，在同一段脚本里根据回答（aict）走不同分支，省 Token。用 print() / console.log() 输出，或把最后一个表达式作为结果返回；支持 Math、JSON、BigInt、Date、数组与对象；不能访问网络、文件或 Java 类，单次计算最长 10 秒（等待用户回答期间不计时）。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("code") {
                    put("type", "string")
                    put("description", "要执行的 JavaScript 代码（ES6）。例如：print(1234567 * 89)；或 last = [...]; last 作为最后一个表达式自动返回。输出为纯文本，不要依赖外部库。")
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("code")) })
        },
    )

    private fun draftSpec() = ToolSpec(
        name = DRAFT,
        description = "打草稿：把完整的最终答复草稿写入草稿区（Markdown 正式稿）。若草稿已存在，再次调用会直接覆盖原草稿（不鼓励；局部修改请用 edit_draft）。图片素材不要手写，稍后用 add_assets 插入。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("content") {
                    put("type", "string")
                    put("description", "完整的草稿正文（Markdown）。它会成为展示给用户的正式答复。")
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("content")) })
        },
    )

    private fun readDraftSpec() = ToolSpec(
        name = READ_DRAFT,
        description = "读取当前草稿全文，用于核对内容、确认素材位置或准备精确修改。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
        },
    )

    private fun editDraftSpec() = ToolSpec(
        name = EDIT_DRAFT,
        description = "修改草稿：仅在草稿已存在时使用。按精确匹配把草稿中的 old_string 替换为 new_string；old_string 必须与草稿原文完全一致且唯一出现（出现多次时需提供更长上下文，或设置 replace_all=true）。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("old_string") {
                    put("type", "string")
                    put("description", "草稿中要被替换的原文片段，必须精确匹配")
                }
                putJsonObject("new_string") {
                    put("type", "string")
                    put("description", "替换后的新内容（可为空字符串表示删除）")
                }
                putJsonObject("replace_all") {
                    put("type", "boolean")
                    put("description", "是否替换所有匹配项（可选，默认 false；默认要求 old_string 唯一出现）")
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("old_string")); add(JsonPrimitive("new_string")) })
        },
    )

    private fun addAssetsSpec() = ToolSpec(
        name = ADD_ASSETS,
        description = "把已生成的图片素材插入草稿的指定位置。需要指定素材编号 asset_id，以及位置上下文：above（插入点紧邻的上文原文）和/或 below（插入点紧邻的下文原文），至少提供一个。工具会在该位置单独插入图片引用，模型不要自己手写图片 Markdown。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("asset_id") {
                    put("type", "string")
                    put("description", "素材编号（绘图工具返回的 asset_id，如 svg_001_01）")
                }
                putJsonObject("above") {
                    put("type", "string")
                    put("description", "插入点紧邻的上文原文片段（其下方将插入图片），与 below 至少提供一个")
                }
                putJsonObject("below") {
                    put("type", "string")
                    put("description", "插入点紧邻的下文原文片段（其上方将插入图片），与 above 至少提供一个")
                }
            }
            put("required", buildJsonArray { add(JsonPrimitive("asset_id")) })
        },
    )

    private fun replySpec() = ToolSpec(
        name = REPLY,
        description = "给出最终答复并结束本轮：把当前草稿直接作为正式回复展示给用户。调用前必须已有草稿；调用 reply 后 agent 循环立即结束，不要输出其他内容。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
        },
    )
}

// ---------------- 参数解析辅助 ----------------

fun parseArgs(args: String): JsonObject = runCatching {
    val el = kotlinx.serialization.json.Json.parseToJsonElement(args.ifBlank { "{}" })
    if (el is JsonObject) el else JsonObject(emptyMap())
}.getOrDefault(JsonObject(emptyMap()))

fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

/** 不裁剪首尾空白，用于需要逐字精确匹配的参数（如 edit_draft 的原文） */
fun JsonObject.rawStr(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.let {
    it.contentOrNull?.lowercase() in setOf("true", "1", "yes")
} ?: false

fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
