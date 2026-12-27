package com.aichat.terminal.gtk

import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.context.ContextEngine
import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.ThemeMode
import com.aichat.terminal.data.resolveSummaryModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.gnome.adw.ActionRow
import org.gnome.adw.ColorScheme
import org.gnome.adw.ComboRow
import org.gnome.adw.Dialog
import org.gnome.adw.HeaderBar
import org.gnome.adw.PreferencesGroup
import org.gnome.adw.PreferencesPage
import org.gnome.adw.StyleManager
import org.gnome.adw.SwitchRow
import org.gnome.adw.ToolbarView
import org.gnome.gdk.Display
import org.gnome.gtk.Adjustment
import org.gnome.gtk.Align
import org.gnome.gtk.Button
import org.gnome.gtk.CssProvider
import org.gnome.gtk.Entry
import org.gnome.gtk.SpinButton
import org.gnome.gtk.StringList
import org.gnome.gtk.StyleContext
import org.gnome.gtk.Widget

/** 当前生效的自定义强调色 CSS 提供器（重复应用时先移除旧的，避免样式叠加）。 */
private var accentProvider: CssProvider? = null
private var accentKey: String? = null

private fun arrowSuffix(): Widget = iconImage("go-next-symbolic", 16)

class SettingsPage(private val shell: AppShell) {
    private val vm: AppViewModel get() = shell.vm
    private val scope get() = shell.scope
    private var stateJob: Job? = null

    private lateinit var themeCombo: ComboRow
    private lateinit var colorSwitch: SwitchRow
    private lateinit var colorEntry: Entry
    private lateinit var colorRow: ActionRow
    private lateinit var promptRow: ActionRow
    private lateinit var aiTitleSwitch: SwitchRow
    private lateinit var maxRoundsSpin: SpinButton
    private lateinit var draftRetrySpin: SpinButton
    private lateinit var contextRow: ActionRow

    val widget: Widget = run {
        // ---------- 外观 ----------
        themeCombo = ComboRow().apply {
            setTitle("主题模式")
            setModel(StringList(arrayOf("跟随系统", "浅色", "深色")))
            onNotify("selected") { _ ->
                val mode = ThemeMode.values().getOrElse(getSelected()) { ThemeMode.SYSTEM }
                if (mode != vm.state.value.settings.themeMode) {
                    vm.updateSettings { it.copy(themeMode = mode) }
                    applyTheme(vm.state.value.settings)
                }
            }
        }
        colorSwitch = SwitchRow().apply {
            setTitle("自定义主题色")
            onNotify("active") { _ ->
                val active = getActive()
                if (active != vm.state.value.settings.customColorEnabled) {
                    vm.updateSettings { it.copy(customColorEnabled = active) }
                    applyTheme(vm.state.value.settings)
                }
            }
        }
        colorEntry = entry(placeholder = "#1E88E5").apply { setSizeRequest(112, -1) }
        val colorApply = button("应用") {
            val raw = colorEntry.text.orEmpty().trim().removePrefix("#")
            if (!Regex("^[0-9a-fA-F]{6}$").matches(raw)) {
                shell.toast("请输入 #RRGGBB 格式的颜色")
                return@button
            }
            val color = 0xFF000000L or raw.toLong(16)
            vm.updateSettings { it.copy(customColor = color, customColorEnabled = true) }
            applyTheme(vm.state.value.settings)
            shell.toast("主题色已应用")
        }
        colorRow = ActionRow().apply {
            setTitle("主题色值")
            setSubtitle("输入 #RRGGBB 后点击应用")
            addSuffix(hbox(6).apply {
                append(colorEntry)
                append(colorApply)
            })
        }

        // ---------- 提示词与生成 ----------
        promptRow = ActionRow().apply {
            setTitle("全局系统提示词")
            setActivatable(true)
            addSuffix(arrowSuffix())
            onActivated { editGlobalPrompt() }
        }
        aiTitleSwitch = SwitchRow().apply {
            setTitle("AI 生成会话标题")
            setSubtitle("首次提问后自动生成会话标题")
            onNotify("active") { _ ->
                val active = getActive()
                if (active != vm.state.value.settings.aiGenerateTitle) {
                    vm.updateSettings { it.copy(aiGenerateTitle = active) }
                }
            }
        }

        // ---------- 工具调用 ----------
        maxRoundsSpin = SpinButton(
            Adjustment(20.0, 1.0, 100.0, 1.0, 5.0, 0.0), 1.0, 0,
        ).apply {
            setNumeric(true)
            setValign(Align.CENTER)
            setSizeRequest(96, -1)
            onValueChanged {
                val n = getValueAsInt().coerceIn(1, 100)
                if (n != vm.state.value.settings.maxToolRounds) {
                    vm.updateSettings { it.copy(maxToolRounds = n) }
                }
            }
        }
        draftRetrySpin = SpinButton(
            Adjustment(3.0, 0.0, 10.0, 1.0, 1.0, 0.0), 1.0, 0,
        ).apply {
            setNumeric(true)
            setValign(Align.CENTER)
            setSizeRequest(96, -1)
            onValueChanged {
                val n = getValueAsInt().coerceIn(0, 10)
                if (n != vm.state.value.settings.draftReplyRetries) {
                    vm.updateSettings { it.copy(draftReplyRetries = n) }
                }
            }
        }

        // ---------- 上下文 ----------
        contextRow = ActionRow().apply {
            setTitle("上下文与压缩")
            setSubtitleLines(2)
            setActivatable(true)
            addSuffix(arrowSuffix())
            onActivated { vm.openContextSettings() }
        }

        // ---------- 页面组装 ----------
        val appearance = PreferencesGroup().apply {
            setTitle("外观")
            add(themeCombo)
            add(colorSwitch)
            add(colorRow)
        }
        val promptGroup = PreferencesGroup().apply {
            setTitle("提示词与生成")
            add(promptRow)
            add(aiTitleSwitch)
        }
        val toolsGroup = PreferencesGroup().apply {
            setTitle("工具调用")
            add(ActionRow().apply {
                setTitle("单次提问最大工具轮次")
                setSubtitle("范围 1–100")
                addSuffix(maxRoundsSpin)
            })
            add(ActionRow().apply {
                setTitle("draft 未回复重试次数")
                setSubtitle("范围 0–10")
                addSuffix(draftRetrySpin)
            })
        }
        val contextGroup = PreferencesGroup().apply {
            setTitle("上下文与压缩")
            add(contextRow)
        }
        val dataGroup = PreferencesGroup().apply {
            setTitle("数据与导入导出")
            add(ActionRow().apply {
                setTitle("导出全部会话（JSON）")
                setSubtitle("导出当前所有会话与附件")
                addSuffix(button("导出") { exportAll() })
            })
            add(ActionRow().apply {
                setTitle("导入会话（JSON）")
                setSubtitle("支持导出文件或单个会话对象")
                addSuffix(button("导入") { importJson() })
            })
            add(ActionRow().apply {
                setTitle("清空全部会话")
                setSubtitle("删除所有会话与消息（不可恢复）")
                addSuffix(button("清空", "destructive-action") { confirmClearAll() })
            })
        }
        val aboutGroup = PreferencesGroup().apply {
            setTitle("扩展与关于")
            add(navRow("插件管理", "安装、启用与配置插件") { vm.openPlugins() })
            add(navRow("插件权限与功能", "按插件逐项开关权限与功能") { vm.openPluginPermissions() })
            add(navRow("插件开发文档", "插件清单、JS API、钩子与面板") { vm.openPluginDocs() })
            add(navRow("关于 AICT", "版本、许可证与项目信息") { vm.openAbout() })
        }

        val prefs = PreferencesPage().apply {
            setHexpand(true)
            setVexpand(true)
            add(appearance)
            add(promptGroup)
            add(toolsGroup)
            add(contextGroup)
            add(dataGroup)
            add(aboutGroup)
        }
        stateJob = vm.state.observe(scope) { st -> sync(st) }
        page("设置", prefs)
    }

    private fun navRow(title: String, subtitle: String, onClick: () -> Unit): ActionRow =
        ActionRow().apply {
            setTitle(title)
            setSubtitle(subtitle)
            setActivatable(true)
            addSuffix(arrowSuffix())
            onActivated { onClick() }
        }

    private fun editGlobalPrompt() {
        val current = vm.state.value.settings.globalSystemPrompt
        inputDialog(
            shell.window,
            "全局系统提示词",
            "对所有会话生效",
            initial = current,
            multiline = true,
            confirmLabel = "保存",
            onOk = { text ->
                vm.savePrompts(null, "", text)
                shell.toast("全局系统提示词已保存")
            },
        )
    }

    private fun exportAll() {
        scope.launch(Dispatchers.IO) {
            val data = runCatching { vm.exportJson(null) }.getOrNull()
            Ui.onMain {
                if (data == null) {
                    shell.toast("导出失败")
                } else {
                    chooseSaveFile(shell.window, "导出全部会话", "aict-sessions.json") { file ->
                        if (file != null) {
                            runCatching { file.writeText(data) }
                                .onSuccess { shell.toast("已导出到：${file.absolutePath}") }
                                .onFailure { shell.toast("导出失败：${it.message}") }
                        }
                    }
                }
            }
        }
    }

    private fun importJson() {
        chooseFile(shell.window, "选择要导入的会话 JSON") { file ->
            if (file == null) return@chooseFile
            scope.launch(Dispatchers.IO) {
                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                if (text == null) {
                    Ui.onMain { shell.toast("无法读取文件") }
                    return@launch
                }
                val res = runCatching { vm.importJson(text) }.getOrElse { Result.failure(it) }
                Ui.onMain {
                    res.onSuccess { count -> shell.toast("已导入 $count 个会话") }
                        .onFailure { e -> shell.toast("导入失败：${e.message ?: "格式不正确"}") }
                }
            }
        }
    }

    private fun confirmClearAll() {
        confirmDialog(
            shell.window,
            "清空全部会话",
            "将删除全部会话及其消息，且无法恢复。",
            confirmLabel = "清空",
            destructive = true,
        ) {
            vm.clearAllSessions()
            shell.toast("已清空全部会话")
        }
    }

    private fun sync(st: AppUiState) {
        val s = st.settings
        applyTheme(s)

        val themeIndex = s.themeMode.ordinal
        if (themeCombo.getSelected() != themeIndex) themeCombo.setSelected(themeIndex)

        val hex = String.format("#%06X", s.customColor and 0xFFFFFF)
        if (colorSwitch.getActive() != s.customColorEnabled) colorSwitch.setActive(s.customColorEnabled)
        colorSwitch.setSubtitle("当前：$hex" + if (s.customColorEnabled) " · 已启用" else " · 未启用")
        colorRow.setSensitive(s.customColorEnabled)
        if (!colorEntry.hasFocus() && colorEntry.text.orEmpty() != hex) colorEntry.setText(hex)

        val promptPreview = s.globalSystemPrompt.trim().ifBlank { "未设置" }.replace('\n', ' ').take(60)
        promptRow.setSubtitle(promptPreview)

        if (aiTitleSwitch.getActive() != s.aiGenerateTitle) aiTitleSwitch.setActive(s.aiGenerateTitle)
        val rounds = s.maxToolRounds.coerceIn(1, 100)
        if (maxRoundsSpin.getValueAsInt() != rounds) maxRoundsSpin.setValue(rounds.toDouble())
        val retries = s.draftReplyRetries.coerceIn(0, 10)
        if (draftRetrySpin.getValueAsInt() != retries) draftRetrySpin.setValue(retries.toDouble())

        val summaryTarget = resolveSummaryModel(st.providers, s)
        val summaryName = summaryTarget?.let { t ->
            if (t.explicit) "${t.provider.name} · ${t.model.displayName}" else "${t.model.displayName}（跟随当前模型）"
        } ?: "未配置"
        contextRow.setSubtitle(
            "${if (s.contextAutoCompact) "自动压缩开" else "自动压缩关"} · 保留 ${s.contextKeepRecentRounds} 轮 · " +
                "软 ${(s.contextSoftRatio * 100).toInt()}% / 硬 ${(s.contextHardRatio * 100).toInt()}% · 摘要：$summaryName",
        )
    }

    fun dispose() {
        runCatching { stateJob?.cancel() }
    }
}

private fun applyTheme(s: AppSettings) {
    runCatching {
        val scheme = when (s.themeMode) {
            ThemeMode.SYSTEM -> ColorScheme.DEFAULT
            ThemeMode.LIGHT -> ColorScheme.FORCE_LIGHT
            ThemeMode.DARK -> ColorScheme.FORCE_DARK
        }
        StyleManager.getDefault().setColorScheme(scheme)
    }
    runCatching {
        val display = Display.getDefault() ?: return@runCatching
        val key = if (s.customColorEnabled) "on:${s.customColor and 0xFFFFFF}" else "off"
        if (key == accentKey) return@runCatching
        accentKey = key
        accentProvider?.let { runCatching { StyleContext.removeProviderForDisplay(display, it) } }
        accentProvider = null
        if (s.customColorEnabled) {
            val rgb = s.customColor and 0xFFFFFF
            val hex = String.format("#%06X", rgb)
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            // 相对亮度决定前景文字用深色还是白色
            val lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
            val fg = if (lum > 0.62) "#000000" else "#FFFFFF"
            val provider = CssProvider()
            provider.loadFromString(
                "@define-color accent_bg_color $hex;\n" +
                    "@define-color accent_color $hex;\n" +
                    "@define-color accent_fg_color $fg;\n",
            )
            StyleContext.addProviderForDisplay(display, provider, 600)
            accentProvider = provider
        }
    }
}

// ---------------- 上下文与压缩设置页 ----------------

fun createContextSettingsPage(shell: AppShell): PageInstance {
    val vm = shell.vm
    var stateJob: Job? = null
    val scope = shell.scope

    lateinit var autoSwitch: SwitchRow
    lateinit var keepSpin: SpinButton
    lateinit var softSpin: SpinButton
    lateinit var hardSpin: SpinButton
    lateinit var budgetGroup: PreferencesGroup
    lateinit var summaryRow: ActionRow

    fun chooseSummaryModel() {
        val st = vm.state.value
        val group = PreferencesGroup().apply { setTitle("摘要模型") }
        fun addRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
            group.add(ActionRow().apply {
                setTitle(title)
                if (subtitle.isNotBlank()) setSubtitle(subtitle)
                if (selected) addSuffix(iconImage("object-select-symbolic", 16))
                setActivatable(true)
                onActivated { onClick() }
            })
        }
        addRow(
            "跟随当前模型（默认）",
            "使用当前会话的模型做摘要",
            st.settings.contextSummaryModel.isBlank() && st.settings.contextSummaryProviderId.isBlank(),
        ) {
            vm.updateSettings { it.copy(contextSummaryModel = "", contextSummaryProviderId = "") }
            summaryDialog?.close()
        }
        st.providers.forEach { p ->
            p.models.forEach { m ->
                val selected = st.settings.contextSummaryProviderId == p.id && st.settings.contextSummaryModel == m.id
                addRow("${p.name} · ${m.displayName}", "模型 ID：${m.id}", selected) {
                    vm.updateSettings { it.copy(contextSummaryModel = m.id, contextSummaryProviderId = p.id) }
                    summaryDialog?.close()
                }
            }
        }
        val page = PreferencesPage().apply {
            setHexpand(true)
            setVexpand(true)
            add(group)
        }
        summaryDialog = showDialog(shell.window, "摘要模型", page, 620, 560)
    }

    val prefs = PreferencesPage().apply { setHexpand(true); setVexpand(true) }

    autoSwitch = SwitchRow().apply {
        setTitle("超过硬阈值时自动摘要压缩")
        setSubtitle("压缩前会先对旧轮次做瘦身（旧图片/附件/工具结果）")
        onNotify("active") { _ ->
            val active = getActive()
            if (active != vm.state.value.settings.contextAutoCompact) {
                vm.updateSettings { it.copy(contextAutoCompact = active) }
            }
        }
    }
    keepSpin = SpinButton(Adjustment(6.0, 2.0, 12.0, 1.0, 1.0, 0.0), 1.0, 0).apply {
        setNumeric(true)
        setValign(Align.CENTER)
        setSizeRequest(96, -1)
        onValueChanged {
            val n = getValueAsInt().coerceIn(2, 12)
            if (n != vm.state.value.settings.contextKeepRecentRounds) {
                vm.updateSettings { it.copy(contextKeepRecentRounds = n) }
            }
        }
    }
    softSpin = SpinButton(Adjustment(75.0, 30.0, 95.0, 5.0, 5.0, 0.0), 5.0, 0).apply {
        setNumeric(true)
        setValign(Align.CENTER)
        setSizeRequest(96, -1)
        onValueChanged {
            val soft = getValueAsInt().coerceIn(30, 95)
            val cur = vm.state.value.settings
            if ((cur.contextSoftRatio * 100).toInt() != soft) {
                val hard = cur.contextHardRatio.coerceIn((soft + 5).coerceAtMost(99) / 100f, 0.99f)
                vm.updateSettings { it.copy(contextSoftRatio = soft / 100f, contextHardRatio = hard) }
            }
        }
    }
    hardSpin = SpinButton(Adjustment(90.0, 35.0, 99.0, 5.0, 5.0, 0.0), 5.0, 0).apply {
        setNumeric(true)
        setValign(Align.CENTER)
        setSizeRequest(96, -1)
        onValueChanged {
            val hard = getValueAsInt().coerceIn(35, 99)
            val cur = vm.state.value.settings
            if ((cur.contextHardRatio * 100).toInt() != hard) {
                val soft = cur.contextSoftRatio.coerceIn(0.30f, ((hard - 5).coerceAtLeast(30)) / 100f)
                vm.updateSettings { it.copy(contextHardRatio = hard / 100f, contextSoftRatio = soft) }
            }
        }
    }
    summaryRow = ActionRow().apply {
        setTitle("当前摘要模型")
        setActivatable(true)
        addSuffix(arrowSuffix())
        onActivated { chooseSummaryModel() }
    }
    budgetGroup = PreferencesGroup().apply {
        setTitle("预算策略")
        add(ActionRow().apply {
            setTitle("始终保留的最近轮数")
            setSubtitle("范围 2–12")
            addSuffix(keepSpin)
        })
        add(ActionRow().apply {
            setTitle("瘦身软阈值（%）")
            setSubtitle("超过后瘦身旧附件/图像/工具结果，范围 30–95")
            addSuffix(softSpin)
        })
        add(ActionRow().apply {
            setTitle("摘要硬阈值（%）")
            setSubtitle("超过后摘要或整轮裁剪，范围 35–99")
            addSuffix(hardSpin)
        })
    }
    val autoGroup = PreferencesGroup().apply {
        setTitle("自动压缩")
        add(autoSwitch)
    }
    val summaryGroup = PreferencesGroup().apply {
        setTitle("摘要模型")
        add(summaryRow)
        add(ActionRow().apply {
            setTitle("恢复跟随当前模型")
            setSubtitle("清除跨提供商指定的摘要模型")
            addSuffix(button("恢复") {
                vm.updateSettings { it.copy(contextSummaryModel = "", contextSummaryProviderId = "") }
                shell.toast("摘要模型已恢复为跟随当前模型")
            })
        })
    }
    prefs.add(autoGroup)
    prefs.add(budgetGroup)
    prefs.add(summaryGroup)

    fun sync(st: AppUiState) {
        val s = st.settings
        if (autoSwitch.getActive() != s.contextAutoCompact) autoSwitch.setActive(s.contextAutoCompact)
        val keep = s.contextKeepRecentRounds.coerceIn(2, 12)
        if (keepSpin.getValueAsInt() != keep) keepSpin.setValue(keep.toDouble())
        val soft = (s.contextSoftRatio * 100).toInt().coerceIn(30, 95)
        if (softSpin.getValueAsInt() != soft) softSpin.setValue(soft.toDouble())
        val hard = (s.contextHardRatio * 100).toInt().coerceIn(35, 99)
        if (hardSpin.getValueAsInt() != hard) hardSpin.setValue(hard.toDouble())

        val prov = st.providers.firstOrNull { it.id == s.currentProviderId }
        val model = prov?.models?.firstOrNull { it.id == s.currentModelId } ?: prov?.models?.firstOrNull()
        val budget = model?.let { runCatching { ContextEngine.budgetFor(it, s) }.getOrNull() }
        budgetGroup.setDescription(
            if (budget != null && model != null) buildString {
                append("当前模型：${prov?.name ?: "-"} · ${model.displayName}\n")
                append("上下文窗口：${fmtTokens(budget.contextWindow)} tokens\n")
                append("输出预留：${fmtTokens(budget.reservedOutput)} · 安全余量：${fmtTokens(budget.safetyMargin)}\n")
                append("可用输入预算：${fmtTokens(budget.inputBudget)} tokens\n")
                append("软阈值：${fmtTokens(budget.softLimit)}（${(s.contextSoftRatio * 100).toInt()}%） · 硬阈值：${fmtTokens(budget.hardLimit)}（${(s.contextHardRatio * 100).toInt()}%）")
            } else {
                "当前没有可用模型，无法计算上下文预算。"
            },
        )
        val target = resolveSummaryModel(st.providers, s)
        summaryRow.setSubtitle(
            target?.let { t ->
                if (t.explicit) "${t.provider.name} · ${t.model.displayName}" else "${t.model.displayName}（跟随当前模型）"
            } ?: "未配置",
        )
    }

    stateJob = vm.state.observe(scope) { st -> sync(st) }
    val toolbar = ToolbarView()
    toolbar.addTopBar(
        HeaderBar().apply {
            setTitleWidget(label("上下文与压缩", "title"))
        },
    )
    toolbar.setContent(prefs)
    return PageInstance(toolbar) { runCatching { stateJob?.cancel() } }
}

private var summaryDialog: Dialog? = null

// ---------------- 关于页 ----------------

fun createAboutPage(shell: AppShell): PageInstance {
    fun infoRow(title: String, subtitle: String): ActionRow = ActionRow().apply {
        setTitle(title)
        setSubtitle(subtitle)
        setSubtitleLines(3)
    }
    fun linkRow(title: String, subtitle: String, url: String): ActionRow = ActionRow().apply {
        setTitle(title)
        setSubtitle(subtitle)
        setActivatable(true)
        addSuffix(arrowSuffix())
        onActivated { openUrl(url) }
    }
    val appGroup = PreferencesGroup().apply {
        setTitle("版本信息")
        add(infoRow("AICT · AI Chat Terminal", "本地优先、可深度定制的 AI 对话终端 · Linux GTK4 版"))
        add(infoRow("应用版本", "6.0.0（Linux GTK4）"))
        add(infoRow("技术栈", "Kotlin / GTK 4 + libadwaita（Java-GI）· WebKitGTK + KaTeX / marked"))
        add(infoRow("媒体与渲染", "JavaCV / FFmpeg + javax.sound · Apache Batik · Rhino · OkHttp"))
    }
    val linksGroup = PreferencesGroup().apply {
        setTitle("项目与许可")
        add(linkRow("项目主页", "https://github.com/Zhengruize/AICT", "https://github.com/Zhengruize/AICT"))
        add(linkRow("更新记录", "CHANGELOG.md（AICT_Linux 分支）", "https://github.com/Zhengruize/AICT/blob/AICT_Linux/CHANGELOG.md"))
        add(infoRow("许可证", "Apache License 2.0；KaTeX 与 marked 遵循各自 MIT 许可"))
    }
    val privacyGroup = PreferencesGroup().apply {
        setTitle("隐私与安全")
        add(infoRow("本地存储", "会话、附件与配置全部保存在本机；无账号、无遥测、无云同步"))
        add(infoRow("API Key", "优先存入系统密钥环（secret-tool），不可用时使用主密码加密文件（PBKDF2 + AES-256-GCM）"))
        add(infoRow("插件", "仅在权限矩阵允许的范围内调用宿主能力；Linux 版仅支持 JS 插件"))
    }
    val prefs = PreferencesPage().apply {
        setHexpand(true)
        setVexpand(true)
        add(appGroup)
        add(linksGroup)
        add(privacyGroup)
    }
    val toolbar = ToolbarView()
    toolbar.addTopBar(
        HeaderBar().apply {
            setTitleWidget(label("关于", "title"))
        },
    )
    toolbar.setContent(prefs)
    return PageInstance(toolbar)
}
