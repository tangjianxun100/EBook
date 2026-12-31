/**
 * 数据访问对象（DAO）：封装书籍、章节与书源三张表的增删改查，
 * 负责模型对象与 ContentValues/Cursor 之间的相互转换，以及书源规则 JSON 的序列化。
 */
package com.tangjx.ebook.data.db

import android.content.ContentValues
import android.database.Cursor
import com.tangjx.ebook.data.model.Book
import com.tangjx.ebook.data.model.BookInfoRule
import com.tangjx.ebook.data.model.BookOrigin
import com.tangjx.ebook.data.model.BookSource
import com.tangjx.ebook.data.model.ContentRule
import com.tangjx.ebook.data.model.Chapter
import com.tangjx.ebook.data.model.SearchRule
import com.tangjx.ebook.data.model.TocRule
import org.json.JSONArray
import org.json.JSONObject

/** 书籍/章节/书源的数据库访问层，所有写操作均通过可写数据库连接执行。 */
class BookDao(private val dbHelper: DatabaseHelper) {

    private val db get() = dbHelper.writableDatabase

    /** 查询全部书籍，最近阅读过的排在前面。 */
    fun getAllBooks(): List<Book> = queryBooks(null, null, "last_read_at DESC, added_at DESC")

    /** 按主键查询单本书。 */
    fun getBook(id: Long): Book? = queryBooks("id = ?", arrayOf(id.toString()), null).firstOrNull()

    /** 通过文件 URI 查找已导入的本地书，用于导入时去重。 */
    fun findLocalBookByUri(uri: String): Book? =
        queryBooks("origin = ? AND uri = ?", arrayOf("0", uri), null).firstOrNull()

    /** 通过书籍详情链接查找已加入书架的网络书，用于去重。 */
    fun findNetworkBookByUrl(bookUrl: String): Book? =
        queryBooks("origin = ? AND book_url = ?", arrayOf("1", bookUrl), null).firstOrNull()

    /** 插入书籍并返回自增主键。 */
    fun insertBook(book: Book): Long = db.insert(DatabaseHelper.TABLE_BOOKS, null, book.toValues())

    /** 按主键更新书籍信息。 */
    fun updateBook(book: Book) {
        db.update(DatabaseHelper.TABLE_BOOKS, book.toValues(), "id = ?", arrayOf(book.id.toString()))
    }

    /** 删除书籍时级联删除其名下所有章节，避免产生孤儿数据。 */
    fun deleteBook(id: Long) {
        db.delete(DatabaseHelper.TABLE_CHAPTERS, "book_id = ?", arrayOf(id.toString()))
        db.delete(DatabaseHelper.TABLE_BOOKS, "id = ?", arrayOf(id.toString()))
    }

    /** 记录阅读进度：章节索引、章内字符偏移及阅读时间戳。 */
    fun updateReadingProgress(bookId: Long, chapterIndex: Int, offset: Int) {
        val values = ContentValues().apply {
            put("last_read_chapter", chapterIndex)
            put("last_read_offset", offset)
            put("last_read_at", System.currentTimeMillis())
        }
        db.update(DatabaseHelper.TABLE_BOOKS, values, "id = ?", arrayOf(bookId.toString()))
    }

    /** 按章节序号升序列出某本书的全部章节。 */
    fun getChapters(bookId: Long): List<Chapter> {
        val cursor = dbHelper.readableDatabase.query(
            DatabaseHelper.TABLE_CHAPTERS,
            null,
            "book_id = ?",
            arrayOf(bookId.toString()),
            null,
            null,
            "chapter_index ASC"
        )
        return cursor.use { it.mapChapters() }
    }

    /** 查询指定书的某一章节。 */
    fun getChapter(bookId: Long, index: Int): Chapter? {
        val cursor = dbHelper.readableDatabase.query(
            DatabaseHelper.TABLE_CHAPTERS,
            null,
            "book_id = ? AND chapter_index = ?",
            arrayOf(bookId.toString(), index.toString()),
            null,
            null,
            null,
            "1"
        )
        return cursor.use { it.mapChapters().firstOrNull() }
    }

    /** 在单个事务内重建某本书的章节列表，保证批量写入的原子性。 */
    fun replaceChapters(bookId: Long, chapters: List<Chapter>) {
        db.beginTransaction()
        try {
            db.delete(DatabaseHelper.TABLE_CHAPTERS, "book_id = ?", arrayOf(bookId.toString()))
            chapters.forEach { chapter ->
                val values = ContentValues().apply {
                    put("book_id", bookId)
                    put("chapter_index", chapter.index)
                    put("title", chapter.title)
                    put("url", chapter.url)
                    put("start_offset", chapter.startOffset)
                    put("end_offset", chapter.endOffset)
                    put("content", chapter.content)
                    put("cached", if (chapter.cached || chapter.content != null) 1 else 0)
                }
                db.insert(DatabaseHelper.TABLE_CHAPTERS, null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** 写入章节正文并标记为已缓存，供离线阅读使用。 */
    fun updateChapterContent(chapterId: Long, content: String) {
        val values = ContentValues().apply {
            put("content", content)
            put("cached", 1)
        }
        db.update(DatabaseHelper.TABLE_CHAPTERS, values, "id = ?", arrayOf(chapterId.toString()))
    }

    /** 统计某本书已缓存的章节数量。 */
    fun getCachedChapterCount(bookId: Long): Int {
        val cursor = dbHelper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM ${DatabaseHelper.TABLE_CHAPTERS} WHERE book_id = ? AND cached = 1",
            arrayOf(bookId.toString())
        )
        return cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    /** 按排序序号列出全部书源。 */
    fun getAllSources(): List<BookSource> {
        val cursor = dbHelper.readableDatabase.query(
            DatabaseHelper.TABLE_SOURCES, null, null, null, null, null, "sort_order ASC, id ASC"
        )
        return cursor.use { it.mapSources() }
    }

    /** 按主键查询单个书源。 */
    fun getSource(id: Long): BookSource? {
        val cursor = dbHelper.readableDatabase.query(
            DatabaseHelper.TABLE_SOURCES, null, "id = ?", arrayOf(id.toString()), null, null, null, "1"
        )
        return cursor.use { it.mapSources().firstOrNull() }
    }

    /** 插入书源并返回自增主键。 */
    fun insertSource(source: BookSource): Long =
        db.insert(DatabaseHelper.TABLE_SOURCES, null, source.toValues())

    /** 按主键更新书源配置。 */
    fun updateSource(source: BookSource) {
        db.update(
            DatabaseHelper.TABLE_SOURCES, source.toValues(), "id = ?", arrayOf(source.id.toString())
        )
    }

    /** 删除指定书源。 */
    fun deleteSource(id: Long) {
        db.delete(DatabaseHelper.TABLE_SOURCES, "id = ?", arrayOf(id.toString()))
    }

    /** 切换书源的启用状态（1 启用 / 0 停用）。 */
    fun setSourceEnabled(id: Long, enabled: Boolean) {
        val values = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        db.update(DatabaseHelper.TABLE_SOURCES, values, "id = ?", arrayOf(id.toString()))
    }

    /** 按条件查询书籍表，并用 use 确保 Cursor 关闭。 */
    private fun queryBooks(selection: String?, args: Array<String>?, orderBy: String?): List<Book> {
        val cursor = dbHelper.readableDatabase.query(
            DatabaseHelper.TABLE_BOOKS, null, selection, args, null, null, orderBy
        )
        return cursor.use { it.mapBooks() }
    }

    /** 将 Cursor 当前结果集逐行映射为书籍列表。 */
    private fun Cursor.mapBooks(): List<Book> = buildList {
        while (moveToNext()) {
            add(
                Book(
                    id = getLong(getColumnIndexOrThrow("id")),
                    name = getString(getColumnIndexOrThrow("name")).orEmpty(),
                    author = getString(getColumnIndexOrThrow("author")).orEmpty(),
                    origin = BookOrigin.from(getInt(getColumnIndexOrThrow("origin"))),
                    uri = getString(getColumnIndexOrThrow("uri")).orEmpty(),
                    encoding = getString(getColumnIndexOrThrow("encoding")).orEmpty(),
                    sourceUrl = getString(getColumnIndexOrThrow("source_url")).orEmpty(),
                    bookUrl = getString(getColumnIndexOrThrow("book_url")).orEmpty(),
                    tocUrl = getString(getColumnIndexOrThrow("toc_url")).orEmpty(),
                    coverUrl = getString(getColumnIndexOrThrow("cover_url")).orEmpty(),
                    intro = getString(getColumnIndexOrThrow("intro")).orEmpty(),
                    chapterCount = getInt(getColumnIndexOrThrow("chapter_count")),
                    lastReadChapter = getInt(getColumnIndexOrThrow("last_read_chapter")),
                    lastReadOffset = getInt(getColumnIndexOrThrow("last_read_offset")),
                    lastReadAt = getLong(getColumnIndexOrThrow("last_read_at")),
                    addedAt = getLong(getColumnIndexOrThrow("added_at"))
                )
            )
        }
    }

    /** 将 Cursor 当前结果集逐行映射为章节列表。 */
    private fun Cursor.mapChapters(): List<Chapter> = buildList {
        while (moveToNext()) {
            add(
                Chapter(
                    id = getLong(getColumnIndexOrThrow("id")),
                    bookId = getLong(getColumnIndexOrThrow("book_id")),
                    index = getInt(getColumnIndexOrThrow("chapter_index")),
                    title = getString(getColumnIndexOrThrow("title")).orEmpty(),
                    url = getString(getColumnIndexOrThrow("url")).orEmpty(),
                    startOffset = getInt(getColumnIndexOrThrow("start_offset")),
                    endOffset = getInt(getColumnIndexOrThrow("end_offset")),
                    content = getString(getColumnIndexOrThrow("content")),
                    cached = getInt(getColumnIndexOrThrow("cached")) == 1
                )
            )
        }
    }

    /** 将 Cursor 当前结果集逐行映射为书源列表，并还原 JSON 形式的各规则字段。 */
    private fun Cursor.mapSources(): List<BookSource> = buildList {
        while (moveToNext()) {
            val raw = getString(getColumnIndexOrThrow("raw_json")).orEmpty()
            // jsLib 直接由原始书源 JSON 还原，避免修改数据库表结构
            val jsLib = runCatching {
                val obj = JSONObject(raw)
                when (val value = obj.opt("jsLib")) {
                    is String -> value
                    is JSONArray -> (0 until value.length()).joinToString("\n") { value.optString(it) }
                    else -> ""
                }
            }.getOrDefault("")
            add(
                BookSource(
                    jsLib = jsLib,
                    id = getLong(getColumnIndexOrThrow("id")),
                    name = getString(getColumnIndexOrThrow("name")).orEmpty(),
                    url = getString(getColumnIndexOrThrow("url")).orEmpty(),
                    enabled = getInt(getColumnIndexOrThrow("enabled")) == 1,
                    searchUrl = getString(getColumnIndexOrThrow("search_url")).orEmpty(),
                    headers = parseStringMap(getString(getColumnIndexOrThrow("headers_json"))),
                    ruleSearch = parseJson(getString(getColumnIndexOrThrow("rule_search_json"))) {
                        SearchRule(
                            bookList = it.optString("bookList"),
                            name = it.optString("name"),
                            author = it.optString("author"),
                            bookUrl = it.optString("bookUrl"),
                            intro = it.optString("intro"),
                            coverUrl = it.optString("coverUrl"),
                            tocUrl = it.optString("tocUrl")
                        )
                    },
                    ruleBookInfo = parseJson(getString(getColumnIndexOrThrow("rule_info_json"))) {
                        BookInfoRule(
                            name = it.optString("name"),
                            author = it.optString("author"),
                            intro = it.optString("intro"),
                            coverUrl = it.optString("coverUrl"),
                            tocUrl = it.optString("tocUrl")
                        )
                    },
                    ruleToc = parseJson(getString(getColumnIndexOrThrow("rule_toc_json"))) {
                        TocRule(
                            chapterList = it.optString("chapterList"),
                            chapterName = it.optString("chapterName"),
                            chapterUrl = it.optString("chapterUrl"),
                            nextTocUrl = it.optString("nextTocUrl")
                        )
                    },
                    ruleContent = parseJson(getString(getColumnIndexOrThrow("rule_content_json"))) {
                        ContentRule(
                            content = it.optString("content"),
                            nextContentUrl = it.optString("nextContentUrl")
                        )
                    },
                    rawJson = raw,
                    order = getInt(getColumnIndexOrThrow("sort_order"))
                )
            )
        }
    }

    /** 将书籍模型转换为数据库列值；id 为 0 时由数据库自增生成主键。 */
    private fun Book.toValues(): ContentValues = ContentValues().apply {
        if (id != 0L) put("id", id)
        put("name", name)
        put("author", author)
        put("origin", origin.value)
        put("uri", uri)
        put("encoding", encoding)
        put("source_url", sourceUrl)
        put("book_url", bookUrl)
        put("toc_url", tocUrl)
        put("cover_url", coverUrl)
        put("intro", intro)
        put("chapter_count", chapterCount)
        put("last_read_chapter", lastReadChapter)
        put("last_read_offset", lastReadOffset)
        put("last_read_at", lastReadAt)
        put("added_at", addedAt)
    }

    /** 将书源模型转换为数据库列值，规则对象序列化为 JSON 字符串存储。 */
    private fun BookSource.toValues(): ContentValues = ContentValues().apply {
        if (id != 0L) put("id", id)
        put("name", name)
        put("url", url)
        put("enabled", if (enabled) 1 else 0)
        put("search_url", searchUrl)
        put("headers_json", JSONObject(headers.mapValues { it.value as Any }).toString())
        put("rule_search_json", JSONObject().apply {
            put("bookList", ruleSearch.bookList)
            put("name", ruleSearch.name)
            put("author", ruleSearch.author)
            put("bookUrl", ruleSearch.bookUrl)
            put("intro", ruleSearch.intro)
            put("coverUrl", ruleSearch.coverUrl)
            put("tocUrl", ruleSearch.tocUrl)
        }.toString())
        put("rule_info_json", JSONObject().apply {
            put("name", ruleBookInfo.name)
            put("author", ruleBookInfo.author)
            put("intro", ruleBookInfo.intro)
            put("coverUrl", ruleBookInfo.coverUrl)
            put("tocUrl", ruleBookInfo.tocUrl)
        }.toString())
        put("rule_toc_json", JSONObject().apply {
            put("chapterList", ruleToc.chapterList)
            put("chapterName", ruleToc.chapterName)
            put("chapterUrl", ruleToc.chapterUrl)
            put("nextTocUrl", ruleToc.nextTocUrl)
        }.toString())
        put("rule_content_json", JSONObject().apply {
            put("content", ruleContent.content)
            put("nextContentUrl", ruleContent.nextContentUrl)
        }.toString())
        put("raw_json", rawJson)
        put("sort_order", order)
    }

    /** 解析规则 JSON；内容损坏时回退到空对象，避免单条脏数据导致整个书源列表加载失败。 */
    private inline fun <T> parseJson(raw: String?, transform: (JSONObject) -> T): T =
        runCatching { transform(JSONObject(raw ?: "{}")) }.getOrDefault(transform(JSONObject()))

    /** 将请求头 JSON 还原为字符串键值对映射。 */
    private fun parseStringMap(raw: String?): Map<String, String> {
        val jsonObject = runCatching { JSONObject(raw ?: "{}") }.getOrNull() ?: return emptyMap()
        return buildMap {
            for (key in jsonObject.keys()) {
                put(key, jsonObject.optString(key))
            }
        }
    }
}
