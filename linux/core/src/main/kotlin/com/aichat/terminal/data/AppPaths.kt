package com.aichat.terminal.data

import java.io.File

/**
 * Linux 端 XDG 目录约定：
 * - 数据：$XDG_DATA_HOME/aict（默认 ~/.local/share/aict）
 *   sessions/、attachments/、plugins/、plugin-files/、plugin-storage/
 * - 配置：$XDG_CONFIG_HOME/aict（默认 ~/.config/aict）
 *   config.json、secrets.enc
 */
data class AppPaths(val dataDir: File, val configDir: File) {
    val sessionsDir: File get() = File(dataDir, "sessions")
    val attachmentsDir: File get() = File(dataDir, "attachments")
    val pluginsDir: File get() = File(dataDir, "plugins")
    val pluginFilesDir: File get() = File(dataDir, "plugin-files")
    val pluginStorageDir: File get() = File(dataDir, "plugin-storage")
    val configFile: File get() = File(configDir, "config.json")
    val secretsFile: File get() = File(configDir, "secrets.enc")

    companion object {
        fun fromEnv(
            env: Map<String, String> = System.getenv(),
            home: String = System.getProperty("user.home"),
        ): AppPaths {
            val dataHome = env["XDG_DATA_HOME"]?.takeIf { it.isNotBlank() } ?: File(home, ".local/share").path
            val configHome = env["XDG_CONFIG_HOME"]?.takeIf { it.isNotBlank() } ?: File(home, ".config").path
            return AppPaths(
                dataDir = File(dataHome, "aict"),
                configDir = File(configHome, "aict"),
            )
        }
    }
}
