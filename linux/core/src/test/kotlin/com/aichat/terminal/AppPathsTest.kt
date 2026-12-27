package com.aichat.terminal

import com.aichat.terminal.data.AppPaths
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class AppPathsTest {
    @Test
    fun defaultXdgDirectories() {
        val p = AppPaths.fromEnv(emptyMap(), "/home/u")
        assertEquals(File("/home/u/.local/share/aict"), p.dataDir)
        assertEquals(File("/home/u/.config/aict"), p.configDir)
        assertEquals(File(p.dataDir, "sessions"), p.sessionsDir)
        assertEquals(File(p.dataDir, "attachments"), p.attachmentsDir)
        assertEquals(File(p.dataDir, "plugins"), p.pluginsDir)
        assertEquals(File(p.dataDir, "plugin-files"), p.pluginFilesDir)
        assertEquals(File(p.dataDir, "plugin-storage"), p.pluginStorageDir)
        assertEquals(File(p.configDir, "config.json"), p.configFile)
        assertEquals(File(p.configDir, "secrets.enc"), p.secretsFile)
    }

    @Test
    fun xdgEnvironmentOverrides() {
        val p = AppPaths.fromEnv(
            env = mapOf("XDG_DATA_HOME" to "/data/home", "XDG_CONFIG_HOME" to "/cfg"),
            home = "/home/u",
        )
        assertEquals(File("/data/home/aict"), p.dataDir)
        assertEquals(File("/cfg/aict"), p.configDir)
    }
}
