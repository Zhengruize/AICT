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
import org.gnome.adw.Dialog
import org.gnome.adw.HeaderBar
import org.gnome.adw.ToolbarView
import org.gnome.gtk.Align
import org.gnome.gtk.Button
import org.gnome.gtk.CheckButton
import org.gnome.gtk.DropDown
import org.gnome.gtk.StringList
import org.gnome.gtk.Switch
import org.gnome.gtk.Widget
import java.io.File

class ProvidersPage(private val shell: AppShell) {
    private val vm: AppViewModel get() = shell.vm
    private val scope get() = shell.scope
    private var stateJob: Job? = null
    private var lastSig = ""
    private val body = vbox(8).apply {
        margins(start = 12, end = 12, top = 8, bottom = 12)
        setVexpand(true)
    }

    val widget: Widget = run {
        stateJob = vm.state.observe(scope) { st -> onState(st) }
        page("提供商", body)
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

        // 分类切换行
        val tabs = listOf("models" to "模型", "search" to "搜索") + pluginCats.map { (pid, cid, title) ->
            "plugin:$pid:$cid" to title
        }
        val current = if (tabs.any { it.first == st.providersCategory }) st.providersCategory else "models"
        body.append(
            hbox(6).apply {
                tabs.forEach { (id, title) ->
                    val btn = button((if (id == current) "● " else "") + title) { vm.selectProvidersCategory(id) }
                    if (id == current) btn.addCssClass("suggested-action") else btn.addCssClass("flat")
                    append(btn)
                }
            },
        )

        when {
            current == "models" -> renderModels(st)
            current == "search" -> renderSearch(st)
            current.startsWith("plugin:") -> {
                val rest = current.removePrefix("plugin:")
                val pid = rest.substringBefore(':')
                val cid = rest.substringAfter(':', "")
                renderPluginCategory(st, pid, cid)
            }
        }
    }

    private fun renderModels(st: AppUiState) {
        body.append(
            hbox(6).apply {
                append(label("模型提供商", "heading").apply { setHexpand(true) })
                append(button("新增提供商", "suggested-action") { showTemplatesPicker(shell) })
            },
        )
        val list = vbox(6)
        if (st.providers.isEmpty()) {
            list.append(label("还没有提供商，点击「新增提供商」从模板添加。", "dim-label", wrap = true))
        }
        st.providers.forEach { p ->
            val card = vbox(4).apply {
                addCssClass("card")
                margins(start = 10, end = 10, top = 8, bottom = 8)
            }
            val enabled = Switch().apply {
                setActive(p.enabled)
                setValign(Align.CENTER)
                onStateSet { value ->
                    vm.saveProvider(p.copy(enabled = value), null)
                    true
                }
            }
            val title = vbox(1).apply {
                setHexpand(true)
                append(label(p.name, "heading").alignStart())
                val sub = "${p.protocol.fullName} · ${p.baseUrl.ifBlank { "（未填 Base URL）" }}" +
                    if (p.pluginId.isNotBlank()) " · 插件提供" else ""
                append(label(sub, "caption").dim().alignStart())
                append(label("${p.models.size} 个模型" + if (p.id == st.settings.currentProviderId) " · 当前使用" else "", "caption").dim().alignStart())
            }
            card.append(
                hbox(8).apply {
                    append(title)
                    append(button("编辑") { vm.openProviderEdit(p.id) })
                    if (p.pluginId.isBlank()) {
                        append(button("删除") {
                            confirmDialog(
                                shell.window,
                                "删除提供商",
                                "将删除提供商「${p.name}」及其 API Key 配置。",
                                confirmLabel = "删除",
                                destructive = true,
                            ) { vm.deleteProvider(p.id) }
                        }.apply { addCssClass("flat") })
                    }
                    append(enabled)
                },
            )
            list.append(card)
        }
        body.append(scrolled(list).apply { setVexpand(true) })
    }

    private fun renderSearch(st: AppUiState) {
        body.append(
            hbox(6).apply {
                append(label("联网搜索服务", "heading").apply { setHexpand(true) })
                append(button("＋DeepSeek 搜索") { vm.addSearchProvider(SearchProviderKind.DEEPSEEK) })
                append(button("＋Tavily") { vm.addSearchProvider(SearchProviderKind.TAVILY) })
            },
        )
        val list = vbox(6)
        st.searchProviders.forEach { sp ->
            val card = vbox(4).apply {
                addCssClass("card")
                margins(start = 10, end = 10, top = 8, bottom = 8)
            }
            val current = sp.id == st.settings.searchProviderId
            val title = vbox(1).apply {
                setHexpand(true)
                append(label((if (current) "● " else "") + sp.name, "heading").alignStart())
                append(label("${sp.kind.label} · ${sp.baseUrl}", "caption").dim().alignStart())
                append(label("每次返回 ${sp.maxResults} 条" + if (current) " · 当前使用" else "", "caption").dim().alignStart())
            }
            card.append(
                hbox(8).apply {
                    append(title)
                    if (!current) {
                        append(button("设为当前") { vm.selectSearchProvider(sp.id) })
                    }
                    append(button("编辑") { vm.openSearchProviderEdit(sp.id) })
                    append(button("删除") {
                        confirmDialog(
                            shell.window,
                            "删除搜索服务",
                            "将删除搜索服务「${sp.name}」及其 API Key。",
                            confirmLabel = "删除",
                            destructive = true,
                        ) {
                            if (vm.deleteSearchProvider(sp.id)) vm.back()
                        }
                    }.apply { addCssClass("flat") })
                },
            )
            list.append(card)
        }
        body.append(scrolled(list).apply { setVexpand(true) })
    }

    private fun renderPluginCategory(st: AppUiState, pluginId: String, categoryId: String) {
        val info = st.plugins.firstOrNull { it.id == pluginId }
        val cat = info?.categories?.firstOrNull { it.id == categoryId }
        if (info == null || cat == null) {
            body.append(label("插件分类不可用。", "dim-label"))
            return
        }
        body.append(label(cat.title, "heading").alignStart())
        if (cat.subtitle.isNotBlank()) body.append(label(cat.subtitle, "caption").dim().alignStart())
        if (cat.description.isNotBlank()) body.append(label(cat.description, "dim-label", wrap = true))
        val list = vbox(6)
        if (cat.entries.isEmpty()) {
            list.append(label("该分类暂无条目。", "dim-label"))
        }
        cat.entries.forEach { entry ->
            val row = hbox(8).apply {
                addCssClass("card")
                margins(start = 10, end = 10, top = 8, bottom = 8)
                val text = vbox(1).apply {
                    setHexpand(true)
                    append(label((entry.badge.takeIf { it.isNotBlank() }?.let { "[$it] " } ?: "") + entry.title, "heading").alignStart())
                    if (entry.subtitle.isNotBlank()) append(label(entry.subtitle, "caption").dim().alignStart())
                    if (entry.description.isNotBlank()) append(label(entry.description, "dim-label", wrap = true).alignStart())
                }
                append(text)
                append(button("执行") { vm.runPluginCategoryEntry(pluginId, categoryId, entry.id) })
            }
            list.append(row)
        }
        body.append(scrolled(list).apply { setVexpand(true) })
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

    val nameEntry = entry(original.name, "提供商名称")
    val baseUrlEntry = entry(original.baseUrl, "https://api.example.com/v1")
    val apiKeyEntry = entry("", "API Key", password = true)
    // 异步读取 Key（可能触发 GTK 主密码弹窗），避免在 GTK 主线程阻塞
    scope.launch(Dispatchers.IO) {
        val k = runCatching { vm.apiKey(providerId) }.getOrDefault("")
        if (k.isNotEmpty()) {
            Ui.onMain { if (apiKeyEntry.text.isNullOrBlank()) apiKeyEntry.setText(k) }
        }
    }
    val headersArea = textArea(headersToText(original.headers), height = 76, monospace = true, wrap = false)
    val enabledSwitch = Switch().apply { setActive(original.enabled) }
    val protoList = StringList(arrayOf("OpenAI Chat", "OpenAI Responses", "Anthropic Messages"))
    val protoDrop = DropDown().apply {
        setModel(protoList)
        setSelected(ApiProtocol.values().indexOf(original.protocol).coerceAtLeast(0))
    }
    val modelsBox = vbox(6)
    val titleLabel = label("编辑提供商", "title-3")

    fun currentProtocol(): ApiProtocol = ApiProtocol.values().getOrElse(protoDrop.getSelected()) { ApiProtocol.OPENAI_CHAT }

    fun renderModels() {
        modelsBox.clearChildren()
        modelsBox.append(
            hbox(6).apply {
                append(label("模型（${models.size}）", "heading").apply { setHexpand(true) })
                append(button("＋添加模型") {
                    showModelEditDialog(shell, null) { m ->
                        models = models.filterNot { it.id == m.id }.toMutableList()
                        models.add(m)
                        renderModels()
                    }
                })
            },
        )
        if (models.isEmpty()) {
            modelsBox.append(label("还没有模型，可手动添加或从接口拉取。", "dim-label", wrap = true))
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
            val card = hbox(8).apply {
                addCssClass("card")
                margins(start = 10, end = 10, top = 6, bottom = 6)
                val info = vbox(1).apply {
                    setHexpand(true)
                    append(label(m.displayName, "heading").alignStart())
                    append(label("id: ${m.id}" + if (flags.isNotEmpty()) " · $flags" else "", "caption").dim().alignStart())
                }
                append(info)
                append(button("编辑") {
                    showModelEditDialog(shell, m) { updated ->
                        models = models.map { if (it.id == m.id) updated else it }.toMutableList()
                        renderModels()
                    }
                })
                append(button("删除") {
                    models.removeAll { it.id == m.id }
                    renderModels()
                }.apply { addCssClass("flat") })
            }
            modelsBox.append(card)
        }
    }

    fun save() {
        val name = nameEntry.text.orEmpty().trim()
        val baseUrl = baseUrlEntry.text.orEmpty().trim()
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
                enabled = enabledSwitch.getActive(),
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
        val baseUrl = baseUrlEntry.text.orEmpty().trim()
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

    val toolbar = ToolbarView()
    val header = HeaderBar().apply {
        packStart(iconButton("go-previous-symbolic", "返回") { vm.back() })
        setTitleWidget(titleLabel)
        packEnd(button("保存", "suggested-action") { save() })
    }
    toolbar.addTopBar(header)

    renderModels()
    val content = vbox(10).apply {
        margins(start = 14, end = 14, top = 10, bottom = 24)
    }
    content.append(label("基本信息", "heading").alignStart())
    content.append(fieldRow("名称", nameEntry))
    content.append(fieldRow("Base URL", baseUrlEntry))
    content.append(fieldRow("API Key", apiKeyEntry))
    content.append(label("协议", "caption").dim().alignStart())
    content.append(protoDrop)
    content.append(label("自定义请求头（JSON，可留空）", "caption").dim().alignStart())
    content.append(textAreaScrolled(headersArea, 76))
    content.append(
        hbox(8).apply {
            setHexpand(true)
            append(label("启用该提供商", wrap = true).apply { setHexpand(true) })
            append(enabledSwitch)
        },
    )
    content.append(
        hbox(8).apply {
            append(button("测试连接") { fetch { list -> shell.toast("连接成功：获取到 ${list.size} 个模型") } })
            append(button("拉取模型") { fetch { list -> showPullModelsDialog(shell, list) { newModels ->
                newModels.forEach { nm -> if (models.none { it.id == nm.id }) models.add(nm) }
                renderModels()
            } } })
        },
    )
    content.append(label("模型", "heading").margins(top = 6).alignStart())
    content.append(modelsBox)
    if (original.pluginId.isBlank()) {
        content.append(label("危险操作", "heading").margins(top = 10).alignStart())
        content.append(button("删除该提供商", "destructive-action") {
            confirmDialog(
                shell.window,
                "删除提供商",
                "将删除提供商「${original.name}」及其 API Key 配置。",
                confirmLabel = "删除",
                destructive = true,
            ) { vm.deleteProvider(providerId) }
        }.apply { setHalign(Align.START) })
    }
    toolbar.setContent(scrolled(content).apply { setVexpand(true) })
    return PageInstance(toolbar)
}

private fun fieldRow(title: String, field: Widget): Widget = vbox(3).apply {
    append(label(title, "caption").dim().alignStart())
    append(field)
}

private fun showModelEditDialog(shell: AppShell, existing: ModelConfig?, onSave: (ModelConfig) -> Unit) {
    val m = existing ?: ModelConfig(id = "")
    val content = vbox(8).apply { margins(start = 16, end = 16, top = 12, bottom = 16) }
    val idEntry = entry(m.id, "请求中的 model 字段")
    val nameEntry = entry(m.name, "显示名称（可留空）")
    val vision = CheckButton().apply { setLabel("图片输入"); setActive(m.vision) }
    val pdf = CheckButton().apply { setLabel("PDF 输入"); setActive(m.pdf) }
    val audio = CheckButton().apply { setLabel("音频输入"); setActive(m.audio) }
    val video = CheckButton().apply { setLabel("视频输入"); setActive(m.video) }
    val reasoning = CheckButton().apply { setLabel("推理 / 思考模型"); setActive(m.reasoning) }
    val ctxEntry = entry(m.contextWindow?.toString().orEmpty(), "如 128000（可留空使用默认）")
    val maxOutEntry = entry(m.maxOutput?.toString().orEmpty(), "如 8192（可留空使用默认）")
    val paramsArea = textArea(m.params.ifBlank { "{}" }, height = 90, monospace = true, wrap = false)
    content.append(fieldRow("模型 ID", idEntry))
    content.append(fieldRow("显示名称", nameEntry))
    content.append(label("能力", "caption").dim().alignStart())
    listOf(vision, pdf, audio, video, reasoning).forEach { content.append(it) }
    content.append(fieldRow("上下文窗口", ctxEntry))
    content.append(fieldRow("最大输出", maxOutEntry))
    content.append(label("默认参数 JSON（原样合并进请求体）", "caption").dim().alignStart())
    content.append(textAreaScrolled(paramsArea, 90))
    lateinit var dialog: Dialog
    content.append(
        hbox(8).apply {
            setHalign(Align.END)
            append(button("取消") { dialog.close() })
            append(button("保存", "suggested-action") {
                val id = idEntry.text.orEmpty().trim()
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
                        name = nameEntry.text.orEmpty().trim(),
                        vision = vision.getActive(),
                        pdf = pdf.getActive(),
                        audio = audio.getActive(),
                        video = video.getActive(),
                        reasoning = reasoning.getActive(),
                        contextWindow = ctxEntry.text.orEmpty().trim().toIntOrNull(),
                        maxOutput = maxOutEntry.text.orEmpty().trim().toIntOrNull(),
                        params = paramsText,
                    ),
                )
                dialog.close()
            })
        },
    )
    dialog = showDialog(shell.window, if (existing == null) "添加模型" else "编辑模型", content, 600, 640)
}

private fun showPullModelsDialog(shell: AppShell, ids: List<String>, onAdd: (List<ModelConfig>) -> Unit) {
    val content = vbox(8).apply { margins(start = 16, end = 16, top = 12, bottom = 16) }
    val checks = ArrayList<Pair<String, CheckButton>>()
    val list = vbox(4)
    ids.forEach { id ->
        val cb = CheckButton().apply { setLabel(id) }
        checks.add(id to cb)
        list.append(cb)
    }
    content.append(label("从接口拉取到 ${ids.size} 个模型，勾选要添加的模型：", wrap = true))
    content.append(scrolled(list).apply { setVexpand(true) })
    lateinit var dialog: Dialog
    content.append(
        hbox(8).apply {
            setHalign(Align.END)
            append(button("取消") { dialog.close() })
            append(button("添加所选", "suggested-action") {
                val picked = checks.filter { (_, cb) -> cb.getActive() }.map { (id, _) -> ModelConfig(id = id, name = id) }
                onAdd(picked)
                dialog.close()
            })
        },
    )
    dialog = showDialog(shell.window, "拉取模型", content, 560, 560)
}

// ---------------- 搜索服务编辑页 ----------------

fun createSearchProviderEditPage(shell: AppShell, searchId: String): PageInstance {
    val vm = shell.vm
    val scope = shell.scope
    val original = vm.state.value.searchProviders.firstOrNull { it.id == searchId }
        ?: return PageInstance(errorPage("搜索服务不存在", "找不到 id=$searchId 的搜索服务"))
    val nameEntry = entry(original.name, "名称")
    val baseUrlEntry = entry(original.baseUrl, "搜索端点 URL")
    val apiKeyEntry = entry("", "API Key", password = true)
    scope.launch(Dispatchers.IO) {
        val k = runCatching { vm.ownSearchKey(searchId) }.getOrDefault("")
        if (k.isNotEmpty()) {
            Ui.onMain { if (apiKeyEntry.text.isNullOrBlank()) apiKeyEntry.setText(k) }
        }
    }
    val paramsArea = textArea(original.params.ifBlank { "{}" }, height = 80, monospace = true, wrap = false)
    val maxResults = org.gnome.gtk.SpinButton(org.gnome.gtk.Adjustment(original.maxResults.toDouble(), 1.0, 20.0, 1.0, 5.0, 0.0), 1.0, 0).apply {
        setNumeric(true)
    }

    fun draft(): SearchProviderConfig = original.copy(
        name = nameEntry.text.orEmpty().trim(),
        baseUrl = baseUrlEntry.text.orEmpty().trim(),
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

    val header = HeaderBar().apply {
        packStart(iconButton("go-previous-symbolic", "返回") { vm.back() })
        setTitleWidget(label("编辑搜索服务", "title-3"))
        packEnd(button("保存", "suggested-action") { save() })
    }
    val toolbar = ToolbarView()
    toolbar.addTopBar(header)
    val content = vbox(10).apply { margins(start = 14, end = 14, top = 10, bottom = 24) }
    content.append(label("类型：${original.kind.label}", "caption").dim().alignStart())
    content.append(fieldRow("名称", nameEntry))
    content.append(fieldRow("搜索端点 URL", baseUrlEntry))
    content.append(fieldRow("API Key", apiKeyEntry))
    content.append(fieldRow("每次返回条数（1–20）", maxResults))
    content.append(label("其他请求参数（JSON，可留空）", "caption").dim().alignStart())
    content.append(textAreaScrolled(paramsArea, 80))
    content.append(
        hbox(8).apply {
            append(button("测试搜索") {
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
            append(button("删除该搜索服务", "destructive-action") {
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
        },
    )
    toolbar.setContent(scrolled(content).apply { setVexpand(true) })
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
