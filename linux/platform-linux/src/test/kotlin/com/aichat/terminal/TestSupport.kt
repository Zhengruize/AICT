package com.aichat.terminal

import com.aichat.terminal.data.AppPaths
import com.aichat.terminal.data.Repository
import com.aichat.terminal.data.SecretStore
import com.aichat.terminal.platform.MediaLinux
import com.aichat.terminal.platform.SvgRendererBatik
import com.aichat.terminal.tools.plugin.PluginManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.nio.file.Files

class InMemorySecretStore : SecretStore {
    private val map = LinkedHashMap<String, String>()

    @Synchronized
    override fun put(providerId: String, value: String) {
        if (value.isBlank()) map.remove(providerId) else map[providerId] = value
    }

    @Synchronized
    override fun get(providerId: String): String = map[providerId].orEmpty()

    @Synchronized
    override fun remove(providerId: String) {
        map.remove(providerId)
    }
}

class TestApp(
    val rootDir: File,
    val paths: AppPaths,
    val repo: Repository,
    val secrets: SecretStore,
    val pluginManager: PluginManager,
    val scope: CoroutineScope,
    val vm: AppViewModel,
) : AutoCloseable {
    override fun close() {
        runCatching { vm.close() }
        runCatching { scope.cancel() }
        runCatching { rootDir.deleteRecursively() }
    }
}

fun createTestApp(): TestApp {
    val root = Files.createTempDirectory("aict-app-test").toFile()
    val paths = AppPaths(File(root, "data"), File(root, "config"))
    paths.dataDir.mkdirs()
    paths.configDir.mkdirs()
    val repo = Repository(paths.dataDir, paths.configDir)
    val secrets = InMemorySecretStore()
    val pluginManager = PluginManager(paths.dataDir)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val vm = AppViewModel(
        scope = scope,
        repo = repo,
        secrets = secrets,
        pluginManager = pluginManager,
        media = MediaLinux(),
        svgRenderer = SvgRendererBatik(),
        appPaths = paths,
    )
    return TestApp(root, paths, repo, secrets, pluginManager, scope, vm)
}
