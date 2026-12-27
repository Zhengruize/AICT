package com.aichat.terminal.gtk

import com.aichat.terminal.AppViewModel
import com.aichat.terminal.data.AppPaths
import com.aichat.terminal.data.Repository
import com.aichat.terminal.data.ThemeMode
import com.aichat.terminal.platform.MediaLinux
import com.aichat.terminal.platform.SecretStoreLinux
import com.aichat.terminal.platform.SvgRendererBatik
import com.aichat.terminal.tools.plugin.PluginManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.gnome.adw.Application
import org.gnome.adw.ColorScheme
import org.gnome.adw.StyleManager
import org.gnome.gio.ApplicationFlags
import org.gnome.glib.GLib
import org.gnome.glib.SourceOnceFunc

fun main(args: Array<String>) {
    val smoke = args.contains("--smoke")
    if (smoke) System.setProperty("AICT_SMOKE", "1")
    Ui.markMainThread()

    val paths = AppPaths.fromEnv()
    paths.dataDir.mkdirs()
    paths.configDir.mkdirs()

    val repo = Repository(paths.dataDir, paths.configDir)
    val pluginManager = PluginManager(paths.dataDir)
    var shellRef: AppShell? = null
    val secrets = SecretStoreLinux(
        configDir = paths.configDir,
        masterPassword = GtkMasterPasswordProvider { shellRef },
    )
    val media = MediaLinux()
    val svgRenderer = SvgRendererBatik()

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val vm = AppViewModel(
        scope = scope,
        repo = repo,
        secrets = secrets,
        pluginManager = pluginManager,
        media = media,
        svgRenderer = svgRenderer,
        appPaths = paths,
        isUiThread = { Ui.isMainThread() },
    )

    val web = LocalWebServer(vm)
    web.start()

    val app = Application("com.aichat.terminal.gtk", ApplicationFlags.DEFAULT_FLAGS)
    var shell: AppShell? = null
    app.onActivate {
        if (shell == null) {
            val s = AppShell(app, vm, scope, paths, web)
            shell = s
            shellRef = s
            val win = s.build()
            // 后台预加载 API Key（若需主密码会弹出 GTK 密码框），避免在主线程同步等待
            scope.launch(Dispatchers.IO) {
                val deadline = System.currentTimeMillis() + 15_000
                while (!vm.state.value.ready && System.currentTimeMillis() < deadline) delay(50)
                vm.state.value.providers.forEach { runCatching { vm.apiKey(it.id) } }
                vm.state.value.searchProviders.forEach { runCatching { vm.ownSearchKey(it.id) } }
            }
            runCatching {
                val scheme = when (vm.state.value.settings.themeMode) {
                    ThemeMode.LIGHT -> ColorScheme.FORCE_LIGHT
                    ThemeMode.DARK -> ColorScheme.FORCE_DARK
                    else -> ColorScheme.DEFAULT
                }
                StyleManager.getDefault().setColorScheme(scheme)
            }
            win.present()
            if (smoke) {
                val zip = smokePluginZip()
                GLib.timeoutAddOnce(600, SourceOnceFunc { vm.installPluginBytes(zip) })
                GLib.timeoutAddOnce(1300, SourceOnceFunc { vm.openPlugins() })
                GLib.timeoutAddOnce(1900, SourceOnceFunc { vm.openPluginDetail("com.aict.smoke") })
                GLib.timeoutAddOnce(2500, SourceOnceFunc { vm.openPluginPermissions() })
                GLib.timeoutAddOnce(3100, SourceOnceFunc { vm.openPluginDocs() })
                GLib.timeoutAddOnce(4000, SourceOnceFunc { vm.openPluginPanel("com.aict.smoke", "main") })
                GLib.timeoutAddOnce(5400, SourceOnceFunc { vm.newSession() })
                GLib.timeoutAddOnce(7000, SourceOnceFunc { vm.openAbout() })
                GLib.timeoutAddOnce(7800, SourceOnceFunc { app.quit() })
            }
        }
    }
    app.run(if (smoke) arrayOf("--smoke") else emptyArray())

    runCatching { shell?.close() }
    runCatching { web.close() }
    runCatching { vm.close() }
    runCatching { scope.cancel() }
}

/** 冒烟测试用示例插件（含配置、面板与面板处理器，用于验证 WebKit + AictPanel 同步桥）。 */
private fun smokePluginZip(): ByteArray {
    val manifest = """
        {"schemaVersion":1,"id":"com.aict.smoke","name":"冒烟面板","version":"1.0.0","runtime":"js","entry":"main.js",
         "permissions":["ui","storage"],
         "settings":[{"key":"foo","label":"Foo","type":"text","default":"bar"}],
         "panels":[{"id":"main","title":"冒烟面板","entry":"ui/index.html"}]}
    """.trimIndent()
    val main = """
        AICT.registerPanelHandler("main", function (action, data, ctx) {
          if (action === "echo") { return JSON.stringify({ got: (data && data.x) || 0, foo: ctx.config.foo }); }
          return { ok: true };
        });
    """.trimIndent()
    val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>smoke</title></head><body><h1>smoke panel</h1></body></html>"
    val bos = java.io.ByteArrayOutputStream()
    java.util.zip.ZipOutputStream(bos).use { zos ->
        for ((name, content) in listOf(
            "plugin.json" to manifest,
            "main.js" to main,
            "ui/index.html" to html,
        )) {
            zos.putNextEntry(java.util.zip.ZipEntry(name))
            zos.write(content.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
    }
    return bos.toByteArray()
}
