package com.aichat.terminal.data

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.Base64

fun attachmentLabel(a: Attachment): String = when (a.type) {
    AttachmentType.IMAGE -> "图片"
    AttachmentType.PDF -> a.name.ifBlank { "PDF" }
    AttachmentType.AUDIO -> "音频"
    AttachmentType.VIDEO -> "视频"
    AttachmentType.TEXT -> a.name.ifBlank { "文本" }
}

fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 -> "${bytes} B"
    bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
    else -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
}

class Repository(context: Context) {
    private val appContext = context.applicationContext
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
        explicitNulls = false
    }
    private val rootDir = File(appContext.filesDir, "data").apply { mkdirs() }
    private val sessionsDir = File(rootDir, "sessions").apply { mkdirs() }
    val attachmentsDir = File(appContext.filesDir, "attachments").apply { mkdirs() }
    private val configFile = File(rootDir, "config.json")

    // ---------------- 配置 ----------------

    fun loadConfig(): StoredConfig? = runCatching {
        if (configFile.exists()) json.decodeFromString<StoredConfig>(configFile.readText()) else null
    }.getOrNull()

    fun saveConfig(config: StoredConfig) {
        writeAtomic(configFile, json.encodeToString(config))
    }

    private fun writeAtomic(file: File, text: String) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        }
    }

    // ---------------- 会话 ----------------

    fun saveSession(session: ChatSession) {
        writeAtomic(File(sessionsDir, "${session.id}.json"), json.encodeToString(session))
    }

    fun loadSession(id: String): ChatSession? = runCatching {
        val f = File(sessionsDir, "$id.json")
        if (f.exists()) json.decodeFromString<ChatSession>(f.readText()) else null
    }.getOrNull()

    fun listSessions(): List<ChatSession> =
        sessionsDir.listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { f -> runCatching { json.decodeFromString<ChatSession>(f.readText()) }.getOrNull() }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()

    // 0 条消息的空会话不进入会话列表（兼容清理历史遗留的空对话）
    fun sessionMetas(): List<SessionMeta> = listSessions().filter { it.messages.isNotEmpty() }.map { it.toMeta() }


    /** 会话列表预览：把 Markdown / 数学定界符等格式控制符剥掉，只保留可读纯文本。 */
    internal fun plainTextPreview(md: String): String {
        var s = md
        // 代码围栏、图片、链接、HTML
        s = s.replace(Regex("```[^\\n]*\\n?"), " ")
        s = s.replace(Regex("!\\[([^\\]]*)\\]\\([^)]*\\)")) { it.groupValues[1].ifBlank { "图片" } }
        s = s.replace(Regex("\\[([^\\]]+)\\]\\([^)]*\\)"), "\$1")
        s = s.replace(Regex("<[^>]+>"), " ")
        // 行级标记：标题、引用、列表、任务框、表格分隔行
        val lines = s.lines().mapNotNull { raw ->
            val l = raw.trim()
            if (l.contains('-') && l.all { it in "|-: " } && l.any { it == '-' }) return@mapNotNull null
            var t = l
            t = t.replace(Regex("^#{1,6}\\s+"), "")
            t = t.replace(Regex("^>+\\s*"), "")
            t = t.replace(Regex("^([-*+]|\\d+[.)])\\s+"), "")
            t = t.replace(Regex("^\\[[ xX]\\]\\s*"), "")
            t
        }
        s = lines.joinToString(" ")
        s = s.replace('|', ' ')
        // 成对强调、行内代码、删除线
        repeat(2) {
            s = s.replace(Regex("\\*\\*\\*(.+?)\\*\\*\\*"), "\$1")
            s = s.replace(Regex("\\*\\*(.+?)\\*\\*"), "\$1")
            s = s.replace(Regex("__(.+?)__"), "\$1")
            s = s.replace(Regex("~~(.+?)~~"), "\$1")
            s = s.replace(Regex("`([^`]*)`"), "\$1")
            s = s.replace(Regex("(?<![\\w*])\\*(?=\\S)(.+?)(?<=\\S)\\*(?![\\w*])"), "\$1")
        }
        // 残缺/孤立的格式符与数学定界符
        s = s.replace("**", "").replace("__", "").replace("~~", "").replace("`", "")
        s = s.replace(Regex("\\$\\$(.+?)\\$\\$"), "\$1")
        s = s.replace(Regex("\\$([^$\\n]+)\\$"), "\$1")
        s = s.replace("$$", "")
        s = s.replace(Regex("\\\\([\\\\`*_{}\\[\\]()#+\\-.!])"), "\$1")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private fun ChatSession.toMeta(): SessionMeta {
        val last = messages.lastOrNull()
        val preview = when {
            last == null -> "空会话"
            last.content.isNotBlank() -> plainTextPreview(last.content).ifBlank { "空会话" }.take(90)
            last.attachments.isNotEmpty() -> "[${last.attachments.joinToString("、") { attachmentLabel(it) }}]"
            last.error != null -> last.error
            else -> "空会话"
        }
        return SessionMeta(
            id = id,
            title = title,
            createdAt = createdAt,
            updatedAt = updatedAt,
            messageCount = messages.size,
            tokens = messages.sumOf { it.usage?.totalTokens ?: 0 },
            preview = preview,
        )
    }

    /**
     * 会话搜索：在标题与消息文本（含助手过程文字、工具结果、工具素材标题）中查找关键词，不区分大小写。
     * 命中结果按最近更新排序，附带第一处命中附近的片段。
     */
    fun searchSessions(query: String, limit: Int = 80): List<SessionSearchHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val lower = q.lowercase()
        val out = ArrayList<SessionSearchHit>()
        for (session in listSessions()) {
            if (session.messages.isEmpty()) continue
            val titleHit = session.title.lowercase().contains(lower)
            var matchCount = 0
            var snippet = ""
            for (m in session.messages) {
                val text = searchableText(m)
                if (text.isEmpty()) continue
                val at = text.lowercase().indexOf(lower)
                if (at >= 0) {
                    matchCount++
                    if (snippet.isEmpty()) snippet = makeSnippet(text, at, q.length)
                }
            }
            if (!titleHit && matchCount == 0) continue
            if (snippet.isEmpty()) {
                val last = session.messages.lastOrNull()
                snippet = last?.let { plainTextPreview(searchableText(it).ifBlank { it.content }) }.orEmpty().take(90)
            }
            out.add(
                SessionSearchHit(
                    id = session.id,
                    title = session.title,
                    updatedAt = session.updatedAt,
                    messageCount = session.messages.size,
                    matchCount = matchCount,
                    titleMatched = titleHit,
                    snippet = snippet,
                ),
            )
        }
        return out.sortedByDescending { it.updatedAt }.take(limit)
    }

    private fun searchableText(m: ChatMessage): String = buildString {
        if (m.content.isNotBlank()) append(m.content)
        if (m.processText.isNotBlank()) {
            if (isNotEmpty()) append('\n')
            append(m.processText)
        }
        for (r in m.toolRuns) {
            val parts = listOfNotNull(
                r.resultText.takeIf { it.isNotBlank() },
                r.asset?.title?.takeIf { it.isNotBlank() },
                r.error?.takeIf { it.isNotBlank() },
            )
            if (parts.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append(parts.joinToString(" "))
            }
        }
    }

    private fun makeSnippet(text: String, matchIndex: Int, matchLen: Int): String {
        val flat = text.replace(Regex("\\s+"), " ")
        // 在压平后的文本里重新定位（位置可能因折叠空白移动，退化为前 60 字符）
        val approx = matchIndex.coerceAtMost(flat.length)
        val start = (approx - 36).coerceAtLeast(0)
        val end = (approx + matchLen + 54).coerceAtMost(flat.length)
        val body = flat.substring(start, end).trim()
        return (if (start > 0) "…" else "") + body + (if (end < flat.length) "…" else "")
    }

    fun deleteSession(id: String) {
        runCatching {
            val f = File(sessionsDir, "$id.json")
            if (f.exists()) f.delete()
        }
    }

    fun deleteAllSessions() {
        runCatching {
            sessionsDir.listFiles()?.forEach { it.delete() }
        }
    }

    // ---------------- 导出 / 导入 ----------------

    fun exportSessions(sessions: List<ChatSession>): String {
        val bundle = ExportBundle(
            sessions = sessions.map { s ->
                ExportSession(
                    id = s.id,
                    title = s.title,
                    systemPrompt = s.systemPrompt,
                    createdAt = s.createdAt,
                    updatedAt = s.updatedAt,
                    searchMode = s.searchMode,
                    toolDrawSvg = s.toolDrawSvg,
                    toolDrawChart = s.toolDrawChart,
                    toolDrawFlow = s.toolDrawFlow,
                    toolViewAssets = s.toolViewAssets,
                    toolRunJs = s.toolRunJs,
                    toolAskUser = s.toolAskUser,
                    toolRecallContext = s.toolRecallContext,
                    toolCallMode = s.toolCallMode,
                    requireDraftMode = s.requireDraftMode,
                    contextSummary = s.contextSummary,
                    contextMeta = s.contextMeta,
                    messages = s.messages.map { m ->
                        ExportMessage(
                            id = m.id,
                            role = m.role,
                            content = m.content,
                            reasoning = m.reasoning,
                            processText = m.processText,
                            createdAt = m.createdAt,
                            modelId = m.modelId,
                            providerName = m.providerName,
                            usage = m.usage,
                            stopped = m.stopped,
                            error = m.error,
                            attachments = m.attachments.map { a -> toExportAttachment(a) },
                            webSearchRequested = m.webSearchRequested,
                            search = m.search,
                            toolCalls = m.toolCalls,
                            toolRuns = m.toolRuns,
                            turnDurationMs = m.turnDurationMs,
                        )
                    },
                )
            },
        )
        return json.encodeToString(bundle)
    }

    private fun toExportAttachment(a: Attachment): ExportAttachment {
        val bytes = if (a.type == AttachmentType.TEXT) null else runCatching {
            File(a.path).takeIf { it.exists() }?.readBytes()
        }.getOrNull()
        return ExportAttachment(
            type = a.type,
            name = a.name,
            mime = a.mime,
            text = a.text,
            data = bytes?.let { Base64.getEncoder().encodeToString(it) },
            sizeBytes = a.sizeBytes,
            durationMs = a.durationMs,
            width = a.width,
            height = a.height,
        )
    }

    /** 支持完整导出文件（含 sessions 数组）或单个会话对象。返回导入后的会话列表 */
    fun importSessions(text: String): List<ChatSession> {
        val obj = json.parseToJsonElement(text).jsonObject
        val arr: JsonArray = when {
            obj["sessions"] != null -> obj["sessions"]!!.jsonArray
            obj["messages"] != null -> JsonArray(listOf(obj))
            else -> throw IllegalArgumentException("不是有效的会话导出文件（缺少 sessions / messages 字段）")
        }
        val exports = arr.map { json.decodeFromJsonElement<ExportSession>(it) }
        return exports.map { e -> importOne(e) }
    }

    private fun importOne(e: ExportSession): ChatSession {
        val id = if (loadSession(e.id) == null) e.id else newId()
        val msgs = e.messages.map { m ->
            ChatMessage(
                id = m.id,
                role = m.role,
                content = m.content,
                reasoning = m.reasoning,
                processText = m.processText,
                attachments = m.attachments.map { a -> importAttachment(a) },
                createdAt = m.createdAt,
                modelId = m.modelId,
                providerName = m.providerName,
                usage = m.usage,
                stopped = m.stopped,
                error = m.error,
                webSearchRequested = m.webSearchRequested,
                search = m.search,
                toolCalls = m.toolCalls,
                toolRuns = m.toolRuns,
                turnDurationMs = m.turnDurationMs,
            )
        }
        val s = ChatSession(
            id = id,
            title = e.title.ifBlank { "导入的会话" },
            systemPrompt = e.systemPrompt,
            createdAt = e.createdAt,
            updatedAt = e.updatedAt,
            messages = msgs,
            searchMode = e.searchMode,
            toolDrawSvg = e.toolDrawSvg,
            toolDrawChart = e.toolDrawChart,
            toolDrawFlow = e.toolDrawFlow,
            toolViewAssets = e.toolViewAssets,
            toolRunJs = e.toolRunJs,
            toolAskUser = e.toolAskUser,
            toolRecallContext = e.toolRecallContext,
            toolCallMode = e.toolCallMode,
            requireDraftMode = e.requireDraftMode,
            contextSummary = e.contextSummary,
            contextMeta = e.contextMeta,
        )
        saveSession(s)
        return s
    }

    private fun importAttachment(a: ExportAttachment): Attachment {
        if (a.type == AttachmentType.TEXT) {
            return Attachment(type = a.type, name = a.name, mime = a.mime, text = a.text, sizeBytes = a.sizeBytes)
        }
        val data = a.data ?: return Attachment(type = a.type, name = a.name, mime = a.mime)
        val bytes = runCatching { Base64.getDecoder().decode(data) }.getOrNull()
            ?: return Attachment(type = a.type, name = a.name, mime = a.mime)
        val ext = when (a.type) {
            AttachmentType.IMAGE -> if (a.mime.contains("png")) "png" else "jpg"
            AttachmentType.PDF -> "pdf"
            AttachmentType.AUDIO -> if (a.mime.contains("mpeg") || a.name.endsWith(".mp3")) "mp3" else "wav"
            AttachmentType.VIDEO -> "mp4"
            AttachmentType.TEXT -> "txt"
        }
        val f = File(attachmentsDir, "imp_${newId()}.$ext")
        return runCatching {
            f.writeBytes(bytes)
            Attachment(
                type = a.type,
                name = a.name,
                mime = a.mime,
                path = f.absolutePath,
                text = a.text,
                sizeBytes = bytes.size.toLong(),
                durationMs = a.durationMs,
                width = a.width,
                height = a.height,
            )
        }.getOrElse { Attachment(type = a.type, name = a.name, mime = a.mime) }
    }
}
