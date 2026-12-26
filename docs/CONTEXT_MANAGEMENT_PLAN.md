# AICT 上下文管理规划

> 状态：**阶段 1–4 已全部实现（V5.0.0 实现预算/瘦身/摘要/用户控制；V5.1.0 补齐阶段 3 的 `recall_context` 检索回看与前缀稳定性，阶段 4 的 `onContextBuild` 观察钩子与自定义协议统一历史；V5.1.1 独立「上下文与压缩」设置页与跨提供商摘要模型选择）** · 适用版本：V6.0.0 · 目标：在不丢关键信息的前提下，把每轮请求控制在模型上下文窗口内，并降低 token 成本与延迟。
>
> 实现位置：`context/ContextEngine.kt`（估算、预算、轮次、瘦身、摘要输入、规划、`recall` 历史原文检索）、`AppViewModel.kt`（`buildRequestContext` / `generateContextSummary` / `compactContext` / `contextReport` / `updateContextSummary` / `dispatchContextBuildHook` / `dispatchPluginError` / `recall_context` 工具执行）、`tools/Tooling.kt`（`recall_context` 定义与 SDK）、`ui/components/ContextDialog.kt`（诊断与手动压缩面板）、`ui/screens/SettingsScreen.kt`（设置入口）与 `ui/screens/ContextSettingsScreen.kt`（上下文与压缩独立设置页）。摘要以 Markdown 要点文本保存（不强制 JSON 解析），覆盖范围以消息 id + 条数记录并对齐轮次边界；旧版会话/导出兼容（无摘要即完整历史）。
>
> V5.1.1 补齐：压缩策略集中到独立「上下文与压缩」设置页（当前模型预算概览、保留轮数/软硬阈值滑块、摘要模型选择器可跨提供商搜索并支持失效回退、恢复默认设置）。
> V5.1.0 补齐：阶段 3 新增 `recall_context` 工具（仅返回匹配片段、不超过 4000 字符；可选 `aict.recallContext` / SDK 工具开关 `toolRecallContext`），摘要成批触发的稳定性与前缀稳定（system/工具顺序固定、临时 nudge 不落盘）；阶段 4 新增 `onContextBuild` 只读钩子（预算、分区 token、瘦身/裁剪/摘要/拦截状态）并确保自定义协议收到统一预算/摘要/瘦身后的 `ctx.history`（协议上下文仍附带 reasoning/processText 元数据，文档已注明不计入内置估算）。阶段 3 的「摘要质量评估」属于离线抽样验证指标（对比有/无摘要的问答一致率），不随应用运行。

## 1. 现状基线

目前的上下文是**完全无状态、按请求现拼**，本地没有裁剪、摘要或 token 预算：

| 组成 | 现状 |
|---|---|
| system | 会话级提示词优先，否则全局提示词；追加 `工具使用说明`（按启用工具变化）；勾选 draft 模式时再追加 `draft 模式强制要求`（强引导）；插件 `beforeRequest` 可替换/追加并合并本次模型参数；强制搜索首轮临时附加网页结果（≤ 9000 字符） |
| messages | 从会话第一条消息到当前用户的**全部历史**，不裁剪不摘要；只发送 `content`、附件、`toolCalls`/`toolRuns`；不发送 `reasoning`、`processText`、`usage`、`search` 元数据 |
| 工具循环 | 每轮模型调用 + 工具结果单独记为一条助手消息（界面合并展示），下一轮完整重发；draft 模式重试会带一次性的临时校验消息（不落盘） |
| 附件 | 每次请求都从本地重新读取图片/PDF/音频/视频并 base64 成 data URL 重发；文本文件内联 `<file>` |
| 工具结果 | websearch ≤ 9000 字符；`run_js` 输出 ≤ 8000 字符；`read_draft` 返回完整草稿；`view-assets` 的 PNG base64 存在 ToolRun 里并在后续请求继续作为图片消息重发 |
| 窗口限制 | 无。`ModelConfig.contextWindow` 仅配置/展示，不参与控制；`maxToolRounds`（默认 20，1–100）只限制单轮工具循环；`draftReplyRetries`（默认 3，0–10）只控制 draft 模式未 reply 的重试；token 统计只用于展示 |
| 其它 | 会话标题生成独立请求（最近 8 条、每条 ≤300 字）；自定义协议插件拿到更完整的原始历史 JSON |

主要风险：长对话、多轮工具（websearch/draft/read_draft）与多张图片 Base64 会线性膨胀，最终触发服务端 400 上下文超限；成本与首字延迟上升；历史中的旧图片/旧工具结果对当前回答贡献很低却占比极高。

## 2. 目标与原则

1. **绝不静默丢关键信息**：当前用户问题、最新一轮工具链、系统约束、未完成的草稿/待确认事项始终保留。
2. **可预算、可解释、可回看**：每轮请求前估算 token 与各分区占比；触发压缩/裁剪时在界面上可看到“已压缩 N 条历史/已省略旧图片”；原文仍保留在本地会话，可展开或重新启用。
3. **前缀稳定、利于缓存**：system 与工具定义保持稳定；历史只追加，直到触发压缩；临时校验（draft 重试 nudge、强制搜索注入）不污染落盘历史，避免破坏缓存。
4. **按边界裁剪，不拆结构**：只在一个完整“轮次”或完整工具调用（assistant tool_call + 对应 tool 结果）边界处裁剪；不拆开 tool_use/tool_result 配对。
5. **自适应模型与协议**：预算基于模型 `contextWindow`、`maxOutput`（Anthropic 默认 4096）与协议差异；未知窗口使用保守默认值（如 32K），可手动覆盖。

## 3. 预算模型

### 3.1 窗口预算

```
usableTokens = contextWindow
             - reservedOutputTokens         // maxOutput 或协议默认/用户 max_tokens，至少 1024
             - safetyMargin                 // 默认 8% 或 2048，取较大值
             - responseFormatOverhead       // 工具定义 + provider 额外字段的估算
```

- 若 `contextWindow` 缺失：按 `model.contextWindow ?: 32_000`，并在设置里允许用户为每个模型覆盖。
- 写入前估算：优先使用最近一次 API 返回的 `usage.inputTokens` 校准；本地估算采用保守系数（中文约 1 token/字，英文约 0.3 token/字符，再乘 1.15 安全系数）。
- 图片/音频/视频按模型模态计价：无法精确估算时按固定档位计入（如每张图 1,000–2,000 tokens，视频/音频更高），并在发送前检查数量上限。
- 两级阈值：
  - **软阈值 75%**：进入轻度整理（截短旧工具结果、旧图片降级为占位符）。
  - **硬阈值 90%**：进入轮次级压缩/摘要，必须把估算值降到硬阈值以下才发请求。
  - 单轮工具循环内若某次工具结果会使总量超过硬阈值：先截断该结果（保留首尾 + 标记），必要时终止本轮并提示用户“本轮工具结果过大，已保存到文件/请缩小范围”。

### 3.2 保留优先级（从高到低）

| 优先级 | 内容 | 裁剪策略 |
|---|---|---|
| P0 | 系统提示词 + 工具说明 + draft 强引导 + 插件 beforeRequest 追加 | 永不裁剪（过长由用户/插件自担，可在诊断里告警） |
| P1 | 当前用户消息（含附件文本）+ 本轮已产生的工具调用与结果 | 永不丢；仅对超长工具结果做头尾截断并保留 artifact 引用 |
| P2 | 最近 N 轮完整对话（默认 6 轮，可配 2–12） | 完整保留；其中旧图片可降级 |
| P3 | 更早对话 | 增量摘要为结构化“会话纪要”，原文留在本地 |
| P4 | 更早的附件/图片 base64、完整工具结果、草稿读写记录 | 只保留轻量引用（asset id、文件名、摘要、工具名与状态） |
| P5 | 已结束轮次的 reasoning / processText | 本来就不进请求，不占预算 |

## 4. 压缩与裁剪策略

### 4.1 第一层：无损瘦身（发送前，不落盘）

1. **旧附件降级**：仅保留最近 K 条用户消息的图片/音频/视频为 base64（默认 K=2 或按窗口动态算）；更早的附件替换为一行占位文本：
   `[历史图片 a.jpg：已省略图像内容，保留文件引用 att_xxx]`。
   保留所有附件元数据（类型/文件名/尺寸/大小），避免模型误以为用户从没发过。
2. **旧 view-assets PNG**：`ToolRun.imagePng` 仅在当前用户轮次（或最近一轮工具链）内作为图片发送；历史轮次替换为 `[图像渲染结果 asset://svg_003_01 已省略]`，坚持“模型需要再看可重新调用 view-assets”。
3. **工具结果定长截断**：
   - websearch/draw/run_js 等已有上限，历史轮次进一步收紧（默认历史工具结果每人 ≤ 2000 字符，保留前 70% 与后 20% + 省略标记；当前轮保持原上限）。
   - `read_draft` 等大结果在落盘/发送时只保留最终草稿快照；工具过程记录在历史请求中折叠为“已读取草稿（N 字符）”。
4. **重复内容去重**：同一轮多次 `draft` 覆盖或 `edit_draft` 链，只在历史中保留最后一次草稿结果引用。

### 4.2 第二层：轮次级滚动摘要

- **触发条件**：估算超过软阈值，或历史轮数超过 `summaryAfterRounds`（默认超过 12 轮）。
- **划块**：按完整轮次从最旧开始选出一批（至少 1 轮、至多到保留最近 N 轮之前），要求不拆工具配对。
- **摘要生成**：使用当前模型或指定的小模型（可在设置中选择“跟随当前模型 / 快速模型”），输入为该批次的精简文本（不含 base64），系统提示固定为“生成可追溯的会话纪要”，输出结构：
  ```json
  {
    "coveredUntilMessageId": "...",
    "topics": ["..."],
    "decisions": ["..."],
    "openQuestions": ["..."],
    "userPreferences": ["..."],
    "importantArtifacts": ["draft:...", "svg_001_01"],
    "turns": [{"roleSummary": "..."}]
  }
  ```
- **存储**：`ChatSession.contextSummary: ContextSummary?`，包含 `coveredMessageIds`（或最后覆盖消息 id）、摘要文本、估算 token、生成时间、生成模型。原文不动，界面提供「查看原文」。摘要失败时降级为“超限时截断最旧轮次”的硬保底，不能阻塞请求。
- **增量更新**：新摘要只覆盖“旧摘要已覆盖的消息之后、到本次新截断点之前”的消息；把旧摘要本身作为输入一起滚动，避免重复摘要导致信息丢失/漂移。

### 4.3 第三层：硬上限兜底

- 经过摘要与瘦身仍超硬阈值：从最旧的可裁剪轮次开始整轮丢弃，只保留摘要与最近 N 轮；每次丢弃写入 `contextMeta.droppedRanges`，界面提示“因上下文超限省略了更早的 N 轮，原文仍保存在本地”。
- 若当前用户消息/工具定义本身就超过窗口：在发送前拦截并给出明确错误（例如“当前问题 + 工具定义超出模型窗口，请切换更大窗口模型或关闭部分工具”），不发无效请求。

## 5. 数据模型与兼容

在 `ChatSession` 增加（均带默认值，旧数据/旧导出兼容）：

```kotlin
@Serializable
data class ContextSummary(
    val coveredUntilMessageId: String,
    val text: String,
    val tokens: Int,
    val model: String,
    val updatedAt: Long,
)

@Serializable
data class ContextMeta(
    val lastEstimateTokens: Int = 0,
    val lastInputTokens: Int = 0,   // 最近一次 API usage 校准
    val compactedRounds: Int = 0,
    val droppedMessageIds: List<String> = emptyList(),
)
```

- `ChatSession` 新增 `contextSummary: ContextSummary? = null`、`contextMeta: ContextMeta = ContextMeta()`。
- 导出格式 `ExportSession` 同步新增字段；`ExportBundle.version` 升到 2，导入兼容 version 1（缺省即无摘要）。
- App 设置新增（均带默认值）：`contextAutoCompact: Boolean = true`、`contextKeepRecentRounds: Int = 6`、`contextSoftRatio: Float = 0.75f`、`contextHardRatio: Float = 0.90f`、`contextSummaryModel: String = ""`（空=当前模型）。
- 协议细节：OpenAI Chat / Responses / Anthropic 的裁剪都在统一的 `List<ChatMessage>` 层完成，再由现有 `buildOpenAiChatBody / buildResponsesBody / buildAnthropicBody` 转换；保证不切断 assistant tool_call 与 tool 结果。`draft` 重试 nudge 与强制搜索注入是请求级临时消息，不写入历史、不参与摘要。

## 6. 请求组装流程（目标）

```
1. 组装 system：用户提示词 + 工具说明 + draft 强引导 + 插件 beforeRequest
2. 估算 system + tools 的 token
3. 构造候选历史：
   a. 最近 K 轮完整历史（P1/P2）
   b. contextSummary（如有）
   c. 更早轮次的“瘦身后”历史（若未摘要）
   d. 本轮临时消息（强制搜索上下文 / draft 重试 nudge，始终尽量靠后）
4. 估算总 token（分区统计）
5. while 估算 > usableTokens：
   - 软阈值内：瘦身旧附件/旧图片/旧工具结果（4.1）
   - 仍超：摘要最旧批次（4.2），更新 contextSummary
   - 仍超：整轮丢弃最旧可裁剪轮次（4.3）
6. 超过硬阈值且无法再裁：拦截并提示，不发请求
7. 发送请求 → 成功后用 usage.inputTokens 写回 contextMeta.lastInputTokens 并校准估算系数
```

## 7. 可观测性与用户控制

- **上下文诊断面板**（会话内“上下文”入口或工作过程顶部小条）：显示 `已用/可用 token` 分区条（system / 摘要 / 最近对话 / 工具结果 / 附件），对应百分比与估算误差；最近一次真实 `inputTokens`。
- **事件提示**：发生摘要/省略时在界面显示可展开的提示卡（“已压缩 8 条历史为 1 条纪要，原文保留”）；用户可点开查看摘要内容，或“恢复完整历史”重发（若仍超限则拦截提示）。
- **手动操作**：设置/会话菜单提供「立即压缩上下文」「清空摘要」；`摘要` 可编辑（用户可修正要点，避免摘要漂移）。
- **导出**：导出包含摘要与 meta；原文全量仍保留。提供“仅导出精简版”选项（不导出旧大图）作为后续。
- **插件钩子**：新增 `onContextBuild`（只读观察：消息数、估算 token、压缩事件）供插件记录/监控，不让插件默认改写裁剪结果（需独立权限）。

## 8. 分阶段实施路线

### 阶段 1：可预算 + 无损瘦身（优先，低风险）

- 引入 token 估算器（按字符/图片档位，带安全系数；用 API usage 校准）。
- 读取 `model.contextWindow` / `maxOutput`，缺省 32K；设置里支持每模型覆盖。
- 发送前做旧图片/旧 view-assets PNG 占位降级、历史工具结果截断（保持当前轮完整）。
- 上下文诊断信息先以“会话信息/调试面板”只读展示；超窗口时拦截并给出可操作提示。
- 验收：用 1 个长对话（>100 轮 + 多图 + 多工具）不再 400；估算误差 ±25% 内；当前轮与最近 6 轮内容对模型不变。

### 阶段 2：增量滚动摘要 + 手动压缩

- 数据模型加 `contextSummary/contextMeta` 与导出兼容。
- 实现摘要生成（当前模型或轻量模型）、阈值触发、手动“立即压缩”、摘要可查看/编辑/清空。
- 摘要失败降级为整轮丢弃并提示；裁剪严格按轮次/工具配对边界。
- 验收：摘要后长对话仍能回答早期关键事实；摘要成本 < 被压缩原 token 的 15%；超过软/硬阈值时行为与配置一致。

### 阶段 3：检索式回看与优化

- 可选工具 `recall_context(query)`：从本地归档原文按关键词检索返回片段（不把全部旧历史放回窗口）。
- 前缀缓存优化：压缩事件尽量成批触发，减少频繁改写前缀；按协议固定 system/工具顺序。
- 摘要质量评估：抽样对比“有摘要 vs 全量历史”的问答一致率；调整保留轮数与摘要结构。

### 阶段 4：插件与高级场景

- `onContextBuild` 观察钩子；插件声明自身工具结果的估算/截断策略（如自定义协议插件）。
- 自定义协议（`PluginProtocolAdapter`）的上下文由宿主先过统一预算/摘要，再把瘦身后的历史交给插件，防止插件协议同样爆窗。

## 9. 测试计划

1. **预算单元测试**：估算函数、软/硬阈值、缺省窗口、未知模型、极端大消息；`maxOutput` 保留。
2. **边界裁剪测试**：不拆分 `assistant tool_call + tool 结果`；按完整轮次切割；`read_draft/draft` 链保留最终草稿；最近 N 轮与当前用户消息始终保留。
3. **图片/工具替换测试**：旧图仅剩占位文本且元数据完整；view-assets PNG 仅当前轮发送；`run_js`/websearch 历史截断带上标记。
4. **摘要测试**：mock 模型生成结构化摘要；失败降级；增量覆盖不重复；用户编辑后的摘要优先；导出/导入 roundtrip。
5. **协议回归**：OpenAI Chat / Responses / Anthropic 三种请求体在压缩前后都合法；draft 重试 nudge 与强制搜索临时注入不被写入年终历史/摘要。
6. **端到端长会话测试**：100+ 轮、多工具、多图片的模拟请求，断言不超窗、不丢当前问题、诊断面板数字一致。
7. **性能/成本**：摘要调用 token 与延迟预算；压缩不阻塞输入（摘要可异步预生成，发送前若未完成则先瘦身/硬截断保证可用）。

## 10. 验收指标

- 长对话在常见模型窗口（32K/128K/1M）下 **0 次上下文超限 400**。
- 相同长会话的每轮平均输入 token 相比现状下降 ≥ 40%（图片/工具密集型场景更明显），且最新 6 轮与当前问题对模型完全等价。
- 摘要造成的早期事实问答正确率下降 ≤ 5%（抽样评估），且任何省略/压缩均可被用户看到并回看原文。
- 压缩/摘要过程不改变会话原始数据与导出完整性；旧版本会话/导出无迁移失败。
