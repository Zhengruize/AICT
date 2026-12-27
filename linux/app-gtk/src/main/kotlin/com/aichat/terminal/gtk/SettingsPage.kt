package com.aichat.terminal.gtk

import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.context.ContextEngine
import com.aichat.terminal.data.AppSettings
import com.aichat.terminal.data.ModelConfig
import com.aichat.terminal.data.ThemeMode
import com.aichat.terminal.data.resolveSummaryModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.gnome.adw.ColorScheme
import org.gnome.adw.Dialog
import org.gnome.adw.HeaderBar
import org.gnome.adw.StyleManager
import org.gnome.adw.ToolbarView
import org.gnome.gdk.Display
import org.gnome.gtk.Align
import org.gnome.gtk.CheckButton
import org.gnome.gtk.CssProvider
import org.gnome.gtk.StyleContext
import org.gnome.gtk.Switch
import org.gnome.gtk.Widget

private fun sectionCard(title: String, content: org.gnome.gtk.Box): Widget {
    val outer = vbox(6).apply {
        addCssClass("card")
        margins(start = 14, end = 14, top = 10, bottom = 10)
        append(label(title, "heading").alignStart())
        append(content)
    }
    return outer
}

private fun settingsRow(title: String, subtitle: String, trailing: Widget? = null, onClick: (() -> Unit)? = null): Widget {
    val text = vbox(1).apply {
        setHexpand(true)
        append(label(title).alignStart())
        if (subtitle.isNotBlank()) append(label(subtitle, "caption").dim().alignStart())
    }
    val row = hbox(8).apply {
        margins(start = 4, end = 4, top = 4, bottom = 4)
        append(text)
        if (trailing != null) append(trailing)
    }
    if (onClick != null) {
        val btn = org.gnome.gtk.Button().apply {
            addCssClass("flat")
            setChild(row)
            setHexpand(true)
            onClicked { Ui.onMain(onClick) }
        }
        return btn
    }
    return row
}

class SettingsPage(private val shell: AppShell) {
    private val vm: AppViewModel get() = shell.vm
    private val scope get() = shell.scope
    private var stateJob: Job? = null
    private var lastSig = ""
    private val body = vbox(10).apply {
        margins(start = 14, end = 14, top = 10, bottom = 24)
        setVexpand(true)
    }

    val widget: Widget = run {
        stateJob = vm.state.observe(scope) { st -> render(st) }
        page("设置", scrolled(body).apply { setVexpand(true) })
    }

    fun dispose() {
        runCatching { stateJob?.cancel() }
    }

    private fun render(st: AppUiState) {
        val s = st.settings
        val sig = "$s|${st.providers.size}|${st.sessions.size}"
        if (sig == lastSig) return
        lastSig = sig
        applyTheme(s)
        body.clearChildren()

        // 外观
        val themeRow = hbox(6).apply {
            listOf(
                ThemeMode.SYSTEM to "跟随系统",
                ThemeMode.LIGHT to "浅色",
                ThemeMode.DARK to "深色",
            ).forEach { (mode, title) ->
                val cb = CheckButton().apply {
                    setLabel(title)
                    setActive(s.themeMode == mode)
                    onToggled {
                        if (getActive()) {
                            vm.updateSettings { it.copy(themeMode = mode) }
                            applyTheme(vm.state.value.settings)
                        }
                    }
                }
                append(cb)
            }
        }
        val customSwitch = Switch().apply {
            setActive(s.customColorEnabled)
            onStateSet { value ->
                vm.updateSettings { it.copy(customColorEnabled = value) }
                applyTheme(vm.state.value.settings)
                true
            }
        }
        val hex = String.format("#%06X", s.customColor and 0xFFFFFF)
        val hexEntry = entry(hex, "#1E88E5")
        body.append(
            sectionCard("外观", vbox(8).apply {
                append(label("主题模式", "caption").dim().alignStart())
                append(themeRow)
                append(settingsRow("自定义主题色", "当前：$hex", trailing = customSwitch))
                append(
                    hbox(8).apply {
                        hexEntry.setHexpand(true)
                        append(hexEntry)
                        append(button("应用") {
                            val raw = hexEntry.text.orEmpty().trim().removePrefix("#")
                            if (!Regex("^[0-9a-fA-F]{6}$").matches(raw)) {
                                shell.toast("请输入 #RRGGBB 格式的颜色")
                                return@button
                            }
                            val color = 0xFF000000L or raw.toLong(16)
                            vm.updateSettings { it.copy(customColor = color, customColorEnabled = true) }
                            applyTheme(vm.state.value.settings)
                            shell.toast("主题色已应用")
                        })
                    },
                )
            }),
        )

        // 提示词与生成
        val globalPromptPreview = s.globalSystemPrompt.trim().ifBlank { "未设置" }.replace('\n', ' ').take(60)
        body.append(
            sectionCard("提示词与生成", vbox(8).apply {
                append(settingsRow("全局系统提示词", globalPromptPreview) {
                    inputDialog(
                        shell.window,
                        "全局系统提示词",
                        "对所有会话生效",
                        initial = vm.state.value.settings.globalSystemPrompt,
                        multiline = true,
                        confirmLabel = "保存",
                        onOk = { text ->
                            vm.savePrompts(null, "", text)
                            shell.toast("全局系统提示词已保存")
                        },
                    )
                })
                val aiTitleSwitch = Switch().apply {
                    setActive(s.aiGenerateTitle)
                    onStateSet { value ->
                        vm.updateSettings { it.copy(aiGenerateTitle = value) }
                        true
                    }
                }
                append(settingsRow("AI 生成会话标题", "首次提问后自动生成会话标题", trailing = aiTitleSwitch))
            }),
        )

        // 工具调用
        body.append(
            sectionCard("工具调用", vbox(8).apply {
                append(settingsRow("单次提问最大工具轮次", "当前：${s.maxToolRounds.coerceIn(1, 100)} 轮（1–100）") {
                    inputDialog(
                        shell.window,
                        "最大工具轮次",
                        "输入 1–100 之间的整数",
                        initial = s.maxToolRounds.coerceIn(1, 100).toString(),
                        onOk = { text ->
                            val n = text.trim().toIntOrNull()
                            if (n == null || n !in 1..100) shell.toast("请输入 1–100 之间的整数")
                            else {
                                vm.updateSettings { it.copy(maxToolRounds = n) }
                                shell.toast("最大工具调用轮次已设为 $n 轮")
                            }
                        },
                    )
                })
                append(settingsRow("draft 未回复重试次数", "当前：${s.draftReplyRetries.coerceIn(0, 10)} 次（0–10）") {
                    inputDialog(
                        shell.window,
                        "draft 重试次数",
                        "输入 0–10 之间的整数",
                        initial = s.draftReplyRetries.coerceIn(0, 10).toString(),
                        onOk = { text ->
                            val n = text.trim().toIntOrNull()
                            if (n == null || n !in 0..10) shell.toast("请输入 0–10 之间的整数")
                            else {
                                vm.updateSettings { it.copy(draftReplyRetries = n) }
                                shell.toast("draft 模式未回复重试次数已设为 $n 次")
                            }
                        },
                    )
                })
            }),
        )

        // 上下文与压缩
        val summaryTarget = resolveSummaryModel(st.providers, s)
        val summaryName = summaryTarget?.let { t ->
            if (t.explicit) "${t.provider.name} · ${t.model.displayName}" else "${t.model.displayName}（跟随当前模型）"
        } ?: "未配置"
        body.append(
            sectionCard("上下文与压缩", vbox(8).apply {
                append(
                    settingsRow(
                        "上下文策略",
                        "${if (s.contextAutoCompact) "自动压缩开" else "自动压缩关"} · 保留 ${s.contextKeepRecentRounds} 轮 · " +
                            "软 ${(s.contextSoftRatio * 100).toInt()}% / 硬 ${(s.contextHardRatio * 100).toInt()}% · 摘要：$summaryName",
                    ) { vm.openContextSettings() },
                )
            }),
        )

        // 数据与导入导出
        body.append(
            sectionCard("数据与导入导出", vbox(8).apply {
                append(settingsRow("导出全部会话（JSON）", "导出当前所有会话与附件") {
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
                })
                append(settingsRow("导入会话（JSON）", "支持导出文件或单个会话对象") {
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
                })
                append(settingsRow("清空全部会话", "删除所有会话与消息（不可恢复）") {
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
                })
            }),
        )

        // 扩展与关于
        body.append(
            sectionCard("扩展与关于", vbox(8).apply {
                append(settingsRow("插件管理", "安装、启用与配置插件") { vm.openPlugins() })
                append(settingsRow("插件权限与功能", "按插件逐项开关权限与功能") { vm.openPluginPermissions() })
                append(settingsRow("插件开发文档", "插件清单、JS/DEX API、钩子与面板") { vm.openPluginDocs() })
                append(settingsRow("关于 AICT", "版本、许可证与项目信息") { vm.openAbout() })
            }),
        )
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
        if (s.customColorEnabled) {
            val hex = String.format("#%06X", s.customColor and 0xFFFFFF)
            val provider = CssProvider()
            provider.loadFromString(
                "@define-color accent_bg_color $hex;\n@define-color accent_color $hex;\n@define-color accent_fg_color #ffffff;\n",
            )
            val display = Display.getDefault() ?: return@runCatching
            StyleContext.addProviderForDisplay(display, provider, 600)
        }
    }
}

// ---------------- 上下文与压缩设置页 ----------------

fun createContextSettingsPage(shell: AppShell): PageInstance {
    val vm = shell.vm
    var stateJob: Job? = null
    var lastSig = ""
    val body = vbox(10).apply {
        margins(start = 14, end = 14, top = 10, bottom = 24)
    }

    fun chooseSummaryModel() {
        val st = vm.state.value
        val content = vbox(8).apply { margins(start = 16, end = 16, top = 12, bottom = 16) }
        lateinit var dialog: Dialog
        val list = vbox(4)
        list.append(
            button("跟随当前模型（默认）") {
                vm.updateSettings { it.copy(contextSummaryModel = "", contextSummaryProviderId = "") }
                dialog.close()
            }.apply { setHalign(Align.FILL) },
        )
        st.providers.forEach { p ->
            p.models.forEach { m ->
                val selected = st.settings.contextSummaryProviderId == p.id && st.settings.contextSummaryModel == m.id
                list.append(
                    button((if (selected) "● " else "   ") + "${p.name} · ${m.displayName}") {
                        vm.updateSettings {
                            it.copy(contextSummaryModel = m.id, contextSummaryProviderId = p.id)
                        }
                        dialog.close()
                    }.apply { setHalign(Align.FILL) },
                )
            }
        }
        content.append(label("选择摘要模型", "heading"))
        content.append(scrolled(list).apply { setVexpand(true) })
        content.append(hbox(8).apply {
            setHalign(Align.END)
            append(button("关闭") { dialog.close() })
        })
        dialog = showDialog(shell.window, "摘要模型", content, 620, 560)
    }

    fun render(st: AppUiState) {
        val s = st.settings
        val sig = "$s|${st.providers.map { p -> p.id + p.models.size }}"
        if (sig == lastSig) return
        lastSig = sig
        body.clearChildren()

        val prov = st.providers.firstOrNull { it.id == s.currentProviderId }
        val model = prov?.models?.firstOrNull { it.id == s.currentModelId } ?: prov?.models?.firstOrNull()
        val budget = model?.let { runCatching { ContextEngine.budgetFor(it, s) }.getOrNull() }

        val autoSwitch = Switch().apply {
            setActive(s.contextAutoCompact)
            onStateSet { value ->
                vm.updateSettings { it.copy(contextAutoCompact = value) }
                true
            }
        }
        val keepSpin = org.gnome.gtk.SpinButton(
            org.gnome.gtk.Adjustment(s.contextKeepRecentRounds.toDouble(), 2.0, 12.0, 1.0, 1.0, 0.0),
            1.0,
            0,
        ).apply {
            setNumeric(true)
            onValueChanged {
                val n = getValueAsInt().coerceIn(2, 12)
                if (n != vm.state.value.settings.contextKeepRecentRounds) {
                    vm.updateSettings { it.copy(contextKeepRecentRounds = n) }
                }
            }
        }
        val softSpin = org.gnome.gtk.SpinButton(
            org.gnome.gtk.Adjustment((s.contextSoftRatio * 100).toDouble(), 30.0, 95.0, 5.0, 5.0, 0.0),
            5.0,
            0,
        ).apply {
            setNumeric(true)
            onValueChanged {
                val soft = getValueAsInt().coerceIn(30, 95)
                val cur = vm.state.value.settings
                val hard = cur.contextHardRatio.coerceIn((soft + 5).coerceAtMost(99) / 100f, 0.99f)
                vm.updateSettings { it.copy(contextSoftRatio = soft / 100f, contextHardRatio = hard) }
            }
        }
        val hardSpin = org.gnome.gtk.SpinButton(
            org.gnome.gtk.Adjustment((s.contextHardRatio * 100).toDouble(), 35.0, 99.0, 5.0, 5.0, 0.0),
            5.0,
            0,
        ).apply {
            setNumeric(true)
            onValueChanged {
                val hard = getValueAsInt().coerceIn(35, 99)
                val cur = vm.state.value.settings
                val soft = cur.contextSoftRatio.coerceIn(0.30f, ((hard - 5).coerceAtLeast(30)) / 100f)
                vm.updateSettings { it.copy(contextHardRatio = hard / 100f, contextSoftRatio = soft) }
            }
        }

        val target = resolveSummaryModel(st.providers, s)
        val summaryText = target?.let { t ->
            if (t.explicit) "${t.provider.name} · ${t.model.displayName}" else "${t.model.displayName}（跟随当前模型）"
        } ?: "未配置"

        val infoText = if (budget != null && model != null) buildString {
            appendLine("当前模型：${prov?.name ?: "-"} · ${model.displayName}")
            appendLine("上下文窗口：${fmtTokens(budget.contextWindow)} tokens")
            appendLine("输出预留：${fmtTokens(budget.reservedOutput)} · 安全余量：${fmtTokens(budget.safetyMargin)}")
            appendLine("可用输入预算：${fmtTokens(budget.inputBudget)} tokens")
            appendLine("软阈值：${fmtTokens(budget.softLimit)}（${(s.contextSoftRatio * 100).toInt()}%） · 硬阈值：${fmtTokens(budget.hardLimit)}（${(s.contextHardRatio * 100).toInt()}%）")
        } else {
            "当前没有可用模型，无法计算上下文预算。"
        }

        body.append(
            sectionCard("自动压缩", vbox(8).apply {
                append(settingsRow("超过硬阈值时自动摘要压缩", "压缩前会先对旧轮次做瘦身（旧图片/附件/工具结果）", trailing = autoSwitch))
            }),
        )
        body.append(
            sectionCard("预算策略", vbox(8).apply {
                append(label(infoText, wrap = true, selectable = true))
                append(settingsRow("始终保留的最近轮数", "范围 2–12", trailing = keepSpin))
                append(settingsRow("瘦身软阈值（%）", "超过后瘦身旧附件/图像/工具结果，范围 30–95", trailing = softSpin))
                append(settingsRow("摘要硬阈值（%）", "超过后摘要或整轮裁剪，范围 35–99", trailing = hardSpin))
            }),
        )
        body.append(
            sectionCard("摘要模型", vbox(8).apply {
                append(settingsRow("当前摘要模型", summaryText) { chooseSummaryModel() })
                append(hbox(8).apply {
                    append(button("恢复跟随当前模型") {
                        vm.updateSettings { it.copy(contextSummaryModel = "", contextSummaryProviderId = "") }
                        shell.toast("摘要模型已恢复为跟随当前模型")
                    })
                })
            }),
        )
    }

    stateJob = vm.state.observe(shell.scope) { st -> render(st) }
    val toolbar = ToolbarView()
    toolbar.addTopBar(
        HeaderBar().apply {
            packStart(iconButton("go-previous-symbolic", "返回") { vm.back() })
            setTitleWidget(label("上下文与压缩", "title-3"))
        },
    )
    toolbar.setContent(scrolled(body).apply { setVexpand(true) })
    return PageInstance(toolbar) { runCatching { stateJob?.cancel() } }
}

// ---------------- 关于页 ----------------

fun createAboutPage(shell: AppShell): PageInstance {
    val content = vbox(12).apply {
        margins(start = 18, end = 18, top = 16, bottom = 24)
        setHalign(Align.CENTER)
        setValign(Align.START)
        setSizeRequest(640, -1)
        append(label("AICT · AI Chat Terminal", "title-1").alignStart())
        append(label("本地优先、可深度定制的 AI 对话终端 · Linux GTK4 版", "dim-label", wrap = true).alignStart())
        append(
            sectionCard("版本信息", vbox(6).apply {
                append(label("应用版本：6.0.0（Linux GTK4）"))
                append(label("界面：GTK 4 / libadwaita（Java-GI 绑定）"))
                append(label("渲染：WebKitGTK + KaTeX / marked"))
                append(label("媒体：JavaCV / FFmpeg + javax.sound；SVG：Apache Batik"))
                append(label("脚本与协议：Rhino JS 引擎 + OkHttp"))
            }),
        )
        append(
            sectionCard("项目与许可", vbox(6).apply {
                append(label("开源地址：https://github.com/Zhengruize/AICT"))
                append(label("许可证：Apache License 2.0"))
                append(label("受 Apache License 2.0 许可；KaTeX 与 marked 分别遵循其各自 MIT 许可。"))
                append(
                    hbox(8).apply {
                        append(button("打开项目主页") { openUrl("https://github.com/Zhengruize/AICT") })
                        append(button("查看更新记录") { openUrl("https://github.com/Zhengruize/AICT/blob/main/CHANGELOG.md") })
                    },
                )
            }),
        )
        append(
            sectionCard("隐私与安全", vbox(6).apply {
                append(label("会话、附件与配置全部保存在本机；API Key 经系统密钥环（secret-tool）加密，降级时使用主密码加密文件（AES-256-GCM）。"))
                append(label("应用不包含账号体系、遥测或云端同步。插件仅在权限矩阵允许的范围内调用宿主能力。", wrap = true))
            }),
        )
    }
    val toolbar = ToolbarView()
    toolbar.addTopBar(
        HeaderBar().apply {
            packStart(iconButton("go-previous-symbolic", "返回") { shell.vm.back() })
            setTitleWidget(label("关于", "title-3"))
        },
    )
    toolbar.setContent(scrolled(content).apply { setVexpand(true) })
    return PageInstance(toolbar)
}
