package com.aichat.terminal.data

// 从 Android 工程的 Repository.kt 抽取的纯 JVM 顶层函数（原文件依赖 Android Context，无法整体搬运）。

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
