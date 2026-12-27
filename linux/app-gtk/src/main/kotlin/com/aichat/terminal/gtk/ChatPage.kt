package com.aichat.terminal.gtk

import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.Route
import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.ChatMessage
import com.aichat.terminal.data.Role
import com.aichat.terminal.data.SearchMode
import com.aichat.terminal.data.ToolCallMode
import com.aichat.terminal.data.attachmentLabel
import com.aichat.terminal.platform.WavRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.gnome.adw.AlertDialog
import org.gnome.gtk.Align
import org.gnome.gtk.Button
import org.gnome.gtk.CheckButton
import org.gnome.gtk.Switch
import org.gnome.gtk.Widget
import java.io.File
import java.nio.file.Files
import java.util.Base64

class ChatPage(private val shell: AppShell, private val sessionId: String) {
    private val vm: AppViewModel get() = shell.vm
    private val scope get() = shell.scope
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

    private val bridge = WebBridge { msg -> onJsMessage(msg) }
    private val titleLabel = label("对话", "title-3")
    private val modelButton = button("模型") { showModelPicker(shell) }.apply { addCssClass("flat") }
    private val contextButton = button("上下文") { showContextDialog(shell) }.apply { addCssClass("flat") }
    private val toolsButton = button("工具") { showToolSettings() }.apply { addCssClass("flat") }
    private val moreButton = iconButton("view-more-symbolic", "更多") { showMoreActions() }

    private val inputArea = textArea("", height = 74)
    private val sendButton = button("发送", "suggested-action") { onSendClicked() }
    private val recordButton = button("录音") { onRecordClicked() }.apply { addCssClass("flat") }
    private val attachButton = button("＋附件") { onAttachClicked() }.apply { addCssClass("flat") }
    private val statusLabel = label("", "caption").dim()
    private val attachmentsBox = vbox(2)
    private val pendingAttachments = ArrayList<Attachment>()

    private var recording: WavRecorder? = null
    private var recordingFile: File? = null
    private var stateJob: Job? = null
    private var lastPushed = ""
    private var lastTitle = ""

    val widget: Widget = run {
        val composer = vbox(6).apply {
            margins(start = 10, end = 10, top = 6, bottom = 10)
            append(attachmentsBox)
            append(textAreaScrolled(inputArea, 74))
            append(
                hbox(6).apply {
                    append(attachButton)
                    append(recordButton)
                    append(statusLabel.apply { setHexpand(true) })
                    append(sendButton)
                },
            )
        }
        val top = vbox(0).apply {
            setVexpand(true)
            append(bridge.view.apply {
                setHexpand(true)
                setVexpand(true)
            })
            append(composer)
        }
        val toolbar = org.gnome.adw.ToolbarView()
        toolbar.setContent(top)
        bindHeader(toolbar)
        stateJob = vm.state.observe(scope) { st -> onState(st) }
        bridge.load(shell.web.chatUrl) {
            pushState()
            if (System.getProperty("AICT_SMOKE") == "1") {
                bridge.evalResult(
                    """(() => { window.aictPush({messages:[{id:'m1',role:'USER',content:'hello ${'$'}x^2${'$'}',attachments:[],toolRuns:[],createdAt:1}],streaming:false}); return JSON.stringify({md: typeof AictMd, push: typeof window.aictPush, katex: document.querySelectorAll('.katex').length, len: document.getElementById('messages').innerHTML.length, text: document.getElementById('messages').innerText.slice(0,60)}); })()""",
                ) { res -> println("SMOKE_WEB_CHECK=$res") }
            }
        }
        toolbar
    }

    private fun bindHeader(toolbar: org.gnome.adw.ToolbarView) {
        val header = org.gnome.adw.HeaderBar()
        header.packStart(iconButton("go-previous-symbolic", "返回") { vm.back() })
        header.setTitleWidget(titleLabel)
        listOf(modelButton, toolsButton, contextButton, moreButton).forEach { header.packEnd(it) }
        toolbar.addTopBar(header)
    }

    fun dispose() {
        runCatching { stateJob?.cancel() }
        runCatching { recording?.stop() }
        recording = null
    }

    private fun onState(st: AppUiState) {
        val session = st.session
        val title = session?.takeIf { it.id == sessionId }?.title?.ifBlank { "对话" } ?: "对话"
        if (title != lastTitle) {
            lastTitle = title
            titleLabel.setText(title)
        }
        val provider = st.providers.firstOrNull { it.id == st.settings.currentProviderId }
        val model = provider?.models?.firstOrNull { it.id == st.settings.currentModelId }
        modelButton.setLabel(if (provider != null && model != null) "${provider.name} · ${model.displayName}" else "选择模型")

        val streaming = st.streamingSessionId == sessionId
        sendButton.setLabel(if (streaming) "停止" else "发送")
        statusLabel.setText(
            when {
                !streaming -> ""
                st.phase == com.aichat.terminal.StreamPhase.SEARCHING -> "正在联网搜索…"
                st.phase == com.aichat.terminal.StreamPhase.WAITING -> "等待模型响应…"
                st.phase == com.aichat.terminal.StreamPhase.THINKING -> "模型思考中…"
                st.phase == com.aichat.terminal.StreamPhase.ANSWERING -> "正在生成答复…"
                else -> "正在生成…"
            },
        )
        pushState()
    }

    private fun pushState() {
        val st = vm.state.value
        val session = st.session
        if (session == null || session.id != sessionId) {
            val obj = buildJsonObject {
                put("messages", JsonArray(emptyList()))
                put("streaming", false)
            }
            val s = obj.toString()
            if (s != lastPushed) {
                lastPushed = s
                bridge.pushAll("window.aictPush($s);")
            }
            return
        }
        val obj = buildJsonObject {
            put("sessionId", session.id)
            val streaming = st.streamingSessionId == session.id
            put("streaming", streaming)
            put("streamingMessageId", if (streaming) st.streamingMessageId ?: "" else "")
            put("phase", st.phase.name)
            put("messages", JsonArray(session.messages.map { messageJson(it) }))
        }
        val s = obj.toString()
        if (s != lastPushed) {
            lastPushed = s
            bridge.pushAll("window.aictPush($s);")
        }
    }

    private fun messageJson(m: ChatMessage): JsonObject = buildJsonObject {
        put("id", m.id)
        put("role", m.role.name)
        put("content", m.content)
        put("reasoning", m.reasoning)
        put("processText", m.processText)
        put("error", m.error?.let { JsonPrimitive(it) } ?: JsonNull)
        put("stopped", m.stopped)
        put("createdAt", m.createdAt)
        put("modelId", m.modelId)
        put("providerName", m.providerName)
        put(
            "usage",
            m.usage?.let { u ->
                buildJsonObject {
                    put("inputTokens", u.inputTokens)
                    put("outputTokens", u.outputTokens)
                    put("totalTokens", u.totalTokens)
                }
            } ?: JsonNull,
        )
        put("attachments", buildJsonArray {
            m.attachments.forEach { a -> add(attachmentJson(a)) }
        })
        put("toolRuns", buildJsonArray {
            m.toolRuns.forEach { run ->
                add(buildJsonObject {
                    put("name", run.name)
                    put("status", run.status)
                    put("resultText", run.resultText)
                    put("error", run.error?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("viewingAssetId", run.viewingAssetId?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("imagePng", run.imagePng?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("asset", run.asset?.let { asset ->
                        buildJsonObject {
                            put("id", asset.id)
                            put("kind", asset.kind)
                            put("title", asset.title)
                            put("svg", asset.svg)
                            put("summary", asset.summary)
                        }
                    } ?: JsonNull)
                })
            }
        })
        put("search", m.search?.let { s ->
            buildJsonObject {
                put("query", s.query)
                put("error", s.error?.let { JsonPrimitive(it) } ?: JsonNull)
                put("results", buildJsonArray {
                    s.results.forEach { r ->
                        add(buildJsonObject {
                            put("title", r.title)
                            put("url", r.url)
                            put("snippet", r.snippet)
                        })
                    }
                })
            }
        } ?: JsonNull)
    }

    private fun attachmentJson(a: Attachment): JsonObject = buildJsonObject {
        put("id", a.id)
        put("name", a.name)
        put("type", a.type.name)
        var label = attachmentLabel(a) + if (a.name.isNotBlank()) " · ${a.name}" else ""
        if (a.type == AttachmentType.AUDIO && a.durationMs > 0) {
            label += " · ${String.format("%.1f", a.durationMs / 1000.0)}s"
        }
        if (a.sizeBytes > 0) label += " · ${formatSize(a.sizeBytes)}"
        put("label", label)
        var dataUrl: String? = null
        if (a.type == AttachmentType.IMAGE && a.path.isNotBlank()) {
            val f = File(a.path)
            if (f.isFile && f.length() <= 12L * 1024 * 1024) {
                val b64 = Base64.getEncoder().encodeToString(f.readBytes())
                val mime = if (a.mime.startsWith("image/")) a.mime else "image/jpeg"
                dataUrl = "data:$mime;base64,$b64"
            }
        }
        put("dataUrl", dataUrl?.let { JsonPrimitive(it) } ?: JsonNull)
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
        else -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
    }

    private fun onJsMessage(raw: String) {
        Ui.onMain {
            val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return@onMain
            fun str(k: String): String = (obj[k] as? JsonPrimitive)?.content.orEmpty()
            when (str("action")) {
                "copy" -> {
                    copyToClipboard(bridge.view, str("text"))
                    shell.toast("已复制消息内容")
                }
                "edit" -> {
                    val msgId = str("messageId")
                    val text = str("text")
                    inputDialog(
                        shell.window,
                        "编辑消息并创建分支",
                        "修改后将基于该消息创建新的会话分支",
                        initial = text,
                        multiline = true,
                        confirmLabel = "保存并分支",
                        onOk = { newText ->
                            if (newText.isNotBlank()) {
                                val ok = vm.editAndBranch(sessionId, msgId, newText)
                                if (!ok) shell.toast("无法编辑该消息")
                            }
                        },
                    )
                }
                "regenerate" -> vm.regenerate()
                "openUrl" -> openUrl(str("url"))
            }
        }
    }

    private fun onSendClicked() {
        val st = vm.state.value
        if (st.streamingSessionId == sessionId) {
            vm.stopGeneration()
            return
        }
        val text = inputArea.text().trim()
        if (text.isEmpty() && pendingAttachments.isEmpty()) return
        val ok = vm.send(text, pendingAttachments.toList())
        if (ok) {
            inputArea.setText("")
            pendingAttachments.clear()
            renderPendingAttachments()
        }
    }

    private fun renderPendingAttachments() {
        attachmentsBox.clearChildren()
        if (pendingAttachments.isEmpty()) {
            attachmentsBox.setVisible(false)
            return
        }
        attachmentsBox.setVisible(true)
        pendingAttachments.forEach { a ->
            val row = hbox(6).apply {
                var labelText = attachmentLabel(a) + if (a.name.isNotBlank()) " · ${a.name}" else ""
                if (a.sizeBytes > 0) labelText += " · ${formatSize(a.sizeBytes)}"
                append(label(labelText, "caption").dim().apply { setHexpand(true) })
                append(iconButton("window-close-symbolic", "移除") {
                    pendingAttachments.remove(a)
                    renderPendingAttachments()
                })
            }
            attachmentsBox.append(row)
        }
    }

    private fun onAttachClicked() {
        chooseFile(shell.window, "选择要添加的附件") { file ->
            if (file == null) return@chooseFile
            val ext = file.extension.lowercase()
            val kind = when (ext) {
                "jpg", "jpeg", "png", "webp", "gif", "bmp" -> AttachmentType.IMAGE
                "pdf" -> AttachmentType.PDF
                "wav", "mp3" -> AttachmentType.AUDIO
                "mp4" -> AttachmentType.VIDEO
                else -> AttachmentType.TEXT
            }
            scope.launch(Dispatchers.IO) {
                val res = runCatching { vm.importAttachment(kind, file.toPath()) }.getOrElse { Result.failure(it) }
                Ui.onMain {
                    res.onSuccess { a ->
                        pendingAttachments.add(a)
                        renderPendingAttachments()
                    }.onFailure { e -> shell.toast("添加附件失败：${e.message ?: "未知错误"}") }
                }
            }
        }
    }

    private fun onRecordClicked() {
        val rec = recording
        if (rec == null) {
            val file = runCatching { Files.createTempFile("aict-rec-", ".wav").toFile() }.getOrNull() ?: return
            val recorder = WavRecorder(file)
            if (!recorder.start()) {
                file.delete()
                shell.toast("无法启动录音，请检查麦克风是否可用")
                return
            }
            recording = recorder
            recordingFile = file
            recordButton.setLabel("停止录音")
            shell.toast("开始录音（16kHz 单声道 WAV）")
        } else {
            val duration = rec.stop()
            val file = recordingFile
            recording = null
            recordingFile = null
            recordButton.setLabel("录音")
            if (file != null && file.length() > 44) {
                scope.launch(Dispatchers.IO) {
                    val res = vm.importRecording(file, duration)
                    Ui.onMain {
                        res.onSuccess { a ->
                            pendingAttachments.add(a)
                            renderPendingAttachments()
                        }.onFailure { e -> shell.toast("录音保存失败：${e.message ?: "未知错误"}") }
                    }
                }
            } else {
                file?.delete()
                shell.toast("录音内容为空")
            }
        }
    }

    private fun showToolSettings() {
        val session = vm.state.value.session ?: return
        val content = vbox(10).apply { margins(start = 16, end = 16, top = 12, bottom = 16) }
        var dialog: org.gnome.adw.Dialog? = null

        content.append(label("联网搜索模式", "heading").alignStart())
        val searchRow = hbox(6)
        SearchMode.values().forEach { mode ->
            val cb = CheckButton().apply {
                setLabel(mode.label)
                setActive(session.searchMode == mode)
                onToggled {
                    if (getActive()) vm.updateCurrentSession { it.copy(searchMode = mode) }
                }
            }
            searchRow.append(cb)
        }
        content.append(searchRow)

        content.append(label("工具调用方式", "heading").alignStart())
        val callRow = hbox(6)
        ToolCallMode.values().forEach { mode ->
            val cb = CheckButton().apply {
                setLabel(mode.label)
                setActive(session.toolCallMode == mode)
                onToggled {
                    if (getActive()) vm.updateCurrentSession { it.copy(toolCallMode = mode) }
                }
            }
            callRow.append(cb)
        }
        content.append(callRow)

        content.append(label("会话级工具开关", "heading").alignStart())
        data class ToolFlag(val title: String, val get: (com.aichat.terminal.data.ChatSession) -> Boolean, val set: (com.aichat.terminal.data.ChatSession, Boolean) -> com.aichat.terminal.data.ChatSession)
        val flags = listOf(
            ToolFlag("draw-svg（SVG 绘图）", { it.toolDrawSvg }, { s, v -> s.copy(toolDrawSvg = v) }),
            ToolFlag("draw-chart（数据图表）", { it.toolDrawChart }, { s, v -> s.copy(toolDrawChart = v) }),
            ToolFlag("draw-flow（流程图）", { it.toolDrawFlow }, { s, v -> s.copy(toolDrawFlow = v) }),
            ToolFlag("view-assets（回看图片，需视觉模型）", { it.toolViewAssets }, { s, v -> s.copy(toolViewAssets = v) }),
            ToolFlag("run_js（JavaScript 计算器）", { it.toolRunJs }, { s, v -> s.copy(toolRunJs = v) }),
            ToolFlag("ask_user（向用户提问）", { it.toolAskUser }, { s, v -> s.copy(toolAskUser = v) }),
            ToolFlag("recall_context（历史上下文回看）", { it.toolRecallContext }, { s, v -> s.copy(toolRecallContext = v) }),
        )
        flags.forEach { flag ->
            val cur = vm.state.value.session ?: session
            val cb = CheckButton().apply {
                setLabel(flag.title)
                setActive(flag.get(cur))
                onToggled { if (getActive() != flag.get(cur)) vm.updateCurrentSession { s -> flag.set(s, getActive()) } }
            }
            content.append(cb)
        }
        val draftSwitch = Switch().apply {
            setActive(session.requireDraftMode)
        }
        content.append(
            hbox(8).apply {
                append(label("要求模型走 draft → reply 草稿工作流", wrap = true).apply { setHexpand(true) })
                append(draftSwitch)
            },
        )
        content.append(
            hbox(8).apply {
                setHalign(Align.END)
                append(button("完成", "suggested-action") {
                    vm.updateCurrentSession { it.copy(requireDraftMode = draftSwitch.getActive()) }
                    dialog?.close()
                })
            },
        )
        dialog = showDialog(shell.window, "工具与调用设置", content, 600, 620)
    }

    private fun showMoreActions() {
        val session = vm.state.value.session ?: return
        val d = AlertDialog(session.title.ifBlank { "对话" }, "选择要执行的操作")
        d.addResponse("rename", "重命名会话")
        d.addResponse("prompt", "系统提示词与草稿模式")
        d.addResponse("context", "上下文与压缩")
        d.addResponse("params", "当前模型参数（JSON）")
        d.addResponse("info", "会话信息与统计")
        d.addResponse("export", "导出会话（JSON）")
        d.addResponse("clear", "清空消息")
        d.addResponse("delete", "删除会话")
        d.addResponse("cancel", "取消")
        d.setCloseResponse("cancel")
        d.onResponse("rename") {
            inputDialog(shell.window, "重命名会话", "输入新的会话标题", initial = session.title, onOk = { text ->
                if (text.isNotBlank()) vm.renameSession(sessionId, text.trim())
            })
        }
        d.onResponse("prompt") { showSessionPromptDialog(shell, sessionId) }
        d.onResponse("context") { showContextDialog(shell) }
        d.onResponse("params") {
            val st = vm.state.value
            val p = st.providers.firstOrNull { it.id == st.settings.currentProviderId }
            val m = p?.models?.firstOrNull { it.id == st.settings.currentModelId }
            if (p == null || m == null) {
                shell.toast("请先选择模型")
            } else {
                inputDialog(
                    shell.window,
                    "模型参数",
                    "原始 JSON 参数（会原样合并进请求体）",
                    initial = m.params,
                    multiline = true,
                    confirmLabel = "保存",
                    onOk = { text ->
                        val params = text.trim().ifBlank { "{}" }
                        if (runCatching { Json.parseToJsonElement(params) }.isFailure) {
                            shell.toast("参数必须是合法 JSON")
                        } else {
                            vm.updateModelParams(p.id, m.id, params)
                        }
                    },
                )
            }
        }
        d.onResponse("info") {
            val total = session.messages.sumOf { it.usage?.totalTokens ?: 0 }
            val input = session.messages.sumOf { it.usage?.inputTokens ?: 0 }
            val output = session.messages.sumOf { it.usage?.outputTokens ?: 0 }
            val st = vm.state.value
            val prov = st.providers.firstOrNull { it.id == st.settings.currentProviderId }
            val model = prov?.models?.firstOrNull { it.id == st.settings.currentModelId }
            val text = buildString {
                appendLine("消息数：${session.messages.size}")
                appendLine("累计 tokens：$total（输入 $input / 输出 $output）")
                appendLine("创建时间：${formatTime(session.createdAt)}")
                appendLine("更新时间：${formatTime(session.updatedAt)}")
                appendLine("当前模型：${prov?.name ?: "-"} · ${model?.displayName ?: "-"}")
            }
            infoDialog(shell.window, "会话信息", text)
        }
        d.onResponse("export") {
            scope.launch(Dispatchers.IO) {
                val data = runCatching { vm.exportJson(sessionId) }.getOrNull()
                Ui.onMain {
                    if (data == null) {
                        shell.toast("导出失败")
                    } else {
                        chooseSaveFile(shell.window, "导出会话", "${session.title.ifBlank { "session" }}.json") { file ->
                            if (file != null) {
                                runCatching { file.writeText(data) }
                                    .onSuccess { shell.toast("会话已导出：${file.absolutePath}") }
                                    .onFailure { shell.toast("导出失败：${it.message}") }
                            }
                        }
                    }
                }
            }
        }
        d.onResponse("clear") {
            confirmDialog(
                shell.window,
                "清空消息",
                "将删除当前会话的全部消息（保留系统提示词和会话本身），且无法恢复。",
                confirmLabel = "清空",
                destructive = true,
            ) { vm.clearMessages() }
        }
        d.onResponse("delete") {
            confirmDialog(
                shell.window,
                "删除会话",
                "将永久删除当前会话及其全部消息，且无法恢复。",
                confirmLabel = "删除",
                destructive = true,
            ) { vm.deleteSession(sessionId) }
        }
        d.present(shell.window)
    }
}

fun createChatPage(shell: AppShell, sessionId: String): PageInstance {
    val page = ChatPage(shell, sessionId)
    return PageInstance(page.widget) { page.dispose() }
}
