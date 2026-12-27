package com.aichat.terminal.gtk

import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.data.ApiProtocol
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ProviderConfig
import com.aichat.terminal.data.SearchProviderConfig
import com.aichat.terminal.data.SearchProviderKind
import com.aichat.terminal.data.SearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import org.gnome.adw.ActionRow
import org.gnome.adw.ComboRow
import org.gnome.adw.Dialog
import org.gnome.adw.EntryRow
import org.gnome.adw.PreferencesGroup
import org.gnome.adw.PreferencesPage
import org.gnome.adw.SwitchRow
import org.gnome.adw.HeaderBar
import org.gnome.adw.ToolbarView
import org.gnome.gtk.Align
import org.gnome.gtk.Button
import org.gnome.gtk.CheckButton
import org.gnome.gtk.DropDown
import org.gnome.gtk.ListBox
import org.gnome.gtk.SelectionMode
import org.gnome.gtk.StringList
import org.gnome.gtk.Switch
import org.gnome.gtk.Widget
import java.io.File

class ProvidersPage(private val shell: AppShell) {
    private val vm: AppViewModel get() = shell.vm
    private val scope get() = shell.scope
    private var stateJob: Job? = null
    private var lastSig = ""
    private val body = vbox(12).apply {
        margins(start = 18, end = 18, top = 14, bottom = 28)
    }

    val widget: Widget = run {
        stateJob = vm.state.observe(scope) { st -> onState(st) }
        page("提供商", scrolled(clampContent(body, 880)))
    }

    fun dispose() {
        runCatching { stateJob?.cancel() }
    }

    private fun onState(st: AppUiState) {
        val pluginCats = st.plugins.filter { it.enabled && it.error == null }.flatMap { info ->
            info.categories.map { cat -> Triple(info.id, cat.id, cat.title) }
        }
        val sig = buildString {
            append(st.providersCategory).append('|')
            st.providers.forEach { p ->
                append(p.id).append(p.name).append(p.protocol).append(p.baseUrl).append(p.enabled)
                append(p.models.joinToString(",") { it.id + ":" + it.name }).append(';')
            }
            append('|')
            st.searchProviders.forEach { sp -> append(sp.id).append(sp.name).append(sp.baseUrl) }
            append('|').append(st.settings.searchProviderId)
            append('|').append(st.settings.currentProviderId).append(st.settings.currentModelId)
            append('|').append(pluginCats)
            st.plugins.forEach { p -> append(p.id).append(p.enabled).append(p.error ?: "").append(p.categories.size) }
        }
        if (sig == lastSig) return
        lastSig = sig
        body.clearChildren()

        // 分类切换（libadwaita 分段标签）
        val tabs = listOf("models" to "模型", "search" to "搜索") + pluginCats.map { (pid, cid, title) ->
            "plugin:$pid:$cid" to title
        }
        val current = if (tabs.any { it.first == st.providersCategory }) st.providersCategory else "models"
        val switcher = hbox(0).apply {
            addCssClass("linked")
            setHalign(Align.START)
        }
        var firstTab: org.gnome.gtk.ToggleButton? = null
        tabs.forEach { (id, title) ->
            val btn = org.gnome.gtk.ToggleButton().apply {
                setLabel(title)
                if (firstTab == null) firstTab = this else setGroup(firstTab)
                setActive(id == current)
                onToggled {
                    if (getActive() && id != current) vm.selectProvidersCategory(id)
                }
            }
            switcher.append(btn)
        }
        body.append(switcher)

        when {
            current == "models" -> renderModels(st)
            current == "search" -> renderSearch(st)
            current.startsWith("plugin:") -> {
                val rest = current.removePrefix("plugin:")
                renderPluginCategory(st, rest.substringBefore(':'), rest.substringAfter(':', ""))
            }
        }
    }

    private fun sectionHeader(title: String, subtitle: String, action: Widget? = null): Widget =
        hbox(12).apply {
            val col = vbox(2).apply {
                setHexpand(true)
                append(label(title, "heading").alignStart())
                append(label(subtitle, "caption").dim().alignStart())
            }
            append(col)
            if (action != null) {
                action.setValign(Align.CENTER)
                append(action)
            }
        }

    private fun boxedList(): ListBox = ListBox().apply {
        addCssClass("boxed-list")
        setSelectionMode(SelectionMode.NONE)
        setHexpand(true)
    }

    private fun renderModels(st: AppUiState) {
        body.append(
            sectionHeader(
                "模型提供商",
                "共 ${st.providers.size} 个提供商；启用的会出现在模型选择中",
                button("新增提供商", "suggested-action") { showTemplatesPicker(shell) },
            ),
        )
        val list = boxedList()
        if (st.providers.isEmpty()) {
            list.append(ActionRow().apply {
                setTitle("还没有提供商")
                setSubtitle("点击右上角「新增提供商」从模板添加，或添加任意兼容端点。")
                setSubtitleLines(2)
            })
        }
        st.providers.forEach { p ->
            val enabled = Switch().apply {
                setActive(p.enabled)
                setValign(Align.CENTER)
                onStateSet { value ->
                    vm.saveProvider(p.copy(enabled = value), null)
                    true
                }
            }
            val row = ActionRow().apply {
                setTitle(p.name)
                setSubtitleLines(2)
                setSubtitle(buildString {
                    append("${p.protocol.fullName} · ${p.baseUrl.ifBlank { "（未填 Base URL）" }}")
                    if (p.pluginId.isNotBlank()) append(" · 插件提供")
                    append("\n${p.models.size} 个模型")
                    if (p.id == st.settings.currentProviderId) append(" · 当前使用")
                })
                addSuffix(button("编辑") { vm.openProviderEdit(p.id) }.apply { addCssClass("flat") })
                if (p.pluginId.isBlank()) {
                    addSuffix(
                        button("删除") {
                            confirmDialog(
                                shell.window,
                                "删除提供商",
                                "将删除提供商「${p.name}」及其 API Key 配置。",
                                confirmLabel = "删除",
                                destructive = true,
                            ) { vm.deleteProvider(p.id) }
                        }.apply { addCssClass("flat") },
                    )
                }
                addSuffix(enabled)
            }
            list.append(row)
        }
        body.append(list)
    }

    private fun renderSearch(st: AppUiState) {
        body.append(
            sectionHeader(
                "联网搜索服务",
                "共 ${st.searchProviders.size} 个搜索服务；当前使用会用于 websearch 工具",
                hbox(6).apply {
                    append(button("＋ DeepSeek 搜索") { vm.addSearchProvider(SearchProviderKind.DEEPSEEK) })
                    append(button("＋ Tavily") { vm.addSearchProvider(SearchProviderKind.TAVILY) })
                },
            ),
        )
        val list = boxedList()
        if (st.searchProviders.isEmpty()) {
            list.append(ActionRow().apply {
                setTitle("还没有搜索服务")
                setSubtitle("可添加 DeepSeek 搜索或 Tavily，供模型在会话中按需调用。")
                setSubtitleLines(2)
            })
        }
        st.searchProviders.forEach { sp ->
            val current = sp.id == st.settings.searchProviderId
            val row = ActionRow().apply {
                setTitle(sp.name)
                setSubtitleLines(2)
                setSubtitle(buildString {
                    append("${sp.kind.label} · ${sp.baseUrl}")
                    append("\n每次返回 ${sp.maxResults} 条")
                    if (current) append(" · 当前使用")
                })
                if (!current) {
                    addSuffix(button("设为当前") { vm.selectSearchProvider(sp.id) }.apply { addCssClass("flat") })
                }
                addSuffix(button("编辑") { vm.openSearchProviderEdit(sp.id) }.apply { addCssClass("flat") })
                addSuffix(
                    button("删除") {
                        confirmDialog(
                            shell.window,
                            "删除搜索服务",
                            "将删除搜索服务「${sp.name}」及其 API Key。",
                            confirmLabel = "删除",
                            destructive = true,
                        ) {
                            if (vm.deleteSearchProvider(sp.id)) vm.back()
                        }
                    }.apply { addCssClass("flat") },
                )
            }
            list.append(row)
        }
        body.append(list)
    }

    private fun renderPluginCategory(st: AppUiState, pluginId: String, categoryId: String) {
        val info = st.plugins.firstOrNull { it.id == pluginId }
        val cat = info?.categories?.firstOrNull { it.id == categoryId }
        if (info == null || cat == null) {
            body.append(label("插件分类不可用。", "dim-label"))
            return
        }
        body.append(
            sectionHeader(
                cat.title,
                cat.subtitle.ifBlank { cat.description }.ifBlank { "由插件 ${info.manifest.name} 提供的扩展分类" },
            ),
        )
        val list = boxedList()
        if (cat.entries.isEmpty()) {
            list.append(ActionRow().apply {
                setTitle("该分类暂无条目")
                setSubtitle("插件没有声明可执行条目。")
            })
        }
        cat.entries.forEach { entry ->
            val row = ActionRow().apply {
                setTitle((entry.badge.takeIf { it.isNotBlank() }?.let { "[$it] " } ?: "") + entry.title)
                setSubtitleLines(3)
                val sub = buildString {
                    if (entry.subtitle.isNotBlank()) append(entry.subtitle)
                    if (entry.description.isNotBlank()) {
                        if (isNotEmpty()) append(" — ")
                        append(entry.description)
                    }
                }
                if (sub.isNotBlank()) setSubtitle(sub)
                addSuffix(
                    button("执行") { vm.runPluginCategoryEntry(pluginId, categoryId, entry.id) }
                        .apply { addCssClass("flat") },
                )
            }
            list.append(row)
        }
        body.append(list)
    }
}

// ---------------- 提供商编辑页 ----------------

private fun headersToText(headers: Map<String, String>): String {
    if (headers.isEmpty()) return ""
    return headers.entries.joinToString(",\n", prefix = "{\n", postfix = "\n}") { (k, v) ->
        "  ${JsonPrimitive(k)}: ${JsonPrimitive(v)}"
    }
}

private fun parseHeaders(text: String): Map<String, String>? {
    val t = text.trim()
    if (t.isEmpty()) return emptyMap()
    return runCatching {
        val obj = Json.parseToJsonElement(t).jsonObject
        val out = LinkedHashMap<String, String>()
        for ((k, v) in obj) {
            val p = v as? JsonPrimitive ?: return null
            if (!p.isString) return null
            out[k] = p.content
        }
        out
    }.getOrNull()
}

fun createProviderEditPage(shell: AppShell, providerId: String): PageInstance {
    val vm = shell.vm
    val scope = shell.scope
    val original = vm.state.value.providers.firstOrNull { it.id == providerId }
        ?: return PageInstance(errorPage("提供商不存在", "找不到 id=$providerId 的提供商"))
    var models = original.models.toMutableList()

    val nameRow = EntryRow().apply {
        setTitle("名称")
        setText(original.name)
    }
    val baseUrlRow = EntryRow().apply {
        setTitle("Base URL")
        setText(original.baseUrl)
    }
    val apiKeyEntry = entry("", "留空表示不修改", password = true).apply {
        setSizeRequest(260, -1)
        setValign(Align.CENTER)
    }
    // 异步读取 Key（可能触发 GTK 主密码弹窗），避免在 GTK 主线程阻塞
    scope.launch(Dispatchers.IO) {
        val k = runCatching { vm.apiKey(providerId) }.getOrDefault("")
        if (k.isNotEmpty()) {
            Ui.onMain { if (apiKeyEntry.text.isNullOrBlank()) apiKeyEntry.setText(k) }
        }
    }
    val protoRow = ComboRow().apply {
        setTitle("协议")
        setModel(StringList(arrayOf("OpenAI Chat", "OpenAI Responses", "Anthropic Messages")))
        setSelected(ApiProtocol.values().indexOf(original.protocol).coerceAtLeast(0))
    }
    val headersArea = textArea(headersToText(original.headers), height = 76, monospace = true, wrap = false)
    val enabledRow = SwitchRow().apply {
        setTitle("启用该提供商")
        setSubtitle("停用后不会出现在模型选择中")
        setActive(original.enabled)
    }

    fun currentProtocol(): ApiProtocol =
        ApiProtocol.values().getOrElse(protoRow.getSelected()) { ApiProtocol.OPENAI_CHAT }

    val modelsList = ListBox().apply {
        addCssClass("boxed-list")
        setSelectionMode(SelectionMode.NONE)
        setHexpand(true)
    }
    fun renderModels() {
        while (true) {
            val row = modelsList.getRowAtIndex(0) ?: break
            modelsList.remove(row)
        }
        if (models.isEmpty()) {
            modelsList.append(ActionRow().apply {
                setTitle("还没有模型")
                setSubtitle("可手动添加，或从接口拉取模型列表。")
                setSubtitleLines(2)
            })
        }
        models.forEach { m ->
            val flags = buildList {
                if (m.vision) add("图片")
                if (m.pdf) add("PDF")
                if (m.audio) add("音频")
                if (m.video) add("视频")
                if (m.reasoning) add("推理")
                if (m.contextWindow != null) add("窗口 ${m.contextWindow}")
                if (m.maxOutput != null) add("输出 ${m.maxOutput}")
            }.joinToString(" · ")
            val row = ActionRow().apply {
                setTitle(m.displayName.ifBlank { m.id })
                setSubtitleLines(2)
                setSubtitle("id: ${m.id}" + if (flags.isNotEmpty()) "\n$flags" else "")
                addSuffix(button("编辑") {
                    showModelEditDialog(shell, m) { updated ->
                        models = models.map { if (it.id == m.id) updated else it }.toMutableList()
                        renderModels()
                    }
                }.apply { addCssClass("flat") })
                addSuffix(button("删除") {
                    models.removeAll { it.id == m.id }
                    renderModels()
                }.apply { addCssClass("flat") })
            }
            modelsList.append(row)
        }
    }

    val modelsGroup = PreferencesGroup().apply {
        setTitle("模型")
        setHeaderSuffix(button("＋ 添加模型") {
            showModelEditDialog(shell, null) { m ->
                models = models.filterNot { it.id == m.id }.toMutableList()
                models.add(m)
                renderModels()
            }
        })
    }
    modelsGroup.add(modelsList)


    fun save() {
        val name = nameRow.getText().orEmpty().trim()
        val baseUrl = baseUrlRow.getText().orEmpty().trim()
        if (name.isBlank()) {
            shell.toast("请填写提供商名称")
            return
        }
        if (baseUrl.isBlank()) {
            shell.toast("请填写 Base URL")
            return
        }
        val headers = parseHeaders(headersArea.text())
        if (headers == null) {
            shell.toast("自定义请求头必须是合法的 JSON 对象（值为字符串）")
            return
        }
        vm.saveProvider(
            original.copy(
                name = name,
                protocol = currentProtocol(),
                baseUrl = baseUrl,
                headers = headers,
                models = models.toList(),
                enabled = enabledRow.getActive(),
            ),
            apiKeyEntry.text.orEmpty(),
        )
        shell.toast("提供商已保存")
        vm.back()
    }

    fun fetch(then: (List<String>) -> Unit) {
        val headers = parseHeaders(headersArea.text())
        if (headers == null) {
            shell.toast("自定义请求头 JSON 格式错误")
            return
        }
        val baseUrl = baseUrlRow.getText().orEmpty().trim()
        if (baseUrl.isBlank()) {
            shell.toast("请填写 Base URL")
            return
        }
        val proto = currentProtocol()
        val key = apiKeyEntry.text.orEmpty()
        scope.launch(Dispatchers.IO) {
            val res = runCatching { vm.fetchRemoteModels(proto, baseUrl, key, headers) }.getOrElse { Result.failure(it) }
            Ui.onMain {
                res.onSuccess { list ->
                    if (list.isEmpty()) shell.toast("接口返回了空的模型列表")
                    else then(list)
                }.onFailure { shell.toast("连接失败：${it.message ?: "未知错误"}") }
            }
        }
    }

    val basicGroup = PreferencesGroup().apply {
        setTitle("基本信息")
        add(nameRow)
        add(baseUrlRow)
        add(ActionRow().apply {
            setTitle("API Key")
            setSubtitle("已保存的 Key 不会显示；留空表示不修改")
            addSuffix(apiKeyEntry)
        })
        add(protoRow)
        add(enabledRow)
    }
    val headersGroup = PreferencesGroup().apply {
        setTitle("自定义请求头")
        setDescription("可选，JSON 对象（值必须为字符串），随每个请求附加")
        add(textAreaScrolled(headersArea, 76).apply {
            margins(start = 12, end = 12, top = 6, bottom = 12)
        })
    }
    val actionsGroup = PreferencesGroup().apply {
        setTitle("连接测试")
        add(ActionRow().apply {
            setTitle("测试连接 / 拉取模型")
            setSubtitle("使用当前填写的 Base URL、协议与 API Key")
            addSuffix(hbox(6).apply {
                append(button("测试连接") {
                    fetch { list -> shell.toast("连接成功：获取到 ${list.size} 个模型") }
                })
                append(button("拉取模型") {
                    fetch { list ->
                        showPullModelsDialog(shell, list) { newModels ->
                            newModels.forEach { nm -> if (models.none { it.id == nm.id }) models.add(nm) }
                            renderModels()
                        }
                    }
                })
            })
        })
    }

    val prefs = PreferencesPage().apply {
        setHexpand(true)
        setVexpand(true)
        add(basicGroup)
        add(actionsGroup)
        add(headersGroup)
        add(modelsGroup)
        if (original.pluginId.isBlank()) {
            add(PreferencesGroup().apply {
                setTitle("危险操作")
                add(ActionRow().apply {
                    setTitle("删除该提供商")
                    setSubtitle("同时删除其 API Key 配置，无法恢复")
                    addSuffix(button("删除", "destructive-action") {
                        confirmDialog(
                            shell.window,
                            "删除提供商",
                            "将删除提供商「${original.name}」及其 API Key 配置。",
                            confirmLabel = "删除",
                            destructive = true,
                        ) { vm.deleteProvider(providerId) }
                    })
                })
            })
        }
    }

    renderModels()
    val toolbar = ToolbarView()
    val header = HeaderBar().apply {
        setTitleWidget(label("编辑提供商", "title"))
        packEnd(button("保存", "suggested-action") { save() })
    }
    toolbar.addTopBar(header)
    toolbar.setContent(prefs)
    return PageInstance(toolbar)
}

private fun showModelEditDialog(shell: AppShell, existing: ModelConfig?, onSave: (ModelConfig) -> Unit) {
    val m = existing ?: ModelConfig(id = "")
    val idRow = EntryRow().apply { setTitle("模型 ID"); setText(m.id) }
    val nameRow = EntryRow().apply { setTitle("显示名称"); setText(m.name) }
    val ctxRow = EntryRow().apply {
        setTitle("上下文窗口")
        setText(m.contextWindow?.toString().orEmpty())
        setShowApplyButton(false)
    }
    val maxOutRow = EntryRow().apply {
        setTitle("最大输出")
        setText(m.maxOutput?.toString().orEmpty())
        setShowApplyButton(false)
    }
    fun capabilityRow(title: String, subtitle: String, active: Boolean): SwitchRow =
        SwitchRow().apply {
            setTitle(title)
            setSubtitle(subtitle)
            setActive(active)
        }
    val vision = capabilityRow("图片输入", "允许发送图片附件", m.vision)
    val pdf = capabilityRow("PDF 输入", "允许发送 PDF 附件", m.pdf)
    val audio = capabilityRow("音频输入", "允许发送 WAV / MP3 附件", m.audio)
    val video = capabilityRow("视频输入", "允许发送 MP4 附件", m.video)
    val reasoning = capabilityRow("推理 / 思考模型", "展示模型返回的思考过程", m.reasoning)
    val paramsArea = textArea(m.params.ifBlank { "{}" }, height = 90, monospace = true, wrap = false)

    val page = PreferencesPage().apply {
        setHexpand(true)
        setVexpand(true)
        add(PreferencesGroup().apply {
            setTitle("模型信息")
            setDescription("模型 ID 会原样发送到接口；上下文窗口与最大输出留空使用默认值")
            add(idRow)
            add(nameRow)
            add(ctxRow)
            add(maxOutRow)
        })
        add(PreferencesGroup().apply {
            setTitle("能力")
            add(vision)
            add(pdf)
            add(audio)
            add(video)
            add(reasoning)
        })
        add(PreferencesGroup().apply {
            setTitle("默认参数 JSON")
            setDescription("原样合并进请求体，可选")
            add(textAreaScrolled(paramsArea, 90).apply {
                margins(start = 12, end = 12, top = 6, bottom = 12)
            })
        })
    }
    lateinit var dialog: Dialog
    val root = vbox(0).apply {
        setHexpand(true)
        setVexpand(true)
        append(page.apply { setVexpand(true) })
        append(
            hbox(8).apply {
                setHalign(Align.END)
                margins(start = 16, end = 16, top = 8, bottom = 12)
                append(button("取消") { dialog.close() })
                append(button("保存", "suggested-action") {
                    val id = idRow.getText().orEmpty().trim()
                    if (id.isBlank()) {
                        shell.toast("模型 ID 不能为空")
                        return@button
                    }
                    val paramsText = paramsArea.text().trim().ifBlank { "{}" }
                    if (runCatching { Json.parseToJsonElement(paramsText) }.isFailure) {
                        shell.toast("默认参数必须是合法 JSON")
                        return@button
                    }
                    onSave(
                        m.copy(
                            id = id,
                            name = nameRow.getText().orEmpty().trim(),
                            vision = vision.getActive(),
                            pdf = pdf.getActive(),
                            audio = audio.getActive(),
                            video = video.getActive(),
                            reasoning = reasoning.getActive(),
                            contextWindow = ctxRow.getText().orEmpty().trim().toIntOrNull(),
                            maxOutput = maxOutRow.getText().orEmpty().trim().toIntOrNull(),
                            params = paramsText,
                        ),
                    )
                    dialog.close()
                })
            },
        )
    }
    dialog = showDialog(shell.window, if (existing == null) "添加模型" else "编辑模型", root, 620, 680)
}

private fun showPullModelsDialog(shell: AppShell, ids: List<String>, onAdd: (List<ModelConfig>) -> Unit) {
    val checks = ArrayList<Pair<String, SwitchRow>>()
    val group = PreferencesGroup().apply {
        setTitle("可添加的模型")
        setDescription("从接口拉取到 ${ids.size} 个模型，打开开关以选择要添加的项")
    }
    ids.forEach { id ->
        val row = SwitchRow().apply {
            setTitle(id)
            setActive(false)
        }
        checks.add(id to row)
        group.add(row)
    }
    val page = PreferencesPage().apply {
        setHexpand(true)
        setVexpand(true)
        add(group)
    }
    lateinit var dialog: Dialog
    val root = vbox(0).apply {
        setHexpand(true)
        setVexpand(true)
        append(page.apply { setVexpand(true) })
        append(
            hbox(8).apply {
                setHalign(Align.END)
                margins(start = 16, end = 16, top = 8, bottom = 12)
                append(button("取消") { dialog.close() })
                append(button("添加所选", "suggested-action") {
                    val picked = checks.filter { (_, row) -> row.getActive() }
                        .map { (id, _) -> ModelConfig(id = id, name = id) }
                    onAdd(picked)
                    dialog.close()
                })
            },
        )
    }
    dialog = showDialog(shell.window, "拉取模型", root, 560, 580)
}

// ---------------- 搜索服务编辑页 ----------------

fun createSearchProviderEditPage(shell: AppShell, searchId: String): PageInstance {
    val vm = shell.vm
    val scope = shell.scope
    val original = vm.state.value.searchProviders.firstOrNull { it.id == searchId }
        ?: return PageInstance(errorPage("搜索服务不存在", "找不到 id=$searchId 的搜索服务"))
    val nameRow = EntryRow().apply {
        setTitle("名称")
        setText(original.name)
    }
    val baseUrlRow = EntryRow().apply {
        setTitle("搜索端点 URL")
        setText(original.baseUrl)
    }
    val apiKeyEntry = entry("", "留空表示不修改", password = true).apply {
        setSizeRequest(260, -1)
        setValign(Align.CENTER)
    }
    scope.launch(Dispatchers.IO) {
        val k = runCatching { vm.ownSearchKey(searchId) }.getOrDefault("")
        if (k.isNotEmpty()) {
            Ui.onMain { if (apiKeyEntry.text.isNullOrBlank()) apiKeyEntry.setText(k) }
        }
    }
    val paramsArea = textArea(original.params.ifBlank { "{}" }, height = 80, monospace = true, wrap = false)
    val maxResults = org.gnome.gtk.SpinButton(
        org.gnome.gtk.Adjustment(original.maxResults.toDouble(), 1.0, 20.0, 1.0, 5.0, 0.0), 1.0, 0,
    ).apply {
        setNumeric(true)
        setValign(Align.CENTER)
        setSizeRequest(96, -1)
    }

    fun draft(): SearchProviderConfig = original.copy(
        name = nameRow.getText().orEmpty().trim(),
        baseUrl = baseUrlRow.getText().orEmpty().trim(),
        maxResults = maxResults.getValueAsInt().coerceIn(1, 20),
        params = paramsArea.text().trim().ifBlank { "{}" },
    )

    fun save() {
        val d = draft()
        if (d.name.isBlank()) {
            shell.toast("请填写搜索服务名称")
            return
        }
        if (d.baseUrl.isBlank()) {
            shell.toast("请填写搜索端点 URL")
            return
        }
        if (runCatching { Json.parseToJsonElement(d.params) }.isFailure) {
            shell.toast("其他请求参数必须是合法 JSON")
            return
        }
        vm.saveSearchProvider(d, apiKeyEntry.text.orEmpty())
        shell.toast("搜索服务已保存")
        vm.back()
    }

    val basicGroup = PreferencesGroup().apply {
        setTitle("搜索服务")
        setDescription("类型：${original.kind.label}")
        add(nameRow)
        add(baseUrlRow)
        add(ActionRow().apply {
            setTitle("API Key")
            setSubtitle("已保存的 Key 不会显示；留空表示不修改")
            addSuffix(apiKeyEntry)
        })
        add(ActionRow().apply {
            setTitle("每次返回条数")
            setSubtitle("范围 1–20")
            addSuffix(maxResults)
        })
    }
    val paramsGroup = PreferencesGroup().apply {
        setTitle("其他请求参数")
        setDescription("可选，JSON 对象，原样合并进请求体")
        add(textAreaScrolled(paramsArea, 80).apply {
            margins(start = 12, end = 12, top = 6, bottom = 12)
        })
    }
    val actionsGroup = PreferencesGroup().apply {
        setTitle("操作")
        add(ActionRow().apply {
            setTitle("测试搜索")
            setSubtitle("使用当前填写的端点与 Key 执行一次测试查询")
            addSuffix(button("测试搜索") {
                val d = draft()
                if (d.baseUrl.isBlank()) {
                    shell.toast("请填写搜索端点 URL")
                    return@button
                }
                val key = apiKeyEntry.text.orEmpty()
                scope.launch(Dispatchers.IO) {
                    val res = runCatching { vm.testSearch(d, key, "今天的科技新闻") }.getOrElse { Result.failure(it) }
                    Ui.onMain { showSearchTestResult(shell, res) }
                }
            })
        })
        add(ActionRow().apply {
            setTitle("删除该搜索服务")
            setSubtitle("同时删除其 API Key，无法恢复")
            addSuffix(button("删除", "destructive-action") {
                if (original.kind == SearchProviderKind.DEEPSEEK && original.id == "search_deepseek") {
                    shell.toast("内置搜索服务建议保留")
                }
                confirmDialog(
                    shell.window,
                    "删除搜索服务",
                    "将删除搜索服务「${original.name}」及其 API Key。",
                    confirmLabel = "删除",
                    destructive = true,
                ) {
                    if (vm.deleteSearchProvider(searchId)) vm.back()
                }
            })
        })
    }
    val prefs = PreferencesPage().apply {
        setHexpand(true)
        setVexpand(true)
        add(basicGroup)
        add(paramsGroup)
        add(actionsGroup)
    }
    val header = HeaderBar().apply {
        setTitleWidget(label("编辑搜索服务", "title"))
        packEnd(button("保存", "suggested-action") { save() })
    }
    val toolbar = ToolbarView()
    toolbar.addTopBar(header)
    toolbar.setContent(prefs)
    return PageInstance(toolbar)
}

private fun showSearchTestResult(shell: AppShell, res: Result<List<SearchResult>>) {
    res.onSuccess { list ->
        val text = if (list.isEmpty()) "搜索成功，但没有返回结果。" else buildString {
            appendLine("共 ${list.size} 条结果：")
            list.forEachIndexed { i, r ->
                appendLine()
                appendLine("${i + 1}. ${r.title.ifBlank { r.url }}")
                if (r.url.isNotBlank()) appendLine("   ${r.url}")
                if (r.snippet.isNotBlank()) appendLine("   ${r.snippet}")
            }
        }
        infoDialog(shell.window, "搜索测试成功", text)
    }.onFailure { infoDialog(shell.window, "搜索测试失败", it.message ?: "未知错误") }
}

private fun ChoiceRow(vararg items: Pair<String, Boolean>): Widget = hbox(6).apply {
    items.forEach { (text, active) ->
        append(CheckButton().apply { setLabel(text); setActive(active) })
    }
}
