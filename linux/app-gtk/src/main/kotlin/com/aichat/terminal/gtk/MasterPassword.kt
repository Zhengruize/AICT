package com.aichat.terminal.gtk

import com.aichat.terminal.platform.MasterPasswordProvider
import org.gnome.adw.Dialog
import org.gnome.gtk.Align
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * GTK4 主密码提供器：
 * 1. 优先使用环境变量 AICT_MASTER_PASSWORD；
 * 2. 否则在后台线程调用时弹出 GTK 密码框等待输入并缓存；
 * 3. 无窗口可用或超时返回 null（由 SecretStore 抛出明确错误）。
 */
class GtkMasterPasswordProvider(private val shellRef: () -> AppShell?) : MasterPasswordProvider {
    @Volatile
    private var cached: String? = null

    override fun get(): String? {
        cached?.let { return it }
        System.getenv("AICT_MASTER_PASSWORD")?.takeIf { it.isNotBlank() }?.let {
            cached = it
            return it
        }
        // 主线程不能阻塞等待自身弹窗
        if (Ui.isMainThread()) return null
        val deadline = System.currentTimeMillis() + 30_000
        var shell = shellRef()
        while (shell == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
            shell = shellRef()
        }
        if (shell == null) return null
        val latch = CountDownLatch(1)
        val holder = arrayOfNulls<String>(1)
        Ui.onMain {
            showMasterPasswordDialog(shell.window) { pw ->
                holder[0] = pw
                latch.countDown()
            }
        }
        latch.await(180, TimeUnit.SECONDS)
        val pw = holder[0]?.takeIf { it.isNotBlank() }
        if (pw != null) cached = pw
        return pw
    }

    fun clearCache() {
        cached = null
    }
}

fun showMasterPasswordDialog(parent: org.gnome.gtk.Window, onDone: (String?) -> Unit) {
    val content = vbox(10).apply { margins(start = 16, end = 16, top = 12, bottom = 16) }
    content.append(label("输入主密码", "heading").alignStart())
    content.append(
        label(
            "系统密钥环（secret-tool）不可用，需要输入主密码才能解密本地保存的 API Key。可设置环境变量 AICT_MASTER_PASSWORD 避免每次输入。",
            "dim-label",
            wrap = true,
        ),
    )
    val pwEntry = entry(placeholder = "主密码", password = true)
    content.append(pwEntry)
    var responded = false
    lateinit var dialog: Dialog
    fun finish(value: String?) {
        if (responded) return
        responded = true
        runCatching { dialog.close() }
        onDone(value)
    }
    content.append(
        hbox(8).apply {
            setHalign(Align.END)
            append(button("取消") { finish(null) })
            append(button("确定", "suggested-action") { finish(pwEntry.text.orEmpty()) })
        },
    )
    dialog = showDialog(parent, "主密码", content, 480, 260)
    dialog.onClosed {
        if (!responded) {
            responded = true
            onDone(null)
        }
    }
}
