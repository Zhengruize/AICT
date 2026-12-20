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
        bmp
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
