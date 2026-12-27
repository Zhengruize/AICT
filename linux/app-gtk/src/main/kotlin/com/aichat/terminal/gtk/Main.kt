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
    val secrets = SecretStoreLinux(paths.configDir)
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
            val win = s.build()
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
                GLib.timeoutAddOnce(700, SourceOnceFunc { vm.newSession() })
                GLib.timeoutAddOnce(1800, SourceOnceFunc { vm.openPlugins() })
                GLib.timeoutAddOnce(2400, SourceOnceFunc { vm.back() })
                GLib.timeoutAddOnce(3000, SourceOnceFunc { vm.openAbout() })
                GLib.timeoutAddOnce(4200, SourceOnceFunc { app.quit() })
            }
        }
    }
    app.run(if (smoke) arrayOf("--smoke") else emptyArray())

    runCatching { shell?.close() }
    runCatching { web.close() }
    runCatching { vm.close() }
    runCatching { scope.cancel() }
}
