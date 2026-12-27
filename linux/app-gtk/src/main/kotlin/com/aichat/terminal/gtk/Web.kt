package com.aichat.terminal.gtk

import org.gnome.gio.AsyncReadyCallback
import org.gnome.webkit.LoadEvent
import org.gnome.webkit.WebView

/** 封装 WebKitGTK WebView：加载本地页面、接收 JS 消息、向页面推送脚本。 */
class WebBridge(
    private val onMessage: (String) -> Unit,
) {
    val view: WebView = WebView()
    private var ready = false
    private var pendingScript: String? = null
    private var onReady: (() -> Unit)? = null
    private val msgConn = view.userContentManager.registerScriptMessageHandler("aict", null)
    private val handlerConn = view.userContentManager.onScriptMessageReceived("aict") { value ->
        runCatching { onMessage(value.toString()) }
    }
    private val loadConn = view.onLoadChanged { event ->
        if (event == LoadEvent.FINISHED) {
            ready = true
            val script = pendingScript
            pendingScript = null
            if (script != null) evaluate(script)
            onReady?.invoke()
        }
    }

    init {
        val settings = view.webViewSettings
        settings.setEnableJavascript(true)
        settings.setEnableHtml5LocalStorage(true)
        settings.setEnableDeveloperExtras(false)
        settings.setAllowFileAccessFromFileUrls(false)
        settings.setAllowUniversalAccessFromFileUrls(false)
    }

    fun load(url: String, onReady: (() -> Unit)? = null) {
        ready = false
        this.onReady = onReady
        pendingScript = null
        view.loadUri(url)
    }

    fun evaluate(script: String) {
        if (ready) {
            runCatching { view.evaluateJavascript(script, -1L, null, null, null, null) }
        } else {
            pendingScript = script
        }
    }

    fun pushAll(script: String) {
        if (ready) evaluate(script) else pendingScript = script
    }

    fun evalResult(script: String, onResult: (String?) -> Unit) {
        if (!ready) return
        runCatching {
            view.evaluateJavascript(script, -1L, null, null, null, AsyncReadyCallback { _, res, _ ->
                val value = runCatching { view.evaluateJavascriptFinish(res) }.getOrNull()
                onResult(value?.toString())
            })
        }.onFailure { onResult(null) }
    }
}
