/** [BookSourceParser] 单元测试：验证「阅读」风格书源 JSON 的对象/数组解析与非法输入忽略。 */
package com.tangjx.ebook

import com.tangjx.ebook.source.BookSourceParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookSourceParserTest {

    /** 示例书源：规则数组以 || 连接，header 为 JSON 字符串，content 含清洗规则。 */
    private val sampleSource = """
        {
          "bookSourceName": "示例书源",
          "bookSourceUrl": "https://example.com",
          "enabled": true,
          "searchUrl": "https://example.com/search?q={{key}}&page={{page}}",
          "header": "{\"User-Agent\":\"Mozilla/5.0\"}",
          "ruleSearch": {
            "bookList": ["css:.book-item", "css:.result-item"],
            "name": "css:.title@text",
            "author": "css:.author@text",
            "bookUrl": "css:a@href"
          },
          "ruleBookInfo": {
            "intro": "css:#intro@text",
            "tocUrl": "css:.toc@href"
          },
          "ruleToc": {
            "chapterList": "css:.chapter",
            "chapterName": "css:a@text",
            "chapterUrl": "css:a@href"
          },
          "ruleContent": {
            "content": "css:#content@text##<br/>##\n"
          }
        }
    """.trimIndent()

    /** 单个书源对象应正确还原名称、搜索规则、正文清洗规则与请求头。 */
    @Test
    fun parseSingleSource() {
        val list = BookSourceParser.parse(sampleSource)
        assertEquals(1, list.size)
        val source = list[0]
        assertEquals("示例书源", source.name)
        assertEquals("https://example.com", source.url)
        assertTrue(source.enabled)
        assertEquals("css:.book-item||css:.result-item", source.ruleSearch.bookList)
        assertEquals("css:.title@text", source.ruleSearch.name)
        assertEquals("css:#content@text##<br/>##\n", source.ruleContent.content)
        assertEquals("Mozilla/5.0", source.headers["User-Agent"])
    }

    /** 书源数组应解析出全部有效条目。 */
    @Test
    fun parseSourceArray() {
        val array = "[ $sampleSource, $sampleSource ]"
        val list = BookSourceParser.parse(array)
        assertEquals(2, list.size)
    }

    /** 缺少站点地址或非法 JSON 的书源被忽略。 */
    @Test
    fun ignoreInvalidSource() {
        val list = BookSourceParser.parse("""[{"bookSourceName":"缺少地址"}]""")
        assertTrue(list.isEmpty())
        assertFalse(BookSourceParser.parse("not json").isNotEmpty())
    }
}
