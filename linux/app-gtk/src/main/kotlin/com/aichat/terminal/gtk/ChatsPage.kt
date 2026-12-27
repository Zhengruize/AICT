package com.aichat.terminal.gtk

import com.aichat.terminal.AppUiState
import com.aichat.terminal.data.SessionMeta
import com.aichat.terminal.data.SessionSearchHit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.gnome.adw.AlertDialog
import org.gnome.gtk.Align
import org.gnome.gtk.Box
import org.gnome.gtk.Button
import org.gnome.gtk.Entry
import org.gnome.gtk.Label
import org.gnome.gtk.ListBox
import org.gnome.gtk.ListBoxRow
import org.gnome.gtk.Widget

class ChatsPage(private val shell: AppShell) {
    private val vm get() = shell.vm
    private val scope: CoroutineScope get() = shell.scope
    private var stateJob: Job? = null
    private var searchJob: Job? = null

    private val searchEntry: Entry = entry(placeholder = "搜索对话标题与内容") { query ->
        onQueryChanged(query.orEmpty())
    }
    private val listBox = ListBox().apply {
        addCssClass("boxed-list")
        setSelectionMode(org.gnome.gtk.SelectionMode.NONE)
    }
    private val emptyLabel = label("还没有对话，点击右上角「新对话」开始。", "dim-label", wrap = true)
    private val headerModelBtn = button("模型") { showModelPicker(shell) }
    private val body = vbox(8)

    private var rowIds = HashMap<Widget, String>()
    private var lastListSignature = ""
    private var currentQuery = ""
    private var currentHits: List<SessionSearchHit> = emptyList()
    private var lastMetas: List<SessionMeta> = emptyList()

    val widget: Widget = run {
        headerModelBtn.addCssClass("flat")
        val toolbar = page(
            "对话",
            body.apply {
                margins(start = 10, end = 10, top = 8, bottom = 10)
                append(
                    hbox(8).apply {
                        searchEntry.setHexpand(true)
                        append(searchEntry)
                        append(button("新对话", "suggested-action") { vm.newSession() })
                    },
                )
                append(label("全部对话", "heading").margins(top = 6).alignStart())
                append(scrolled(listBox).margins(top = 4))
                append(emptyLabel.margins(top = 4))
            },
            headerEnd = listOf(headerModelBtn, button("新对话", "suggested-action") { vm.newSession() }),
        )
        stateJob = vm.state.observe(scope) { st -> onState(st) }
        listBox.onRowActivated { row ->
            val id = rowIds[row] ?: return@onRowActivated
            if (currentQuery.isNotBlank()) {
                searchEntry.setText("")
                currentQuery = ""
                searchJob?.cancel()
            }
            vm.openSession(id)
        }
        toolbar
    }

    fun dispose() {
        runCatching { stateJob?.cancel() }
        runCatching { searchJob?.cancel() }
    }

    private fun onQueryChanged(q: String) {
        currentQuery = q
        searchJob?.cancel()
        if (q.isBlank()) {
            currentHits = emptyList()
            renderList(lastMetas)
            return
        }
        searchJob = scope.launch(Dispatchers.IO) {
            delay(180)
            val hits = runCatching { vm.searchSessions(q) }.getOrDefault(emptyList())
            Ui.onMain {
                if (currentQuery == q) {
                    currentHits = hits
                    renderHits(hits, q)
                }
            }
        }
    }

    private fun onState(st: AppUiState) {
        lastMetas = st.sessions
        val (prov, model) = st.providers.firstOrNull { it.id == st.settings.currentProviderId } to
            st.providers.firstOrNull { it.id == st.settings.currentProviderId }?.models?.firstOrNull { it.id == st.settings.currentModelId }
        headerModelBtn.setLabel(
            if (prov != null && model != null) "${prov.name} · ${model.displayName}" else "选择模型",
        )
        if (currentQuery.isBlank()) {
            renderList(st.sessions)
        } else {
            val sig = "hits:${currentQuery}:${currentHits.joinToString { "${it.id}:${it.matchCount}" }}"
            if (sig != lastListSignature) renderHits(currentHits, currentQuery)
        }
    }

    private fun renderList(sessions: List<SessionMeta>) {
        val sig = "list:" + sessions.joinToString { "${it.id}:${it.updatedAt}:${it.title}:${it.messageCount}:${it.tokens}:${it.preview}" }
        if (sig == lastListSignature) return
        lastListSignature = sig
        listBox.removeAll()
        rowIds = HashMap()
        if (sessions.isEmpty()) {
            emptyLabel.setVisible(true)
            return
        }
        emptyLabel.setVisible(false)
        sessions.forEach { meta ->
            listBox.append(sessionRow(meta))
        }
    }

    private fun renderHits(hits: List<SessionSearchHit>, query: String) {
        val sig = "hits:$query:" + hits.joinToString { "${it.id}:${it.matchCount}:${it.title}" }
        if (sig == lastListSignature) return
        lastListSignature = sig
        listBox.removeAll()
        rowIds = HashMap()
        if (hits.isEmpty()) {
            emptyLabel.setText("没有找到包含「$query」的对话")
            emptyLabel.setVisible(true)
            return
        }
        emptyLabel.setVisible(false)
        hits.forEach { hit -> listBox.append(searchHitRow(hit)) }
    }

    private fun sessionRow(meta: SessionMeta): ListBoxRow {
        val title = label(meta.title.ifBlank { "未命名对话" }, "heading")
        title.setEllipsize(org.gnome.pango.EllipsizeMode.END)
        title.setHexpand(true)
        title.setHalign(Align.START)
        val metaLine = label(
            "${meta.messageCount} 条 · ${fmtTokens(meta.tokens)} tokens · ${formatTime(meta.updatedAt)}",
            "caption",
        ).dim()
        val preview = label(meta.preview.ifBlank { "空对话" }, "dim-label")
        preview.setEllipsize(org.gnome.pango.EllipsizeMode.END)
        preview.setHalign(Align.START)
        preview.setHexpand(true)
        val bodyBox = vbox(2).apply {
            setHexpand(true)
            append(title)
            append(preview)
            append(metaLine)
        }
        val menuBtn = iconButton("view-more-symbolic", "会话操作") { showSessionActions(meta) }
        val row = ListBoxRow().apply {
            setChild(
                hbox(8).apply {
                    margins(start = 8, end = 8, top = 8, bottom = 8)
                    append(bodyBox)
                    append(menuBtn)
                },
            )
        }
        rowIds[row] = meta.id
        return row
    }

    private fun searchHitRow(hit: SessionSearchHit): ListBoxRow {
        val title = label(hit.title.ifBlank { "未命名对话" }, "heading").apply {
            setEllipsize(org.gnome.pango.EllipsizeMode.END)
            setHalign(Align.START)
        }
        val snippet = label(hit.snippet.ifBlank { "（无片段）" }, "dim-label", wrap = true).apply {
            setHalign(Align.START)
        }
        val meta = label(
            "${hit.messageCount} 条消息 · 命中 ${hit.matchCount} 处" + if (hit.titleMatched) " · 标题命中" else "",
            "caption",
        ).dim()
        val row = ListBoxRow().apply {
            setChild(
                vbox(2).apply {
                    margins(start = 8, end = 8, top = 8, bottom = 8)
                    append(title)
                    append(snippet)
                    append(meta)
                },
            )
        }
        rowIds[row] = hit.id
        return row
    }

    private fun showSessionActions(meta: SessionMeta) {
        val d = AlertDialog(meta.title.ifBlank { "未命名对话" }, "选择要执行的操作")
        d.addResponse("open", "打开")
        d.addResponse("rename", "重命名")
        d.addResponse("aigen", "AI 生成标题")
        d.addResponse("prompt", "系统提示词与草稿模式")
        d.addResponse("export", "导出 JSON")
        d.addResponse("delete", "删除")
        d.addResponse("cancel", "取消")
        d.setCloseResponse("cancel")
        d.onResponse("open") { vm.openSession(meta.id) }
        d.onResponse("rename") {
            inputDialog(
                shell.window,
                "重命名会话",
                "输入新的会话标题",
                initial = meta.title,
                onOk = { text -> if (text.isNotBlank()) vm.renameSession(meta.id, text.trim()) },
            )
        }
        d.onResponse("aigen") {
            scope.launch(Dispatchers.IO) { vm.generateSessionTitle(meta.id) }
        }
        d.onResponse("prompt") { showSessionPromptDialog(shell, meta.id) }
        d.onResponse("export") {
            scope.launch(Dispatchers.IO) {
                val data = runCatching { vm.exportJson(meta.id) }.getOrNull()
                Ui.onMain {
                    if (data == null) {
                        shell.toast("导出失败")
                    } else {
                        chooseSaveFile(shell.window, "导出会话", "${meta.title.ifBlank { "session" }}.json") { file ->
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
        d.onResponse("delete") {
            confirmDialog(
                shell.window,
                "删除会话",
                "将永久删除「${meta.title.ifBlank { "未命名对话" }}」及其全部消息，且无法恢复。",
                confirmLabel = "删除",
                destructive = true,
            ) { vm.deleteSession(meta.id) }
        }
        d.present(shell.window)
    }
}
