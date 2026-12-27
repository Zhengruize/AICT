package com.aichat.terminal.platform

import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.newId
import com.aichat.terminal.util.MediaGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bytedeco.javacv.FFmpegFrameGrabber
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.FileImageOutputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine
import kotlin.math.roundToInt

/**
 * Linux 媒体实现（全面对齐 Android 能力）：
 * - 图片：ImageIO/AWT 解码、缩放、透明压平、JPEG 压缩；EXIF/旋转元数据通过 JavaCV/FFmpeg 读取
 * - 音视频：复制文件并用 JavaCV/FFmpeg 读取时长
 * - 录音：javax.sound.sampled 采集 16kHz 单声道 16bit PCM WAV
 */
class MediaLinux : MediaGateway {

    companion object {
        const val MAX_IMAGE_DIM = 2048
        const val MAX_PDF_BYTES = 20L * 1024 * 1024
        const val MAX_AUDIO_BYTES = 25L * 1024 * 1024
        const val MAX_VIDEO_BYTES = 30L * 1024 * 1024
        const val MAX_TEXT_BYTES = 600_000
    }

    // ---------------- 导入 ----------------

    override suspend fun importImage(path: Path, dir: File): Result<Attachment> =
        withContext(Dispatchers.IO) {
            val out = File(dir, "img_${newId()}.jpg")
            runCatching {
                val original = path.fileName.toString().ifBlank { "image.jpg" }
                val decoded = ImageIO.read(path.toFile()) ?: throw IllegalStateException("无法解码图片")
                var bmp = applyRotation(decoded, readRotationDegrees(path))
                val maxSide = maxOf(bmp.width, bmp.height)
                if (maxSide > MAX_IMAGE_DIM) {
                    val scale = MAX_IMAGE_DIM.toFloat() / maxSide
                    bmp = scaleImage(
                        bmp,
                        (bmp.width * scale).toInt().coerceAtLeast(1),
                        (bmp.height * scale).toInt().coerceAtLeast(1),
                    )
                }
                bmp = flattenAlpha(bmp)
                writeJpeg(bmp, out, 0.88f)
                Attachment(
                    type = AttachmentType.IMAGE,
                    name = original.substringBeforeLast('.').ifBlank { "image" } + ".jpg",
                    mime = "image/jpeg",
                    path = out.absolutePath,
                    sizeBytes = out.length(),
                    width = bmp.width,
                    height = bmp.height,
                )
            }.onFailure { out.delete() }
        }

    override suspend fun importPdf(path: Path, dir: File): Result<Attachment> =
        withContext(Dispatchers.IO) {
            val out = File(dir, "pdf_${newId()}.pdf")
            runCatching {
                val name = path.fileName.toString().ifBlank { "document.pdf" }
                val size = copyFile(path, out, MAX_PDF_BYTES) { "PDF 超过 20MB 限制" }
                Attachment(
                    type = AttachmentType.PDF,
                    name = if (name.lowercase().endsWith(".pdf")) name else "$name.pdf",
                    mime = "application/pdf",
                    path = out.absolutePath,
                    sizeBytes = size,
                )
            }.onFailure { out.delete() }
        }

    override suspend fun importText(path: Path, dir: File): Result<Attachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                val name = path.fileName.toString().ifBlank { "file.txt" }
                val bytes = Files.newInputStream(path).use { readLimited(it, MAX_TEXT_BYTES) }
                var text = String(bytes, Charsets.UTF_8)
                if (bytes.size >= MAX_TEXT_BYTES) text += "\n…（文件过长，已截断）"
                Attachment(
                    type = AttachmentType.TEXT,
                    name = name,
                    mime = "text/plain",
                    text = text,
                    sizeBytes = bytes.size.toLong(),
                )
            }
        }

    override suspend fun importAudio(path: Path, dir: File): Result<Attachment> =
        withContext(Dispatchers.IO) {
            val lower = path.fileName.toString().lowercase()
            val isMp3 = lower.endsWith(".mp3")
            val isWav = lower.endsWith(".wav")
            if (!isMp3 && !isWav) {
                return@withContext Result.failure(
                    IllegalStateException("仅支持 WAV / MP3 音频文件；其他格式请先用“录音”功能录制 WAV"),
                )
            }
            val name = path.fileName.toString().ifBlank { "audio.wav" }
            val out = if (isMp3) File(dir, "audio_${newId()}.mp3") else File(dir, "audio_${newId()}.wav")
            runCatching {
                val size = copyFile(path, out, MAX_AUDIO_BYTES) { "音频超过 25MB 限制" }
                Attachment(
                    type = AttachmentType.AUDIO,
                    name = name,
                    mime = if (isMp3) "audio/mpeg" else "audio/wav",
                    path = out.absolutePath,
                    sizeBytes = size,
                    durationMs = mediaDuration(out.toPath()),
                )
            }.onFailure { out.delete() }
        }

    override suspend fun importVideo(path: Path, dir: File): Result<Attachment> =
        withContext(Dispatchers.IO) {
            val name = path.fileName.toString().ifBlank { "video.mp4" }
            if (!name.lowercase().endsWith(".mp4")) {
                return@withContext Result.failure(
                    IllegalStateException("目前仅支持 MP4 视频（以 video_url Data URI 原生发送）"),
                )
            }
            val out = File(dir, "video_${newId()}.mp4")
            runCatching {
                val size = copyFile(path, out, MAX_VIDEO_BYTES) { "视频超过 30MB 限制" }
                Attachment(
                    type = AttachmentType.VIDEO,
                    name = name,
                    mime = "video/mp4",
                    path = out.absolutePath,
                    sizeBytes = size,
                    durationMs = mediaDuration(out.toPath()),
                )
            }.onFailure { out.delete() }
        }

    override suspend fun importRecording(file: File, dir: File, durationMs: Long): Result<Attachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                val out = File(dir, "rec_${newId()}.wav")
                file.copyTo(out, overwrite = true)
                file.delete()
                if (out.length() <= 44) throw IllegalStateException("录音内容为空")
                Attachment(
                    type = AttachmentType.AUDIO,
                    name = "录音_${System.currentTimeMillis() % 100000}.wav",
                    mime = "audio/wav",
                    path = out.absolutePath,
                    sizeBytes = out.length(),
                    durationMs = durationMs,
                )
            }
        }

    // ---------------- 读取辅助 ----------------

    private fun copyFile(path: Path, out: File, limit: Long, tooLargeMessage: () -> String): Long {
        require(Files.isRegularFile(path)) { "无法打开文件" }
        var total = 0L
        Files.newInputStream(path).use { ins ->
            out.outputStream().use { fos ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > limit) throw IllegalStateException(tooLargeMessage())
                    fos.write(buf, 0, n)
                }
            }
        }
        return total
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val buf = ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            val take = minOf(n, limit - total)
            if (take > 0) {
                buf.write(chunk, 0, take)
                total += take
            }
            if (total >= limit) break
        }
        return buf.toByteArray()
    }

    // ---------------- 图片处理 ----------------

    private fun readRotationDegrees(path: Path): Int = runCatching {
        val grabber = FFmpegFrameGrabber(path.toFile())
        try {
            grabber.start()
            val metaRotate = grabber.videoMetadata?.get("rotate")?.toDoubleOrNull()
            val deg = metaRotate?.takeIf { it != 0.0 } ?: grabber.displayRotation
            ((deg % 360 + 360) % 360).roundToInt() % 360
        } finally {
            runCatching { grabber.stop() }
            runCatching { grabber.release() }
        }
    }.getOrDefault(0)

    private fun applyRotation(src: BufferedImage, degrees: Int): BufferedImage {
        if (degrees == 0) return src
        val w = src.width
        val h = src.height
        val (nw, nh) = when (degrees) {
            90, 270 -> h to w
            else -> w to h
        }
        val out = BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        val at = AffineTransform()
        when (degrees) {
            90 -> {
                at.translate(h.toDouble(), 0.0)
                at.rotate(Math.PI / 2)
            }
            180 -> {
                at.translate(w.toDouble(), h.toDouble())
                at.rotate(Math.PI)
            }
            270 -> {
                at.translate(0.0, w.toDouble())
                at.rotate(-Math.PI / 2)
            }
        }
        g.drawImage(src, at, null)
        g.dispose()
        return out
    }

    private fun scaleImage(src: BufferedImage, w: Int, h: Int): BufferedImage {
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.drawImage(src, 0, 0, w, h, null)
        g.dispose()
        return out
    }

    private fun flattenAlpha(src: BufferedImage): BufferedImage {
        val out = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, src.width, src.height)
        g.drawImage(src, 0, 0, null)
        g.dispose()
        return out
    }

    private fun writeJpeg(src: BufferedImage, out: File, quality: Float) {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").asSequence().firstOrNull()
            ?: throw IllegalStateException("缺少 JPEG 图片编码器")
        val param = writer.defaultWriteParam
        if (param.canWriteCompressed()) {
            param.compressionMode = ImageWriteParam.MODE_EXPLICIT
            param.compressionQuality = quality
        }
        out.parentFile?.mkdirs()
        FileImageOutputStream(out).use { ios ->
            writer.output = ios
            writer.write(null, IIOImage(src, null, null), param)
        }
        writer.dispose()
    }

    // ---------------- 音视频时长 ----------------

    private fun mediaDuration(path: Path): Long = runCatching {
        val grabber = FFmpegFrameGrabber(path.toFile())
        try {
            grabber.start()
            val micros = grabber.lengthInTime
            if (micros > 0) micros / 1000 else 0L
        } finally {
            runCatching { grabber.stop() }
            runCatching { grabber.release() }
        }
    }.getOrDefault(0L)
}

/** 16kHz 单声道 16bit PCM WAV 录音器（javax.sound.sampled 实现）。 */
class WavRecorder(private val file: File, private val sampleRate: Int = 16000) {
    private var line: TargetDataLine? = null
    private var thread: Thread? = null
    private var raf: RandomAccessFile? = null

    @Volatile
    private var running = false

    @Volatile
    private var dataBytes = 0L
    private var started = false

    fun start(): Boolean {
        val format = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
        val info = DataLine.Info(TargetDataLine::class.java, format)
        if (!AudioSystem.isLineSupported(info)) return false
        val rec = try {
            AudioSystem.getLine(info) as TargetDataLine
        } catch (e: Exception) {
            return false
        }
        return try {
            rec.open(format)
            val f = RandomAccessFile(file, "rw")
            f.setLength(0)
            f.write(ByteArray(44))
            raf = f
            dataBytes = 0
            rec.start()
            line = rec
            running = true
            started = true
            thread = Thread {
                val buf = ByteArray(maxOf(rec.bufferSize, sampleRate / 10 * 2))
                try {
                    while (running) {
                        val n = rec.read(buf, 0, buf.size)
                        if (n > 0) {
                            f.write(buf, 0, n)
                            dataBytes += n
                        } else if (n < 0) {
                            break
                        }
                    }
                } catch (e: Exception) {
                    // 停止录音时流被关闭，忽略
                }
            }.also { it.start() }
            true
        } catch (e: Exception) {
            runCatching { rec.close() }
            false
        }
    }

    /** 停止录音并写入 WAV 头，返回时长（毫秒） */
    fun stop(): Long {
        if (!started) return 0L
        started = false
        running = false
        val rec = line
        runCatching { rec?.stop() }
        runCatching { thread?.join(1500) }
        runCatching { rec?.close() }
        line = null
        val f = raf
        val bytes = dataBytes
        if (f != null) {
            runCatching {
                f.seek(0)
                f.write(wavHeader(bytes))
                f.close()
            }
            raf = null
        }
        return (bytes * 1000L) / (sampleRate * 2L)
    }

    private fun wavHeader(dataLen: Long): ByteArray {
        val header = ByteArray(44)
        fun putStr(offset: Int, s: String) {
            for (i in s.indices) header[offset + i] = s[i].code.toByte()
        }
        fun putIntLE(offset: Int, v: Int) {
            header[offset] = (v and 0xff).toByte()
            header[offset + 1] = ((v shr 8) and 0xff).toByte()
            header[offset + 2] = ((v shr 16) and 0xff).toByte()
            header[offset + 3] = ((v shr 24) and 0xff).toByte()
        }
        fun putShortLE(offset: Int, v: Int) {
            header[offset] = (v and 0xff).toByte()
            header[offset + 1] = ((v shr 8) and 0xff).toByte()
        }
        val byteRate = sampleRate * 2
        putStr(0, "RIFF")
        putIntLE(4, (dataLen + 36).toInt())
        putStr(8, "WAVE")
        putStr(12, "fmt ")
        putIntLE(16, 16)
        putShortLE(20, 1)
        putShortLE(22, 1)
        putIntLE(24, sampleRate)
        putIntLE(28, byteRate)
        putShortLE(32, 2)
        putShortLE(34, 16)
        putStr(36, "data")
        putIntLE(40, dataLen.toInt())
        return header
    }
}
