package com.aichat.terminal

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aichat.terminal.ui.screens.AboutScreen
import com.aichat.terminal.ui.screens.ChatScreen
import com.aichat.terminal.ui.screens.ChatsScreen
import com.aichat.terminal.ui.screens.PluginDetailScreen
import com.aichat.terminal.ui.screens.PluginDialogHost
import com.aichat.terminal.ui.screens.PluginDocsScreen
import com.aichat.terminal.ui.screens.PluginInstallConfirmDialog
import com.aichat.terminal.ui.screens.PluginPanelScreen
import com.aichat.terminal.ui.screens.PluginPermissionsScreen
import com.aichat.terminal.ui.screens.PluginsScreen
import com.aichat.terminal.ui.screens.ProviderEditScreen
import com.aichat.terminal.ui.screens.ProvidersScreen
import com.aichat.terminal.ui.screens.SearchProviderEditScreen
import com.aichat.terminal.ui.screens.SearchProvidersScreen
import com.aichat.terminal.ui.screens.SettingsScreen
import com.aichat.terminal.ui.theme.AppTheme
import com.aichat.terminal.ui.theme.resolveDark
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: AppViewModel = viewModel()
            val state by vm.state.collectAsStateWithLifecycle()
            AppTheme(
                themeMode = state.settings.themeMode,
                dynamicColor = state.settings.dynamicColor,
                customColorEnabled = state.settings.customColorEnabled,
                customColor = state.settings.customColor,
            ) {
                val dark = resolveDark(state.settings.themeMode)
                val view = LocalView.current
                SideEffect {
                    val window = view.context.findActivity()?.window ?: return@SideEffect
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !dark
                    controller.isAppearanceLightNavigationBars = !dark
                }
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot(vm, state)
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun AppRoot(vm: AppViewModel, state: AppUiState) {
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        vm.events.collect { msg ->
            launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(msg)
            }
        }
    }
    if (!state.ready) {
        Box(
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        return
    }
    when (val route = state.route) {
        is Route.Tabs -> TabsScaffold(vm, state, route.tab, snackbarHostState)
        is Route.Chat -> ChatScreen(vm, state, snackbarHostState)
        is Route.ProviderEdit -> ProviderEditScreen(vm, state, route.providerId, snackbarHostState)
        is Route.SearchProviders -> SearchProvidersScreen(vm, state, snackbarHostState)
        is Route.SearchProviderEdit -> SearchProviderEditScreen(vm, state, route.searchId, snackbarHostState)
        is Route.About -> AboutScreen(vm, state, snackbarHostState)
        is Route.Plugins -> PluginsScreen(vm, state, snackbarHostState)
        is Route.PluginDetail -> PluginDetailScreen(vm, state, route.pluginId, snackbarHostState)
        is Route.PluginPanel -> PluginPanelScreen(vm, state, route.pluginId, route.panelId, snackbarHostState)
        is Route.PluginDocs -> PluginDocsScreen(vm, snackbarHostState)
        is Route.PluginPermissions -> PluginPermissionsScreen(vm, state, snackbarHostState)
    }
    // 安装确认弹窗挂载在根节点：插件通过宿主 API（plugins.install）请求安装时，无论在哪个页面都能弹出
    state.pendingPluginInstall?.let { pending ->
        PluginInstallConfirmDialog(pending, onCancel = { vm.cancelPluginInstall() }, onConfirm = { vm.confirmPluginInstall() })
    }
    // 插件 ui.dialog / ui.ask：根节点全局渲染，等待用户回答（阻塞插件调用直到响应或超时）
    state.pluginDialog?.let { req ->
        PluginDialogHost(req, onRespond = { answer -> vm.respondPluginDialog(req.id, answer) })
    }
}

@Composable
private fun TabsScaffold(
    vm: AppViewModel,
    state: AppUiState,
    tab: Tab,
    snackbarHostState: SnackbarHostState,
) {
    BackHandler(enabled = tab != Tab.CHATS) { vm.selectTab(Tab.CHATS) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == Tab.CHATS,
                    onClick = { vm.selectTab(Tab.CHATS) },
                    icon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null) },
                    label = { Text("对话") },
                )
                NavigationBarItem(
                    selected = tab == Tab.PROVIDERS,
                    onClick = { vm.selectTab(Tab.PROVIDERS) },
                    icon = { Icon(Icons.Default.Hub, contentDescription = null) },
                    label = { Text("提供商") },
                )
                NavigationBarItem(
                    selected = tab == Tab.SETTINGS,
                    onClick = { vm.selectTab(Tab.SETTINGS) },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("设置") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.CHATS -> ChatsScreen(vm, state)
                Tab.PROVIDERS -> ProvidersScreen(vm, state)
                Tab.SETTINGS -> SettingsScreen(vm, state)
            }
        }
    }
}
