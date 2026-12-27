package com.aichat.terminal

import com.aichat.terminal.platform.Keyring
import com.aichat.terminal.platform.MasterPasswordProvider
import com.aichat.terminal.platform.SecretStoreLinux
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
}
