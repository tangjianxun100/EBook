/**
 * 章节内容获取与离线缓存模块：本地书按字符区间截取；网络书优先读取已缓存正文，
 * 未缓存时按书源规则在线抓取并写入数据库，从而支持离线阅读与二次打开加速。
 */
package com.tangjx.ebook.source

import com.tangjx.ebook.data.model.Book
import com.tangjx.ebook.data.model.BookOrigin
import com.tangjx.ebook.data.model.Chapter
import com.tangjx.ebook.data.repository.BookRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 统一提供章节正文加载与批量预下载能力。 */
class OfflineCacheManager(
    private val repository: BookRepository,
    private val network: NetworkBookService = NetworkBookService()
) {

    /**
     * 读取单章正文，网络章抓取成功后自动缓存。
     * 无法匹配书源时返回空串，由阅读页展示重试提示。
     */
    suspend fun loadContent(book: Book, chapter: Chapter): String = withContext(Dispatchers.IO) {
        if (book.origin == BookOrigin.LOCAL) return@withContext repository.loadChapterText(book, chapter)
        // 已缓存正文可能来自净化前的旧版本，读取时再净化一次以自愈历史脏数据
        if (chapter.cached && !chapter.content.isNullOrBlank()) {
            return@withContext ContentSanitizer.sanitize(chapter.content.orEmpty())
        }
        val source = repository.getAllSources().firstOrNull { it.url == book.sourceUrl }
            ?: return@withContext ""
        val content = network.fetchContent(source, chapter.url)
        if (content.isNotBlank() && chapter.id != 0L) {
            repository.cacheChapter(chapter.id, content)
        }
        content
    }

    /**
     * 批量预下载网络章节。
     * @param startIndex 起始章节序号
     * @param count 最多下载章节数
     * @param onProgress 每处理完一章回调（已完成数、总数）
     * @return 成功缓存（或原本已缓存）的章节数
     */
    suspend fun downloadChapters(
        book: Book,
        startIndex: Int = 0,
        count: Int = 20,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        if (book.origin != BookOrigin.NETWORK) return@withContext 0
        val source = repository.getAllSources().firstOrNull { it.url == book.sourceUrl }
            ?: return@withContext 0
        val chapters = repository.getChapters(book.id)
            .filter { it.index >= startIndex && it.url.isNotBlank() }
            .take(count)
        var success = 0
        chapters.forEachIndexed { idx, chapter ->
            if (chapter.cached && !chapter.content.isNullOrBlank()) {
                success++
            } else {
                val content = network.fetchContent(source, chapter.url)
                if (content.isNotBlank()) {
                    repository.cacheChapter(chapter.id, content)
                    success++
                }
            }
            onProgress(idx + 1, chapters.size)
        }
        success
    }
}
