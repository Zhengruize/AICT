package com.aichat.terminal.tools

import java.awt.image.BufferedImage

/**
 * SVG 校验与离屏渲染接口（core 定义，Linux 实现见 platform-linux，基于 Apache Batik）。
 */
interface SvgRenderer {
    fun sanitize(svgText: String): String
    fun parse(svgText: String): Result<Unit>
    fun render(svgText: String, maxWidth: Int = 1000, maxHeight: Int = 2200): Result<BufferedImage>

    /** 渲染并编码为 PNG base64，返回（base64, 宽, 高）。 */
    fun renderPngBase64(svgText: String, maxWidth: Int = 1000): Result<Triple<String, Int, Int>>
}
