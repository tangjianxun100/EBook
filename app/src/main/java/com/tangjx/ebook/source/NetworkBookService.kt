/**
 * 网络书籍抓取服务：依据书源规则完成搜索、书籍详情补全、目录抓取与正文抓取，
 * 支持跨书源并发搜索、目录/正文分页续抓，并通过 visited 集合防止循环链接。
 */
package com.tangjx.ebook.source

import com.tangjx.ebook.util.logDebug
import com.tangjx.ebook.util.logError
import com.tangjx.ebook.util.logWarn
import com.tangjx.ebook.data.model.BookSource
import com.tangjx.ebook.data.model.NetworkBookInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** 目录项的轻量表示（仅标题与链接）。 */
data class ChapterLite(val title: String, val url: String)

/**
 * 跨书源搜索的汇总结果，区分「网络/规则失败」与「正常但无匹配」，
 * 便于界面给出准确提示而非笼统的「未找到相关书籍」。
 */
data class SearchOutcome(
    val books: List<NetworkBookInfo> = emptyList(),
    val failedSources: List<String> = emptyList(),
    val errors: List<String> = emptyList()
) {
    val hasFailure: Boolean get() = errors.isNotEmpty()
}

/** 网络书源执行器，默认使用共享的 [NetworkClient]。 */
class NetworkBookService(val client: NetworkClient = NetworkClient()) {

    /** 按单个书源搜索关键字，兼容 js: 与多地址，提取结果并按详情链接去重；失败时抛异常交由上层记录。 */
    suspend fun search(source: BookSource, keyword: String, page: Int = 1): List<NetworkBookInfo> =
        withContext(Dispatchers.IO) {
            val urlCtx = RuleContext(baseUrl = source.url, keyword = keyword, jsLib = source.jsLib)
            val urls = RuleEvaluator.resolveSearchUrls(source.searchUrl, keyword, page, urlCtx)
            val rule = source.ruleSearch
            logDebug(TAG, "书源[${source.name}]搜索规则：name=[${rule.name}] bookUrl=[${rule.bookUrl}] author=[${rule.author}]")
            val result = mutableListOf<NetworkBookInfo>()
            // 收集请求与规则异常：无结果且存在异常时抛出，避免被误判为「正常无匹配」
            val failures = urlCtx.errors.toMutableList()
            if (urls.isEmpty()) {
                val detail = failures.joinToString("；").ifBlank { "searchUrl=${source.searchUrl}" }
                logWarn(TAG, "书源[${source.name}]未生成有效搜索地址：$detail")
                throw IllegalStateException("未生成有效搜索地址：$detail")
            }
            if (rule.bookList.isBlank()) {
                throw IllegalStateException("书源未配置搜索列表规则（ruleSearch.bookList）")
            }
            for (url in urls) {
                val response = try {
                    client.fetch(url, source.headers)
                } catch (e: Exception) {
                    failures += "请求 $url 失败：${e.message}"
                    logWarn(TAG, "书源[${source.name}]搜索请求失败：$url", e)
                    continue
                }
                if (response.code >= 400) {
                    failures += "请求 $url 返回 HTTP ${response.code}"
                    logWarn(TAG, "书源[${source.name}]搜索返回 HTTP ${response.code}：$url")
                    continue
                }
                val ctx = RuleContext(
                    url = response.url, baseUrl = source.url, page = page,
                    keyword = keyword, jsLib = source.jsLib
                )
                val nodes = RuleEvaluator.selectNodes(response.body, rule.bookList, ctx)
                logDebug(TAG, "书源[${source.name}]搜索 $url -> 响应 ${response.body.length} 字符，bookList[${rule.bookList}] 命中 ${nodes.size} 项")
                nodes.forEach { node ->
                    val name = RuleEvaluator.evaluate(node, rule.name, ctx)
                    val bookUrl = RuleEvaluator.resolveUrl(
                        RuleEvaluator.evaluate(node, rule.bookUrl, ctx),
                        response.url
                    )
                    // 书名与详情链接均有效才作为一条搜索结果
                    if (name.isBlank() || bookUrl.isBlank()) {
                        logDebug(TAG, "书源[${source.name}]丢弃结果：name=$name, bookUrl=$bookUrl, 规则错误=${ctx.errors.take(2)}")
                        return@forEach
                    }
                    result.add(
                        NetworkBookInfo(
                            name = name,
                            author = RuleEvaluator.evaluate(node, rule.author, ctx),
                            bookUrl = bookUrl,
                            tocUrl = RuleEvaluator.resolveUrl(
                                RuleEvaluator.evaluate(node, rule.tocUrl, ctx),
                                response.url
                            ),
                            coverUrl = RuleEvaluator.resolveUrl(
                                RuleEvaluator.evaluate(node, rule.coverUrl, ctx),
                                response.url
                            ),
                            intro = RuleEvaluator.evaluate(node, rule.intro, ctx),
                            sourceName = source.name,
                            sourceUrl = source.url,
                            sourceId = source.id
                        )
                    )
                }
                failures += ctx.errors.distinct()
                if (result.isNotEmpty()) break
            }
            if (result.isEmpty() && failures.isNotEmpty()) {
                throw IllegalStateException(failures.take(3).joinToString("；"))
            }
            result.distinctBy { it.bookUrl }
        }

    /** 并发搜索所有已启用且配置了搜索地址的书源，单个书源失败不影响其它结果，并汇总失败原因。 */
    suspend fun searchAll(sources: List<BookSource>, keyword: String): SearchOutcome =
        coroutineScope {
            val enabled = sources.filter { it.enabled && it.searchUrl.isNotBlank() }
            val outcomes = enabled.map { source ->
                async(Dispatchers.IO) {
                    runCatching { search(source, keyword) }.fold(
                        onSuccess = { SearchOutcome(books = it) },
                        onFailure = { error ->
                            logError(TAG, "书源[${source.name}]搜索异常", error)
                            SearchOutcome(
                                failedSources = listOf(source.name),
                                errors = listOf("${source.name}：${error.message ?: error.javaClass.simpleName}")
                            )
                        }
                    )
                }
            }.awaitAll()
            SearchOutcome(
                books = outcomes.flatMap { it.books }.distinctBy { it.bookUrl },
                failedSources = outcomes.flatMap { it.failedSources },
                errors = outcomes.flatMap { it.errors }
            )
        }

    /** 访问详情页补全简介、封面与目录链接；解析为空时保留搜索结果中的原值。 */
    suspend fun fetchBookDetail(source: BookSource, info: NetworkBookInfo): NetworkBookInfo =
        withContext(Dispatchers.IO) {
            val response = runCatching { client.fetch(info.bookUrl, source.headers) }.getOrNull()
                ?: return@withContext info
            val ctx = RuleContext(url = response.url, baseUrl = source.url, jsLib = source.jsLib)
            val rule = source.ruleBookInfo
            info.copy(
                name = RuleEvaluator.evaluateFromInput(response.body, rule.name, ctx).ifBlank { info.name },
                author = RuleEvaluator.evaluateFromInput(response.body, rule.author, ctx).ifBlank { info.author },
                intro = RuleEvaluator.evaluateFromInput(response.body, rule.intro, ctx).ifBlank { info.intro },
                coverUrl = RuleEvaluator.resolveUrl(
                    RuleEvaluator.evaluateFromInput(response.body, rule.coverUrl, ctx).ifBlank { info.coverUrl },
                    response.url
                ),
                tocUrl = RuleEvaluator.resolveUrl(
                    RuleEvaluator.evaluateFromInput(response.body, rule.tocUrl, ctx).ifBlank { info.tocUrl },
                    response.url
                )
            )
        }

    /** 抓取目录，最多续抓 8 页；每页按 nextTocUrl 规则跳转下一页，并按章节链接去重。 */
    suspend fun fetchToc(source: BookSource, bookUrl: String, tocUrl: String): List<ChapterLite> =
        withContext(Dispatchers.IO) {
            val rule = source.ruleToc
            logDebug(TAG, "书源[${source.name}]目录规则：chapterList=[${rule.chapterList}] chapterName=[${rule.chapterName}] chapterUrl=[${rule.chapterUrl}] nextTocUrl=[${rule.nextTocUrl}] tocUrl=[$tocUrl]")
            if (rule.chapterList.isBlank()) return@withContext emptyList()
            // tocUrl 求值失败时回退到详情页地址（多数顶点小说书源详情页即目录页）
            var currentUrl = RuleEvaluator.resolveUrl(tocUrl, source.url)
                .ifBlank { RuleEvaluator.resolveUrl(bookUrl, source.url) }
            if (currentUrl.isBlank()) return@withContext emptyList()

            val result = mutableListOf<ChapterLite>()
            val visited = mutableSetOf<String>()
            repeat(8) {
                if (currentUrl.isBlank() || !visited.add(currentUrl)) return@repeat
                val response = try {
                    client.fetch(currentUrl, source.headers)
                } catch (e: Exception) {
                    logWarn(TAG, "书源[${source.name}]目录请求失败：$currentUrl", e)
                    return@repeat
                }
                val ctx = RuleContext(
                    url = response.url, baseUrl = source.url, page = visited.size, jsLib = source.jsLib
                )
                val nodes = RuleEvaluator.selectNodes(response.body, rule.chapterList, ctx)
                if (nodes.isEmpty()) return@repeat
                nodes.forEach { node ->
                    val title = RuleEvaluator.evaluate(node, rule.chapterName, ctx)
                    val url = RuleEvaluator.resolveUrl(
                        RuleEvaluator.evaluate(node, rule.chapterUrl, ctx),
                        response.url
                    )
                    if (title.isNotBlank() && url.isNotBlank()) {
                        result.add(ChapterLite(title, url))
                    }
                }
                currentUrl = if (rule.nextTocUrl.isNotBlank()) {
                    RuleEvaluator.resolveUrl(
                        RuleEvaluator.evaluateFromInput(response.body, rule.nextTocUrl, ctx),
                        response.url
                    )
                } else ""
            }
            result.distinctBy { it.url }
        }

    /** 抓取章节正文，最多续抓 5 页并合并，最后压缩连续空行。 */
    suspend fun fetchContent(source: BookSource, chapterUrl: String): String =
        withContext(Dispatchers.IO) {
            val rule = source.ruleContent
            if (rule.content.isBlank()) return@withContext ""
            var currentUrl = chapterUrl
            val builder = StringBuilder()
            val visited = mutableSetOf<String>()
            repeat(5) {
                if (currentUrl.isBlank() || !visited.add(currentUrl)) return@repeat
                val response = try {
                    client.fetch(currentUrl, source.headers)
                } catch (e: Exception) {
                    logWarn(TAG, "书源[${source.name}]正文请求失败：$currentUrl", e)
                    return@repeat
                }
                val ctx = RuleContext(
                    url = response.url, baseUrl = source.url, page = visited.size, jsLib = source.jsLib
                )
                val raw = RuleEvaluator.evaluateFromInput(response.body, rule.content, ctx)
                val part = ContentSanitizer.sanitize(raw)
                if (part.isNotBlank()) builder.append(part).append("\n\n")
                currentUrl = if (rule.nextContentUrl.isNotBlank() && part.isNotBlank()) {
                    RuleEvaluator.resolveUrl(
                        RuleEvaluator.evaluateFromInput(response.body, rule.nextContentUrl, ctx),
                        response.url
                    )
                } else ""
            }
            builder.toString()
                .replace(Regex("(\\r?\\n[ \\t]*){3,}"), "\n\n")
                .trim()
        }

    companion object {
        private const val TAG = "NetworkBookService"
    }
}
