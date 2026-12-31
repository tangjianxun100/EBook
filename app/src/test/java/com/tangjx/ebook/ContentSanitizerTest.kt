/** [ContentSanitizer] 单元测试：覆盖提示块/脚本移除、段落换行与幂等性。 */
package com.tangjx.ebook

import com.tangjx.ebook.source.ContentSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ContentSanitizerTest {

    /** 顶点小说正文中的 #center_tip 提示块与脚本应被移除，段落与换行保留。 */
    @Test
    fun removesTipBlocksAndHtmlTags() {
        val raw = """
            <div id="content">
              <p>第一章 诡秘之主</p>
              <p>他睁开眼，四周一片昏暗。<br/>墙上的钟摆滴答作响。</p>
              <div id="center_tip"><b style="color:red;">请记住本站域名 www.23uswx.la</b></div>
              <script>alert('ad')</script>
              <p>第二段正文。</p>
            </div>
        """.trimIndent()
        val clean = ContentSanitizer.sanitize(raw)
        assertFalse(clean.contains("<"))
        assertFalse(clean.contains("center_tip"))
        assertFalse(clean.contains("请记住本站域名"))
        assertFalse(clean.contains("alert"))
        assertEquals("第一章 诡秘之主\n\n他睁开眼，四周一片昏暗。\n墙上的钟摆滴答作响。\n\n第二段正文。", clean)
    }

    /** 纯文本输入不应被破坏，且净化操作幂等。 */
    @Test
    fun pureTextIsIdempotent() {
        val text = "第一章 诡秘之主\n\n他睁开眼，四周一片昏暗。\n\n第二段正文。"
        assertEquals(text, ContentSanitizer.sanitize(text))
        assertEquals(text, ContentSanitizer.sanitize(ContentSanitizer.sanitize(text)))
    }
}
