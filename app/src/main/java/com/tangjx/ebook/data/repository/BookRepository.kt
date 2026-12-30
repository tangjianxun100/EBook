/**
 * 统一书籍仓库：对上层屏蔽本地书与网络书的存储差异，
 * 所有数据库与文件 IO 操作均切换到 Dispatchers.IO 执行，避免阻塞主线程。
 */
package com.tangjx.ebook.data.repository

import android.content.Context
import android.util.Log
import com.tangjx.ebook.data.db.BookDao
import com.tangjx.ebook.data.db.DatabaseHelper
import com.tangjx.ebook.data.local.LocalBookScanner
import com.tangjx.ebook.data.local.TxtChapterParser
import com.tangjx.ebook.data.model.Book
import com.tangjx.ebook.data.model.BookOrigin
import com.tangjx.ebook.data.model.BookSource
import com.tangjx.ebook.data.model.Chapter
import com.tangjx.ebook.data.model.NetworkBookInfo
import com.tangjx.ebook.data.model.ScannedTxtFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 提供书籍、章节、书源的统一读写接口，并负责本地 txt 导入与分章。 */
class BookRepository(
    dbHelper: DatabaseHelper,
    context: Context
) {
    val dao = BookDao(dbHelper)
    val scanner = LocalBookScanner(context)

    suspend fun getAllBooks(): List<Book> = withContext(Dispatchers.IO) { dao.getAllBooks() }

    suspend fun getBook(id: Long): Book? = withContext(Dispatchers.IO) { dao.getBook(id) }

    suspend fun getChapters(bookId: Long): List<Chapter> =
        withContext(Dispatchers.IO) { dao.getChapters(bookId) }

    suspend fun getChapter(bookId: Long, index: Int): Chapter? =
        withContext(Dispatchers.IO) { dao.getChapter(bookId, index) }

    suspend fun deleteBook(id: Long) = withContext(Dispatchers.IO) { dao.deleteBook(id) }

    /** 保存阅读进度（章节索引 + 章内字符偏移）。 */
    suspend fun updateProgress(bookId: Long, chapterIndex: Int, offset: Int) =
        withContext(Dispatchers.IO) { dao.updateReadingProgress(bookId, chapterIndex, offset) }

    suspend fun getAllSources(): List<BookSource> =
        withContext(Dispatchers.IO) { dao.getAllSources() }

    /** 新增或更新书源，返回其数据库主键。 */
    suspend fun saveSource(source: BookSource): Long = withContext(Dispatchers.IO) {
        if (source.id == 0L) dao.insertSource(source) else {
            dao.updateSource(source)
            source.id
        }
    }

    suspend fun deleteSource(id: Long) = withContext(Dispatchers.IO) { dao.deleteSource(id) }

    suspend fun setSourceEnabled(id: Long, enabled: Boolean) =
        withContext(Dispatchers.IO) { dao.setSourceEnabled(id, enabled) }

    /**
     * 批量导入本地 txt：按 URI 去重、读取并识别编码、智能分章后落库。
     * 每章正文随章节一并写入数据库，使后续阅读不再依赖原始文件 URI
     * （SAF 临时授权或文件移动/删除会导致 URI 失效）。
     * 单本读取失败时记录日志并跳过，不影响同批其它文件。
     * @return 本次新加入书架的书籍列表
     */
    suspend fun importLocalFiles(files: List<ScannedTxtFile>): List<Book> =
        withContext(Dispatchers.IO) {
            val imported = mutableListOf<Book>()
            files.forEach { file ->
                if (dao.findLocalBookByUri(file.uri) != null) return@forEach
                val textAndEncoding = runCatching { scanner.readText(file.uri) }.getOrElse {
                    Log.w(TAG, "读取本地文件失败：${file.uri}", it)
                    return@forEach
                }
                val (text, encoding) = textAndEncoding
                // 去掉扩展名作为书名
                val name = file.name.substringBeforeLast('.', file.name).ifBlank { file.name }
                val slices = TxtChapterParser.parse(text)
                val book = Book(
                    name = name,
                    author = detectAuthor(text),
                    origin = BookOrigin.LOCAL,
                    uri = file.uri,
                    encoding = encoding,
                    chapterCount = slices.size
                )
                val bookId = dao.insertBook(book)
                if (bookId > 0) {
                    val chapters = slices.mapIndexed { index, slice ->
                        val start = slice.startOffset.coerceIn(0, text.length)
                        val end = slice.endOffset.coerceIn(start, text.length)
                        Chapter(
                            bookId = bookId,
                            index = index,
                            title = slice.title,
                            startOffset = start,
                            endOffset = end,
                            content = text.substring(start, end)
                        )
                    }
                    dao.replaceChapters(bookId, chapters)
                    imported.add(book.copy(id = bookId))
                }
            }
            imported
        }

    /** 读取整个本地 txt 文本及其编码。 */
    suspend fun readLocalText(book: Book): Pair<String, String> =
        withContext(Dispatchers.IO) { scanner.readText(book.uri, book.encoding) }

    /**
     * 读取单章正文：优先返回已落库的章节正文，本地书与网络书统一逻辑。
     * 兼容旧版本导入、正文未入库的本地书：此时回退按字符区间从原文件截取，
     * 若 URI 已失效则抛出异常，由上层提示用户重新导入。
     */
    suspend fun loadChapterText(book: Book, chapter: Chapter): String =
        withContext(Dispatchers.IO) {
            if (!chapter.content.isNullOrEmpty()) return@withContext chapter.content.orEmpty()
            if (book.origin == BookOrigin.LOCAL) {
                val (text, _) = scanner.readText(book.uri, book.encoding)
                val start = chapter.startOffset.coerceIn(0, text.length)
                val end = chapter.endOffset.coerceIn(start, text.length)
                val content = text.substring(start, end)
                // 旧数据回退读取成功后回填正文，之后无需再依赖原始 URI
                if (chapter.id != 0L) dao.updateChapterContent(chapter.id, content)
                return@withContext content
            }
            ""
        }

    /** 将网络书籍及其目录加入书架，已存在（按详情链接判定）则直接返回已有记录。 */
    suspend fun addNetworkBook(info: NetworkBookInfo, chapters: List<Chapter>): Book =
        withContext(Dispatchers.IO) {
            val existing = dao.findNetworkBookByUrl(info.bookUrl)
            if (existing != null) return@withContext existing
            val book = Book(
                name = info.name,
                author = info.author,
                origin = BookOrigin.NETWORK,
                sourceUrl = info.sourceUrl,
                bookUrl = info.bookUrl,
                tocUrl = info.tocUrl,
                coverUrl = info.coverUrl,
                intro = info.intro,
                chapterCount = chapters.size
            )
            val bookId = dao.insertBook(book)
            if (bookId > 0) {
                dao.replaceChapters(
                    bookId,
                    chapters.mapIndexed { index, ch ->
                        ch.copy(id = 0, bookId = bookId, index = index)
                    }
                )
            }
            book.copy(id = bookId)
        }

    /** 更新书籍的章节总数（如目录扩充后）。 */
    suspend fun updateChapterCount(bookId: Long, count: Int) = withContext(Dispatchers.IO) {
        dao.getBook(bookId)?.let { dao.updateBook(it.copy(chapterCount = count)) }
    }

    /** 缓存网络章节正文并置为已缓存状态。 */
    suspend fun cacheChapter(chapterId: Long, content: String) =
        withContext(Dispatchers.IO) { dao.updateChapterContent(chapterId, content) }

    suspend fun getCachedChapterCount(bookId: Long): Int =
        withContext(Dispatchers.IO) { dao.getCachedChapterCount(bookId) }

    /** 从正文开头 800 字内尝试提取「作者：xxx」作为作者名。 */
    private fun detectAuthor(text: String): String {
        val head = text.take(800)
        val regex = Regex("""作者[：:\s]*([^\s，。,.\n\r]{2,24})""")
        return regex.find(head)?.groupValues?.getOrNull(1)?.takeIf { it.length >= 2 }.orEmpty()
    }

    companion object {
        private const val TAG = "BookRepository"
    }
}
