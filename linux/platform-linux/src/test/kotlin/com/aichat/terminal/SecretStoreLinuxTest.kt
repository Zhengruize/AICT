package com.aichat.terminal

import com.aichat.terminal.platform.Keyring
import com.aichat.terminal.platform.MasterPasswordProvider
import com.aichat.terminal.platform.SecretStoreLinux
import com.aichat.terminal.platform.SecretToolKeyring
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SecretStoreLinuxTest {
    private lateinit var root: File

    private class FakeKeyring : Keyring {
        val map = LinkedHashMap<String, String>()
        override val available: Boolean = true
        override fun get(providerId: String): String? = map[providerId]
        override fun put(providerId: String, value: String): Boolean {
            map[providerId] = value
            return true
        }

        override fun remove(providerId: String): Boolean {
            map.remove(providerId)
            return true
        }
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("aict-secret-test").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun keyringIsPreferredWhenAvailable() {
        val keyring = FakeKeyring()
        val store = SecretStoreLinux(
            configDir = root,
            masterPassword = MasterPasswordProvider { "master-password" },
            keyring = keyring,
        )
        store.put("p1", "sk-123")
        assertEquals("sk-123", keyring.map["p1"])
        assertEquals("sk-123", store.get("p1"))
        assertFalse(File(root, "secrets.enc").exists())

        store.remove("p1")
        assertEquals("", store.get("p1"))
        assertTrue(keyring.map.isEmpty())
    }

    @Test
    fun fallbackEncryptedFileWithMasterPassword() {
        val store = SecretStoreLinux(
            configDir = root,
            masterPassword = MasterPasswordProvider { "master-password" },
            keyring = null,
        )
        store.put("p1", "sk-secret")
        val file = File(root, "secrets.enc")
        assertTrue(file.isFile)
        val content = file.readText()
        assertFalse("文件里不应出现明文", content.contains("sk-secret"))
        assertTrue(content.contains("__kdf_salt"))
        assertEquals("sk-secret", store.get("p1"))

        // 同一主密码的新实例可读回
        val reopened = SecretStoreLinux(
            configDir = root,
            masterPassword = MasterPasswordProvider { "master-password" },
            keyring = null,
        )
        assertEquals("sk-secret", reopened.get("p1"))

        reopened.put("p2", "sk-other")
        assertEquals("sk-secret", reopened.get("p1"))
        assertEquals("sk-other", reopened.get("p2"))

        reopened.remove("p1")
        assertEquals("", reopened.get("p1"))
        assertEquals("sk-other", reopened.get("p2"))
    }

    @Test
    fun fallbackWithoutMasterPasswordFails() {
        val store = SecretStoreLinux(
            configDir = root,
            masterPassword = MasterPasswordProvider { null },
            keyring = null,
        )
        val res = runCatching { store.put("p1", "sk-secret") }
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("AICT_MASTER_PASSWORD"))
        assertFalse(File(root, "secrets.enc").exists())
        assertEquals("", store.get("p1"))
    }

    @Test
    fun wrongMasterPasswordReportsDecryptFailure() {
        val writer = SecretStoreLinux(
            configDir = root,
            masterPassword = MasterPasswordProvider { "right" },
            keyring = null,
        )
        writer.put("p1", "sk-secret")
        val reader = SecretStoreLinux(
            configDir = root,
            masterPassword = MasterPasswordProvider { "wrong" },
            keyring = null,
        )
        val res = runCatching { reader.get("p1") }
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("解密失败"))
    }

    @Test
    fun keyringFailureFallsBackToEncryptedFile() {
        val broken = object : Keyring {
            override val available: Boolean = true
            override fun get(providerId: String): String? = null
            override fun put(providerId: String, value: String): Boolean = false
            override fun remove(providerId: String): Boolean = false
        }
        val store = SecretStoreLinux(
            configDir = root,
            masterPassword = MasterPasswordProvider { "pw" },
            keyring = broken,
        )
        store.put("p1", "sk-fallback")
        assertTrue(File(root, "secrets.enc").isFile)
        assertEquals("sk-fallback", store.get("p1"))
    }

    @Test
    fun secretToolKeyringStoresReadsAndClears() {
        val bin = File(root, "bin").apply { mkdirs() }
        val keyDir = File(root, "keys").apply { mkdirs() }
        val tool = File(bin, "secret-tool")
        tool.writeText(
            """
            #!/bin/sh
            DIR="${keyDir.absolutePath}"
            CMD="${'$'}1"
            shift
            ID=""
            while [ ${'$'}# -gt 0 ]; do
              if [ "${'$'}1" = "provider" ]; then ID="${'$'}2"; shift 2; else shift; fi
            done
            case "${'$'}CMD" in
              store) cat > "${'$'}DIR/${'$'}ID"; exit 0 ;;
              lookup) if [ -f "${'$'}DIR/${'$'}ID" ]; then cat "${'$'}DIR/${'$'}ID"; exit 0; else exit 1; fi ;;
              clear) rm -f "${'$'}DIR/${'$'}ID"; exit 0 ;;
            esac
            exit 2
            """.trimIndent() + "\n",
        )
        tool.setExecutable(true)

        val keyring = SecretToolKeyring(command = tool.absolutePath)
        assertTrue(keyring.available)
        val store = SecretStoreLinux(
            configDir = root,
            masterPassword = MasterPasswordProvider { null },
            keyring = keyring,
        )
        store.put("p1", "sk-keyring")
        assertTrue(File(keyDir, "p1").isFile)
        assertEquals("sk-keyring", store.get("p1"))
        assertFalse("使用密钥环时不应降级写加密文件", File(root, "secrets.enc").exists())

        store.remove("p1")
        assertEquals("", store.get("p1"))
        assertFalse(File(keyDir, "p1").exists())
    }
}
