/**
 * 分页核心算法：先将章节正文按版面宽度折成文字行，再按每页可容纳行数组装成页。
 * 处理中文标点避头尾、段落首行缩进与空行压缩，并保证各行/各页的字符偏移连续。
 */
package com.tangjx.ebook.reader.paging

object PageSplitter {

    // 禁止出现在行首的标点（避头）
    private val NO_LINE_START = setOf(
        '，', '。', '、', '；', '：', '！', '？', '》', '」', '』', '】', '）',
        '…', '—', '·', '％', ',', '.', '!', '?', ')', ']', '}', '：', '；'
    )
    // 禁止出现在行尾的括号/引号（避尾）
    private val NO_LINE_END = setOf(
        '（', '《', '「', '『', '【', '(', '[', '{'
    )

    /**
     * 将正文切分为页。
     * @param capacity 由正文可用高度与行高推算的每页行数
     */
    fun split(
        text: String,
        chapterIndex: Int,
        chapterTitle: String,
        layout: PageLayout,
        measurer: TextMeasurer
    ): List<ReaderPage> {
        val capacity = maxOf(1, (layout.contentHeight / layout.lineHeight).toInt())
        val indentWidth = if (layout.paragraphIndent) measurer.measure("　　") else 0f
        val rawLines = buildRawLines(text, layout, measurer, indentWidth)
        val pages = mutableListOf<ReaderPage>()

        var lineIndex = 0
        var pageIndex = 0
        // 即使正文为空也生成一页，保证阅读器始终有可绘制内容
        while (lineIndex < rawLines.size || pages.isEmpty()) {
            val end = minOf(lineIndex + capacity, rawLines.size)
            val slice = rawLines.subList(lineIndex, end)
            val showTitle = pageIndex == 0 && layout.showChapterTitle
            val titleOffset = if (showTitle) layout.titleHeight else 0f
            val lines = slice.mapIndexed { idx, raw ->
                val top = layout.paddingTop + titleOffset + idx * layout.lineHeight
                TextLine(
                    text = raw.text,
                    startOffset = raw.startOffset,
                    endOffset = raw.endOffset,
                    top = top,
                    baseline = top + (layout.lineHeight + layout.fontSize) / 2f,
                    indent = raw.indent
                )
            }
            pages.add(
                ReaderPage(
                    chapterIndex = chapterIndex,
                    chapterTitle = chapterTitle,
                    pageIndex = pageIndex,
                    lines = lines,
                    startOffset = slice.firstOrNull()?.startOffset ?: 0,
                    endOffset = slice.lastOrNull()?.endOffset ?: 0,
                    showTitle = showTitle
                )
            )
            if (end >= rawLines.size) break
            lineIndex = end
            pageIndex++
        }
        return pages
    }

    /** 折行过程中的中间行结构。 */
    private data class RawLine(val text: String, val startOffset: Int, val endOffset: Int, val indent: Float)

    /** 按字符逐个累积宽度折行，处理避头尾标点、段落缩进与连续空行限制。 */
    private fun buildRawLines(
        text: String,
        layout: PageLayout,
        measurer: TextMeasurer,
        indentWidth: Float
    ): List<RawLine> {
        val lines = mutableListOf<RawLine>()
        val current = StringBuilder()
        var lineStart = 0
        var lineWidth = 0f
        var paragraphStart = true
        var pos = 0
        var blankCount = 0

        /** 提交当前行并重置累积状态，同时将下一行起点设为该行结束偏移。 */
        fun flush(endOffset: Int, indent: Float) {
            val content = current.toString()
            if (content.isBlank()) {
                // 连续空行最多保留一个，避免正文中的多余空行浪费版面
                if (blankCount < 1 && lines.isNotEmpty()) {
                    lines.add(RawLine("", endOffset, endOffset, 0f))
                    blankCount++
                }
            } else {
                blankCount = 0
                lines.add(RawLine(content, lineStart, endOffset, indent))
            }
            current.clear()
            lineWidth = 0f
            lineStart = endOffset
        }

        while (pos < text.length) {
            val ch = text[pos]
            if (ch == '\r') {
                pos++
                continue
            }
            if (ch == '\n') {
                flush(pos, 0f)
                paragraphStart = true
                pos++
                continue
            }

            val indent = if (paragraphStart && current.isEmpty()) indentWidth else 0f
            val charWidth = measurer.measure(ch.toString())
            if (lineWidth + indent + charWidth > layout.contentWidth && current.isNotEmpty()) {
                when {
                    // 行首禁则：标点即使超宽也强行留在当前行
                    ch in NO_LINE_START -> {
                        current.append(ch)
                        lineWidth += charWidth
                        pos++
                    }

                    // 行尾禁则：把左括号弹到下一行，与当前字符一起起始
                    current.last() in NO_LINE_END -> {
                        val popped = current.deleteCharAt(current.length - 1)
                        val poppedWidth = measurer.measure(popped.toString())
                        flush(pos - 1, indent)
                        current.append(popped).append(ch)
                        lineStart = pos - 1
                        lineWidth = poppedWidth + charWidth
                        paragraphStart = false
                        pos++
                    }

                    else -> {
                        flush(pos, indent)
                        paragraphStart = false
                    }
                }
            } else {
                current.append(ch)
                lineWidth += charWidth
                pos++
            }
        }
        flush(text.length, 0f)
        return lines
    }

    /** 根据字符偏移定位所属页，供搜索跳转与进度恢复使用。 */
    fun findPageIndex(pages: List<ReaderPage>, charOffset: Int): Int {
        if (pages.isEmpty()) return 0
        for (i in pages.indices) {
            val page = pages[i]
            if (charOffset >= page.startOffset && charOffset < page.endOffset) return i
        }
        return if (charOffset <= pages.first().startOffset) 0 else pages.lastIndex
    }
}
