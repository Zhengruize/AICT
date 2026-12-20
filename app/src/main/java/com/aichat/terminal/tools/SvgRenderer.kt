package com.aichat.terminal.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.util.Base64
import com.caverock.androidsvg.SVG
import java.io.ByteArrayOutputStream

/** 使用 AndroidSVG 把 SVG 渲染为位图（界面显示与 view-assets 共用） */
object SvgRenderer {

    fun sanitize(svgText: String): String {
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

    fun parse(svgText: String): Result<SVG> = runCatching {
        val s = sanitize(svgText)
        require(s.contains("<svg", ignoreCase = true)) { "不是有效的 SVG：缺少 <svg> 标签" }
        SVG.getFromString(s)
    }

    private fun dimensions(svg: SVG): Pair<Float, Float> {
        var w = svg.documentWidth
        var h = svg.documentHeight
        if (w <= 0f || h <= 0f) {
            w = 800f
            h = 600f
        }
        return w to h
    }

    fun render(svgText: String, maxWidth: Int = 1000, maxHeight: Int = 2200): Result<Bitmap> = runCatching {
        val svg = parse(svgText).getOrThrow()
        val (dw, dh) = dimensions(svg)
        var scale = maxWidth.toFloat() / dw
        if (dh * scale > maxHeight) scale = maxHeight / dh
        scale = scale.coerceIn(0.15f, 3f)
        val w = (dw * scale).toInt().coerceAtLeast(1)
        val h = (dh * scale).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        svg.renderToCanvas(canvas, RectF(0f, 0f, w.toFloat(), h.toFloat()))
        trimUniformBackground(bmp)
    }

    /**
     * 裁掉画布四周与角落背景同色的空白边距（透明画布、白底画布都适用），
     * 避免模型给出的 SVG 画布远大于实际内容时界面出现大片空白。
     * 若四角背景不一致或几乎没有可裁边距，原样返回。
     */
    private fun trimUniformBackground(src: Bitmap, padPx: Int = 24): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 8 || h < 8) return src
        val corners = intArrayOf(
            src.getPixel(0, 0),
            src.getPixel(w - 1, 0),
            src.getPixel(0, h - 1),
            src.getPixel(w - 1, h - 1),
        )
        val bg = corners.toList().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return src
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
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
        val out = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, -left.toFloat(), -top.toFloat(), null)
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

    /** 渲染并编码为 PNG base64，返回（base64, 宽, 高） */
    fun renderPngBase64(svgText: String, maxWidth: Int = 1000): Result<Triple<String, Int, Int>> = runCatching {
        val bmp = render(svgText, maxWidth).getOrThrow()
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        Triple(b64, bmp.width, bmp.height)
    }
}
