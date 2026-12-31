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

    /** @put 表达式含 @ 属性与 @get 变量读取时，应正确捕获并回填到后续规则。 */
    @Test
    fun putWithAtAndGetVariables() {
        val page = """<div class="b"><a href="/book/9">三体</a><span class="author">刘慈欣</span></div>"""
        val ctx = RuleContext(url = "https://example.com", baseUrl = "https://example.com")
        val nodes = RuleEvaluator.selectNodes(
            page, "css:.b@put:link=css:a@href", ctx
        )
        assertEquals(1, nodes.size)
        assertEquals("/book/9", ctx.variables["link"])
        val resolved = RuleEvaluator.evaluate(nodes[0], "@get:link", ctx)
        assertEquals("/book/9", resolved)
    }

    /** JS 规则可访问注入的 key/baseUrl/variables 等 Legado 变量。 */
    @Test
    fun jsRuleAccessesLegadoContext() {
        val ctx = RuleContext(
            url = "https://example.com/s",
            baseUrl = "https://example.com",
            keyword = "三体",
            variables = mutableMapOf("site" to "example")
        )
        val result = RuleEvaluator.evaluateFromInput(
            "输入",
            "js:key + '@' + variables.site + '@' + baseUrl",
            ctx
        )
        assertEquals("三体@example@https://example.com", result)
    }

    /** resolveSearchUrls 支持 js: 动态地址与多行/|| 多地址。 */
    @Test
    fun resolveSearchUrlsSupportsJsAndMultiple() {
        val ctx = RuleContext(baseUrl = "https://example.com")
        val urls = RuleEvaluator.resolveSearchUrls(
            "https://a.com/s?q={{key}}||https://b.com/s?q={{key}}",
            "三体", 1, ctx
        )
        assertEquals(2, urls.size)
        assertEquals("https://a.com/s?q=%E4%B8%89%E4%BD%93", urls[0])
        val jsUrls = RuleEvaluator.resolveSearchUrls(
            "js:['https://x.com/?q=' + encodeURIComponent(key)]",
            "三体", 1, ctx
        )
        assertEquals(listOf("https://x.com/?q=%E4%B8%89%E4%BD%93"), jsUrls)
    }

    /** js: 搜索地址脚本内含 || 逻辑或时，不得按 || 拆断脚本。 */
    @Test
    fun resolveSearchUrlsKeepsJsOrOperatorIntact() {
        val ctx = RuleContext(baseUrl = "https://example.com")
        val urls = RuleEvaluator.resolveSearchUrls(
            "js:(key || '') ? baseUrl + '/s?q=' + encodeURIComponent(key) : ''",
            "三体", 1, ctx
        )
        assertEquals(listOf("https://example.com/s?q=%E4%B8%89%E4%BD%93"), urls)
        assertTrue(ctx.errors.isEmpty())
    }

    /** {{baseUrl}} 模板变量应替换为书源根地址。 */
    @Test
    fun fillTemplateSupportsBaseUrl() {
        val url = RuleEvaluator.fillTemplate(
            "{{baseUrl}}/search?q={{key}}", "三体", 1, baseUrl = "https://example.com"
        )
        assertEquals("https://example.com/search?q=%E4%B8%89%E4%BD%93", url)
    }

    /** evaluateFromInput 应按 || 依次回退，且非法 CSS 选择器错误应被记录。 */
    @Test
    fun evaluateFromInputFallsBackAndRecordsErrors() {
        val ctx = RuleContext(baseUrl = "https://example.com")
        val value = RuleEvaluator.evaluateFromInput(
            "<div class='ok'>命中</div>",
            "css:#missing@text||css:.ok@text",
            ctx
        )
        assertEquals("命中", value)
        assertTrue(ctx.errors.isEmpty())

        val badCtx = RuleContext(baseUrl = "https://example.com")
        val bad = RuleEvaluator.evaluateFromInput("<div>x</div>", "css:[invalid", badCtx)
        assertEquals("", bad)
        assertTrue(badCtx.errors.isNotEmpty())
    }

    /** Legado 标准 @css:/@XPath:/@json:/@js: 前缀应等价于无 @ 写法。 */
    @Test
    fun legadoAtPrefixRulesAreSupported() {
        val page = """<ul><li class="clearfix"><div class="name"><a href="/book/9">诡秘之主</a></div><span class="author">爱潜水的乌贼</span></li></ul>"""
        val ctx = RuleContext(url = "https://example.com", baseUrl = "https://example.com")
        val nodes = RuleEvaluator.selectNodes(page, "@css:li.clearfix", ctx)
        assertEquals(1, nodes.size)
        assertEquals("诡秘之主", RuleEvaluator.evaluate(nodes[0], "@css:.name>a@text", ctx))
        assertEquals("/book/9", RuleEvaluator.evaluate(nodes[0], "@css:.name>a@href", ctx))
        assertEquals("爱潜水的乌贼", RuleEvaluator.evaluate(nodes[0], "@css:.author@text", ctx))
        assertEquals("诡秘之主", RuleEvaluator.evaluateFromInput(page, "@css:.name@text", ctx))
        assertEquals(1, RuleEvaluator.selectNodes(page, "@XPath://li[@class='clearfix']", ctx).size)
        assertEquals("诡秘之主", RuleEvaluator.evaluateFromInput("诡秘之主", "@js:result + ''", ctx))
        val json = """{"books":[{"name":"诡秘之主"}]}"""
        assertEquals("诡秘之主", RuleEvaluator.evaluateFromInput(json, "@json:$.books[0].name", ctx))
        assertTrue(ctx.errors.isEmpty())
    }

    /** Legado Default 语法：class.grid@tag.tr!0 排除表头行，并支持逐层取值。 */
    @Test
    fun legadoDefaultRulesSelectAndExtract() {
        val page = """
            <div class="grid"><table>
              <tr><th>书名</th><th>作者</th></tr>
              <tr><td class="bookname"><a href="/html/1/1.html">诡秘之主</a></td><td class="author">爱潜水的乌贼</td></tr>
              <tr><td class="bookname"><a href="/html/2/2.html">灵境行者</a></td><td class="author">卖报小郎君</td></tr>
            </table></div>
        """.trimIndent()
        val ctx = RuleContext(url = "https://example.com", baseUrl = "https://example.com")
        val nodes = RuleEvaluator.selectNodes(page, "class.grid@tag.tr!0", ctx)
        assertEquals(2, nodes.size)
        assertEquals("诡秘之主", RuleEvaluator.evaluate(nodes[0], "class.bookname@tag.a@text", ctx))
        assertEquals("/html/1/1.html", RuleEvaluator.evaluate(nodes[0], "tag.a@href", ctx))
        assertEquals("爱潜水的乌贼", RuleEvaluator.evaluate(nodes[0], "class.author@text", ctx))
        assertEquals("灵境行者", RuleEvaluator.evaluate(nodes[1], "class.bookname@tag.a@text", ctx))
        assertTrue(ctx.errors.isEmpty())
    }

    /** 单 ## 省略空替换串的清洗，以及 && 合并取值。 */
    @Test
    fun singleHashCleanupAndConcatRules() {
        val ctx = RuleContext(baseUrl = "https://example.com")
        val cleaned = RuleEvaluator.evaluateFromInput(
            "<div class='t'>诡秘之主(全文阅读)</div>",
            "class.t@text##\\(全文阅读\\)",
            ctx
        )
        assertEquals("诡秘之主", cleaned)
        val concat = RuleEvaluator.evaluateFromInput(
            "<div class='b'><span class='a'>诡秘之主</span><span class='c'>爱潜水的乌贼</span></div>",
            "class.a@text&&class.c@text",
            ctx
        )
        assertEquals("诡秘之主爱潜水的乌贼", concat)
    }

    /** 顶点小说真实搜索规则：bookList/name/bookUrl/author 协同解析并清洗书名后缀。 */
    @Test
    fun dingdianNovelRealSearchRules() {
        val page = """
            <table class="grid">
              <tr><th>文章名称</th><th>最新章节</th><th>作者</th></tr>
              <tr>
                <td class="bookname"><a href="http://www.23uswx.la/28_28192/">诡秘之主(全文阅读)</a></td>
                <td><a href="/28_28192/999/">12月1日《诡秘之主》新番外发布</a></td>
                <td>爱潜水的乌贼</td>
              </tr>
            </table>
        """.trimIndent()
        val ctx = RuleContext(url = "https://example.com", baseUrl = "https://example.com")
        val nodes = RuleEvaluator.selectNodes(page, "class.grid@tag.tr!0", ctx)
        assertEquals(1, nodes.size)
        val name = RuleEvaluator.evaluate(
            nodes[0], "tag.td.0@tag.a@text##\\（.*|\\(.*|免费阅读|全文.*阅读|最新章节|笔趣阁|小说", ctx
        )
        assertEquals("诡秘之主", name)
        assertEquals(
            "http://www.23uswx.la/28_28192/",
            RuleEvaluator.resolveUrl(RuleEvaluator.evaluate(nodes[0], "tag.td.0@tag.a@href", ctx), ctx.url)
        )
        assertEquals("爱潜水的乌贼", RuleEvaluator.evaluate(nodes[0], "tag.td.2@text", ctx))
        assertTrue(ctx.errors.isEmpty())
    }

    /** 规则误返回 HTML 片段时不得作为 URL，CSS 无 @属性 时默认取文本而非 outerHtml。 */
    @Test
    fun resolveUrlRejectsHtmlAndCssDefaultsToText() {
        val html = "<tr id=\"nr\"><td class=\"odd\"><a href=\"/28_28192/\">诡秘之主</a></td></tr>"
        assertEquals("", RuleEvaluator.resolveUrl(html, "https://example.com"))
        assertEquals("", RuleEvaluator.resolveUrl("诡秘之主 爱潜水的乌贼", "https://example.com"))
        assertEquals("https://example.com/28_28192/", RuleEvaluator.resolveUrl("/28_28192/", "https://example.com"))
        val ctx = RuleContext(baseUrl = "https://example.com")
        val tableHtml = "<table>$html</table>"
        assertEquals("诡秘之主", RuleEvaluator.evaluateFromInput(tableHtml, "css:#nr", ctx))
    }
}
