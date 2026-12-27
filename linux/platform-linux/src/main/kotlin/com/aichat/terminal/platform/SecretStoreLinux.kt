package com.aichat.terminal.platform

import com.aichat.terminal.data.SecretStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.security.SecureRandom
import java.util.Base64
import java.util.Properties
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** 主密码来源（P1 默认只读环境变量；P2 的 GTK4 弹窗可实现为交互输入）。 */
fun interface MasterPasswordProvider {
    fun get(): String?
}

class EnvMasterPasswordProvider(
    private val env: Map<String, String> = System.getenv(),
) : MasterPasswordProvider {
    override fun get(): String? = env[ENV_NAME]?.takeIf { it.isNotEmpty() }

    companion object {
        const val ENV_NAME = "AICT_MASTER_PASSWORD"
    }
}

/** 系统密钥环抽象（Linux 默认实现为 secret-tool）。 */
interface Keyring {
    val available: Boolean
    fun get(providerId: String): String?
    fun put(providerId: String, value: String): Boolean
    fun remove(providerId: String): Boolean
}

/** 通过 libsecret 的 secret-tool 命令行访问系统密钥环。 */
class SecretToolKeyring(
    private val command: String = "secret-tool",
    private val env: Map<String, String> = System.getenv(),
) : Keyring {
    override val available: Boolean
        get() = findOnPath(command, env["PATH"])

    private fun run(args: List<String>, stdin: String? = null): Pair<Int, String>? {
        return runCatching {
            val pb = ProcessBuilder(listOf(command) + args)
            if (stdin != null) pb.redirectInput(ProcessBuilder.Redirect.PIPE)
            val p = pb.start()
            if (stdin != null) {
                p.outputStream.use { it.write(stdin.toByteArray(Charsets.UTF_8)) }
            }
            val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
            val err = p.errorStream.readBytes().toString(Charsets.UTF_8)
            val code = p.waitFor()
            if (code != 0) {
                // 非零退出由调用方按语义处理；这里仅保留 code 与 stdout
                return code to out.ifEmpty { err }
            }
            code to out
        }.getOrNull()
    }

    private fun attrs(providerId: String) = listOf("service", "aict", "provider", providerId)

    override fun get(providerId: String): String? {
        if (!available) return null
        val res = run(listOf("lookup") + attrs(providerId)) ?: return null
        if (res.first != 0) return null
        return res.second.trimEnd('\n', '\r')
    }

    override fun put(providerId: String, value: String): Boolean {
        if (!available) return false
        val res = run(
            listOf("store", "--label=AICT API Key ($providerId)", "service", "aict", "provider", providerId),
            stdin = value,
        ) ?: return false
        return res.first == 0
    }

    override fun remove(providerId: String): Boolean {
        if (!available) return false
        val res = run(listOf("clear") + attrs(providerId)) ?: return false
        return res.first == 0
    }

    private fun findOnPath(name: String, path: String?): Boolean {
        if (name.contains('/')) return File(name).canExecute()
        val dirs = (path ?: return false).split(':')
        return dirs.any { it.isNotBlank() && File(it, name).canExecute() }
    }
}

/**
 * Linux 版 API Key 存储：
 * 1. 优先写入系统密钥环（secret-tool）；
 * 2. 密钥环不可用/失败时降级到主密码加密的本地文件（AES-256-GCM + PBKDF2-HMAC-SHA256）；
 * 3. 主密码来自 [MasterPasswordProvider]（默认环境变量 AICT_MASTER_PASSWORD），缺失时明确报错，不落明文。
 */
class SecretStoreLinux(
    private val configDir: File,
    private val masterPassword: MasterPasswordProvider = EnvMasterPasswordProvider(),
    private val keyring: Keyring? = SecretToolKeyring().takeIf { it.available },
    private val secretsFile: File = File(configDir, "secrets.enc"),
) : SecretStore {
    private val lock = Any()
    private val random = SecureRandom()

    @Synchronized
    override fun put(providerId: String, value: String) {
        synchronized(lock) {
            if (value.isBlank()) {
                keyring?.let { kr -> runCatching { kr.remove(providerId) } }
                removeFileEntry(providerId)
                return
            }
            val storedInKeyring = keyring?.let { kr ->
                runCatching { kr.put(providerId, value) }.getOrDefault(false)
            } == true
            if (storedInKeyring) {
                removeFileEntry(providerId)
                return
            }
            writeFileEntry(providerId, value)
        }
    }

    @Synchronized
    override fun get(providerId: String): String {
        synchronized(lock) {
            val fromKeyring = keyring?.let { kr -> runCatching { kr.get(providerId) }.getOrNull() }
            if (!fromKeyring.isNullOrEmpty()) return fromKeyring
            return readFileEntry(providerId).orEmpty()
        }
    }

    @Synchronized
    override fun remove(providerId: String) {
        synchronized(lock) {
            keyring?.let { kr -> runCatching { kr.remove(providerId) } }
            removeFileEntry(providerId)
        }
    }

    // ---------------- 加密文件降级 ----------------

    private fun loadProps(): Properties {
        val p = Properties()
        if (secretsFile.isFile) {
            runCatching { FileInputStream(secretsFile).use { p.load(it) } }
        }
        return p
    }

    private fun saveProps(props: Properties) {
        configDir.mkdirs()
        val tmp = File(configDir, "secrets.enc.tmp")
        FileOutputStream(tmp).use { props.store(it, "AICT secrets (encrypted)") }
        try {
            Files.setPosixFilePermissions(
                tmp.toPath(),
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        } catch (_: Exception) {
            // 非 POSIX 文件系统忽略
        }
        if (secretsFile.exists()) secretsFile.delete()
        tmp.renameTo(secretsFile)
    }

    private fun currentPassword(): String {
        val pw = masterPassword.get()
        if (pw.isNullOrEmpty()) {
            throw IllegalStateException(
                "系统密钥环不可用且未设置主密码：请设置环境变量 ${EnvMasterPasswordProvider.ENV_NAME}（或稍后在图形界面输入主密码）",
            )
        }
        return pw
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun writeFileEntry(providerId: String, value: String) {
        val password = currentPassword()
        val props = loadProps()
        val saltB64 = props.getProperty(KEY_SALT)
        val salt = if (saltB64.isNullOrEmpty()) {
            ByteArray(16).also { random.nextBytes(it) }
        } else {
            Base64.getDecoder().decode(saltB64)
        }
        val iterations = props.getProperty(KEY_ITER)?.toIntOrNull() ?: DEFAULT_ITERATIONS
        val key = deriveKey(password, salt, iterations)
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, iv),
        )
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        props.setProperty(KEY_VERSION, FORMAT_VERSION)
        props.setProperty(KEY_SALT, Base64.getEncoder().encodeToString(salt))
        props.setProperty(KEY_ITER, iterations.toString())
        props.setProperty(providerId, Base64.getEncoder().encodeToString(iv + ct))
        saveProps(props)
    }

    private fun readFileEntry(providerId: String): String? {
        if (!secretsFile.isFile) return null
        val props = loadProps()
        val raw = props.getProperty(providerId) ?: return null
        val password = currentPassword()
        val salt = Base64.getDecoder().decode(props.getProperty(KEY_SALT) ?: return null)
        val iterations = props.getProperty(KEY_ITER)?.toIntOrNull() ?: DEFAULT_ITERATIONS
        val key = deriveKey(password, salt, iterations)
        val combined = runCatching { Base64.getDecoder().decode(raw) }.getOrNull()
            ?: throw IllegalStateException("密钥密文格式损坏：$providerId")
        if (combined.size <= 12) throw IllegalStateException("密钥密文格式损坏：$providerId")
        val iv = combined.copyOfRange(0, 12)
        val ct = combined.copyOfRange(12, combined.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, iv),
            )
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (e: Exception) {
            throw IllegalStateException("解密失败（主密码错误或密文损坏）：$providerId")
        }
    }

    private fun removeFileEntry(providerId: String) {
        if (!secretsFile.isFile) return
        val props = loadProps()
        if (props.getProperty(providerId) == null) return
        props.remove(providerId)
        if (props.getProperty(KEY_SALT) == null && props.isEmpty()) {
            runCatching { secretsFile.delete() }
        } else {
            saveProps(props)
        }
    }

    companion object {
        const val FORMAT_VERSION = "1"
        const val DEFAULT_ITERATIONS = 210_000
        private const val KEY_VERSION = "__version"
        private const val KEY_SALT = "__kdf_salt"
        private const val KEY_ITER = "__kdf_iter"
    }
}
