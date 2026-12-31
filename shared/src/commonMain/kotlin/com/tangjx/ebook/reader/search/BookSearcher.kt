/**
 * 书中搜索模块：在单章或全书范围内查找关键字，产出包含命中字符区间与上下文片段的
 * [SearchHit]，供阅读器定位到对应页并高亮显示。
 */
package com.tangjx.ebook.reader.search

import com.tangjx.ebook.data.model.Chapter
import com.tangjx.ebook.data.model.SearchHit

/** 章内与全书关键字搜索器。 */
object BookSearcher {

    /**
     * 在单段文本中查找关键字（忽略大小写）。
     * @param start 命中词在 text 中的起始字符下标
     * @param snippet 命中位置前后约 18/22 字的上下文预览，换行替换为空格
     */
    fun searchInText(
        text: String,
        keyword: String,
        chapterIndex: Int,
        chapterTitle: String,
        maxResults: Int = 200
    ): List<SearchHit> {
        val query = keyword.trim()
        if (query.isEmpty() || text.isEmpty()) return emptyList()
        val hits = mutableListOf<SearchHit>()
        var fromIndex = 0
        while (fromIndex < text.length && hits.size < maxResults) {
            val found = text.indexOf(query, fromIndex, ignoreCase = true)
            if (found < 0) break
            val end = found + query.length
            val snippetStart = maxOf(0, found - 18)
            val snippetEnd = minOf(text.length, end + 22)
            val snippet = text.substring(snippetStart, snippetEnd)
                .replace('\n', ' ')
                .replace('\r', ' ')
                .trim()
            hits.add(
                SearchHit(
                    chapterIndex = chapterIndex,
                    chapterTitle = chapterTitle,
                    start = found,
                    end = end,
                    snippet = snippet
                )
            )
            fromIndex = end
        }
        return hits
    }

    /**
     * 跨章节搜索：按需加载每章正文，命中数达到上限即停止，避免全书扫描过慢。
     * @param loadText 由调用方提供的章节正文加载器（本地截取或网络缓存读取）
     */
    suspend fun searchAcross(
        chapters: List<Chapter>,
        loadText: suspend (Chapter) -> String,
        keyword: String,
        maxResults: Int = 200
    ): List<SearchHit> {
        val query = keyword.trim()
        if (query.isEmpty()) return emptyList()
        val hits = mutableListOf<SearchHit>()
        for (chapter in chapters) {
            // 单章读取失败时跳过，继续搜索后续章节
            val text = runCatching { loadText(chapter) }.getOrNull() ?: continue
            hits.addAll(
                searchInText(
                    text = text,
                    keyword = query,
                    chapterIndex = chapter.index,
                    chapterTitle = chapter.title,
                    maxResults = maxResults - hits.size
                )
            )
            if (hits.size >= maxResults) break
        }
        return hits
    }
}
