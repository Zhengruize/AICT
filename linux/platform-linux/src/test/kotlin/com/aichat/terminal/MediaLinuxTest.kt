package com.aichat.terminal

import com.aichat.terminal.data.AttachmentType
import com.aichat.terminal.platform.MediaLinux
import kotlinx.coroutines.runBlocking
import org.bytedeco.javacv.FFmpegFrameRecorder
import org.bytedeco.javacv.Java2DFrameConverter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import javax.imageio.ImageIO

class MediaLinuxTest {
    private lateinit var root: File
    private lateinit var dir: File
    private val media = MediaLinux()

    @Before
    fun setUp() {
        root = Files.createTempDirectory("aict-media-test").toFile()
        dir = File(root, "attachments").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun importImageResizesAndCompressesToJpeg() = runBlocking {
        val src = File(root, "large.png")
        val img = BufferedImage(2600, 1200, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = Color(10, 120, 200, 128)
        g.fillRect(0, 0, img.width, img.height)
        g.dispose()
        ImageIO.write(img, "png", src)

        val att = media.importImage(src.toPath(), dir).getOrThrow()
        assertEquals(AttachmentType.IMAGE, att.type)
        assertEquals("image/jpeg", att.mime)
        assertEquals("large.jpg", att.name)
        assertTrue(File(att.path).isFile)
        assertEquals(2048, maxOf(att.width ?: 0, att.height ?: 0))
        val decoded = ImageIO.read(File(att.path))
        assertNotNull(decoded)
        assertEquals(att.width, decoded.width)
        assertEquals(att.height, decoded.height)
        assertFalse("JPEG 不应带透明度", decoded.colorModel.hasAlpha())
    }

    @Test
    fun importTextTruncatesAtLimit() = runBlocking {
        val src = File(root, "big.txt")
        src.writeText("a".repeat(MediaLinux.MAX_TEXT_BYTES + 100))
        val att = media.importText(src.toPath(), dir).getOrThrow()
        assertEquals(AttachmentType.TEXT, att.type)
        assertTrue(att.text!!.endsWith("…（文件过长，已截断）"))
        assertTrue(att.sizeBytes!! <= MediaLinux.MAX_TEXT_BYTES.toLong())
    }

    @Test
    fun importPdfCopiesFile() = runBlocking {
        val src = File(root, "doc.pdf")
        src.writeBytes(ByteArray(1024) { it.toByte() })
        val att = media.importPdf(src.toPath(), dir).getOrThrow()
        assertEquals(AttachmentType.PDF, att.type)
        assertEquals("doc.pdf", att.name)
        assertEquals(1024L, att.sizeBytes)
        assertTrue(File(att.path).isFile)
    }

    @Test
    fun importAudioRejectsUnsupportedExtensionAndReadsWavDuration() = runBlocking {
        val bad = File(root, "voice.ogg").apply { writeBytes(ByteArray(64)) }
        assertTrue(media.importAudio(bad.toPath(), dir).isFailure)

        // 生成 1 秒 16kHz 16bit 单声道静音 WAV
        val wav = File(root, "tone.wav")
        val dataLen = 16000 * 2
        RandomAccessFile(wav, "rw").use { f ->
            f.setLength(0)
            f.write(wavHeader(dataLen, 16000))
            f.write(ByteArray(dataLen))
        }
        val att = media.importAudio(wav.toPath(), dir).getOrThrow()
        assertEquals(AttachmentType.AUDIO, att.type)
        assertEquals("audio/wav", att.mime)
        assertTrue("WAV 时长应约为 1000ms，实际 ${att.durationMs}", (att.durationMs ?: 0L) in 900L..1100L)
    }

    @Test
    fun importVideoRejectsNonMp4() = runBlocking {
        val bad = File(root, "clip.mkv").apply { writeBytes(ByteArray(64)) }
        assertTrue(media.importVideo(bad.toPath(), dir).isFailure)
    }

    @Test
    fun importVideoReadsMp4Duration() = runBlocking {
        val mp4 = createSampleMp4(File(root, "clip.mp4"))
        val att = media.importVideo(mp4.toPath(), dir).getOrThrow()
        assertEquals(AttachmentType.VIDEO, att.type)
        assertEquals("video/mp4", att.mime)
        assertEquals("clip.mp4", att.name)
        assertTrue("MP4 时长应约为 1000ms，实际 ${att.durationMs}", att.durationMs in 600L..1400L)
        assertTrue(File(att.path).isFile)
    }

    private fun createSampleMp4(file: File): File {
        val recorder = FFmpegFrameRecorder(file, 64, 64)
        recorder.format = "mp4"
        recorder.videoCodec = org.bytedeco.ffmpeg.global.avcodec.AV_CODEC_ID_MPEG4
        recorder.frameRate = 10.0
        recorder.setVideoBitrate(200_000)
        recorder.start()
        try {
            val converter = Java2DFrameConverter()
            val img = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
            val g = img.createGraphics()
            g.color = Color(40, 120, 200)
            g.fillRect(0, 0, 64, 64)
            g.dispose()
            repeat(10) { recorder.record(converter.convert(img)) }
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
        return file
    }

    private fun wavHeader(dataLen: Int, sampleRate: Int): ByteArray {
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
        putStr(0, "RIFF")
        putIntLE(4, dataLen + 36)
        putStr(8, "WAVE")
        putStr(12, "fmt ")
        putIntLE(16, 16)
        putShortLE(20, 1)
        putShortLE(22, 1)
        putIntLE(24, sampleRate)
        putIntLE(28, sampleRate * 2)
        putShortLE(32, 2)
        putShortLE(34, 16)
        putStr(36, "data")
        putIntLE(40, dataLen)
        return header
    }
}
