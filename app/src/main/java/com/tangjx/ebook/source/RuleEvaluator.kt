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

/** 规则求值上下文：当前请求地址、书源根地址、页码、关键字、@put 捕获的变量与规则执行错误。 */
data class RuleContext(
    val url: String = "",
    val baseUrl: String = "",
    val page: Int = 1,
    val variables: MutableMap<String, String> = mutableMapOf(),
    val keyword: String = "",
    val cookie: String = "",
    val jsLib: String = "",
    val book: Map<String, Any?> = emptyMap(),
    val source: Map<String, Any?> = emptyMap(),
    /** 收集求值过程中的规则/脚本异常，供上层区分「规则失败」与「正常无结果」。 */
    val errors: MutableList<String> = mutableListOf()
)

/** 规则选中的节点类型：Html 元素、JSON 值或纯文本。 */
sealed interface RuleNode {
    data class Html(val element: Element) : RuleNode
    data class Json(val value: Any?) : RuleNode
    data class Text(val value: String) : RuleNode
}

/** 书源规则求值器，负责选择节点、提取字段、清洗文本与执行 JS 规则。 */
object RuleEvaluator {

    /** 将 URL 模板中的 {{key}}（URL 编码）、{{page}} 及自定义变量替换成实际值；兼容 {{keyword}} 与 {{baseUrl}} 别名。 */
    fun fillTemplate(
        template: String,
        keyword: String,
        page: Int,
        variables: Map<String, String> = emptyMap(),
        baseUrl: String = ""
    ): String {
        var result = template
        val encoded = URLEncoder.encode(keyword, StandardCharsets.UTF_8.name())
        result = result.replace("{{key}}", encoded)
            .replace("{{keyword}}", encoded)
            .replace("{{page}}", page.toString())
        if (baseUrl.isNotBlank()) {
            result = result.replace("{{baseUrl}}", baseUrl)
                .replace("{{baseURL}}", baseUrl)
                .replace("{{sourceUrl}}", baseUrl)
        }
        variables.forEach { (key, value) ->
            result = result.replace("{{$key}}", value)
        }
        return result
    }

    /**
     * 计算搜索地址：兼容 Legado 的 js: 动态地址（脚本返回字符串或字符串数组），
     * 以及换行/|| 分隔的多个候选地址，逐个尝试直到拿到有效 URL。
     */
    fun resolveSearchUrls(
        template: String,
        keyword: String,
        page: Int,
        ctx: RuleContext
    ): List<String> {
        if (template.isBlank()) return emptyList()
        // 与调用方共享 errors 列表，避免 copy 后错误无法回传
        val urlCtx = ctx.copy(keyword = keyword, page = page, errors = ctx.errors)
        val urls = mutableListOf<String>()
        // 先按行拆分：js: 脚本整行执行，不能按 || 拆断脚本内的逻辑或运算符
        for (line in template.split("\n").map { it.trim() }.filter { it.isNotEmpty() }) {
            val candidates = if (line.startsWith("js:", true)) listOf(line) else line.split("||")
            for (candidate in candidates.map { it.trim() }.filter { it.isNotEmpty() }) {
                val resolved = if (candidate.startsWith("js:", true)) {
                    val script = candidate.removePrefix("js:").trim()
                    runCatching {
                        val raw = evaluateJs(script, keyword, urlCtx)
                        val trimmed = raw.trim()
                        if (trimmed.startsWith("[")) {
                            org.json.JSONArray(trimmed).let { arr ->
                                (0 until arr.length()).map { arr.optString(it) }
                            }
                        } else listOf(trimmed)
                    }.getOrElse {
                        urlCtx.errors += "搜索地址 JS 执行失败：${it.message ?: it.javaClass.simpleName}"
                        emptyList()
                    }
                } else {
                    val filled = fillTemplate(
                        resolveVariables(candidate, urlCtx), keyword, page, urlCtx.variables, urlCtx.baseUrl
                    )
                    // js: 脚本可能返回仍含 {{key}} 等占位符的模板，再执行一次填充
                    listOf(filled)
                }
                urls.addAll(resolved.filter { it.isNotBlank() })
            }
        }
        return urls.distinct()
    }

    /** 按 `||` 依次尝试选择规则，返回第一个非空节点集，并执行其中的 @put 变量捕获；`&&` 合并多段节点。 */
    fun selectNodes(input: String, rule: String, ctx: RuleContext): List<RuleNode> {
        val prepared = resolveVariables(rule, ctx)
        if (prepared.isBlank()) return emptyList()
        for (candidate in prepared.split("||")) {
            val parts = candidate.split("&&").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) continue
            val nodes = parts.flatMap { expr ->
                runCatching { selectBySingleRule(input, expr, ctx) }.getOrElse {
                    ctx.errors += "列表规则[$expr]解析失败：${it.message ?: it.javaClass.simpleName}"
                    emptyList()
                }.also { handlePutVariable(input, expr, ctx) }
            }
            if (nodes.isNotEmpty()) return nodes
        }
        return emptyList()
    }

    /** 从单个节点按 `||` 依次尝试提取字段值，返回首个非空结果并去除首尾空白。 */
    fun evaluate(node: RuleNode?, rule: String, ctx: RuleContext): String {
        if (node == null) return ""
        // 独立的 @get:变量 指令直接返回捕获值，不能替换后再当作 CSS/属性选择器求值
        val trimmed = rule.trim()
        val getDirective = Regex("""^@get:([a-zA-Z0-9_]+)$""")
            .find(trimmed.substringBefore("##").trim())
        if (getDirective != null) {
            val raw = ctx.variables[getDirective.groupValues[1]] ?: ""
            return applyCleanup(raw, splitCleanup(trimmed).second).trim()
        }
        val prepared = resolveVariables(rule, ctx)
        if (prepared.isBlank()) return nodeText(node)

        val candidates = prepared.split("||")
        for (candidate in candidates) {
            // && 表示合并各段取值，|| 表示取首个非空结果
            val parts = candidate.split("&&").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) continue
            val combined = parts.joinToString("") { expr ->
                runCatching { evaluateSingle(node, expr, ctx) }.getOrElse {
                    ctx.errors += "取值规则[$expr]解析失败：${it.message ?: it.javaClass.simpleName}"
                    ""
                }.also { handlePutVariable(nodeText(node), expr, ctx) }
            }
            if (combined.isNotBlank()) return combined.trim()
        }
        return ""
    }

    /** 直接对整段响应文本求值（用于详情页字段、目录下一页、正文等场景），按 || 依次回退。 */
    fun evaluateFromInput(input: String, rule: String, ctx: RuleContext): String {
        for (candidate in rule.split("||")) {
            val parts = candidate.split("&&").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) continue
            val combined = parts.joinToString("") { evaluateFromInputSingle(input, it, ctx) }
            if (combined.isNotBlank()) return combined
        }
        return ""
    }

    /** 对单条规则在整段响应文本上求值。 */
    private fun evaluateFromInputSingle(input: String, first: String, ctx: RuleContext): String {
        val normalized = normalizeRulePrefix(first)
        val fetch = normalized.substringBefore("##")
        when {
            fetch.startsWith("js:", true) -> return evaluate(RuleNode.Text(input), normalized, ctx)
            fetch.startsWith("json:", true) -> return evaluate(RuleNode.Json(input), normalized, ctx)
            fetch.startsWith("xpath:", true) -> return evaluate(RuleNode.Text(input), normalized, ctx)
            isDefaultRule(fetch) -> {
                val doc = Jsoup.parse(input, ctx.baseUrl.ifBlank { ctx.url })
                val (steps, value) = splitDefaultRule(fetch)
                val extracted = extractByValueToken(selectByDefaultSteps(listOf(doc), steps), value)
                return applyCleanup(extracted, splitCleanup(normalized).second)
            }
        }
        // CSS 规则：先用选择器定位元素，再仅对剩余的属性/清洗部分求值，避免选择器被应用两次
        val atIndex = fetch.indexOf('@')
        val selector = fetch.substring(0, if (atIndex >= 0) atIndex else fetch.length)
            .removePrefix("css:").removePrefix("CSS:").trim()
        if (selector.isBlank()) return evaluate(RuleNode.Text(input), normalized, ctx)
        val element = runCatching {
            Jsoup.parse(input, ctx.baseUrl.ifBlank { ctx.url }).selectFirst(selector)
        }.getOrElse {
            ctx.errors += "CSS 选择器[$selector]解析失败：${it.message ?: it.javaClass.simpleName}"
            return ""
        } ?: return ""
        val rest = if (atIndex >= 0) normalized.substring(atIndex) else ""
        // 未指定 @属性 时按 Legado 语义取元素文本，避免返回整段 outerHtml 被误当作 URL
        return if (rest.isEmpty()) element.text() else evaluate(RuleNode.Html(element), rest, ctx)
    }

    /**
     * 将 Legado 的规则前缀统一为内部识别形式：
     * `@css:`/`@xpath:`/`@json:`/`@js:` → `css:`/`xpath:`/`json:`/`js:`，
     * 并识别无前缀的 `//`（XPath）与 `$`（JSONPath）；`@text`/`@href` 等属性指令原样保留。
     */
    private fun normalizeRulePrefix(expr: String): String {
        val trimmed = expr.trim()
        return when {
            trimmed.startsWith("@css:", true) -> "css:" + trimmed.substring(5)
            trimmed.startsWith("@xpath:", true) -> "xpath:" + trimmed.substring(7)
            trimmed.startsWith("@json:", true) -> "json:" + trimmed.substring(6)
            trimmed.startsWith("@js:", true) -> "js:" + trimmed.substring(4)
            trimmed.startsWith("//") -> "xpath:$trimmed"
            trimmed.startsWith("$") -> "json:$trimmed"
            else -> trimmed
        }
    }

    /** Default 语法的单步选择器：类型(class/id/tag/text/children)、名称、位置、排除索引与倒置标记。 */
    private data class DefaultStep(
        val type: String,
        val name: String,
        val index: Int? = null,
        val exclude: Set<Int> = emptySet(),
        val reverse: Boolean = false
    )

    /** 判断是否为 Legado Default（JSOUP Default）语法，如 `class.grid@tag.tr!0`。 */
    private fun isDefaultRule(expr: String): Boolean {
        val first = expr.substringBefore("@").trim().removePrefix("-")
        return Regex("(?i)^(class|id|tag|text|children)\\.").containsMatchIn(first)
    }

    /** 解析 Default 语法的一步：类型.名称[.位置]，位置支持单个索引、负数倒数与 `!0:2` 排除。 */
    private fun parseDefaultStep(raw: String): DefaultStep {
        var step = raw.trim()
        val reverse = step.startsWith("-")
        if (reverse) step = step.substring(1)
        val parts = step.split(".")
        val type = parts.getOrNull(0)?.trim().orEmpty()
        var name = parts.getOrNull(1)?.trim().orEmpty()
        var pos = parts.getOrNull(2)?.trim().orEmpty()
        // 兼容 `tag.tr!0` 这类把排除直接写在名称后的写法，保留 ! 表示排除
        val bang = name.indexOf('!')
        if (bang >= 0) {
            pos = "!" + name.substring(bang + 1) + pos
            name = name.substring(0, bang)
        }
        var index: Int? = null
        val exclude = mutableSetOf<Int>()
        if (pos.startsWith("!")) {
            pos.substring(1).split(":").forEach { token ->
                token.toIntOrNull()?.let { exclude += it }
            }
        } else {
            index = pos.toIntOrNull()
        }
        return DefaultStep(type, name, index, exclude, reverse)
    }

    /** 对元素集合应用 Default 步骤的位置索引、排除与倒置。 */
    private fun applyDefaultPosition(elements: List<Element>, step: DefaultStep): List<Element> {
        var result = if (step.reverse) elements.reversed() else elements
        if (step.index != null) {
            val idx = if (step.index < 0) result.size + step.index else step.index
            result = if (idx in result.indices) listOf(result[idx]) else emptyList()
        }
        if (step.exclude.isNotEmpty()) {
            result = result.filterIndexed { i, _ -> i !in step.exclude }
        }
        return result
    }

    /** 按 Default 步骤逐层在元素集合中选择并过滤，返回按文档顺序去重的结果。 */
    private fun selectByDefaultSteps(roots: List<Element>, steps: List<DefaultStep>): List<Element> {
        var current = roots
        for (step in steps) {
            val found = mutableListOf<Element>()
            for (root in current) {
                val matched = when (step.type.lowercase()) {
                    "class" -> if (step.name.isBlank()) emptyList() else root.select(".${step.name}")
                    "id" -> if (step.name.isBlank()) emptyList() else root.select("#${step.name}")
                    "tag" -> if (step.name.isBlank()) emptyList() else root.select(step.name)
                    "children" -> root.children()
                    "text" -> root.getElementsContainingOwnText(step.name)
                    else -> root.select(step.name.ifBlank { "*" })
                }
                found.addAll(matched)
            }
            current = applyDefaultPosition(found.distinct(), step)
            if (current.isEmpty()) break
        }
        return current
    }

    /** 将 Default 语法拆为选择步骤与末尾取值指令（如 text/href/src/html）。 */
    private fun splitDefaultRule(expr: String): Pair<List<DefaultStep>, String?> {
        val rawSteps = expr.split("@").map { it.trim() }.filter { it.isNotEmpty() }
        val valueTokens = setOf("text", "textnodes", "owntext", "href", "src", "html", "all", "attr")
        var value: String? = null
        if (rawSteps.isNotEmpty()) {
            val last = rawSteps.last()
            val token = last.substringBefore("(").lowercase()
            if (!last.contains('.') && token in valueTokens) {
                value = last
            }
        }
        val selectSteps = rawSteps.takeIf { value == null } ?: rawSteps.dropLast(1)
        return selectSteps.map(::parseDefaultStep) to value
    }

    /** 将相对链接按 baseUrl 解析为绝对地址，已是 http(s) 链接则原样返回。 */
    fun resolveUrl(href: String, baseUrl: String): String {
        val clean = href.trim()
        // 规则求值可能误返回 HTML 片段或含空白的文本，不能作为 URL 交给网络层
        if (clean.isEmpty() || clean.any { it.isWhitespace() || it == '<' || it == '>' }) return ""
        if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) return clean
        if (baseUrl.isBlank()) return clean
        return runCatching {
            val base = URI(baseUrl)
            val resolved = base.resolve(clean).toString()
            if (resolved.startsWith("http://", true) || resolved.startsWith("https://", true)) resolved else ""
        }.getOrDefault("")
    }

    /** 执行单条选择规则：按前缀分派到 XPath、JSONPath、JS 或默认 CSS 选择器。 */
    private fun selectBySingleRule(input: String, expr: String, ctx: RuleContext): List<RuleNode> {
        val normalized = normalizeRulePrefix(expr)
        return when {
            normalized.startsWith("xpath:", true) -> {
                val xpath = normalized.removePrefix("xpath:").removePrefix("XPath:").trim()
                val doc = JXDocument(input)
                doc.selN(xpath).map { node ->
                    val element = node.getElement()
                    if (element != null) RuleNode.Html(element) else RuleNode.Text(jxNodeText(node))
                }
            }

            normalized.startsWith("json:", true) -> {
                val path = normalized.removePrefix("json:").removePrefix("JSON:").trim()
                val parsed = JsonPath.read<Any>(input, path)
                when (parsed) {
                    is List<*> -> parsed.map { RuleNode.Json(it) }
                    else -> listOf(RuleNode.Json(parsed))
                }
            }

            normalized.startsWith("js:", true) -> {
                val result = evaluateJs(normalized.removePrefix("js:").trim(), input, ctx)
                if (result.trim().startsWith("[")) {
                    val array = org.json.JSONArray(result)
                    (0 until array.length()).map { RuleNode.Text(array.optString(it)) }
                } else if (result.isNotBlank()) {
                    listOf(RuleNode.Text(result))
                } else emptyList()
            }

            isDefaultRule(normalized) -> {
                val doc = Jsoup.parse(input, ctx.baseUrl.ifBlank { ctx.url })
                val (steps, _) = splitDefaultRule(normalized)
                selectByDefaultSteps(listOf(doc), steps).map { RuleNode.Html(it) }
            }

            else -> {
                // 剥离 @put: 变量捕获与 @属性 取值指令后再作为 CSS 选择器
                val withoutPut = normalized.substringBefore("##").substringBefore("@put:")
                val atIndex = withoutPut.indexOf('@')
                val css = withoutPut.substring(0, if (atIndex >= 0) atIndex else withoutPut.length)
                    .removePrefix("css:").removePrefix("CSS:").trim()
                val doc = Jsoup.parse(input, ctx.baseUrl.ifBlank { ctx.url })
                runCatching { doc.select(css) }.getOrElse {
                    ctx.errors += "CSS 选择器[$css]解析失败：${it.message ?: it.javaClass.simpleName}"
                    emptyList()
                }.map { RuleNode.Html(it) }
            }
        }
    }

    /** 执行单条取值规则并应用 `##` 清洗；支持 js/xpath/json/@属性/CSS 等语法。 */
    private fun evaluateSingle(node: RuleNode, expr: String, ctx: RuleContext): String {
        val (rawFetch, cleanRules) = splitCleanup(expr)
        val fetchPart = normalizeRulePrefix(rawFetch)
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

            fetchPart.startsWith("json:", true) -> {
                val path = fetchPart.removePrefix("json:").trim()
                // 显式按 String 重载调用，避免 Any? 命中 Object 重载导致 JSON 字符串不被解析
                val jsonText = nodeText(node)
                val value = runCatching { JsonPath.read<Any>(jsonText, path) }.getOrNull()
                valueToString(value)
            }

            fetchPart.startsWith("@text", true) ||
                fetchPart.startsWith("@html", true) ||
                fetchPart.startsWith("@href", true) ||
                fetchPart.startsWith("@src", true) ||
                fetchPart.startsWith("@attr", true) -> {
                extractAttribute(node, "", fetchPart)
            }

            isDefaultRule(fetchPart) -> {
                val root = when (node) {
                    is RuleNode.Html -> listOf(node.element)
                    is RuleNode.Text -> listOf(Jsoup.parseBodyFragment(node.value))
                    is RuleNode.Json -> emptyList()
                }
                val (steps, value) = splitDefaultRule(fetchPart)
                val selected = selectByDefaultSteps(root, steps)
                extractByValueToken(selected, value)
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

    /** 按 Default 语法末尾的取值指令提取选中元素的文本、HTML 或属性值。 */
    private fun extractByValueToken(elements: List<Element>, value: String?): String {
        if (elements.isEmpty()) return ""
        val token = value?.substringBefore("(")?.lowercase() ?: "text"
        val attrKey = if (value != null && value.startsWith("@attr(", true)) {
            value.substringAfter("@attr(").substringBefore(")")
        } else ""
        return elements.joinToString("\n") { el ->
            when (token) {
                "html", "all" -> el.html()
                "href" -> el.attr("href")
                "src" -> el.attr("src")
                "owntext" -> el.ownText()
                "textnodes" -> el.textNodes().joinToString("\n") { it.text() }
                "attr" -> el.attr(attrKey)
                else -> el.text()
            }
        }
    }

    /** 从 HTML 元素（或 JSON 字段）提取文本、html、href、src 或任意属性值。 */
    private fun extractAttribute(node: RuleNode, css: String, attr: String): String {
        val target: Element? = when (node) {
            is RuleNode.Html -> when {
                css.isBlank() -> node.element
                runCatching { node.element.`is`(css) }.getOrDefault(false) -> node.element
                else -> runCatching { node.element.selectFirst(css) }.getOrNull()
            }
            is RuleNode.Text -> runCatching { Jsoup.parseBodyFragment(node.value).selectFirst(css) }.getOrNull()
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
        // Legado 允许省略空替换串的第二个 ##，如 `规则##要删除的正则` 等价于替换为空
        if (parts.size == 2) return parts[0] to listOf(parts[1] to "")
        if (parts.size < 3) return expr to emptyList()
        val rules = mutableListOf<Pair<String, String>>()
        var i = 1
        while (i + 1 < parts.size) {
            rules.add(parts[i] to parts[i + 1])
            i += 2
        }
        return parts[0] to rules
    }

    /** 解析 `@put:变量名=规则`，把求值结果写入上下文变量供后续规则引用；表达式可含 @ 属性与清洗规则。 */
    private fun handlePutVariable(input: String, expr: String, ctx: RuleContext) {
        val putRegex = Regex("""@put:([a-zA-Z0-9_]+)=(.+?)(?=@put:|\|\||$)""", setOf(RegexOption.DOT_MATCHES_ALL))
        putRegex.findAll(expr).forEach { match ->
            val key = match.groupValues[1]
            val rule = match.groupValues[2].trim()
            val value = runCatching { evaluateFromInput(input, rule, ctx) }.getOrDefault("")
            ctx.variables[key] = value
        }
    }

    /** 将规则中的 {{变量名}}、@get:变量名 与 {{page}} 替换为上下文中的实际值。 */
    private fun resolveVariables(rule: String, ctx: RuleContext): String {
        var result = rule
        ctx.variables.forEach { (key, value) ->
            result = result.replace("{{$key}}", value)
        }
        // @get: 按完整变量名替换，避免短变量名误匹配长变量名前缀
        result = Regex("""@get:([a-zA-Z0-9_]+)""").replace(result) { match ->
            ctx.variables[match.groupValues[1]] ?: match.value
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

    /**
     * 通过 Rhino 执行 JS 规则，注入 Legado 常用变量：
     * result/java/html/url/baseUrl/page/key/variables/cookie/jsLib/book/source，
     * 并把 @put 捕获的变量直接展开到全局作用域。
     */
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
                scope.put("key", scope, ctx.keyword)
                scope.put("keyword", scope, ctx.keyword)
                scope.put("cookie", scope, ctx.cookie)
                scope.put("jsLib", scope, ctx.jsLib)
                scope.put("book", scope, Context.javaToJS(ctx.book, scope))
                scope.put("source", scope, Context.javaToJS(ctx.source, scope))
                val variablesObject = org.mozilla.javascript.NativeObject()
                ctx.variables.forEach { (key, value) ->
                    variablesObject.put(key, variablesObject, value)
                    scope.put(key, scope, value)
                }
                scope.put("variables", scope, variablesObject)
            }.let { scope ->
                // Legado 的 jsLib 常定义辅助函数，先加载再执行主脚本
                if (ctx.jsLib.isNotBlank()) {
                    runCatching { rhino.evaluateString(scope, ctx.jsLib, "JsLib", 1, null) }
                        .onFailure { ctx.errors += "jsLib 加载失败：${it.message ?: it.javaClass.simpleName}" }
                }
                val value = rhino.evaluateString(scope, script, "BookSourceRule", 1, null)
                Context.jsToJava(value, String::class.java)?.toString().orEmpty()
            }
        } finally {
            Context.exit()
        }
    }
}
