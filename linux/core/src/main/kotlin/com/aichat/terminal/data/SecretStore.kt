package com.aichat.terminal.data

/**
 * API Key 存储接口。Linux 实现（platform-linux）优先使用系统密钥环（secret-tool），
 * 不可用时降级到由主密码加密的本地文件。
 */
interface SecretStore {
    fun put(providerId: String, value: String)
    fun get(providerId: String): String
    fun remove(providerId: String)
}
