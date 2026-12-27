package com.aichat.terminal.gtk

import com.aichat.terminal.AppViewModel
import com.aichat.terminal.Tab
import com.aichat.terminal.data.Presets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.gnome.adw.Dialog
import org.gnome.gtk.Align
import org.gnome.gtk.Button
import org.gnome.gtk.CheckButton
import org.gnome.gtk.Label
import org.gnome.gtk.Switch
import com.aichat.terminal.tools.plugin.PendingPluginInstall
import com.aichat.terminal.tools.plugin.PluginDialogAnswer
import com.aichat.terminal.tools.plugin.PluginDialogRequest
import com.aichat.terminal.tools.plugin.PluginDialogSpec
import com.aichat.terminal.tools.plugin.PluginDialogType
import com.aichat.terminal.tools.plugin.pluginPermissionLabel
import java.io.File

fun showModelPicker(shell: AppShell) {
    val vm = shell.vm
    val st = vm.state.value
    val content = vbox(8).apply {
        margins(start = 16, end = 16, top = 12, bottom = 16)
    }
    lateinit var dialog: Dialog
    val list = vbox(4)
    var count = 0
    for (p in st.providers) {
        if (!p.enabled && p.models.isNotEmpty()) {
            // 禁用的提供商仍列出但置灰
        }
        for (m in p.models) {
            val current = p.id == st.settings.currentProviderId && m.id == st.settings.currentModelId
            val caps = buildList {
                if (m.vision) add("图片")
                if (m.pdf) add("PDF")
                if (m.audio) add("音频")
                if (m.video) add("视频")
                if (m.reasoning) add("推理")
                if (m.contextWindow != null) add("窗口 ${m.contextWindow}")
            }.joinToString(" · ")
            val btn = button(
                (if (current) "● " else "   ") + "${p.name} · ${m.displayName}" + if (caps.isNotEmpty()) "（$caps）" else "",
            ) {
                vm.selectModel(p.id, m.id)
                dialog.close()
                shell.toast("已切换模型：${p.name} · ${m.displayName}")
            }
            btn.setHalign(Align.FILL)
            btn.addCssClass("flat")
            list.append(btn)
            count++
        }
    }
    if (count == 0) {
        list.append(label("还没有可用模型，请先在「提供商」中添加提供商与模型。", "dim-label", wrap = true))
    }
    content.append(label("选择模型", "heading"))
    content.append(scrolled(list, vExpand = true).apply { setVexpand(true) })
    content.append(
        hbox(8).apply {
            setHalign(Align.END)
            append(button("管理提供商") {
                dialog.close()
                vm.selectTab(Tab.PROVIDERS)
            })
            append(button("关闭") { dialog.close() })
        },
    )
    dialog = showDialog(shell.window, "选择模型", content, 620, 540)
}

fun showTemplatesPicker(shell: AppShell) {
    val vm = shell.vm
    val content = vbox(8).apply { margins(start = 16, end = 16, top = 12, bottom = 16) }
    lateinit var dialog: Dialog
    val list = vbox(4)
    for (t in Presets.templates) {
        val row = hbox(8).apply {
            val info = vbox(1).apply {
                setHexpand(true)
                append(label(t.name, "heading").alignStart())
                append(label(t.description + " · ${t.protocol.fullName}", "caption").dim().alignStart())
            }
            append(info)
            append(button("添加") {
                val id = vm.addProviderFromTemplate(t)
                dialog.close()
                vm.openProviderEdit(id)
            })
        }
        list.append(row)
    }
    content.append(label("从模板添加提供商", "heading"))
    content.append(scrolled(list).apply { setVexpand(true) })
    content.append(hbox(8).apply {
        setHalign(Align.END)
        append(button("关闭") { dialog.close() })
    })
    dialog = showDialog(shell.window, "新增提供商", content, 620, 520)
}

fun showSessionPromptDialog(shell: AppShell, sessionId: String) {
    val vm = shell.vm
    shell.scope.launch(Dispatchers.IO) {
        val sessionPrompt = runCatching { vm.loadSessionPrompt(sessionId) }.getOrDefault("")
        val requireDraft = runCatching { vm.loadSessionRequireDraftMode(sessionId) }.getOrDefault(true)
        val globalPrompt = vm.state.value.settings.globalSystemPrompt
        Ui.onMain {
            val content = vbox(10).apply { margins(start = 16, end = 16, top = 12, bottom = 16) }
            content.append(label("会话系统提示词（仅本会话生效）", "heading").alignStart())
            val sessionArea = textArea(sessionPrompt, height = 130)
            content.append(textAreaScrolled(sessionArea, 130))
            content.append(label("全局系统提示词（所有会话生效）", "heading").alignStart())
            val globalArea = textArea(globalPrompt, height = 110)
            content.append(textAreaScrolled(globalArea, 110))
            val draftSwitch = Switch().apply { setActive(requireDraft) }
            content.append(
                hbox(8).apply {
                    append(label("要求模型走 draft → reply 草稿工作流", wrap = true).apply { setHexpand(true) })
                    append(draftSwitch)
                },
            )
            lateinit var dialog: Dialog
            content.append(
                hbox(8).apply {
                    setHalign(Align.END)
                    append(button("取消") { dialog.close() })
                    append(button("保存", "suggested-action") {
                        vm.savePrompts(sessionId, sessionArea.text(), globalArea.text(), draftSwitch.getActive())
                        dialog.close()
                        shell.toast("已保存提示词")
                    })
                },
            )
            dialog = showDialog(shell.window, "系统提示词", content, 640, 500)
        }
    }
}

fun showContextDialog(shell: AppShell) {
    val vm = shell.vm
    val report = vm.contextReport()
    val content = vbox(8).apply { margins(start = 16, end = 16, top = 12, bottom = 16) }
    lateinit var dialog: Dialog
    if (report == null) {
        content.append(label("当前没有打开的会话。", "dim-label"))
        content.append(hbox(8).apply {
            setHalign(Align.END)
            append(button("关闭") { dialog.close() })
        })
        dialog = showDialog(shell.window, "上下文与压缩", content, 560, 240)
        return
    }
    val s = report.stats
    val info = buildString {
        appendLine("上下文窗口：${fmtTokens(s.contextWindow)} tokens（输出预留 ${fmtTokens(s.reservedOutput)}，安全余量 ${fmtTokens(s.safetyMargin)}）")
        appendLine("输入预算：${fmtTokens(s.inputBudget)} · 软阈值 ${fmtTokens(s.softLimit)} · 硬阈值 ${fmtTokens(s.hardLimit)}")
        appendLine("当前估算：共 ${fmtTokens(s.totalTokens)} tokens（系统 ${fmtTokens(s.systemTokens)} · 工具 ${fmtTokens(s.toolsTokens)} · 摘要 ${fmtTokens(s.summaryTokens)} · 历史 ${fmtTokens(s.historyTokens)}）")
        appendLine("轮次：共 ${s.totalRounds} · 发送 ${s.sentRounds} · 已摘要消息 ${s.summarizedMessages} · 丢弃 ${s.droppedRounds} 轮/${s.droppedMessages} 条")
        if (s.slimmed) appendLine("本轮已瘦身：降级附件 ${s.degradedAttachments} · 移除图片 ${s.removedImages} · 截断工具结果 ${s.truncatedToolRuns}")
        if (s.summaryFailed) appendLine("上次摘要生成失败，已按策略降级。")
        if (!s.blocked.isNullOrBlank()) appendLine("⚠ 请求被拦截：${s.blocked}")
        appendLine("摘要模型：${report.summaryModelName} · 自动压缩：${if (report.autoCompact) "开" else "关"} · 保留最近 ${report.keepRounds} 轮")
        appendLine("上次真实输入：${fmtTokens(report.lastInputTokens)} tokens · 历史压缩次数：${report.compactedRounds}")
        if (report.canCompact) {
            appendLine("可压缩 ${report.compactableMessages} 条更早消息（保留最近 ${report.keepRounds} 轮原文）")
        } else {
            appendLine("暂无可压缩的历史轮次")
        }
    }
    content.append(label("分区用量", "heading").alignStart())
    content.append(label(info, wrap = true, selectable = true))
    content.append(label("上下文摘要（可编辑）", "heading").alignStart())
    val summaryArea = textArea(report.summary?.text.orEmpty(), height = 120)
    content.append(textAreaScrolled(summaryArea, 120))
    content.append(
        hbox(8).apply {
            setHalign(Align.END)
            append(button("保存摘要") {
                vm.updateContextSummary(summaryArea.text())
                dialog.close()
                shell.toast("摘要已保存")
            })
            append(button("清空摘要") {
                vm.updateContextSummary(null)
                dialog.close()
                shell.toast("摘要已清空")
            })
            append(
                button(
                    if (vm.state.value.contextCompacting) "压缩中…" else "立即压缩",
                    "suggested-action",
                ) {
                    if (!report.canCompact || vm.state.value.contextCompacting) return@button
                    dialog.close()
                    vm.compactContext()
                    shell.toast("已开始上下文压缩")
                }.apply { setSensitive(report.canCompact && !vm.state.value.contextCompacting) },
            )
            append(button("关闭") { dialog.close() })
        },
    )
    dialog = showDialog(shell.window, "上下文与压缩", content, 720, 620)
}

fun showPluginDialog(shell: AppShell, req: PluginDialogRequest) {
    val vm = shell.vm
    val spec = req.spec
    val content = vbox(10).apply { margins(start = 16, end = 16, top = 12, bottom = 16) }
    var responded = false
    lateinit var dialog: Dialog

    fun respond(answer: PluginDialogAnswer) {
        if (responded) return
        responded = true
        runCatching { dialog.close() }
        Ui.onMain { vm.respondPluginDialog(req.id, answer) }
    }

    fun cancel() = respond(PluginDialogAnswer(confirmed = false, cancelled = true))

    if (spec.message.isNotBlank()) {
        content.append(label(spec.message, wrap = true, selectable = true))
    }

    when (spec.type) {
        PluginDialogType.INFO -> {
            content.append(hbox(8).apply {
                setHalign(Align.END)
                append(button(spec.confirmText.ifBlank { "知道了" }, "suggested-action") {
                    respond(PluginDialogAnswer(confirmed = true))
                })
            })
        }
        PluginDialogType.CONFIRM -> {
            content.append(hbox(8).apply {
                setHalign(Align.END)
                append(button(spec.cancelText.ifBlank { "取消" }) { cancel() })
                append(button(spec.confirmText.ifBlank { "确定" }, if (spec.danger) "destructive-action" else "suggested-action") {
                    respond(PluginDialogAnswer(confirmed = true))
                })
            })
        }
        PluginDialogType.INPUT -> {
            val area: TextArea?
            val single = if (spec.multiline) {
                area = textArea(spec.defaultValue, height = 120)
                content.append(textAreaScrolled(area, 120))
                null
            } else {
                area = null
                entry(spec.defaultValue, spec.placeholder).also { content.append(it) }
            }
            content.append(hbox(8).apply {
                setHalign(Align.END)
                append(button(spec.cancelText.ifBlank { "取消" }) { cancel() })
                append(button(spec.confirmText.ifBlank { "提交" }, "suggested-action") {
                    val text = area?.text() ?: single?.text.orEmpty()
                    respond(PluginDialogAnswer(confirmed = true, input = text, customText = text))
                })
            })
        }
        PluginDialogType.SELECT -> {
            val list = vbox(4)
            for (opt in spec.options) {
                val text = if (opt.description.isNotBlank()) "${opt.label} — ${opt.description}" else opt.label
                list.append(button(text) {
                    respond(PluginDialogAnswer(confirmed = true, selected = listOf(opt.id), customText = opt.label))
                }.apply { setHalign(Align.FILL) })
            }
            content.append(scrolled(list).apply { setVexpand(true) })
            content.append(hbox(8).apply {
                setHalign(Align.END)
                append(button(spec.cancelText.ifBlank { "取消" }) { cancel() })
            })
        }
        PluginDialogType.MULTI_SELECT -> {
            val checks = ArrayList<Pair<String, CheckButton>>()
            val list = vbox(4)
            for (opt in spec.options) {
                val cb = CheckButton().apply { setLabel(if (opt.description.isNotBlank()) "${opt.label} — ${opt.description}" else opt.label) }
                checks.add(opt.id to cb)
                list.append(cb)
            }
            content.append(scrolled(list).apply { setVexpand(true) })
            content.append(hbox(8).apply {
                setHalign(Align.END)
                append(button(spec.cancelText.ifBlank { "取消" }) { cancel() })
                append(button(spec.confirmText.ifBlank { "确定" }, "suggested-action") {
                    val sel = checks.filter { (_, cb) -> cb.getActive() }.map { it.first }
                    respond(PluginDialogAnswer(confirmed = true, selected = sel))
                })
            })
        }
        PluginDialogType.ASK -> {
            val list = vbox(4)
            val checks = if (spec.options.isNotEmpty()) ArrayList<Pair<String, Button>>() else null
            if (spec.options.isNotEmpty()) {
                for (opt in spec.options) {
                    val btn = button(opt.label) {
                        respond(PluginDialogAnswer(confirmed = true, selected = listOf(opt.id), customText = opt.label))
                    }
                    btn.setHalign(Align.FILL)
                    list.append(btn)
                }
                content.append(scrolled(list).apply { setVexpand(true) })
            }
            val customEntry: org.gnome.gtk.Entry? = if (spec.allowCustom) {
                label(spec.customLabel, "caption").dim().alignStart().also { content.append(it) }
                entry(placeholder = spec.placeholder).also { content.append(it) }
            } else {
                null
            }
            content.append(hbox(8).apply {
                setHalign(Align.END)
                append(button(spec.cancelText.ifBlank { "取消" }) { cancel() })
                if (customEntry != null) {
                    append(button(spec.confirmText.ifBlank { "提交回答" }, "suggested-action") {
                        val text = customEntry.text.orEmpty().trim()
                        respond(
                            PluginDialogAnswer(
                                confirmed = text.isNotEmpty(),
                                customText = text,
                                input = text,
                            ),
                        )
                    })
                }
            })
        }
    }

    dialog = showDialog(shell.window, spec.title.ifBlank { "插件请求" }, content, 560, 420)
    dialog.onClosed {
        if (!responded) {
            responded = true
            runCatching { vm.respondPluginDialog(req.id, PluginDialogAnswer(confirmed = false, cancelled = true)) }
        }
    }
}

fun showPendingInstallDialog(shell: AppShell, pending: PendingPluginInstall) {
    val vm = shell.vm
    val m = pending.manifest
    val content = vbox(10).apply { margins(start = 16, end = 16, top = 12, bottom = 16) }
    content.append(label("安装插件：${m.name} v${m.version}", "heading", wrap = true).alignStart())
    content.append(label("id：${m.id}\n作者：${m.author.ifBlank { "-" }}\n运行时：${m.runtime}\n入口：${m.entry}", wrap = true, selectable = true))
    if (m.description.isNotBlank()) content.append(label(m.description, wrap = true))
    content.append(label("SHA-256 指纹", "heading").alignStart())
    content.append(label(pending.sha256, "monospace", wrap = true, selectable = true))
    content.append(label("声明权限", "heading").alignStart())
    val perms = if (m.permissions.isEmpty()) "（未声明额外权限）" else m.permissions.joinToString("\n") { "• ${pluginPermissionLabel(it)}" }
    content.append(label(perms, wrap = true, selectable = true))
    if (m.permissions.any { it.trim().lowercase() in setOf("java", "dex", "*") }) {
        content.append(label("⚠ 该插件声明了高风险权限（Java / DEX / 全部权限），请仅安装可信来源。", wrap = true).apply { addCssClass("error") })
    }
    lateinit var dialog: Dialog
    content.append(hbox(8).apply {
        setHalign(Align.END)
        append(button("取消") {
            dialog.close()
            vm.cancelPluginInstall()
        })
        append(button("确认安装", "suggested-action") {
            dialog.close()
            vm.confirmPluginInstall()
        })
    })
    dialog = showDialog(shell.window, "确认安装插件", content, 640, 560)
    dialog.onClosed {
        if (vm.state.value.pendingPluginInstall === pending) {
            // 用户直接关闭对话框：视为取消
            runCatching { vm.cancelPluginInstall() }
        }
    }
}
