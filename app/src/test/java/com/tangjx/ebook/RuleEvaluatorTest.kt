/** [RuleEvaluator] 单元测试：覆盖 CSS/XPath/JSONPath/JS 规则、清洗替换与模板填充。 */
package com.tangjx.ebook

import com.tangjx.ebook.source.RuleContext
import com.tangjx.ebook.source.RuleEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEvaluatorTest {

    private val html = """
        <div class="item"><a class="title" href="/book/1">三体</a><span class="author">刘慈欣</span></div>
        <div class="item"><a class="title" href="https://example.com/book/2">活着</a><span class="author">余华</span></div>
    """.trimIndent()

    private val ctx = RuleContext(
        url = "https://example.com/search?q=test",
        baseUrl = "https://example.com"
    )

    /** CSS 选择器应定位全部节点，并提取文本与相对链接（解析为绝对地址）。 */
    @Test
    fun cssRulesExtractNodesAndFields() {
        val nodes = RuleEvaluator.selectNodes(html, "css:.item", ctx)
        assertEquals(2, nodes.size)
        assertEquals("三体", RuleEvaluator.evaluate(nodes[0], "css:.title@text", ctx))
        assertEquals("刘慈欣", RuleEvaluator.evaluate(nodes[0], "css:.author@text", ctx))
        val href = RuleEvaluator.evaluate(nodes[0], "css:.title@href", ctx)
        assertEquals("https://example.com/book/1", RuleEvaluator.resolveUrl(href, ctx.url))
    }

    /** XPath 选择器定位节点后仍可用 CSS 规则提取字段。 */
    @Test
    fun xpathRulesExtractNodes() {
        val nodes = RuleEvaluator.selectNodes(html, "xpath://div[@class='item']", ctx)
        assertEquals(2, nodes.size)
        assertEquals("三体", RuleEvaluator.evaluate(nodes[0], "css:.title@text", ctx))
    }

    /** JSONPath 规则从 JSON 文本选出节点并读取各字段。 */
    @Test
    fun jsonPathRulesExtractFields() {
        val json = """{"books":[{"name":"活着","author":"余华","url":"/book/2"}]}"""
        val nodes = RuleEvaluator.selectNodes(json, "json:$.books[*]", ctx)
        assertEquals(1, nodes.size)
        assertEquals("活着", RuleEvaluator.evaluate(nodes[0], "json:$.name", ctx))
        assertEquals("余华", RuleEvaluator.evaluate(nodes[0], "json:$.author", ctx))
    }

    /** 验证 `##正则##替换` 清洗与 js:result 脚本求值。 */
    @Test
    fun jsRuleAndCleanup() {
        val result = RuleEvaluator.evaluateFromInput(
            "<div id='c'>正文<br/>第二段</div>",
            "css:#c@html##<br/>##\n",
            ctx
        )
        assertTrue(result.contains("正文"))
        assertTrue(result.contains("第二段"))
        val jsResult = RuleEvaluator.evaluateFromInput("旧标题", "js:result.replace('旧','新')", ctx)
        assertEquals("新标题", jsResult)
    }

    /** 模板中的 {{key}} 需 URL 编码、{{page}} 替换页码，并验证相对链接解析。 */
    @Test
    fun fillTemplateAndResolveUrl() {
        val filled = RuleEvaluator.fillTemplate(
            "https://example.com/s?q={{key}}&p={{page}}",
            "三体 全集",
            3
        )
        assertTrue(filled.contains("p=3"))
        assertTrue(filled.contains("%E4%B8%89%E4%BD%93"))
        assertEquals("https://example.com/a/b", RuleEvaluator.resolveUrl("/a/b", "https://example.com/x"))
    }
}
