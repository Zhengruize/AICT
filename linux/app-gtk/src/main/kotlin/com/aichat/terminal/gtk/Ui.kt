package com.aichat.terminal.gtk

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.gnome.adw.AlertDialog
import org.gnome.adw.Dialog
import org.gnome.adw.HeaderBar
import org.gnome.adw.ResponseAppearance
import org.gnome.adw.Toast
import org.gnome.adw.ToastOverlay
import org.gnome.adw.ToolbarView
import org.gnome.gio.AsyncReadyCallback
import org.gnome.glib.GLib
import org.gnome.glib.SourceOnceFunc
import org.gnome.gtk.Align
import org.gnome.gtk.Box
import org.gnome.gtk.Button
import org.gnome.gtk.Entry
import org.gnome.gtk.FileDialog
import org.gnome.gtk.Label
import org.gnome.gtk.Orientation
import org.gnome.gtk.ScrolledWindow
import org.gnome.gtk.TextBuffer
import org.gnome.gtk.TextIter
import org.gnome.gtk.TextView
import org.gnome.gtk.Widget
import org.gnome.gtk.Window
import org.gnome.gtk.WrapMode
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** GTK 主线程判定与跨线程调度工具。 */
object Ui {
    @Volatile
    private var mainThread: Thread = Thread.currentThread()

    fun markMainThread() {
        mainThread = Thread.currentThread()
    }

    fun isMainThread(): Boolean = Thread.currentThread() == mainThread

    fun onMain(block: () -> Unit) {
        if (isMainThread()) {
            block()
        } else {
            GLib.idleAddOnce(SourceOnceFunc { block() })
        }
    }

}

fun <T> StateFlow<T>.observe(scope: CoroutineScope, onUi: (T) -> Unit): Job =
    scope.launch(Dispatchers.Default) {
        collect { value -> Ui.onMain { onUi(value) } }
    }

fun Box.clearChildren() {
    var child = getFirstChild()
    while (child != null) {
        val next = child.getNextSibling()
        remove(child)
        child = next
    }
}

fun vbox(spacing: Int = 6, css: String? = null): Box = Box(Orientation.VERTICAL, spacing).apply {
    if (css != null) addCssClass(css)
}

fun hbox(spacing: Int = 6, css: String? = null): Box = Box(Orientation.HORIZONTAL, spacing).apply {
    if (css != null) addCssClass(css)
}

fun label(text: String = "", css: String? = null, wrap: Boolean = false, selectable: Boolean = false): Label =
    Label(text).apply {
        if (css != null) addCssClass(css)
        if (wrap) {
            setWrap(true)
            setWrapMode(org.gnome.pango.WrapMode.WORD_CHAR)
        }
        if (selectable) setSelectable(true)
    }

fun button(text: String, css: String? = null, onClick: () -> Unit): Button = Button().apply {
    setLabel(text)
    if (css != null) addCssClass(css)
    onClicked { Ui.onMain(onClick) }
}

fun iconButton(iconName: String, tooltip: String, onClick: () -> Unit): Button = Button().apply {
    setIconName(iconName)
    setTooltipText(tooltip)
    addCssClass("flat")
    onClicked { Ui.onMain(onClick) }
}

fun entry(
    value: String = "",
    placeholder: String = "",
    password: Boolean = false,
    onChanged: ((String) -> Unit)? = null,
): Entry = Entry().apply {
    setText(value)
    if (placeholder.isNotEmpty()) setPlaceholderText(placeholder)
    if (password) setVisibility(false)
    if (onChanged != null) onChanged { onChanged(text.orEmpty()) }
}

class TextArea(val view: TextView) {
    fun text(): String = readBuffer(view.buffer)

    fun setText(value: String) {
        view.buffer.setText(value, -1)
    }
}

fun readBuffer(buffer: TextBuffer): String {
    val start = TextIter()
    val end = TextIter()
    buffer.getStartIter(start)
    buffer.getEndIter(end)
    return buffer.getText(start, end, false)
}

fun textArea(
    value: String = "",
    height: Int = 120,
    monospace: Boolean = false,
    wrap: Boolean = true,
): TextArea {
    val view = TextView().apply {
        setWrapMode(if (wrap) WrapMode.WORD_CHAR else WrapMode.NONE)
        if (monospace) setMonospace(true)
        setTopMargin(6)
        setBottomMargin(6)
        setLeftMargin(8)
        setRightMargin(8)
        setAcceptsTab(true)
    }
    view.buffer.setText(value, -1)
    return TextArea(view)
}

fun textAreaScrolled(area: TextArea, height: Int = 120): ScrolledWindow = ScrolledWindow().apply {
    setChild(area.view)
    setSizeRequest(-1, height)
    setHexpand(true)
    setVexpand(false)
    addCssClass("card")
}

fun scrolled(child: Widget, hExpand: Boolean = true, vExpand: Boolean = true): ScrolledWindow =
    ScrolledWindow().apply {
        setChild(child)
        setHexpand(hExpand)
        setVexpand(vExpand)
    }

fun Widget.margins(start: Int = 0, end: Int = 0, top: Int = 0, bottom: Int = 0): Widget = apply {
    setMarginStart(start)
    setMarginEnd(end)
    setMarginTop(top)
    setMarginBottom(bottom)
}

fun Widget.expand(horizontal: Boolean = true, vertical: Boolean = true): Widget = apply {
    setHexpand(horizontal)
    setVexpand(vertical)
}

fun Widget.alignStart(): Widget = apply {
    setHalign(Align.START)
    setValign(Align.START)
}

/** 将页面内容限制在可阅读宽度内并居中（libadwaita Clamp）。 */
fun clampContent(child: Widget, maxWidth: Int = 760): org.gnome.adw.Clamp =
    org.gnome.adw.Clamp().apply {
        setMaximumSize(maxWidth)
        setTighteningThreshold((maxWidth - 80).coerceAtLeast(280))
        setHexpand(true)
        setHalign(Align.FILL)
        setChild(child)
    }

fun iconImage(iconName: String, size: Int = 16): org.gnome.gtk.Image =
    org.gnome.gtk.Image().apply {
        setFromIconName(iconName)
        setPixelSize(size)
    }

fun Label.dim(): Label = apply { addCssClass("dim-label") }

fun Button.suggested(): Button = apply { addCssClass("suggested-action") }

fun Button.destructive(): Button = apply { addCssClass("destructive-action") }

fun Button.flat(): Button = apply { addCssClass("flat") }

fun page(title: String, content: Widget, headerEnd: List<Widget> = emptyList(), onBack: (() -> Unit)? = null): ToolbarView {
    val header = HeaderBar().apply {
        setTitleWidget(label(title, "title"))
        if (onBack != null) {
            packStart(iconButton("go-previous-symbolic", "返回", onBack))
        }
        headerEnd.forEach { packEnd(it) }
    }
    return ToolbarView().apply {
        addTopBar(header)
        setContent(content)
    }
}

/** 显示 Adw.Dialog 模态对话框。 */
fun showDialog(
    parent: Widget,
    title: String,
    content: Widget,
    width: Int = 560,
    height: Int = 520,
): Dialog {
    val dialog = Dialog()
    dialog.setTitle(title)
    dialog.setContentWidth(width)
    dialog.setContentHeight(height)
    val header = HeaderBar()
    header.setTitleWidget(label(title, "title"))
    header.packEnd(iconButton("window-close-symbolic", "关闭") { dialog.close() })
    val toolbar = ToolbarView()
    toolbar.addTopBar(header)
    toolbar.setContent(content)
    dialog.setChild(toolbar)
    dialog.present(parent)
    return dialog
}

fun confirmDialog(
    parent: Widget,
    heading: String,
    body: String,
    confirmLabel: String = "确定",
    destructive: Boolean = false,
    onConfirm: () -> Unit,
) {
    val d = AlertDialog(heading, body)
    d.addResponse("cancel", "取消")
    d.addResponse("ok", confirmLabel)
    d.setCloseResponse("cancel")
    d.setDefaultResponse("ok")
    if (destructive) d.setResponseAppearance("ok", ResponseAppearance.DESTRUCTIVE)
    d.onResponse("ok") { Ui.onMain(onConfirm) }
    d.present(parent)
}

fun infoDialog(parent: Widget, heading: String, body: String) {
    val d = AlertDialog(heading, body)
    d.addResponse("ok", "好的")
    d.setCloseResponse("ok")
    d.setDefaultResponse("ok")
    d.present(parent)
}

fun inputDialog(
    parent: Widget,
    title: String,
    heading: String,
    initial: String = "",
    multiline: Boolean = false,
    placeholder: String = "",
    confirmLabel: String = "确定",
    onOk: (String) -> Unit,
) {
    val content = vbox(10).apply {
        margins(start = 16, end = 16, top = 12, bottom = 16)
    }
    content.append(label(heading, "heading", wrap = true))
    val area: TextArea?
    val single: Entry?
    if (multiline) {
        area = textArea(initial, height = 160)
        content.append(textAreaScrolled(area, 160))
        single = null
    } else {
        single = entry(initial, placeholder)
        content.append(single)
        area = null
    }
    lateinit var dialog: Dialog
    val buttons = hbox(8).apply {
        setHalign(Align.END)
        append(button("取消") { dialog.close() })
        append(
            button(confirmLabel, "suggested-action") {
                val text = area?.text() ?: single?.text.orEmpty()
                dialog.close()
                Ui.onMain { onOk(text) }
            },
        )
    }
    content.append(buttons)
    dialog = showDialog(parent, title, content, 520, if (multiline) 360 else 220)
}

fun chooseFile(parent: Window, title: String, onSelected: (File?) -> Unit) {
    val dialog = FileDialog()
    dialog.setTitle(title)
    dialog.open(parent, null, AsyncReadyCallback { _, res, _ ->
        val file = runCatching { dialog.openFinish(res) }.getOrNull()
        val path = file?.path
        Ui.onMain { onSelected(if (path.isNullOrBlank()) null else File(path)) }
    })
}

fun chooseSaveFile(parent: Window, title: String, initialName: String, onSelected: (File?) -> Unit) {
    val dialog = FileDialog()
    dialog.setTitle(title)
    dialog.setInitialName(initialName)
    dialog.save(parent, null, AsyncReadyCallback { _, res, _ ->
        val file = runCatching { dialog.saveFinish(res) }.getOrNull()
        val path = file?.path
        Ui.onMain { onSelected(if (path.isNullOrBlank()) null else File(path)) }
    })
}

fun copyToClipboard(widget: Widget, text: String) {
    runCatching { widget.clipboard.setText(text) }
}

fun openUrl(url: String) {
    Thread {
        runCatching { ProcessBuilder("xdg-open", url).start() }
    }.apply { isDaemon = true }.start()
}

fun formatTime(ms: Long): String = runCatching {
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}.getOrDefault("")

fun fmtTokens(n: Int): String = String.format(Locale.US, "%,d", n)

fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
