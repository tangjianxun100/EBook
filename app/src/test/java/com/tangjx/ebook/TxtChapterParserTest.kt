/** [TxtChapterParser] 单元测试：验证中文分章、开篇处理、按字数切分与空文本。 */
package com.tangjx.ebook

import com.tangjx.ebook.data.local.TxtChapterParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TxtChapterParserTest {

    /** 正确识别「第X章」标题，且各章字符区间首尾相接覆盖全文。 */
    @Test
    fun parseChineseChapters() {
        val text = """
            第一章 初见
            这是第一章的内容。
            第二章 相逢
            这是第二章的内容。
            第三章 别离
            这是第三章的内容。
        """.trimIndent()
        val slices = TxtChapterParser.parse(text)
        assertEquals(3, slices.size)
        assertEquals("第一章 初见", slices[0].title)
        assertEquals("第二章 相逢", slices[1].title)
        assertEquals("第三章 别离", slices[2].title)
        assertEquals(0, slices[0].startOffset)
        assertEquals(text.length, slices[2].endOffset)
        assertTrue(slices[0].endOffset == slices[1].startOffset)
    }

    /** 首章标题前有较长正文时生成「开篇」章节。 */
    @Test
    fun parsePreambleBeforeFirstChapter() {
        val text = "很久以前有一座安静的小城，城中住着许多爱读书的人。".repeat(3) + "\n第一章 开始\n正文内容"
        val slices = TxtChapterParser.parse(text)
        assertEquals(2, slices.size)
        assertEquals("开篇", slices[0].title)
        assertEquals("第一章 开始", slices[1].title)
    }

    /** 无章节标题时按指定字数回退切分并覆盖全文。 */
    @Test
    fun splitBySizeWhenNoChapterHeading() {
        val text = "这是一段没有章节标题的长篇正文内容，用于验证自动切分逻辑。".repeat(200)
        val slices = TxtChapterParser.parse(text, fallbackChunkSize = 1000)
        assertTrue(slices.size >= 3)
        assertEquals("第 1 节", slices[0].title)
        assertEquals(0, slices[0].startOffset)
        assertEquals(text.length, slices.last().endOffset)
    }

    /** 空文本返回空章节列表。 */
    @Test
    fun parseEmptyText() {
        assertTrue(TxtChapterParser.parse("").isEmpty())
    }

    /** 按分章偏移截取的每章正文应非空，且顺序拼接后与原文完全一致（落库正文的正确性保证）。 */
    @Test
    fun sliceContentByOffsetsReconstructsOriginalText() {
        val text = """
            第一章 初见
            这是第一章的正文内容。
            第二章 相逢
            这是第二章的正文内容，长一些。
            第三章 别离
            这是第三章的正文内容。
        """.trimIndent()
        val slices = TxtChapterParser.parse(text)
        val rebuilt = StringBuilder()
        slices.forEach { slice ->
            val start = slice.startOffset.coerceIn(0, text.length)
            val end = slice.endOffset.coerceIn(start, text.length)
            val chapterContent = text.substring(start, end)
            assertTrue("每章正文不应为空：${slice.title}", chapterContent.isNotBlank())
            assertTrue("每章正文应包含章节标题：${slice.title}", chapterContent.contains(slice.title))
            rebuilt.append(chapterContent)
        }
        assertEquals(text, rebuilt.toString())
    }
}
