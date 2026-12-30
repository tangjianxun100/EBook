/** [BookSearcher] 单元测试：验证章内搜索命中位置/片段、跨章搜索与空关键字处理。 */
package com.tangjx.ebook

import com.tangjx.ebook.data.model.Chapter
import com.tangjx.ebook.reader.search.BookSearcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookSearcherTest {

    /** 章内搜索应返回所有命中位置，且 start/end 精确对应关键字、片段包含关键字。 */
    @Test
    fun searchInTextReturnsPositionsAndSnippets() {
        val text = "第一句提到的风，第二句的风又吹过。"
        val hits = BookSearcher.searchInText(text, "风", 2, "第二章")
        assertEquals(2, hits.size)
        assertEquals(2, hits[0].chapterIndex)
        assertEquals("第二章", hits[0].chapterTitle)
        assertTrue(text.substring(hits[0].start, hits[0].end) == "风")
        assertTrue(hits[0].snippet.contains("风"))
    }

    /** 全书搜索跨章节加载正文，仅返回含关键字的章节命中。 */
    @Test
    fun searchAcrossChapters() = runBlocking {
        val chapters = listOf(
            Chapter(bookId = 1, index = 0, title = "第一章", content = "春眠不觉晓"),
            Chapter(bookId = 1, index = 1, title = "第二章", content = "处处闻啼鸟，夜来风雨声"),
            Chapter(bookId = 1, index = 2, title = "第三章", content = "花落知多少")
        )
        val hits = BookSearcher.searchAcross(chapters, { it.content.orEmpty() }, "风")
        assertEquals(1, hits.size)
        assertEquals(1, hits[0].chapterIndex)
    }

    /** 空白关键字不产生命中结果。 */
    @Test
    fun emptyKeywordReturnsNoHits() {
        assertTrue(BookSearcher.searchInText("任意文本", "  ", 0, "标题").isEmpty())
    }
}
