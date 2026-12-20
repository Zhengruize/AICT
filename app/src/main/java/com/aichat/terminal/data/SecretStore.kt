package com.aichat.terminal.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API Key 存储：使用 Android Keystore 中的 AES-256-GCM 主密钥加密后写入 SharedPreferences。
 * 密文格式：enc:<base64(iv + ciphertext)>；若设备 Keystore 不可用则退化为 plain:<base64>。
 */
class SecretStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val alias = "ai_chat_terminal_master_key"

    @Synchronized
    private fun key(): SecretKey? = try {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey
        existing ?: run {
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            kg.init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            kg.generateKey()
        }
    } catch (e: Exception) {
        null
    }

    fun put(providerId: String, value: String) {
        if (value.isBlank()) {
            prefs.edit().remove(providerId).apply()
            return
        }
        val stored = encrypt(value)
            ?: ("plain:" + Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
        prefs.edit().putString(providerId, stored).apply()
    }

    fun get(providerId: String): String {
        val stored = prefs.getString(providerId, null) ?: return ""
        if (stored.startsWith("plain:")) {
            return runCatching {
                String(Base64.decode(stored.removePrefix("plain:"), Base64.NO_WRAP), Charsets.UTF_8)
            }.getOrDefault("")
        }
        return decrypt(stored) ?: ""
    }

    fun remove(providerId: String) {
        prefs.edit().remove(providerId).apply()
    }

    private fun encrypt(value: String): String? = try {
        val k = key() ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, k)
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        "enc:" + Base64.encodeToString(cipher.iv + ct, Base64.NO_WRAP)
    } catch (e: Exception) {
        null
    }

    private fun decrypt(stored: String): String? = try {
        if (!stored.startsWith("enc:")) return null
        val combined = Base64.decode(stored.removePrefix("enc:"), Base64.NO_WRAP)
        if (combined.size <= 12) return null
        val iv = combined.copyOfRange(0, 12)
        val ct = combined.copyOfRange(12, combined.size)
        val k = key() ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }
}
