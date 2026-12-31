/** JVM/Android 平台基于 Jsoup 的 HTML 干扰节点移除与实体反转义实现。 */
package com.tangjx.ebook.source

import org.jsoup.Jsoup
import org.jsoup.parser.Parser

/** 整体移除的干扰节点：脚本样式、弹窗与常见的提示/广告容器（含顶点小说的 #center_tip）。 */
private val NOISE_SELECTOR = listOf(
    "script", "style", "iframe", "noscript", "form", "object", "embed",
    "#center_tip", ".center_tip", "#center_tip2", "#book_tip", "#content_tip",
    "#ad", ".ad", ".advert", ".banner"
).joinToString(",")

actual fun stripNoiseNodes(html: String): String {
    val doc = Jsoup.parseBodyFragment(html)
    doc.outputSettings().prettyPrint(false)
    doc.select(NOISE_SELECTOR).remove()
    return doc.body().html()
}

actual fun unescapeHtml(text: String): String = Parser.unescapeEntities(text, false)
