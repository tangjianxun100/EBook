/**
 * 数据库定义模块：创建并维护 SQLite 数据库表结构，包含书籍、章节与书源三张表。
 * 采用原生 SQLiteOpenHelper，避免引入额外的注解处理器依赖。
 */
package com.tangjx.ebook.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** 电子书本地数据库助手，负责建表与版本升级。 */
class DatabaseHelper(context: Context) : SQLiteOpenHelper(
    context.applicationContext, DB_NAME, null, DB_VERSION
) {

    /** 首次创建数据库时依次建立书籍表、章节表与书源表。 */
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(SQL_CREATE_BOOKS)
        db.execSQL(SQL_CREATE_CHAPTERS)
        db.execSQL(SQL_CREATE_BOOK_SOURCES)
    }

    /** 数据库版本升级入口，当前版本无需迁移。 */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // 预留升级路径
        }
    }

    companion object {
        private const val DB_NAME = "ebook.db"
        private const val DB_VERSION = 1

        /** 书籍表：同时保存本地 txt 书与网络书，以及各自的阅读进度。 */
        const val TABLE_BOOKS = "books"
        /** 章节表：保存章节索引、正文与离线缓存标记。 */
        const val TABLE_CHAPTERS = "chapters"
        /** 书源表：保存导入的书源规则 JSON 与启用状态。 */
        const val TABLE_SOURCES = "book_sources"

        private const val SQL_CREATE_BOOKS = """
            CREATE TABLE IF NOT EXISTS $TABLE_BOOKS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                author TEXT NOT NULL DEFAULT '',
                origin INTEGER NOT NULL DEFAULT 0,
                uri TEXT NOT NULL DEFAULT '',
                encoding TEXT NOT NULL DEFAULT '',
                source_url TEXT NOT NULL DEFAULT '',
                book_url TEXT NOT NULL DEFAULT '',
                toc_url TEXT NOT NULL DEFAULT '',
                cover_url TEXT NOT NULL DEFAULT '',
                intro TEXT NOT NULL DEFAULT '',
                chapter_count INTEGER NOT NULL DEFAULT 0,
                last_read_chapter INTEGER NOT NULL DEFAULT 0,
                last_read_offset INTEGER NOT NULL DEFAULT 0,
                last_read_at INTEGER NOT NULL DEFAULT 0,
                added_at INTEGER NOT NULL DEFAULT 0
            )
        """

        // (book_id, chapter_index) 唯一约束，保证同一本书的章节不重复
        private const val SQL_CREATE_CHAPTERS = """
            CREATE TABLE IF NOT EXISTS $TABLE_CHAPTERS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                book_id INTEGER NOT NULL,
                chapter_index INTEGER NOT NULL,
                title TEXT NOT NULL,
                url TEXT NOT NULL DEFAULT '',
                start_offset INTEGER NOT NULL DEFAULT 0,
                end_offset INTEGER NOT NULL DEFAULT 0,
                content TEXT,
                cached INTEGER NOT NULL DEFAULT 0,
                UNIQUE(book_id, chapter_index)
            )
        """

        // 规则字段以 JSON 文本存储，raw_json 保留原始书源便于后续编辑或导出
        private const val SQL_CREATE_BOOK_SOURCES = """
            CREATE TABLE IF NOT EXISTS $TABLE_SOURCES (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                url TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                search_url TEXT NOT NULL DEFAULT '',
                headers_json TEXT NOT NULL DEFAULT '{}',
                rule_search_json TEXT NOT NULL DEFAULT '{}',
                rule_info_json TEXT NOT NULL DEFAULT '{}',
                rule_toc_json TEXT NOT NULL DEFAULT '{}',
                rule_content_json TEXT NOT NULL DEFAULT '{}',
                raw_json TEXT NOT NULL DEFAULT '',
                sort_order INTEGER NOT NULL DEFAULT 0
            )
        """
    }
}
