package com.aichat.terminal.util

import com.aichat.terminal.data.Attachment
import java.io.File
import java.nio.file.Path

/**
 * 媒体导入与录音的跨平台接口（core 定义，Linux 实现见 platform-linux）。
 * 用 [Path] 替代 Android 的 content:// Uri。
 */
interface MediaGateway {
    suspend fun importImage(path: Path, dir: File): Result<Attachment>
    suspend fun importPdf(path: Path, dir: File): Result<Attachment>
    suspend fun importText(path: Path, dir: File): Result<Attachment>
    suspend fun importAudio(path: Path, dir: File): Result<Attachment>
    suspend fun importVideo(path: Path, dir: File): Result<Attachment>
    suspend fun importRecording(file: File, dir: File, durationMs: Long): Result<Attachment>
}
