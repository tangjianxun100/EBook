/**
 * 网络章节正文净化：移除脚本/广告/提示等干扰节点，并将 HTML 转换为保留段落换行的纯文本。
 * 用于解决书源正文含 `<div id="center_tip">` 等标签或站方提示块影响阅读的问题；
 * 对已是纯文本的内容保持幂等，可安全用于新抓取正文与旧缓存正文的自愈。
 */
package com.tangjx.ebook.source

import org.jsoup.Jsoup
import org.jsoup.parser.Parser

/** 正文后处理器，统一输出适合分页阅读的纯文本。 */
object ContentSanitizer {

    /** 整体移除的干扰节点：脚本样式、弹窗与常见的提示/广告容器（含顶点小说的 #center_tip）。 */
    private val NOISE_SELECTOR = listOf(
        "script", "style", "iframe", "noscript", "form", "object", "embed",
        "#center_tip", ".center_tip", "#center_tip2", "#book_tip", "#content_tip",
        "#ad", ".ad", ".advert", ".banner"
    ).joinToString(",")

    /** 匹配任意 HTML 标签，用于判断内容是否为 HTML 片段。 */
    private val HTML_TAG = Regex("</?[a-zA-Z][^>]*>")
    private val BR_TAG = Regex("(?i)<br\\s*/?>")
    /** 块级元素闭合标签转换为换行，以保留段落结构。 */
    private val BLOCK_CLOSE = Regex(
        "(?i)</(p|div|li|tr|h[1-6]|blockquote|section|article|table|tbody|dl|dd|dt|pre)>"
    )

    /**
     * 净化正文：删除干扰节点、剥离 HTML 标签并保留段落换行。
     * 无 HTML 标签时仅规整空白，保证对纯文本幂等。
     */
    fun sanitize(raw: String): String {
        if (raw.isBlank()) return ""
        if (!HTML_TAG.containsMatchIn(raw)) return normalizeWhitespace(raw)
        val doc = Jsoup.parseBodyFragment(raw)
        doc.outputSettings().prettyPrint(false)
        doc.select(NOISE_SELECTOR).remove()
        val plain = doc.body().html()
            .replace(BR_TAG, "\n")
            .replace(BLOCK_CLOSE, "\n")
            .replace(HTML_TAG, "")
            .let { Parser.unescapeEntities(it, false) }
        return normalizeWhitespace(plain)
    }

    /** 将不换行空格与多余空白、连续空行规整为统一的段落间隔。 */
    private fun normalizeWhitespace(text: String): String = text
        .replace('\u00A0', ' ')
        .replace(Regex("[ \t]+"), " ")
        .replace(Regex(" *\n *"), "\n")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}
