/**
 * 网络书籍抓取服务：依据书源规则完成搜索、书籍详情补全、目录抓取与正文抓取，
 * 支持跨书源并发搜索、目录/正文分页续抓，并通过 visited 集合防止循环链接。
 */
package com.tangjx.ebook.source

import com.tangjx.ebook.data.model.BookSource
import com.tangjx.ebook.data.model.NetworkBookInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** 目录项的轻量表示（仅标题与链接）。 */
data class ChapterLite(val title: String, val url: String)

/** 网络书源执行器，默认使用共享的 [NetworkClient]。 */
class NetworkBookService(val client: NetworkClient = NetworkClient()) {

    /** 按单个书源搜索关键字，提取结果列表并按详情链接去重。 */
    suspend fun search(source: BookSource, keyword: String, page: Int = 1): List<NetworkBookInfo> =
        withContext(Dispatchers.IO) {
            val searchUrlTemplate = source.searchUrl.ifBlank { return@withContext emptyList() }
            val url = RuleEvaluator.fillTemplate(searchUrlTemplate, keyword, page, source.headers)
            val response = client.fetch(url, source.headers)
            val ctx = RuleContext(url = response.url, baseUrl = source.url, page = page)
            val rule = source.ruleSearch
            val nodes = RuleEvaluator.selectNodes(response.body, rule.bookList, ctx)
            nodes.mapNotNull { node ->
                val name = RuleEvaluator.evaluate(node, rule.name, ctx)
                val bookUrl = RuleEvaluator.resolveUrl(
                    RuleEvaluator.evaluate(node, rule.bookUrl, ctx),
                    response.url
                )
                // 书名与详情链接均有效才作为一条搜索结果
                if (name.isBlank() || bookUrl.isBlank()) return@mapNotNull null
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
            }.distinctBy { it.bookUrl }
        }

    /** 并发搜索所有已启用且配置了搜索地址的书源，单个书源失败不影响其它结果。 */
    suspend fun searchAll(sources: List<BookSource>, keyword: String): List<NetworkBookInfo> =
        coroutineScope {
            val enabled = sources.filter { it.enabled && it.searchUrl.isNotBlank() }
            enabled.map { source ->
                async(Dispatchers.IO) {
                    runCatching { search(source, keyword) }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten().distinctBy { it.bookUrl }
        }

    /** 访问详情页补全简介、封面与目录链接；解析为空时保留搜索结果中的原值。 */
    suspend fun fetchBookDetail(source: BookSource, info: NetworkBookInfo): NetworkBookInfo =
        withContext(Dispatchers.IO) {
            val response = runCatching { client.fetch(info.bookUrl, source.headers) }.getOrNull()
                ?: return@withContext info
            val ctx = RuleContext(url = response.url, baseUrl = source.url)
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
            if (rule.chapterList.isBlank()) return@withContext emptyList()
            var currentUrl = RuleEvaluator.resolveUrl(tocUrl.ifBlank { bookUrl }, source.url)
            if (currentUrl.isBlank()) return@withContext emptyList()

            val result = mutableListOf<ChapterLite>()
            val visited = mutableSetOf<String>()
            repeat(8) {
                if (currentUrl.isBlank() || !visited.add(currentUrl)) return@repeat
                val response = runCatching { client.fetch(currentUrl, source.headers) }.getOrNull()
                    ?: return@repeat
                val ctx = RuleContext(url = response.url, baseUrl = source.url, page = visited.size)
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
                val response = runCatching { client.fetch(currentUrl, source.headers) }.getOrNull()
                    ?: return@repeat
                val ctx = RuleContext(url = response.url, baseUrl = source.url, page = visited.size)
                val part = RuleEvaluator.evaluateFromInput(response.body, rule.content, ctx)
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
}
