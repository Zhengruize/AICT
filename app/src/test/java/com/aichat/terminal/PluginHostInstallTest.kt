package com.aichat.terminal

import android.content.Context
import com.aichat.terminal.tools.plugin.PluginAppHost
import com.aichat.terminal.tools.plugin.PluginManager
import com.aichat.terminal.tools.plugin.permissionGranted
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 宿主侧新增能力：`plugins` 权限、`plugins.install` 路径限制与调用转发（不依赖任何内置插件）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PluginHostInstallTest {
    private lateinit var context: Context
    private lateinit var manager: PluginManager
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private class RecordingHost(private val m: PluginManager) : PluginAppHost {
        val calls = ArrayList<String>()
        var lastStagedZip: File? = null

        override fun handlePluginHost(method: String, argsJson: String): String {
            calls.add(method)
            return when (method) {
                "plugins.install" -> {
                    val path = Json.parseToJsonElement(argsJson).jsonObject["path"]!!.jsonPrimitive.content
                    val f = File(path)
                    val manifest = m.inspectZip(f.readBytes()).getOrElse {
                        return """{"ok":false,"error":"${it.message}"}"""
                    }
                    lastStagedZip = f
                    """{"ok":true,"result":{"status":"pending_confirmation","manifest":{"id":"${manifest.id}","name":"${manifest.name}"}}}"""
                }
                else -> """{"ok":false,"error":"unsupported: $method"}"""
            }
        }
    }

    private fun zipOf(id: String, permissions: String = """["tools","filesystem","plugins"]"""): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            zos.putNextEntry(ZipEntry("plugin.json"))
            zos.write(
                """{"schemaVersion":1,"id":"$id","name":"$id","version":"1.0.0","runtime":"js","entry":"main.js","permissions":$permissions}"""
                    .toByteArray(Charsets.UTF_8),
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("main.js"))
            zos.write(
                """
                AICT.registerTool({
                  id: "probe", title: "probe",
                  parameters: { type: "object", properties: { path: { type: "string" } } },
                  run: function (args, ctx) {
                    return ctx.host("plugins.install", { path: String(args.path || "") });
                  }
                });
                """.trimIndent().toByteArray(Charsets.UTF_8),
            )
            zos.closeEntry()
        }
        return bos.toByteArray()
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        File(context.filesDir, "plugins").deleteRecursively()
        File(context.filesDir, "plugin-files").deleteRecursively()
        manager = PluginManager(context)
        manager.loadAll()
    }

    @Test
    fun pluginsPermissionAndInstallPathGuard() {
        // 未声明 plugins 的插件默认不授予；声明后默认授予
        val plain = manager.installFromBytes(zipOf("com.aict.plain", """["tools"]""")).getOrThrow()
        assertFalse(plain.permissionGranted("plugins"))
        val withPerm = manager.installFromBytes(zipOf("com.aict.withperm")).getOrThrow()
        assertTrue(withPerm.permissionGranted("plugins"))

        val host = RecordingHost(manager)
        manager.appHost = host

        // 1) 应用私有目录之外的 zip：拒绝，不触达宿主
        val outside = File(context.filesDir, "outside.zip").apply { writeBytes(zipOf("com.aict.evil")) }
        val r1 = manager.executeTool("plugin_com_aict_withperm_probe", """{"path":"${outside.absolutePath}"}""")
        assertTrue(r1.isFailure)
        assertTrue("实际错误：${r1.exceptionOrNull()?.message}", r1.exceptionOrNull()!!.message!!.contains("插件私有目录"))
        assertEquals(0, host.calls.size)

        // 2) 插件私有目录下但不存在的文件：明确报错，不触达宿主
        val missingPath = File(context.filesDir, "plugin-files/com.aict.withperm/dist/missing.zip").absolutePath
        val r2 = manager.executeTool("plugin_com_aict_withperm_probe", """{"path":"$missingPath"}""")
        assertTrue(r2.isFailure)
        assertTrue(r2.exceptionOrNull()!!.message!!.contains("文件不存在"))
        assertEquals(0, host.calls.size)

        // 3) 合法位置（插件私有目录 ~/ 下）的 zip：转发给应用宿主，宿主校验后返回待确认
        val staged = File(context.filesDir, "plugin-files/com.aict.withperm/dist/ok.zip")
        staged.parentFile?.mkdirs()
        staged.writeBytes(zipOf("com.aict.generated.sample"))
        val r3 = manager.executeTool("plugin_com_aict_withperm_probe", """{"path":"${staged.absolutePath}"}""")
        assertTrue("合法路径应转发给宿主：${r3.exceptionOrNull()?.message}", r3.isSuccess)
        assertEquals(listOf("plugins.install"), host.calls)
        assertEquals(staged.canonicalPath, host.lastStagedZip?.canonicalPath)
        assertEquals("pending_confirmation", json.parseToJsonElement(r3.getOrThrow()).jsonObject["status"]!!.jsonPrimitive.content)

        // 4) 权限矩阵关闭 plugins 权限：立即拒绝，不再触达宿主
        assertTrue(manager.setPermission("com.aict.withperm", "plugins", false).isSuccess)
        val r4 = manager.executeTool("plugin_com_aict_withperm_probe", """{"path":"${staged.absolutePath}"}""")
        assertTrue(r4.isFailure)
        assertTrue(r4.exceptionOrNull()!!.message!!.contains("plugins"))
        assertEquals(1, host.calls.size)

        // 5) 恢复清单默认：重新可用
        assertTrue(manager.resetGrants("com.aict.withperm").isSuccess)
        val r5 = manager.executeTool("plugin_com_aict_withperm_probe", """{"path":"${staged.absolutePath}"}""")
        assertTrue(r5.isSuccess)
        assertEquals(2, host.calls.size)
    }
}
