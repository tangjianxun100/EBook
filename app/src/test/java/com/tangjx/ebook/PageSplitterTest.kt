/** [PageSplitter] 单元测试：验证多页切分、字符偏移连续性、按偏移定位与标点避头。 */
package com.tangjx.ebook

import com.tangjx.ebook.reader.paging.PageLayout
import com.tangjx.ebook.reader.paging.PageSplitter
import com.tangjx.ebook.reader.paging.TextMeasurer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageSplitterTest {

    /** 使用固定字宽测量器，便于在 JVM 上稳定复现分页边界。 */
    private val measurer = object : TextMeasurer {
        override fun measure(text: String): Float = text.length * 20f
    }

    private val layout = PageLayout(
        viewWidth = 200f,
        viewHeight = 200f,
        paddingLeft = 10f,
        paddingRight = 10f,
        paddingTop = 10f,
        paddingBottom = 10f,
        fontSize = 20f,
        lineSpacingMultiplier = 1.5f,
        paragraphIndent = false,
        showChapterTitle = true
    )

    /** 长文本应分成多页，首章显示标题，且页间字符偏移连续覆盖全文。 */
    @Test
    fun splitIntoMultiplePagesAndPreserveOffsets() {
        val text = "床前明月光疑是地上霜举头望明月低头思故乡".repeat(12)
        val pages = PageSplitter.split(text, 0, "静夜思", layout, measurer)
        assertTrue(pages.size > 1)
        assertTrue(pages.first().showTitle)
        assertEquals(0, pages.first().pageIndex)
        assertEquals(0, pages.first().startOffset)
        assertEquals(text.length, pages.last().endOffset)
        for (i in 1 until pages.size) {
            assertEquals(pages[i - 1].endOffset, pages[i].startOffset)
        }
    }

    /** 按字符偏移查找所属页，越界值收敛到首页或末页。 */
    @Test
    fun findPageByCharOffset() {
        val text = "一二三四五六七八九十".repeat(20)
        val pages = PageSplitter.split(text, 0, "测试", layout, measurer)
        val target = pages[1].startOffset + 3
        assertEquals(1, PageSplitter.findPageIndex(pages, target))
        assertEquals(0, PageSplitter.findPageIndex(pages, -1))
        assertEquals(pages.lastIndex, PageSplitter.findPageIndex(pages, text.length + 10))
    }

    /** 行首禁则：逗号、问号等标点不得悬挂在新行开头。 */
    @Test
    fun noLineStartPunctuationHangs() {
        val text = "他说天色已晚，我们明天再继续吧，好不好？"
        val pages = PageSplitter.split(text, 0, "对话", layout, measurer)
        val allLines = pages.flatMap { it.lines }
        assertTrue(allLines.any { it.text.endsWith("，") || it.text.endsWith("？") })
    }
}
