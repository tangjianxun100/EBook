/**
 * 书源 JSON 解析模块：兼容「阅读」App 导出的书源格式，
 * 将单个或多个书源 JSON 解析为 [BookSource] 模型，并兼容规则字段为字符串或字符串数组两种写法。
 */
package com.tangjx.ebook.source

import com.tangjx.ebook.data.model.BookInfoRule
import com.tangjx.ebook.data.model.BookSource
import com.tangjx.ebook.data.model.ContentRule
import com.tangjx.ebook.data.model.SearchRule
import com.tangjx.ebook.data.model.TocRule
import org.json.JSONArray
import org.json.JSONObject

/** 书源配置解析器。 */
object BookSourceParser {

    /** 解析书源 JSON 数组或单个对象，字段缺失或格式非法时忽略对应条目。 */
    fun parse(jsonText: String): List<BookSource> {
        val trimmed = jsonText.trim()
        if (trimmed.isEmpty()) return emptyList()
        return when {
            trimmed.startsWith("[") -> {
                val array = JSONArray(trimmed)
                (0 until array.length()).mapNotNull { idx ->
                    array.optJSONObject(idx)?.let { parseOne(it, trimmed) }
                }
            }

            trimmed.startsWith("{") -> listOfNotNull(parseOne(JSONObject(trimmed), trimmed))

            else -> emptyList()
        }
    }

    /** 解析单个书源对象，名称和站点地址均非空才算有效书源；raw 保留原始 JSON 便于回溯。 */
    private fun parseOne(json: JSONObject, raw: String): BookSource? {
        // 兼容「阅读」的 bookSourceName/bookSourceUrl 与简写 name/url
        val name = json.optString("bookSourceName").ifBlank { json.optString("name") }
        val url = json.optString("bookSourceUrl").ifBlank { json.optString("url") }
        if (name.isBlank() || url.isBlank()) return null

        val search = json.optJSONObject("ruleSearch") ?: JSONObject()
        val info = json.optJSONObject("ruleBookInfo") ?: json.optJSONObject("ruleInfo")
            ?: JSONObject()
        val toc = json.optJSONObject("ruleToc") ?: JSONObject()
        val content = json.optJSONObject("ruleContent") ?: JSONObject()

        return BookSource(
            name = name,
            url = url,
            enabled = json.optBoolean("enabled", true),
            searchUrl = optRule(json, "searchUrl"),
            headers = parseHeaders(json.opt("header")),
            ruleSearch = SearchRule(
                bookList = optRule(search, "bookList"),
                name = optRule(search, "name"),
                author = optRule(search, "author"),
                bookUrl = optRule(search, "bookUrl"),
                intro = optRule(search, "intro"),
                coverUrl = optRule(search, "coverUrl"),
                tocUrl = optRule(search, "tocUrl")
            ),
            ruleBookInfo = BookInfoRule(
                name = optRule(info, "name"),
                author = optRule(info, "author"),
                intro = optRule(info, "intro"),
                coverUrl = optRule(info, "coverUrl"),
                tocUrl = optRule(info, "tocUrl")
            ),
            ruleToc = TocRule(
                chapterList = optRule(toc, "chapterList"),
                chapterName = optRule(toc, "chapterName"),
                chapterUrl = optRule(toc, "chapterUrl"),
                nextTocUrl = optRule(toc, "nextTocUrl")
            ),
            ruleContent = ContentRule(
                content = optRule(content, "content"),
                nextContentUrl = optRule(content, "nextContentUrl")
            ),
            jsLib = optJsLib(json.opt("jsLib")),
            rawJson = raw
        )
    }

    /** 规则值可能是字符串或字符串数组，数组用 || 连接以支持多规则依次尝试。 */
    private fun optRule(json: JSONObject, key: String): String {
        return when (val value = json.opt(key)) {
            is String -> value
            is JSONArray -> (0 until value.length()).joinToString("||") { value.optString(it) }
            else -> ""
        }
    }

    /** jsLib 可能是单个脚本字符串或脚本数组，数组按换行拼接为一段脚本库。 */
    private fun optJsLib(value: Any?): String = when (value) {
        is String -> value
        is JSONArray -> (0 until value.length()).joinToString("\n") { value.optString(it) }
        else -> ""
    }

    /** 请求头可能是 JSON 对象或 JSON 字符串，统一还原为键值对映射。 */
    private fun parseHeaders(value: Any?): Map<String, String> {
        val jsonObject = when (value) {
            is JSONObject -> value
            is String -> runCatching { JSONObject(value) }.getOrNull()
            else -> null
        } ?: return emptyMap()
        return buildMap {
            for (key in jsonObject.keys()) {
                put(key, jsonObject.optString(key))
            }
        }
    }
}
