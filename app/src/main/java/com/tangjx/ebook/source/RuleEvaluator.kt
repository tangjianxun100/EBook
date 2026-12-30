/**
 * 书源规则求值引擎：兼容「阅读」App 的 CSS / XPath / JSONPath / JS 规则语法，
 * 以及 `||` 多规则回退、`##正则##替换` 清洗、`@put:变量=规则` 变量捕获与模板占位符。
 */
@file:Suppress("DEPRECATION")
package com.tangjx.ebook.source

import cn.wanghaomiao.xpath.model.JXDocument
import cn.wanghaomiao.xpath.model.JXNode
import com.jayway.jsonpath.JsonPath
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.mozilla.javascript.Context
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** 规则求值上下文：当前请求地址、书源根地址、页码及 @put 捕获的变量。 */
data class RuleContext(
    val url: String = "",
    val baseUrl: String = "",
    val page: Int = 1,
    val variables: MutableMap<String, String> = mutableMapOf()
)

/** 规则选中的节点类型：Html 元素、JSON 值或纯文本。 */
sealed interface RuleNode {
    data class Html(val element: Element) : RuleNode
    data class Json(val value: Any?) : RuleNode
    data class Text(val value: String) : RuleNode
}

/** 书源规则求值器，负责选择节点、提取字段、清洗文本与执行 JS 规则。 */
object RuleEvaluator {

    /** 将 URL 模板中的 {{key}}（URL 编码）、{{page}} 及自定义变量替换成实际值。 */
    fun fillTemplate(template: String, keyword: String, page: Int, variables: Map<String, String> = emptyMap()): String {
        var result = template
        val encoded = URLEncoder.encode(keyword, StandardCharsets.UTF_8.name())
        result = result.replace("{{key}}", encoded)
            .replace("{{page}}", page.toString())
        variables.forEach { (key, value) ->
            result = result.replace("{{$key}}", value)
        }
        return result
    }

    /** 按 `||` 依次尝试选择规则，返回第一个非空节点集，并执行其中的 @put 变量捕获。 */
    fun selectNodes(input: String, rule: String, ctx: RuleContext): List<RuleNode> {
        val prepared = resolveVariables(rule, ctx)
        if (prepared.isBlank()) return emptyList()
        for (candidate in prepared.split("||")) {
            val expr = candidate.trim()
            if (expr.isEmpty()) continue
            val nodes = runCatching { selectBySingleRule(input, expr, ctx) }.getOrDefault(emptyList())
            if (nodes.isNotEmpty()) {
                handlePutVariable(input, expr, ctx)
                return nodes
            }
        }
        return emptyList()
    }

    /** 从单个节点按 `||` 依次尝试提取字段值，返回首个非空结果并去除首尾空白。 */
    fun evaluate(node: RuleNode?, rule: String, ctx: RuleContext): String {
        if (node == null) return ""
        val prepared = resolveVariables(rule, ctx)
        if (prepared.isBlank()) return nodeText(node)

        val candidates = prepared.split("||")
        for (candidate in candidates) {
            val expr = candidate.trim()
            if (expr.isEmpty()) continue
            val value = runCatching { evaluateSingle(node, expr, ctx) }.getOrDefault("")
            if (value.isNotBlank()) {
                handlePutVariable(nodeText(node), expr, ctx)
                return value.trim()
            }
        }
        return ""
    }

    /** 直接对整段响应文本求值（用于详情页字段、目录下一页、正文等场景）。 */
    fun evaluateFromInput(input: String, rule: String, ctx: RuleContext): String {
        val first = rule.split("||").firstOrNull()?.trim().orEmpty()
        val fetch = first.substringBefore("##")
        val node = when {
            fetch.startsWith("js:", true) -> RuleNode.Text(input)
            fetch.startsWith("json:", true) || fetch.startsWith("$") -> RuleNode.Json(input)
            fetch.startsWith("xpath:", true) -> RuleNode.Text(input)
            else -> {
                val selector = fetch.substringBefore('@')
                    .removePrefix("css:").removePrefix("CSS:").trim()
                if (selector.isBlank()) RuleNode.Text(input)
                else {
                    val element = Jsoup.parse(input, ctx.baseUrl.ifBlank { ctx.url })
                        .selectFirst(selector) ?: return ""
                    RuleNode.Html(element)
                }
            }
        }
        return evaluate(node, rule, ctx)
    }

    /** 将相对链接按 baseUrl 解析为绝对地址，已是 http(s) 链接则原样返回。 */
    fun resolveUrl(href: String, baseUrl: String): String {
        val clean = href.trim()
        if (clean.isEmpty()) return ""
        if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) return clean
        if (baseUrl.isBlank()) return clean
        return runCatching {
            val base = URI(baseUrl)
            base.resolve(clean).toString()
        }.getOrDefault(clean)
    }

    /** 执行单条选择规则：按前缀分派到 XPath、JSONPath、JS 或默认 CSS 选择器。 */
    private fun selectBySingleRule(input: String, expr: String, ctx: RuleContext): List<RuleNode> {
        return when {
            expr.startsWith("xpath:", true) -> {
                val xpath = expr.removePrefix("xpath:").removePrefix("XPath:").trim()
                val doc = JXDocument(input)
                doc.selN(xpath).map { node ->
                    val element = node.getElement()
                    if (element != null) RuleNode.Html(element) else RuleNode.Text(jxNodeText(node))
                }
            }

            expr.startsWith("json:", true) || expr.startsWith("$") -> {
                val path = expr.removePrefix("json:").removePrefix("JSON:").trim()
                val parsed = JsonPath.read<Any>(input, path)
                when (parsed) {
                    is List<*> -> parsed.map { RuleNode.Json(it) }
                    else -> listOf(RuleNode.Json(parsed))
                }
            }

            expr.startsWith("js:", true) -> {
                val result = evaluateJs(expr.removePrefix("js:").trim(), input, ctx)
                if (result.trim().startsWith("[")) {
                    val array = org.json.JSONArray(result)
                    (0 until array.length()).map { RuleNode.Text(array.optString(it)) }
                } else if (result.isNotBlank()) {
                    listOf(RuleNode.Text(result))
                } else emptyList()
            }

            else -> {
                val css = expr.substringBefore("##")
                    .removePrefix("css:").removePrefix("CSS:").trim()
                val doc = Jsoup.parse(input, ctx.baseUrl.ifBlank { ctx.url })
                doc.select(css).map { RuleNode.Html(it) }
            }
        }
    }

    /** 执行单条取值规则并应用 `##` 清洗；支持 js/xpath/json/@属性/CSS 等语法。 */
    private fun evaluateSingle(node: RuleNode, expr: String, ctx: RuleContext): String {
        val (fetchPart, cleanRules) = splitCleanup(expr)
        return when {
            fetchPart.startsWith("js:", true) -> {
                val script = fetchPart.removePrefix("js:").trim()
                evaluateJs(script, nodeText(node), ctx)
            }

            fetchPart.startsWith("xpath:", true) -> {
                val xpath = fetchPart.removePrefix("xpath:").trim()
                val html = when (node) {
                    is RuleNode.Html -> node.element.outerHtml()
                    else -> nodeText(node)
                }
                val doc = JXDocument(html)
                doc.selN(xpath).joinToString("\n") { jxNodeText(it) }
            }

            fetchPart.startsWith("json:", true) || fetchPart.startsWith("$") -> {
                val path = fetchPart.removePrefix("json:").trim()
                val value = when (node) {
                    is RuleNode.Json -> runCatching { JsonPath.read<Any>(node.value, path) }.getOrNull()
                    else -> runCatching { JsonPath.read<Any>(nodeText(node), path) }.getOrNull()
                }
                valueToString(value)
            }

            fetchPart.startsWith("@text", true) ||
                fetchPart.startsWith("@html", true) ||
                fetchPart.startsWith("@href", true) ||
                fetchPart.startsWith("@src", true) ||
                fetchPart.startsWith("@attr", true) -> {
                extractAttribute(node, "", fetchPart)
            }

            else -> {
                val separator = fetchPart.indexOf('@')
                if (separator >= 0) {
                    val css = fetchPart.substring(0, separator)
                        .removePrefix("css:").removePrefix("CSS:").trim()
                    val attr = fetchPart.substring(separator).trim()
                    extractAttribute(node, css, attr)
                } else {
                    val cssOnly = fetchPart.removePrefix("css:").removePrefix("CSS:").trim()
                    when (node) {
                        is RuleNode.Html -> {
                            val selected = if (cssOnly.isBlank()) listOf(node.element)
                            else node.element.select(cssOnly)
                            selected.joinToString("\n") { it.text() }
                        }

                        is RuleNode.Json -> valueToString(node.value)
                        is RuleNode.Text -> node.value
                    }
                }
            }
        }.let { applyCleanup(it, cleanRules) }
    }

    /** 从 HTML 元素（或 JSON 字段）提取文本、html、href、src 或任意属性值。 */
    private fun extractAttribute(node: RuleNode, css: String, attr: String): String {
        val target: Element? = when (node) {
            is RuleNode.Html -> if (css.isBlank()) node.element else node.element.selectFirst(css)
            is RuleNode.Text -> Jsoup.parseBodyFragment(node.value).selectFirst(css)
            is RuleNode.Json -> null
        }
        if (target == null) {
            if (node is RuleNode.Json && css.isNotBlank()) {
                return runCatching { valueToString(JsonPath.read<Any>(node.value, "$.$css")) }.getOrDefault("")
            }
            return ""
        }
        return when {
            attr.equals("@text", true) || attr.equals("@text()", true) -> target.text()
            attr.equals("@ownText", true) -> target.ownText()
            attr.equals("@html", true) -> target.html()
            attr.equals("@href", true) -> target.attr("href")
            attr.equals("@src", true) -> target.attr("src")
            attr.startsWith("@attr(") -> {
                val key = attr.substringAfter("@attr(").substringBefore(")")
                target.attr(key)
            }

            else -> target.text()
        }
    }

    /** 依次应用 `##正则##替换` 清洗规则，非法正则忽略而不中断求值。 */
    private fun applyCleanup(value: String, rules: List<Pair<String, String>>): String {
        var result = value
        rules.forEach { (pattern, replacement) ->
            if (pattern.isNotBlank()) {
                result = runCatching {
                    Regex(pattern, setOf(RegexOption.DOT_MATCHES_ALL)).replace(result, replacement)
                }.getOrDefault(result)
            }
        }
        return result
    }

    /** 拆分取值表达式与成对的清洗正则/替换串。 */
    private fun splitCleanup(expr: String): Pair<String, List<Pair<String, String>>> {
        val parts = expr.split("##")
        if (parts.size < 3) return expr to emptyList()
        val rules = mutableListOf<Pair<String, String>>()
        var i = 1
        while (i + 1 < parts.size) {
            rules.add(parts[i] to parts[i + 1])
            i += 2
        }
        return parts[0] to rules
    }

    /** 解析 `@put:变量名=规则`，把求值结果写入上下文变量供后续规则引用。 */
    private fun handlePutVariable(input: String, expr: String, ctx: RuleContext) {
        val putRegex = Regex("""@put:([a-zA-Z0-9_]+)=([^@]+)""")
        putRegex.findAll(expr).forEach { match ->
            val key = match.groupValues[1]
            val rule = match.groupValues[2].substringBefore("##")
            val value = runCatching { evaluateFromInput(input, rule, ctx) }.getOrDefault("")
            ctx.variables[key] = value
        }
    }

    /** 将规则中的 {{变量名}} 与 {{page}} 替换为上下文中的实际值。 */
    private fun resolveVariables(rule: String, ctx: RuleContext): String {
        var result = rule
        ctx.variables.forEach { (key, value) ->
            result = result.replace("{{$key}}", value)
        }
        return result.replace("{{page}}", ctx.page.toString())
    }

    /** 提取 XPath 结果节点的文本值。 */
    private fun jxNodeText(node: JXNode): String =
        if (node.isText) node.textVal else node.getElement()?.text() ?: node.toString()

    /** 将任意规则节点还原为原始文本（用于传给 JS 规则或 @put 求值）。 */
    private fun nodeText(node: RuleNode): String = when (node) {
        is RuleNode.Html -> node.element.outerHtml()
        is RuleNode.Json -> valueToString(node.value)
        is RuleNode.Text -> node.value
    }

    /** 把 JSONPath 返回的任意对象（列表、映射、标量）转换为字符串。 */
    private fun valueToString(value: Any?): String = when (value) {
        null -> ""
        is String -> value
        is List<*> -> value.joinToString("\n") { valueToString(it) }
        is Map<*, *> -> org.json.JSONObject(value).toString()
        else -> value.toString()
    }

    /** 通过 Rhino 执行 JS 规则，注入 result/java/html/url/baseUrl/page/variables 等变量。 */
    private fun evaluateJs(script: String, input: Any, ctx: RuleContext): String {
        val rhino = Context.enter()
        return try {
            rhino.initStandardObjects().also { scope ->
                scope.put("result", scope, input)
                scope.put("java", scope, input)
                scope.put("html", scope, input)
                scope.put("url", scope, ctx.url)
                scope.put("baseUrl", scope, ctx.baseUrl)
                scope.put("page", scope, ctx.page)
                scope.put("variables", scope, Context.javaToJS(ctx.variables, scope))
            }.let { scope ->
                val value = rhino.evaluateString(scope, script, "BookSourceRule", 1, null)
                Context.jsToJava(value, String::class.java)?.toString().orEmpty()
            }
        } finally {
            Context.exit()
        }
    }
}
