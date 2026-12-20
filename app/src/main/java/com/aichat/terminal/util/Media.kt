package com.aichat.terminal.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.provider.OpenableColumns
import com.aichat.terminal.data.Attachment
import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.data.newId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile

object Media {
    const val MAX_IMAGE_DIM = 2048
    const val MAX_PDF_BYTES = 20L * 1024 * 1024
    const val MAX_AUDIO_BYTES = 25L * 1024 * 1024
    const val MAX_VIDEO_BYTES = 30L * 1024 * 1024
    const val MAX_TEXT_BYTES = 600_000

    // ---------------- 导入 ----------------

    suspend fun importImage(context: Context, uri: Uri, dir: File): Result<Attachment> =
        withContext(Dispatchers.IO) {
            val out = File(dir, "img_${newId()}.jpg")
            runCatching {
                val original = displayName(context, uri) ?: "image.jpg"
                val bitmap = decodeBitmap(context, uri, MAX_IMAGE_DIM)
                    ?: throw IllegalStateException("无法解码图片")
                val w = bitmap.width
                val h = bitmap.height
                FileOutputStream(out).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 88, fos)
                }
                runCatching { bitmap.recycle() }
                Attachment(
                    type = AttachmentType.IMAGE,
                    name = original.substringBeforeLast('.').ifBlank { "image" } + ".jpg",
                    mime = "image/jpeg",
                    path = out.absolutePath,
                    sizeBytes = out.length(),
                    width = w,
                    height = h,
                )
            }.onFailure { out.delete() }
        }

    suspend fun importPdf(context: Context, uri: Uri, dir: File): Result<Attachment> =
        withContext(Dispatchers.IO) {
            val out = File(dir, "pdf_${newId()}.pdf")
            runCatching {
                val name = displayName(context, uri) ?: "document.pdf"
                val size = copyUri(context, uri, out, MAX_PDF_BYTES) { "PDF 超过 20MB 限制" }
                Attachment(
                    type = AttachmentType.PDF,
                    name = if (name.lowercase().endsWith(".pdf")) name else "$name.pdf",
                    mime = "application/pdf",
                    path = out.absolutePath,
                    sizeBytes = size,
                )
            }.onFailure { out.delete() }
        }

    suspend fun importText(context: Context, uri: Uri, dir: File): Result<Attachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                val name = displayName(context, uri) ?: "file.txt"
                val bytes = context.contentResolver.openInputStream(uri)?.use { readLimited(it, MAX_TEXT_BYTES) }
                    ?: throw IllegalStateException("无法打开文件")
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

    suspend fun importAudio(context: Context, uri: Uri, dir: File): Result<Attachment> =
        withContext(Dispatchers.IO) {
            val placeholder = File(dir, "audio_${newId()}.wav")
            runCatching {
                val name = displayName(context, uri) ?: "audio.wav"
                val mime = (context.contentResolver.getType(uri) ?: "").lowercase()
                val lower = name.lowercase()
                val isMp3 = mime.contains("mpeg") || mime.contains("mp3") || lower.endsWith(".mp3")
                val isWav = mime.contains("wav") || lower.endsWith(".wav")
                if (!isMp3 && !isWav) {
                    throw IllegalStateException("仅支持 WAV / MP3 音频文件；其他格式请先用“录音”功能录制 WAV")
                }
                val out = if (isMp3) File(dir, "audio_${newId()}.mp3") else placeholder
                val size = copyUri(context, uri, out, MAX_AUDIO_BYTES) { "音频超过 25MB 限制" }
                Attachment(
                    type = AttachmentType.AUDIO,
                    name = name,
                    mime = if (isMp3) "audio/mpeg" else "audio/wav",
                    path = out.absolutePath,
                    sizeBytes = size,
                    durationMs = mediaDuration(out.absolutePath),
                )
            }.onFailure { placeholder.delete() }
        }

    suspend fun importVideo(context: Context, uri: Uri, dir: File): Result<Attachment> =
        withContext(Dispatchers.IO) {
            val out = File(dir, "video_${newId()}.mp4")
            runCatching {
                val name = displayName(context, uri) ?: "video.mp4"
                val mime = (context.contentResolver.getType(uri) ?: "").lowercase()
                if (!(mime.contains("mp4") || name.lowercase().endsWith(".mp4"))) {
                    throw IllegalStateException("目前仅支持 MP4 视频（以 video_url Data URI 原生发送）")
                }
                val size = copyUri(context, uri, out, MAX_VIDEO_BYTES) { "视频超过 30MB 限制" }
                Attachment(
                    type = AttachmentType.VIDEO,
                    name = name,
                    mime = "video/mp4",
                    path = out.absolutePath,
                    sizeBytes = size,
                    durationMs = mediaDuration(out.absolutePath),
                )
            }.onFailure { out.delete() }
        }

    suspend fun importRecording(file: File, dir: File, durationMs: Long): Result<Attachment> =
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

    // ---------------- 读取 ----------------

    fun displayName(context: Context, uri: Uri): String? {
        return try {
            if (uri.scheme == "file") {
                File(uri.path ?: "").name
            } else {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun copyUri(context: Context, uri: Uri, out: File, limit: Long, tooLargeMessage: () -> String): Long {
        var total = 0L
        val input = context.contentResolver.openInputStream(uri) ?: throw IllegalStateException("无法打开文件")
        input.use { ins ->
            FileOutputStream(out).use { fos ->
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

    fun mediaDuration(path: String): Long = runCatching {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(path)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            mmr.release()
        }
    }.getOrDefault(0L)

    // ---------------- 图片解码 ----------------

    fun decodeBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var bmp = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null

            val orientation = runCatching {
                context.contentResolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            }
            if (!matrix.isIdentity) {
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
            }
            val maxSide = maxOf(bmp.width, bmp.height)
            if (maxSide > maxDim) {
                val scale = maxDim.toFloat() / maxSide
                bmp = Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * scale).toInt().coerceAtLeast(1),
                    (bmp.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            }
            flattenAlpha(bmp)
        } catch (e: Throwable) {
            null
        }
    }

    private fun flattenAlpha(bmp: Bitmap): Bitmap {
        if (!bmp.hasAlpha()) return bmp
        return try {
            val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(bmp, 0f, 0f, null)
            out
        } catch (e: Throwable) {
            bmp
        }
    }

    fun loadThumbnail(path: String, maxDim: Int = 480): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
            sample *= 2
        }
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}

/** 16kHz 单声道 16bit PCM WAV 录音器（OpenAI input_audio 只接受 wav / mp3） */
class WavRecorder(private val file: File, private val sampleRate: Int = 16000) {
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    private var raf: RandomAccessFile? = null

    @Volatile
    private var running = false

    @Volatile
    private var dataBytes = 0L
    private var started = false

    fun start(): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return false
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 4,
            )
        } catch (e: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            return false
        }
        return try {
            val f = RandomAccessFile(file, "rw")
            f.setLength(0)
            f.write(ByteArray(44))
            raf = f
            dataBytes = 0
            rec.startRecording()
            record = rec
            running = true
            started = true
            thread = Thread {
                val buf = ByteArray(minBuf * 2)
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
                    // ignore
                }
            }.also { it.start() }
            true
        } catch (e: Exception) {
            runCatching { rec.release() }
            false
        }
    }

    /** 停止录音并写入 WAV 头，返回时长（毫秒） */
    fun stop(): Long {
        if (!started) return 0L
        started = false
        running = false
        val rec = record
        runCatching { rec?.stop() }
        runCatching { thread?.join(1500) }
        runCatching { rec?.release() }
        record = null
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
