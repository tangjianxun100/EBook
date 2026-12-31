/**
 * 领域模型模块：定义书籍、章节、书源规则、阅读设置与搜索结果等核心数据结构，
 * 供数据库层、阅读引擎与各界面共享。
 */
package com.tangjx.ebook.data.model

/** 书籍来源：本地 txt 或网络书源。 */
enum class BookOrigin(val value: Int) {
    LOCAL(0),
    NETWORK(1);

    companion object {
        /** 将数据库整数值还原为来源枚举，未知值按本地书处理。 */
        fun from(value: Int): BookOrigin = entries.firstOrNull { it.value == value } ?: LOCAL
    }
}

/** 书架中的一本书，同时承载本地书与网络书的元数据及阅读进度。 */
data class Book(
    val id: Long = 0,
    val name: String,
    val author: String = "",
    val origin: BookOrigin = BookOrigin.LOCAL,
    val uri: String = "",
    val encoding: String = "",
    val sourceUrl: String = "",
    val bookUrl: String = "",
    val tocUrl: String = "",
    val coverUrl: String = "",
    val intro: String = "",
    val chapterCount: Int = 0,
    val lastReadChapter: Int = 0,
    val lastReadOffset: Int = 0,
    val lastReadAt: Long = 0L,
    val addedAt: Long = System.currentTimeMillis()
)

/** 书籍的单个章节；本地书用 startOffset/endOffset 指向正文区间，网络书用 url 与 content。 */
data class Chapter(
    val id: Long = 0,
    val bookId: Long,
    val index: Int,
    val title: String,
    val url: String = "",
    val startOffset: Int = 0,
    val endOffset: Int = 0,
    val content: String? = null,
    val cached: Boolean = false
)

/** 书源「搜索」接口规则：定位结果列表并提取书名、作者、详情链接等字段。 */
data class SearchRule(
    val bookList: String = "",
    val name: String = "",
    val author: String = "",
    val bookUrl: String = "",
    val intro: String = "",
    val coverUrl: String = "",
    val tocUrl: String = ""
)

/** 书源「书籍详情」接口规则：补全简介、封面与目录链接。 */
data class BookInfoRule(
    val name: String = "",
    val author: String = "",
    val intro: String = "",
    val coverUrl: String = "",
    val tocUrl: String = ""
)

/** 书源「目录」接口规则：提取章节列表以及下一页目录地址。 */
data class TocRule(
    val chapterList: String = "",
    val chapterName: String = "",
    val chapterUrl: String = "",
    val nextTocUrl: String = ""
)

/** 书源「正文」接口规则：提取章节正文以及下一页正文地址。 */
data class ContentRule(
    val content: String = "",
    val nextContentUrl: String = ""
)

/** 可导入的书源配置，包含请求地址、请求头与四类解析规则。 */
data class BookSource(
    val id: Long = 0,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val searchUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val ruleSearch: SearchRule = SearchRule(),
    val ruleBookInfo: BookInfoRule = BookInfoRule(),
    val ruleToc: TocRule = TocRule(),
    val ruleContent: ContentRule = ContentRule(),
    val jsLib: String = "",
    val rawJson: String = "",
    val order: Int = 0
)

/** 网络搜索返回的书籍概要信息，加入书架前用于展示详情与目录预览。 */
data class NetworkBookInfo(
    val name: String,
    val author: String = "",
    val bookUrl: String,
    val tocUrl: String = "",
    val coverUrl: String = "",
    val intro: String = "",
    val sourceName: String = "",
    val sourceUrl: String = "",
    val sourceId: Long = 0
)

/** 阅读器配色方案。 */
enum class ReaderTheme(val key: String, val label: String) {
    DAY("day", "日间"),
    CREAM("cream", "米黄"),
    GREEN("green", "护眼绿"),
    NIGHT("night", "夜间");

    companion object {
        /** 按存储 key 还原配色，未知值默认米黄。 */
        fun from(key: String): ReaderTheme = entries.firstOrNull { it.key == key } ?: CREAM
    }
}

/** 阅读器偏好设置，持久化到 SharedPreferences。 */
data class ReaderSettings(
    val fontSize: Float = 18f,
    val lineSpacing: Float = 1.6f,
    val paragraphIndent: Boolean = true,
    val theme: ReaderTheme = ReaderTheme.CREAM,
    val brightnessFollowSystem: Boolean = true,
    val brightness: Float = 0.85f,
    val keepScreenOn: Boolean = false,
    val pageTurnAnimation: Boolean = true
)

/** 一次章内/全书搜索的命中结果，包含可跳转的字符位置与上下文片段。 */
data class SearchHit(
    val chapterIndex: Int,
    val chapterTitle: String,
    val start: Int,
    val end: Int,
    val snippet: String
)

/** 扫描到的本地 txt 文件描述。 */
data class ScannedTxtFile(
    val name: String,
    val path: String,
    val size: Long,
    val uri: String,
    val displayPath: String
)
