/**
 * 本地 txt 智能分章模块：通过中文/英文章节标题正则切分正文；若无章节标题，
 * 则按固定字数分段并尽量对齐段落边界，保证每章字符偏移连续覆盖全文。
 */
package com.tangjx.ebook.data.local

/** 一个章节在全文中的字符区间 [startOffset, endOffset)。 */
data class ChapterSlice(
    val title: String,
    val startOffset: Int,
    val endOffset: Int
)

/** txt 正文分章器。 */
object TxtChapterParser {

    // 依次匹配：中文「第X章/回/卷…」、英文「Chapter N」、序章/楔子/番外等特殊标题
    private val chapterPatterns = listOf(
        Regex("""^\s*第[0-9零一二三四五六七八九十百千万两〇Oo]{1,12}[章节回卷集篇部](?:[\s：:、.．\-—]?.*)?$"""),
        Regex("""^\s*(?:Chapter|CHAPTER)\s+\d+(?:[\s：:、.．\-—]?.*)?$"""),
        Regex("""^\s*(?:序章|序言|前言|楔子|引子|尾声|后记|番外(?:\s*[0-9一二三四五六七八九十]+)?)(?:[\s：:、.．\-—]?.*)?$""")
    )

    private const val MAX_TITLE_LENGTH = 60
    private const val MIN_PREAMBLE_LENGTH = 30

    /**
     * 将全文切分为章节区间。
     * @param fallbackChunkSize 未识别到章节标题时的每段字数
     */
    fun parse(text: String, fallbackChunkSize: Int = 4000): List<ChapterSlice> {
        if (text.isEmpty()) return emptyList()

        // 逐行扫描，记录所有命中章节标题的行首偏移与标题文本
        val matches = mutableListOf<Pair<Int, String>>()
        var lineStart = 0
        var lineEnd = 0
        val length = text.length

        while (lineStart <= length) {
            while (lineEnd < length && text[lineEnd] != '\n') lineEnd++
            val line = text.substring(lineStart, lineEnd).trimEnd('\r')
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && trimmed.length <= MAX_TITLE_LENGTH &&
                chapterPatterns.any { it.matches(trimmed) }
            ) {
                matches.add(lineStart to trimmed)
            }
            if (lineEnd >= length) break
            lineStart = lineEnd + 1
            lineEnd = lineStart
        }

        if (matches.isEmpty()) return splitBySize(text, fallbackChunkSize)

        val slices = mutableListOf<ChapterSlice>()
        // 首章标题之前若有较长正文，单独作为「开篇」
        if (matches.first().first > MIN_PREAMBLE_LENGTH) {
            slices.add(ChapterSlice("开篇", 0, matches.first().first))
        }
        for (i in matches.indices) {
            val start = matches[i].first
            val end = if (i + 1 < matches.size) matches[i + 1].first else length
            slices.add(ChapterSlice(matches[i].second, start, end))
        }
        return slices
    }

    /** 无章节标题时按字数切分，并在切点附近寻找换行以尽量不截断段落。 */
    private fun splitBySize(text: String, chunkSize: Int): List<ChapterSlice> {
        val size = chunkSize.coerceAtLeast(500)
        val slices = mutableListOf<ChapterSlice>()
        var index = 0
        var number = 1
        while (index < text.length) {
            val end = minOf(index + size, text.length)
            val adjustedEnd = if (end < text.length) findParagraphBoundary(text, end) else end
            slices.add(ChapterSlice("第 $number 节", index, adjustedEnd))
            index = adjustedEnd
            number++
        }
        return slices
    }

    /** 在 from 之后的 400 字符内查找下一个换行作为段落边界，避免超出则原地切分。 */
    private fun findParagraphBoundary(text: String, from: Int): Int {
        val newline = text.indexOf('\n', from)
        val next = if (newline in (from + 1)..(from + 400)) newline + 1 else from
        return next.coerceAtLeast(from + 1).coerceAtMost(text.length)
    }
}
