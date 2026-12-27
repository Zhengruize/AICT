package com.aichat.terminal.platform

import com.aichat.terminal.tools.SvgRenderer
import org.apache.batik.anim.dom.SAXSVGDocumentFactory
import org.apache.batik.transcoder.TranscoderInput
import org.apache.batik.transcoder.TranscoderOutput
import org.apache.batik.transcoder.image.PNGTranscoder
import org.apache.batik.util.XMLResourceDescriptor
import org.w3c.dom.Document
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.Base64
import javax.imageio.ImageIO

/** 使用 Apache Batik 把 SVG 解析校验并离屏渲染为 PNG / BufferedImage。 */
class SvgRendererBatik : SvgRenderer {

    override fun sanitize(svgText: String): String {
        var s = svgText.trim()
        // 去掉模型可能包裹的 Markdown 代码围栏
        if (s.startsWith("```")) {
            s = s.removePrefix("```")
            val nl = s.indexOf('\n')
            if (nl >= 0) s = s.substring(nl + 1)
            if (s.trimEnd().endsWith("```")) s = s.trimEnd().dropLast(3)
            s = s.trim()
        }
        val start = s.indexOf("<svg")
        if (start > 0) s = s.substring(start)
        if (!s.contains("xmlns=", ignoreCase = true)) {
            s = s.replaceFirst(Regex("<svg", RegexOption.IGNORE_CASE), "<svg xmlns=\"http://www.w3.org/2000/svg\"")
        }
        return s
    }

    private fun parseDocument(svg: String): Document {
        val factory = SAXSVGDocumentFactory(XMLResourceDescriptor.getXMLParserClassName())
        return factory.createDocument(null, StringReader(svg))
    }

    override fun parse(svgText: String): Result<Unit> = runCatching {
        val s = sanitize(svgText)
        require(s.contains("<svg", ignoreCase = true)) { "不是有效的 SVG：缺少 <svg> 标签" }
        parseDocument(s)
        Unit
    }

    private fun dimensions(doc: Document): Pair<Float, Float> {
        val root = doc.documentElement
        var w = parseLength(root?.getAttribute("width"))
        var h = parseLength(root?.getAttribute("height"))
        if (w == null || h == null) {
            val vb = root?.getAttribute("viewBox")?.trim().orEmpty()
            if (vb.isNotEmpty()) {
                val parts = vb.split(Regex("[\\s,]+"))
                if (parts.size == 4) {
                    val vw = parts[2].toFloatOrNull()
                    val vh = parts[3].toFloatOrNull()
                    if (vw != null && vw > 0f) w = w ?: vw
                    if (vh != null && vh > 0f) h = h ?: vh
                }
            }
        }
        return (w ?: 800f) to (h ?: 600f)
    }

    private fun parseLength(raw: String?): Float? {
        val s = raw?.trim()?.lowercase().orEmpty()
        if (s.isEmpty() || s.endsWith("%")) return null
        val cleaned = s.removeSuffix("px").trim()
        val v = cleaned.toFloatOrNull() ?: return null
        return v.takeIf { it > 0f }
    }

    override fun render(svgText: String, maxWidth: Int, maxHeight: Int): Result<BufferedImage> = runCatching {
        val s = sanitize(svgText)
        require(s.contains("<svg", ignoreCase = true)) { "不是有效的 SVG：缺少 <svg> 标签" }
        val doc = parseDocument(s)
        val (dw, dh) = dimensions(doc)
        var scale = maxWidth.toFloat() / dw
        if (dh * scale > maxHeight) scale = maxHeight / dh
        scale = scale.coerceIn(0.15f, 3f)
        val w = (dw * scale).toInt().coerceAtLeast(1)
        val h = (dh * scale).toInt().coerceAtLeast(1)
        val transcoder = PNGTranscoder()
        transcoder.addTranscodingHint(PNGTranscoder.KEY_WIDTH, w.toFloat())
        transcoder.addTranscodingHint(PNGTranscoder.KEY_HEIGHT, h.toFloat())
        val baos = ByteArrayOutputStream()
        transcoder.transcode(TranscoderInput(doc), TranscoderOutput(baos))
        val decoded = ImageIO.read(ByteArrayInputStream(baos.toByteArray()))
            ?: throw IllegalStateException("SVG 渲染结果无法解码为图片")
        trimUniformBackground(toArgb(decoded))
    }

    override fun renderPngBase64(svgText: String, maxWidth: Int): Result<Triple<String, Int, Int>> = runCatching {
        val img = render(svgText, maxWidth).getOrThrow()
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        Triple(Base64.getEncoder().encodeToString(out.toByteArray()), img.width, img.height)
    }

    private fun toArgb(src: BufferedImage): BufferedImage {
        if (src.type == BufferedImage.TYPE_INT_ARGB) return src
        val out = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.drawImage(src, 0, 0, null)
        g.dispose()
        return out
    }

    /** 裁掉画布四周与角落背景同色的空白边距（透明画布、白底画布都适用）。 */
    private fun trimUniformBackground(src: BufferedImage, padPx: Int = 24): BufferedImage {
        val w = src.width
        val h = src.height
        if (w < 8 || h < 8) return src
        val corners = intArrayOf(
            src.getRGB(0, 0),
            src.getRGB(w - 1, 0),
            src.getRGB(0, h - 1),
            src.getRGB(w - 1, h - 1),
        )
        val bg = corners.toList().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return src
        val pixels = IntArray(w * h)
        src.getRGB(0, 0, w, h, pixels, 0, w)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (isBackgroundPixel(pixels[row + x], bg)) continue
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        if (maxX < minX || maxY < minY) return src
        val left = (minX - padPx).coerceAtLeast(0)
        val top = (minY - padPx).coerceAtLeast(0)
        val right = (maxX + padPx).coerceAtMost(w - 1)
        val bottom = (maxY + padPx).coerceAtMost(h - 1)
        val nw = right - left + 1
        val nh = bottom - top + 1
        if (w - nw <= 2 && h - nh <= 2) return src
        val out = BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.drawImage(src, -left, -top, null)
        g.dispose()
        return out
    }

    private fun isBackgroundPixel(p: Int, bg: Int): Boolean {
        val a = (p ushr 24) and 0xFF
        val ba = (bg ushr 24) and 0xFF
        if (a <= 4) return true
        if (kotlin.math.abs(a - ba) > 12) return false
        val r = (p ushr 16) and 0xFF
        val g = (p ushr 8) and 0xFF
        val b = p and 0xFF
        val br = (bg ushr 16) and 0xFF
        val bgG = (bg ushr 8) and 0xFF
        val bb = bg and 0xFF
        return kotlin.math.abs(r - br) <= 10 && kotlin.math.abs(g - bgG) <= 10 && kotlin.math.abs(b - bb) <= 10
    }
}
