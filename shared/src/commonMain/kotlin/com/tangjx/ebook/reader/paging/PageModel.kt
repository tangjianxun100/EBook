/**
 * 分页排版的数据模型：描述版面尺寸、行位置与单页内容，
 * 由 [PageSplitter] 生成，供 [com.tangjx.ebook.reader.ReaderPageView] 绘制。
 */
package com.tangjx.ebook.reader.paging

/** 文本宽度测量接口，便于在单元测试中注入固定宽度测量器。 */
interface TextMeasurer {
    fun measure(text: String): Float
}

/** 版面布局参数，派生出正文可用宽高、行高、标题与页脚高度。 */
data class PageLayout(
    val viewWidth: Float,
    val viewHeight: Float,
    val paddingLeft: Float,
    val paddingRight: Float,
    val paddingTop: Float,
    val paddingBottom: Float,
    val fontSize: Float,
    val lineSpacingMultiplier: Float,
    val paragraphIndent: Boolean,
    val showChapterTitle: Boolean
) {
    val contentWidth: Float get() = (viewWidth - paddingLeft - paddingRight).coerceAtLeast(40f)
    val lineHeight: Float get() = fontSize * lineSpacingMultiplier
    val footerHeight: Float get() = 28f
    val titleHeight: Float get() = fontSize * 2.2f + 12f
    val contentHeight: Float
        get() = (viewHeight - paddingTop - paddingBottom - footerHeight -
            if (showChapterTitle) titleHeight else 0f).coerceAtLeast(lineHeight)
}

/** 单条排版后的文字行，记录原文字符区间与屏幕坐标。 */
data class TextLine(
    val text: String,
    val startOffset: Int,
    val endOffset: Int,
    val top: Float,
    val baseline: Float,
    val indent: Float = 0f
)

/** 一页内容，包含若干文字行及整页对应的字符区间 [startOffset, endOffset)。 */
data class ReaderPage(
    val chapterIndex: Int,
    val chapterTitle: String,
    val pageIndex: Int,
    val lines: List<TextLine>,
    val startOffset: Int,
    val endOffset: Int,
    val showTitle: Boolean
)
