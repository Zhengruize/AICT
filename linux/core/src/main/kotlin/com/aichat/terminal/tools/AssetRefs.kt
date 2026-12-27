package com.aichat.terminal.tools

/** 素材编号与草稿内素材引用的统一格式。 */
object AssetRefs {
    const val SCHEME = "asset://"

    /** 例如 svg_001_01 / chart_004_03：前缀_轮数(3位)_本轮第几个(2位) */
    fun formatId(kind: String, round: Int, seqInRound: Int): String =
        "${kind}_${round.toString().padStart(3, '0')}_${seqInRound.toString().padStart(2, '0')}"

    /** 草稿中插入的素材引用，Markdown 渲染前会解析为图片。 */
    val MARKER_RE = Regex("!\\[[^\\]\\n]*\\]\\(asset://([A-Za-z0-9_\\-]+)\\)")

    fun marker(title: String, assetId: String): String {
        val safeTitle = title.replace("[", "［").replace("]", "］").replace("\n", " ").trim()
        return "![${safeTitle.ifBlank { assetId }}]($SCHEME$assetId)"
    }

    fun extractIds(text: String): List<String> = MARKER_RE.findAll(text).map { it.groupValues[1] }.toList()
}
