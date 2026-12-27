package com.aichat.terminal

import com.aichat.terminal.tools.plugin.PluginManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Linux 版插件管理的专项行为：拒绝 DEX、独立 storage JSON 持久化、installFromPath。 */
class PluginLinuxBehaviorTest {
    private lateinit var dataDir: File
    private lateinit var manager: PluginManager

    @Before
    fun setUp() {
        dataDir = Files.createTempDirectory("aict-plugin-linux-test").toFile()
        manager = PluginManager(dataDir)
        manager.loadAll()
    }

    @After
    fun tearDown() {
        manager.closeAll()
        dataDir.deleteRecursively()
    }

    private fun zipOf(files: Map<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((name, content) in files) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun pluginZip(
        id: String,
        runtime: String = "js",
        entry: String = "main.js",
        main: String = "AICT.registerTool({id:'noop',title:'noop',run:function(){return 'ok';}});",
    ): ByteArray = zipOf(
        mapOf(
            "plugin.json" to """
                {"schemaVersion":1,"id":"$id","name":"$id","version":"1.0.0","runtime":"$runtime","entry":"$entry","permissions":["tools","storage"]}
            """.trimIndent(),
            entry to main,
        ),
    )

    @Test
    fun dexPluginsAreRejectedWithClearError() {
        val dexZip = zipOf(
            mapOf(
                "plugin.json" to """
                    {"schemaVersion":1,"id":"com.aict.dex","name":"dex","version":"1.0.0","runtime":"dex","entry":"com.example.Plugin","permissions":["tools","dex"]}
                """.trimIndent(),
                "classes.dex" to "not-a-real-dex",
            ),
        )
        val res = manager.installFromBytes(dexZip)
        assertTrue(res.isFailure)
        val msg = res.exceptionOrNull()?.message.orEmpty()
        assertTrue("应明确提示不支持 DEX：$msg", msg.contains("DEX") && msg.contains("仅支持 JS"))
        assertTrue(File(dataDir, "plugins/com.aict.dex").exists().not())
    }

    @Test
    fun storageUsesIndependentJsonDirectoryAndPersists() {
        val id = "com.aict.storage"
        val main = """
            AICT.registerTool({
              id: "set", title: "set",
              parameters: { type: "object", properties: { v: { type: "string" } } },
              run: function (args, ctx) { ctx.storage.set("k", String(args.v || "")); return ctx.storage.get("k"); }
            });
        """.trimIndent()
        val info = manager.installFromBytes(pluginZip(id, main = main)).getOrThrow()
        assertEquals("hello", manager.executeTool("plugin_com_aict_storage_set", """{"v":"hello"}""").getOrThrow())

        val storageFile = File(dataDir, "plugin-storage/$id.json")
        assertTrue("应写入独立 storage 目录：${storageFile.path}", storageFile.isFile)
        assertTrue(storageFile.readText().contains("\"k\""))
        assertTrue(storageFile.readText().contains("hello"))

        // 重新加载后仍可读回
        manager.closeAll()
        val reloaded = PluginManager(dataDir)
        reloaded.loadAll()
        try {
            val out = reloaded.executeTool("plugin_com_aict_storage_set", """{"v":"hello"}""").getOrThrow()
            assertEquals("hello", out)
        } finally {
            reloaded.closeAll()
        }
    }

    @Test
    fun installFromPathReadsZip() {
        val zipFile = File(dataDir, "sample.zip")
        zipFile.writeBytes(pluginZip("com.aict.pathzip"))
        val name = manager.installFromPath(zipFile.toPath()).getOrThrow()
        assertEquals("com.aict.pathzip", name)
        manager.loadAll()
        assertTrue(manager.pluginInfo("com.aict.pathzip") != null)
    }
}
