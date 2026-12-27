package com.aichat.terminal.gtk

import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.data.attachmentLabel
import com.aichat.terminal.tools.plugin.PLUGIN_PERMISSION_KEYS
import com.aichat.terminal.tools.plugin.PluginInfo
import com.aichat.terminal.tools.plugin.defaultPermissionGranted
import com.aichat.terminal.tools.plugin.featureEnabled
import com.aichat.terminal.tools.plugin.pluginPermissionDesc
import com.aichat.terminal.tools.plugin.pluginPermissionTitle
import kotlinx.coroutines.Job
import kotlinx.serialization.json.JsonPrimitive
import org.gnome.adw.Dialog
import org.gnome.adw.HeaderBar
import org.gnome.adw.ToolbarView
import org.gnome.gtk.Align
import org.gnome.gtk.CheckButton
import org.gnome.gtk.DropDown
import org.gnome.gtk.StringList
import org.gnome.gtk.Switch
import org.gnome.gtk.TextView
import org.gnome.gtk.Widget

fun createPluginsPage(shell: AppShell): PageInstance {
    val vm = shell.vm
    var stateJob: Job? = null
    var lastSig = ""
    val body = vbox(10).apply { margins(start = 14, end = 14, top = 10, bottom = 24) }

    fun render(st: AppUiState) {
        val sig = st.plugins.joinToString("|") { p ->
            "${p.id}:${p.enabled}:${p.error}:${p.manifest.version}:${p.manifest.name}"
        }
        if (sig == lastSig) return
        lastSig = sig
        body.clearChildren()
        body.append(
            label(
                "插件运行在应用内：JS 插件使用 Rhino 沙箱；Linux 版暂不支持 DEX 原生插件。安装前会展示 SHA-256 指纹与所声明的权限，请只安装可信来源的插件。",
                "dim-label",
                wrap = true,
            ),
        )
        body.append(
            hbox(8).apply {
                append(button("权限与功能管理") { vm.openPluginPermissions() })
                append(button("插件开发文档") { vm.openPluginDocs() })
            },
        )
        if (st.plugins.isEmpty()) {
            body.append(label("尚未安装插件，点击右上角「安装插件」选择插件 zip。", "dim-label", wrap = true))
            return
        }
        st.plugins.forEach { info ->
            val card = vbox(5).apply {
                addCssClass("card")
                margins(start = 12, end = 12, top = 10, bottom = 10)
            }
            val sw = Switch().apply {
                setActive(info.enabled)
                setValign(Align.CENTER)
                onStateSet { value ->
                    vm.setPluginEnabled(info.id, value)
                    true
                }
            }
            val head = hbox(8).apply {
                val text = vbox(1).apply {
                    setHexpand(true)
                    append(label("${info.manifest.name}  v${info.manifest.version}", "heading").alignStart())
                    append(label("${info.id} · ${info.manifest.runtime.uppercase()}" + if (info.manifest.author.isNotBlank()) " · ${info.manifest.author}" else "", "caption").dim().alignStart())
                }
                append(text)
                append(button("详情") { vm.openPluginDetail(info.id) })
                append(button("卸载") {
                    confirmDialog(
                        shell.window,
                        "卸载插件",
                        "将卸载插件「${info.manifest.name}」并删除其配置与私有存储。",
                        confirmLabel = "卸载",
                        destructive = true,
                    ) { vm.uninstallPlugin(info.id) }
                }.apply { addCssClass("flat") })
                append(sw)
            }
            card.append(head)
            if (info.manifest.description.isNotBlank()) card.append(label(info.manifest.description, wrap = true))
            if (info.error != null) {
                card.append(label("加载错误：${info.error}", wrap = true).apply { addCssClass("error") })
            }
            card.append(
                label(
                    "工具 ${info.tools.size} · 钩子 ${info.hooks.size} · 面板 ${info.manifest.panels.size} · 提供商 ${info.providers.size}" +
                        " · 动作 ${info.actions.size} · 主题 ${info.themes.size} · 分类 ${info.categories.size}",
                    "caption",
                ).dim(),
            )
            body.append(card)
        }
    }

    stateJob = vm.state.observe(shell.scope) { st -> render(st) }
    val header = HeaderBar().apply {
        packStart(iconButton("go-previous-symbolic", "返回") { vm.back() })
        setTitleWidget(label("插件管理", "title-3"))
        packEnd(button("安装插件", "suggested-action") {
            chooseFile(shell.window, "选择插件 zip 包") { file ->
                if (file != null) vm.inspectPluginPath(file.toPath())
            }
        })
    }
    val toolbar = ToolbarView()
    toolbar.addTopBar(header)
    toolbar.setContent(scrolled(body).apply { setVexpand(true) })
    return PageInstance(toolbar) { runCatching { stateJob?.cancel() } }
}

fun createPluginDetailPage(shell: AppShell, pluginId: String): PageInstance {
    val vm = shell.vm
    var stateJob: Job? = null
    var lastSig = ""
    val titleLabel = label("插件详情", "title-3")
    val body = vbox(10).apply { margins(start = 14, end = 14, top = 10, bottom = 24) }

    fun render(st: AppUiState) {
        val info = st.plugins.firstOrNull { it.id == pluginId }
        if (info == null) {
            body.clearChildren()
            body.append(label("插件不存在或已卸载。", "dim-label"))
            return
        }
        val sig = buildString {
            append(info.id).append(info.enabled).append(info.error ?: "")
            append(info.config).append(info.logs)
            append(info.tools.size).append(info.hooks.size).append(info.manifest.panels.size)
            append(info.providers.size).append(info.protocols.size).append(info.actions.size)
            append(info.themes.size).append(info.categories.size).append(info.ipcChannels).append(info.ipcEvents)
        }
        if (sig == lastSig) return
        lastSig = sig
        titleLabel.setText(info.manifest.name)
        body.clearChildren()

        val m = info.manifest
        body.append(
            vbox(4).apply {
                addCssClass("card")
                margins(start = 12, end = 12, top = 10, bottom = 10)
                append(label("${m.name} v${m.version}", "title-2").alignStart())
                append(label("id：${m.id} · 运行时：${m.runtime.uppercase()} · 入口：${m.entry}", "caption").dim().alignStart())
                if (m.author.isNotBlank()) append(label("作者：${m.author}", "caption").dim().alignStart())
                append(label("安装目录：${info.dirPath}", "caption", selectable = true).dim())
                if (m.description.isNotBlank()) append(label(m.description, wrap = true))
                if (info.error != null) append(label("加载错误：${info.error}", wrap = true).apply { addCssClass("error") })
                val sw = Switch().apply {
                    setActive(info.enabled)
                    onStateSet { value -> vm.setPluginEnabled(info.id, value); true }
                }
                append(
                    hbox(8).apply {
                        append(label("启用该插件", wrap = true).apply { setHexpand(true) })
                        append(sw)
                        append(button("卸载", "destructive-action") {
                            confirmDialog(
                                shell.window,
                                "卸载插件",
                                "将卸载插件「${m.name}」并删除其配置与私有存储。",
                                confirmLabel = "卸载",
                                destructive = true,
                            ) { vm.uninstallPlugin(info.id) }
                        })
                    },
                )
            },
        )

        // 配置表单
        if (m.settings.isNotEmpty()) {
            val values = LinkedHashMap<String, () -> String>()
            val box = vbox(8)
            for (f in m.settings) {
                val current = info.config[f.key] ?: f.default
                val fieldBox = vbox(3)
                fieldBox.append(label(f.label.ifBlank { f.key } + if (f.description.isNotBlank()) " — ${f.description}" else "", "caption").dim().alignStart())
                when (f.type) {
                    "textarea" -> {
                        val area = textArea(current, height = 80)
                        values[f.key] = { area.text() }
                        fieldBox.append(textAreaScrolled(area, 80))
                    }
                    "password" -> {
                        val e = entry(current, password = true)
                        values[f.key] = { e.text.orEmpty() }
                        fieldBox.append(e)
                    }
                    "switch" -> {
                        val sw = Switch().apply { setActive(current.equals("true", ignoreCase = true)) }
                        values[f.key] = { if (sw.getActive()) "true" else "false" }
                        fieldBox.append(sw)
                    }
                    "select" -> {
                        val list = StringList(f.options.toTypedArray())
                        val dd = DropDown().apply {
                            setModel(list)
                            setSelected(f.options.indexOf(current).coerceAtLeast(0))
                        }
                        values[f.key] = { f.options.getOrElse(dd.getSelected()) { current } }
                        fieldBox.append(dd)
                    }
                    else -> {
                        val e = entry(current, f.placeholder)
                        values[f.key] = { e.text.orEmpty() }
                        fieldBox.append(e)
                    }
                }
                box.append(fieldBox)
            }
            val card = vbox(8).apply {
                addCssClass("card")
                margins(start = 12, end = 12, top = 10, bottom = 10)
                append(label("配置", "heading").alignStart())
                append(box)
                append(
                    hbox(8).apply {
                        setHalign(Align.END)
                        append(button("保存配置", "suggested-action") {
                            vm.savePluginConfig(info.id, values.mapValues { it.value() })
                        })
                    },
                )
            }
            body.append(card)
        }

        fun infoCard(title: String, lines: List<String>, actions: List<Pair<String, () -> Unit>> = emptyList()) {
            if (lines.isEmpty() && actions.isEmpty()) return
            val card = vbox(5).apply {
                addCssClass("card")
                margins(start = 12, end = 12, top = 10, bottom = 10)
                append(label(title, "heading").alignStart())
                lines.forEach { append(label(it, wrap = true, selectable = true).alignStart()) }
                if (actions.isNotEmpty()) {
                    append(hbox(6).apply { actions.forEach { (text, fn) -> append(button(text) { fn() }) } })
                }
            }
            body.append(card)
        }

        infoCard(
            "工具",
            info.tools.map { "• ${it.title}（${it.exposedName}）" + if (it.description.isNotBlank()) " — ${it.description}" else "" },
        )
        infoCard("钩子", info.hooks.map { "• ${it.name}" + if (it.description.isNotBlank()) " — ${it.description}" else "" })
        infoCard(
            "HTML 面板",
            emptyList(),
            m.panels.map { p -> "打开「${p.title.ifBlank { p.id }}」" to { vm.openPluginPanel(info.id, p.id) } },
        )
        infoCard(
            "界面动作",
            emptyList(),
            info.actions.map { a -> "执行「${a.title.ifBlank { a.id }}」" to { vm.runPluginAction(info.id, a.id) } },
        )
        infoCard(
            "主题预设",
            emptyList(),
            info.themes.map { t -> "应用「${t.name.ifBlank { t.id }}」(${t.primary})" to { vm.applyPluginTheme(t.primary) } },
        )
        infoCard("提供商预设", info.providers.map { "• ${it.name}（${it.protocol.fullName} · ${it.baseUrl}）" })
        infoCard("自定义协议", info.protocols.map { "• ${it.name}（${it.id}）" + if (it.description.isNotBlank()) " — ${it.description}" else "" })
        infoCard("提供商分类", info.categories.map { "• ${it.title}（${it.id}，${it.entries.size} 个条目）" })
        infoCard(
            "插件间通信",
            buildList {
                if (info.ipcChannels.isNotEmpty()) add("导出通道：" + info.ipcChannels.joinToString("、"))
                if (info.ipcEvents.isNotEmpty()) add("订阅事件：" + info.ipcEvents.joinToString("、"))
            },
        )

        // 日志
        val logCard = vbox(6).apply {
            addCssClass("card")
            margins(start = 12, end = 12, top = 10, bottom = 10)
            append(label("日志（最近 ${info.logs.size} 条）", "heading").alignStart())
            if (info.logs.isEmpty()) {
                append(label("暂无日志", "dim-label"))
            } else {
                val tv = TextView().apply {
                    setEditable(false)
                    setMonospace(true)
                    setWrapMode(org.gnome.gtk.WrapMode.WORD_CHAR)
                    buffer.setText(info.logs.joinToString("\n"), -1)
                    setTopMargin(6); setBottomMargin(6); setLeftMargin(8); setRightMargin(8)
                }
                val sw = scrolled(tv, vExpand = false).apply { setSizeRequest(-1, 170) }
                append(sw)
            }
        }
        body.append(logCard)
    }

    stateJob = vm.state.observe(shell.scope) { st -> render(st) }
    val header = HeaderBar().apply {
        packStart(iconButton("go-previous-symbolic", "返回") { vm.back() })
        setTitleWidget(titleLabel)
    }
    val toolbar = ToolbarView()
    toolbar.addTopBar(header)
    toolbar.setContent(scrolled(body).apply { setVexpand(true) })
    return PageInstance(toolbar) { runCatching { stateJob?.cancel() } }
}

fun createPluginPermissionsPage(shell: AppShell): PageInstance {
    val vm = shell.vm
    var stateJob: Job? = null
    var lastSig = ""
    val body = vbox(12).apply { margins(start = 14, end = 14, top = 10, bottom = 24) }

    fun render(st: AppUiState) {
        val sig = st.plugins.joinToString("|") { info ->
            info.id + info.enabled + info.grants + info.manifest.permissions
        } + st.plugins.joinToString("|") { info ->
            info.tools.joinToString(",") { it.id } + info.hooks.joinToString(",") { it.name } +
                info.manifest.panels.joinToString(",") { it.id } + info.actions.joinToString(",") { it.id } +
                info.themes.joinToString(",") { it.id } + info.categories.joinToString(",") { it.id } +
                info.ipcChannels + info.ipcEvents
        }
        if (sig == lastSig) return
        lastSig = sig
        body.clearChildren()
        body.append(
            label(
                "按插件逐项开关权限与功能：开启表示授予/启用。关闭某项后相关调用会立即被拒绝或停用；修改 java 等权限会重新加载插件运行时。未在清单中声明的权限默认关闭，也可以在这里手动授予。",
                "dim-label",
                wrap = true,
            ),
        )
        if (st.plugins.isEmpty()) {
            body.append(label("尚未安装插件。", "dim-label"))
            return
        }
        st.plugins.forEach { info ->
            val card = vbox(8).apply {
                addCssClass("card")
                margins(start = 12, end = 12, top = 10, bottom = 10)
            }
            card.append(label("${info.manifest.name}（${info.id}）", "heading").alignStart())
            if (!info.enabled) card.append(label("插件当前未启用，部分权限不生效。", "caption").dim())

            val permGrid = vbox(3)
            for (key in PLUGIN_PERMISSION_KEYS) {
                val granted = info.grants.permissions[key] ?: info.manifest.defaultPermissionGranted(key)
                val sw = Switch().apply {
                    setActive(granted)
                    setValign(Align.CENTER)
                    onStateSet { value ->
                        vm.setPluginPermission(info.id, key, value)
                        true
                    }
                }
                permGrid.append(
                    hbox(8).apply {
                        margins(start = 2, end = 2, top = 1, bottom = 1)
                        val t = vbox(0).apply {
                            setHexpand(true)
                            append(label(pluginPermissionTitle(key) + "（$key）").alignStart())
                            append(label(pluginPermissionDesc(key), "caption", wrap = true).dim().alignStart())
                        }
                        append(t)
                        append(sw)
                    },
                )
            }
            card.append(label("权限", "caption").dim().alignStart())
            card.append(permGrid)

            fun featureRow(kind: String, id: String, title: String) {
                val enabled = info.featureEnabled(kind, id)
                val sw = Switch().apply {
                    setActive(enabled)
                    setValign(Align.CENTER)
                    onStateSet { value ->
                        vm.setPluginFeatureEnabled(info.id, kind, id, value)
                        true
                    }
                }
                card.append(
                    hbox(8).apply {
                        append(label(title, wrap = true).apply { setHexpand(true) })
                        append(sw)
                    },
                )
            }
            val featureLines = buildList {
                info.tools.forEach { add("tool" to (it.id to "工具：${it.title.ifBlank { it.id }}")) }
                info.hooks.forEach { add("hook" to (it.name to "钩子：${it.name}")) }
                info.manifest.panels.forEach { add("panel" to (it.id to "面板：${it.title.ifBlank { it.id }}")) }
                info.providers.forEach { add("provider" to (it.id to "提供商预设：${it.name}")) }
                info.protocols.forEach { add("protocol" to (it.id to "协议：${it.name}")) }
                info.actions.forEach { add("action" to (it.id to "动作：${it.title.ifBlank { it.id }}")) }
                info.themes.forEach { add("theme" to (it.id to "主题：${it.name.ifBlank { it.id }}")) }
                info.categories.forEach { add("category" to (it.id to "提供商分类：${it.title}")) }
                info.ipcChannels.forEach { add("ipcChannel" to (it to "导出通道：$it")) }
                info.ipcEvents.forEach { add("ipcEvent" to (it to "订阅事件：$it")) }
            }
            if (featureLines.isNotEmpty()) {
                card.append(label("功能开关", "caption").dim().alignStart())
                featureLines.forEach { (kind, pair) -> featureRow(kind, pair.first, pair.second) }
            }
            card.append(
                hbox(8).apply {
                    setHalign(Align.END)
                    append(button("恢复清单默认") {
                        vm.resetPluginGrants(info.id)
                        shell.toast("已恢复清单默认权限")
                    })
                },
            )
            body.append(card)
        }
    }

    stateJob = vm.state.observe(shell.scope) { st -> render(st) }
    val header = HeaderBar().apply {
        packStart(iconButton("go-previous-symbolic", "返回") { vm.back() })
        setTitleWidget(label("插件权限与功能", "title-3"))
    }
    val toolbar = ToolbarView()
    toolbar.addTopBar(header)
    toolbar.setContent(scrolled(body).apply { setVexpand(true) })
    return PageInstance(toolbar) { runCatching { stateJob?.cancel() } }
}

fun createPluginDocsPage(shell: AppShell): PageInstance {
    val docs = runCatching {
        object {}.javaClass.getResourceAsStream("/plugin-docs.md")?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
    }.getOrNull() ?: "# 插件开发文档\n\n文档资源缺失，请查看仓库 docs/PLUGINS.md。"
    val bridge = WebBridge { msg ->
        val url = runCatching {
            val obj = kotlinx.serialization.json.Json.parseToJsonElement(msg).let { it as kotlinx.serialization.json.JsonObject }
            (obj["url"] as? JsonPrimitive)?.content.orEmpty()
        }.getOrDefault("")
        if (url.isNotBlank()) Ui.onMain { openUrl(url) }
    }
    val header = HeaderBar().apply {
        packStart(iconButton("go-previous-symbolic", "返回") { shell.vm.back() })
        setTitleWidget(label("插件开发文档", "title-3"))
    }
    val toolbar = ToolbarView()
    toolbar.addTopBar(header)
    toolbar.setContent(bridge.view.apply { setHexpand(true); setVexpand(true) })
    bridge.load(shell.web.docsUrl) {
        val setScript = "window.aictSetMarkdown(${JsonPrimitive(docs)});"
        if (System.getProperty("AICT_SMOKE") == "1") {
            bridge.evalResult(
                "(() => { $setScript return JSON.stringify({len: document.getElementById('doc').innerText.length, hasSet: typeof window.aictSetMarkdown}); })()",
            ) { res -> println("SMOKE_DOCS_CHECK=$res") }
        } else {
            bridge.evaluate(setScript)
        }
    }
    return PageInstance(toolbar)
}

fun createPluginPanelPage(shell: AppShell, pluginId: String, panelId: String): PageInstance {
    val info = shell.vm.state.value.plugins.firstOrNull { it.id == pluginId }
    val panel = info?.manifest?.panels?.firstOrNull { it.id == panelId }
    val file = shell.vm.pluginPanelFile(pluginId, panelId)
        ?: return PageInstance(errorPage("插件面板不可用", "找不到面板 $panelId，可能插件未启用或权限被关闭。"))
    val bridge = WebBridge { msg ->
        val url = runCatching {
            val obj = kotlinx.serialization.json.Json.parseToJsonElement(msg).let { it as kotlinx.serialization.json.JsonObject }
            (obj["url"] as? JsonPrimitive)?.content.orEmpty()
        }.getOrDefault("")
        if (url.isNotBlank()) Ui.onMain { openUrl(url) }
    }
    val header = HeaderBar().apply {
        packStart(iconButton("go-previous-symbolic", "返回") { shell.vm.back() })
        setTitleWidget(label(panel?.title?.ifBlank { "插件面板" } ?: "插件面板", "title-3"))
        packEnd(iconButton("view-refresh-symbolic", "刷新") {
            bridge.load(shell.web.panelUrl(pluginId, panelId, file))
        })
    }
    val toolbar = ToolbarView()
    toolbar.addTopBar(header)
    toolbar.setContent(bridge.view.apply { setHexpand(true); setVexpand(true) })
    bridge.load(shell.web.panelUrl(pluginId, panelId, file)) {
        if (System.getProperty("AICT_SMOKE") == "1") {
            bridge.evalResult(
                """(function(){try{var cfg=AictPanel.getConfig();AictPanel.storageSet('smoke_k','smoke_v');var v=AictPanel.storageGet('smoke_k');var r=AictPanel.call('echo', JSON.stringify({x:7}));AictPanel.storageRemove('smoke_k');return JSON.stringify({ok:true,cfg:cfg,v:v,r:r});}catch(e){return JSON.stringify({ok:false,error:String(e&&e.message||e)});}})()""",
            ) { res -> println("SMOKE_PANEL_CHECK=$res") }
        }
    }
    return PageInstance(toolbar)
}
