package com.aichat.terminal

import com.aichat.terminal.platform.SvgRendererBatik
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SvgRendererBatikTest {
    private val renderer = SvgRendererBatik()

    private val sampleSvg = """
        <svg xmlns="http://www.w3.org/2000/svg" width="200" height="100" viewBox="0 0 200 100">
          <rect x="10" y="10" width="80" height="40" fill="#ff0000"/>
          <text x="110" y="40" font-size="16">AICT</text>
        </svg>
    """.trimIndent()

    @Test
    fun sanitizeStripsFencesAndAddsNamespace() {
        val fenced = "```svg\n<svg width=\"10\" height=\"10\"><rect width=\"10\" height=\"10\"/></svg>\n```"
        val cleaned = renderer.sanitize(fenced)
        assertTrue(cleaned.startsWith("<svg"))
        assertTrue(cleaned.contains("xmlns=\"http://www.w3.org/2000/svg\""))
        assertFalse(cleaned.contains("```"))
    }

    @Test
    fun parseRejectsInvalidSvg() {
        assertTrue(renderer.parse("<div>not svg</div>").isFailure)
        assertTrue(renderer.parse(sampleSvg).isSuccess)
    }

    @Test
    fun renderAndPngBase64() {
        val img = renderer.render(sampleSvg, 400).getOrThrow()
        assertTrue(img.width <= 400)
        assertTrue(img.height > 0)
        val (b64, w, h) = renderer.renderPngBase64(sampleSvg, 400).getOrThrow()
        assertTrue(b64.isNotEmpty())
        assertTrue(w > 0 && h > 0)
        assertEquals(img.width, w)
        assertEquals(img.height, h)
    }

    @Test
    fun renderScalesDownToMaxWidth() {
        val big = """<svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"><rect width="2000" height="1000" fill="#00ff00"/></svg>"""
        val img = renderer.render(big, 500).getOrThrow()
        assertTrue("宽度应被限制在 500 左右，实际 ${img.width}", img.width <= 500)
    }
}
