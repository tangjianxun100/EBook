/**
 * 应用入口模块：作为全局容器，负责初始化数据库、书籍仓库与阅读设置存储，
 * 并通过 [from] 为各界面提供统一的依赖访问入口。
 */
package com.tangjx.ebook

import android.app.Application
import com.tangjx.ebook.data.db.DatabaseHelper
import com.tangjx.ebook.data.repository.BookRepository
import com.tangjx.ebook.data.settings.AndroidSettingsBackend
import com.tangjx.ebook.data.settings.ReaderSettingsStore

/** 自定义 Application，持有应用级共享组件。 */
class EBookApp : Application() {
    /** SQLite 数据库助手，对外只读。 */
    lateinit var database: DatabaseHelper
        private set
    /** 统一书籍数据仓库，封装本地书与网络书的读写逻辑。 */
    lateinit var repository: BookRepository
        private set
    /** 阅读器偏好设置（字号、行距、配色等）存储。 */
    lateinit var settingsStore: ReaderSettingsStore
        private set

    /** 应用创建时按依赖顺序初始化数据库、仓库与设置存储。 */
    override fun onCreate() {
        super.onCreate()
        database = DatabaseHelper(this)
        repository = BookRepository(database, this)
        settingsStore = ReaderSettingsStore(AndroidSettingsBackend(this))
    }

    companion object {
        /** 由任意 Application 上下文取得本应用实例。 */
        fun from(application: Application): EBookApp = application as EBookApp
    }
}
