package com.aichat.terminal.gtk

import com.aichat.terminal.AppUiState
import com.aichat.terminal.AppViewModel
import com.aichat.terminal.Route
import com.aichat.terminal.Tab
import com.aichat.terminal.data.AppPaths
import com.aichat.terminal.tools.plugin.PendingPluginInstall
import com.aichat.terminal.tools.plugin.PluginDialogRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.gnome.adw.Application
import org.gnome.adw.ApplicationWindow
import org.gnome.adw.HeaderBar
import org.gnome.adw.NavigationPage
import org.gnome.adw.NavigationSplitView
import org.gnome.adw.NavigationView
import org.gnome.adw.Toast
import org.gnome.adw.ToastOverlay
import org.gnome.adw.ToolbarView
import org.gnome.gtk.Align
import org.gnome.gtk.Box
import org.gnome.gtk.Button
import org.gnome.gtk.Label
import org.gnome.gtk.ListBox
import org.gnome.gtk.ListBoxRow
import org.gnome.gtk.SelectionMode
import org.gnome.gtk.Stack
import org.gnome.gtk.Widget

class PageInstance(val widget: Widget, val dispose: () -> Unit = {})

private class ActivePage(
    val key: String,
    val page: NavigationPage,
    val instance: PageInstance,
)

/**
 * 主窗口外壳：
 * - AdwNavigationSplitView：左侧导航栏（对话 / 提供商 / 设置），右侧内容区
 * - 右侧 AdwNavigationView：根页面为当前 Tab 页，二级页面按 AppViewModel.Route 压栈
 */
class AppShell(
    val app: Application,
    val vm: AppViewModel,
    val scope: CoroutineScope,
    val paths: AppPaths,
    val web: LocalWebServer,
) : AutoCloseable {
    lateinit var window: ApplicationWindow
        private set

    private lateinit var toastOverlay: ToastOverlay
    private lateinit var navView: NavigationView
    private lateinit var rootPage: NavigationPage
    private lateinit var rootStack: Stack
    private val sidebarList = ListBox().apply {
        addCssClass("navigation-sidebar")
        setSelectionMode(SelectionMode.SINGLE)
        setActivateOnSingleClick(true)
        setVexpand(true)
    }
    private val sidebarRows = LinkedHashMap<Tab, ListBoxRow>()
    private var syncingTab = false

    private val routeStack = ArrayList<String>()
    private val activePages = ArrayList<ActivePage>()
    private var stateJob: Job? = null
    private var eventJob: Job? = null
    private var lastDialogRequestId: String? = null
    private var lastInstallHash: String? = null

    private val chatsPage by lazy { ChatsPage(this) }
    private val providersPage by lazy { ProvidersPage(this) }
    private val settingsPage by lazy { SettingsPage(this) }

    fun build(): ApplicationWindow {
        val win = ApplicationWindow(app)
        win.setTitle("AICT")
        win.setDefaultSize(1160, 780)
        win.setSizeRequest(900, 600)

        rootStack = Stack()
        rootStack.addNamed(chatsPage.widget, "chats")
        rootStack.addNamed(providersPage.widget, "providers")
        rootStack.addNamed(settingsPage.widget, "settings")

        navView = NavigationView()
        rootPage = NavigationPage(rootStack, "对话")
        rootPage.setTag("root")
        navView.add(rootPage)
        routeStack.add("root")
        // 处理 NavigationView 自带的返回按钮/手势：同步清理页面栈并回退 ViewModel 路由
        navView.onPopped { page ->
            val key = page?.getTag() ?: return@onPopped
            val idx = routeStack.indexOf(key)
            if (idx >= 0) {
                while (routeStack.size - 1 >= idx) {
                    val k = routeStack.removeAt(routeStack.lastIndex)
                    val active = activePages.lastOrNull { it.key == k }
                    if (active != null) {
                        activePages.remove(active)
                        runCatching { active.instance.dispose() }
                    }
                }
                runCatching { vm.back() }
            }
        }

        sidebarList.apply {
            margins(start = 6, end = 6, top = 6, bottom = 6)
            append(sidebarRow(Tab.CHATS, "chat-message-new-symbolic", "对话"))
            append(sidebarRow(Tab.PROVIDERS, "network-server-symbolic", "提供商"))
            append(sidebarRow(Tab.SETTINGS, "preferences-system-symbolic", "设置"))
            onRowActivated { row ->
                if (syncingTab) return@onRowActivated
                sidebarRows.entries.firstOrNull { it.value == row }?.key?.let { selectTab(it) }
            }
        }
        val sidebarContent = vbox(0).apply {
            setVexpand(true)
            append(sidebarList)
            append(
                label("AICT 6.0.0 · GTK4", "caption").dim()
                    .margins(start = 14, end = 14, top = 8, bottom = 12).alignStart(),
            )
        }
        val sidebarToolbar = ToolbarView().apply {
            addTopBar(
                HeaderBar().apply {
                    setTitleWidget(label("AICT", "title"))
                },
            )
            setContent(sidebarContent)
        }
        val sidebarPage = NavigationPage(sidebarToolbar, "导航")
        sidebarPage.setTag("sidebar")

        val split = NavigationSplitView().apply {
            setSidebar(sidebarPage)
            setContent(NavigationPage(navView, "AICT"))
            setMinSidebarWidth(200.0)
            setMaxSidebarWidth(240.0)
            setSidebarWidthFraction(0.2)
        }

        toastOverlay = ToastOverlay()
        toastOverlay.setChild(split)
        win.setContent(toastOverlay)

        // 监听状态流：驱动 Tab / 路由页面栈 / 全局对话框
        stateJob = scope.launch(Dispatchers.Default) {
            vm.state.collect { st -> Ui.onMain { onStateChanged(st) } }
        }
        // 提示消息（Toast）
        eventJob = scope.launch(Dispatchers.Default) {
            vm.events.collect { msg -> Ui.onMain { toast(msg) } }
        }
        window = win
        return win
    }

    private fun sidebarRow(tab: Tab, iconName: String, title: String): ListBoxRow {
        val row = ListBoxRow().apply {
            setActivatable(true)
            setSelectable(true)
            setChild(hbox(10).apply {
                margins(start = 10, end = 10, top = 8, bottom = 8)
                append(iconImage(iconName, 16))
                append(label(title).apply {
                    setHexpand(true)
                    setHalign(Align.START)
                })
            })
        }
        sidebarRows[tab] = row
        return row
    }

    private fun selectTab(tab: Tab) {
        if (syncingTab) return
        if (vm.state.value.route !is Route.Tabs) {
            // 侧栏切换会回到该 Tab 的主页面
            vm.selectTab(tab)
        } else {
            vm.selectTab(tab)
        }
    }

    private fun onStateChanged(st: AppUiState) {
        // Tab 与侧栏高亮
        val tab = when (val r = st.route) {
            is Route.Tabs -> r.tab
            else -> currentTabOfRoot()
        }
        syncingTab = true
        rootStack.setVisibleChildName(
            when (tab) {
                Tab.CHATS -> "chats"
                Tab.PROVIDERS -> "providers"
                Tab.SETTINGS -> "settings"
            },
        )
        rootPage.setTitle(
            when (tab) {
                Tab.CHATS -> "对话"
                Tab.PROVIDERS -> "提供商"
                Tab.SETTINGS -> "设置"
            },
        )
        sidebarRows[tab]?.let { row ->
            if (sidebarList.getSelectedRow() != row) sidebarList.selectRow(row)
        }
        syncingTab = false

        // 路由与页面栈
        val key = routeKey(st.route)
        if (key == null) {
            popToRoot()
        } else if (routeStack.lastOrNull() != key) {
            val idx = routeStack.indexOf(key)
            if (idx >= 0) {
                popUntil(idx)
            } else {
                pushRoute(st.route, key)
            }
        }

        // 全局对话框：插件弹窗 / 安装确认
        val dialog = st.pluginDialog
        if (dialog != null && dialog.id != lastDialogRequestId) {
            lastDialogRequestId = dialog.id
            showPluginDialog(this, dialog)
        } else if (dialog == null) {
            lastDialogRequestId = null
        }
        val pending = st.pendingPluginInstall
        if (pending != null) {
            val hash = pending.manifest.id + ":" + pending.zipBytes.size
            if (hash != lastInstallHash) {
                lastInstallHash = hash
                showPendingInstallDialog(this, pending)
            }
        } else {
            lastInstallHash = null
        }
    }

    private fun currentTabOfRoot(): Tab = when (rootStack.getVisibleChildName()) {
        "providers" -> Tab.PROVIDERS
        "settings" -> Tab.SETTINGS
        else -> Tab.CHATS
    }

    private fun routeKey(route: Route): String? = when (route) {
        is Route.Tabs -> null
        is Route.Chat -> "chat:${route.sessionId}"
        is Route.ProviderEdit -> "provider:${route.providerId}"
        is Route.SearchProviderEdit -> "search:${route.searchId}"
        Route.About -> "about"
        Route.ContextSettings -> "context-settings"
        Route.Plugins -> "plugins"
        is Route.PluginDetail -> "plugin:${route.pluginId}"
        is Route.PluginPanel -> "panel:${route.pluginId}:${route.panelId}"
        Route.PluginPermissions -> "plugin-permissions"
        Route.PluginDocs -> "plugin-docs"
    }

    private fun routeTitle(route: Route): String = when (route) {
        is Route.Chat -> "对话"
        is Route.ProviderEdit -> "编辑提供商"
        is Route.SearchProviderEdit -> "编辑搜索服务"
        Route.About -> "关于"
        Route.ContextSettings -> "上下文与压缩"
        Route.Plugins -> "插件管理"
        is Route.PluginDetail -> "插件详情"
        is Route.PluginPanel -> "插件面板"
        Route.PluginPermissions -> "插件权限与功能"
        Route.PluginDocs -> "插件开发文档"
        else -> "AICT"
    }

    private fun createRoutePage(route: Route): PageInstance = when (route) {
        is Route.Chat -> createChatPage(this, route.sessionId)
        is Route.ProviderEdit -> createProviderEditPage(this, route.providerId)
        is Route.SearchProviderEdit -> createSearchProviderEditPage(this, route.searchId)
        Route.About -> createAboutPage(this)
        Route.ContextSettings -> createContextSettingsPage(this)
        Route.Plugins -> createPluginsPage(this)
        is Route.PluginDetail -> createPluginDetailPage(this, route.pluginId)
        is Route.PluginPanel -> createPluginPanelPage(this, route.pluginId, route.panelId)
        Route.PluginPermissions -> createPluginPermissionsPage(this)
        Route.PluginDocs -> createPluginDocsPage(this)
        else -> PageInstance(vbox())
    }

    private fun pushRoute(route: Route, key: String) {
        val instance = runCatching { createRoutePage(route) }.getOrElse { e ->
            PageInstance(errorPage("页面创建失败", e.message ?: e.javaClass.simpleName))
        }
        val np = NavigationPage(instance.widget, routeTitle(route))
        np.setTag(key)
        navView.push(np)
        routeStack.add(key)
        activePages.add(ActivePage(key, np, instance))
    }

    private fun popToRoot() {
        while (routeStack.size > 1) {
            val top = activePages.removeLastOrNull()
            runCatching { top?.instance?.dispose?.invoke() }
            navView.pop()
            routeStack.removeAt(routeStack.lastIndex)
        }
    }

    private fun popUntil(index: Int) {
        while (routeStack.size - 1 > index) {
            val top = activePages.removeLastOrNull()
            runCatching { top?.instance?.dispose?.invoke() }
            navView.pop()
            routeStack.removeAt(routeStack.lastIndex)
        }
    }

    fun toast(message: String) {
        Ui.onMain {
            runCatching { toastOverlay.addToast(Toast(message)) }
        }
    }

    override fun close() {
        runCatching { stateJob?.cancel() }
        runCatching { eventJob?.cancel() }
        runCatching { activePages.forEach { it.instance.dispose() } }
        runCatching { chatsPage.dispose() }
        runCatching { providersPage.dispose() }
        runCatching { settingsPage.dispose() }
    }
}

internal fun errorPage(title: String, message: String): Widget = page(
    title,
    vbox(10).apply {
        margins(start = 16, end = 16, top = 16, bottom = 16)
        append(label(title, "title"))
        append(label(message, wrap = true, selectable = true))
    },
)
