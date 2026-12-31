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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** 书源配置解析器，使用多平台 kotlinx.serialization 解析松散的「阅读」书源 JSON。 */
object BookSourceParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 解析书源 JSON 数组或单个对象，字段缺失或格式非法时忽略对应条目。 */
    fun parse(jsonText: String): List<BookSource> {
        val trimmed = jsonText.trim()
        if (trimmed.isEmpty()) return emptyList()
        val element = runCatching { json.parseToJsonElement(trimmed) }.getOrNull() ?: return emptyList()
        return when (element) {
            is JsonArray -> element.mapNotNull { (it as? JsonObject)?.let { parseOne(it, trimmed) } }
            is JsonObject -> listOfNotNull(parseOne(element, trimmed))
            else -> emptyList()
        }
    }

    /** 解析单个书源对象，名称和站点地址均非空才算有效书源；raw 保留原始 JSON 便于回溯。 */
    private fun parseOne(obj: JsonObject, raw: String): BookSource? {
        // 兼容「阅读」的 bookSourceName/bookSourceUrl 与简写 name/url
        val name = optString(obj, "bookSourceName").ifBlank { optString(obj, "name") }
        val url = optString(obj, "bookSourceUrl").ifBlank { optString(obj, "url") }
        if (name.isBlank() || url.isBlank()) return null

        val search = obj["ruleSearch"] as? JsonObject ?: JsonObject(emptyMap())
        val info = (obj["ruleBookInfo"] ?: obj["ruleInfo"]) as? JsonObject ?: JsonObject(emptyMap())
        val toc = obj["ruleToc"] as? JsonObject ?: JsonObject(emptyMap())
        val content = obj["ruleContent"] as? JsonObject ?: JsonObject(emptyMap())

        return BookSource(
            name = name,
            url = url,
            enabled = optBool(obj, "enabled", true),
            searchUrl = optRule(obj, "searchUrl"),
            headers = parseHeaders(obj["header"]),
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
            jsLib = optJsLib(obj["jsLib"]),
            rawJson = raw
        )
    }

    /** 读取字符串字段，非字符串返回空串。 */
    private fun optString(obj: JsonObject, key: String): String =
        (obj[key] as? JsonPrimitive)?.contentOrNull ?: ""

    private fun optBool(obj: JsonObject, key: String, default: Boolean): Boolean =
        (obj[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: default

    /** 规则值可能是字符串或字符串数组，数组用 || 连接以支持多规则依次尝试。 */
    private fun optRule(obj: JsonObject, key: String): String = when (val value = obj[key]) {
        is JsonPrimitive -> value.contentOrNull ?: ""
        is JsonArray -> value.joinToString("||") { (it as? JsonPrimitive)?.contentOrNull ?: "" }
        else -> ""
    }

    /** jsLib 可能是单个脚本字符串或脚本数组，数组按换行拼接为一段脚本库。 */
    private fun optJsLib(value: JsonElement?): String = when (value) {
        is JsonPrimitive -> value.contentOrNull ?: ""
        is JsonArray -> value.joinToString("\n") { (it as? JsonPrimitive)?.contentOrNull ?: "" }
        else -> ""
    }

    /** 请求头可能是 JSON 对象或 JSON 字符串，统一还原为键值对映射。 */
    private fun parseHeaders(value: JsonElement?): Map<String, String> {
        val obj = when (value) {
            is JsonObject -> value
            is JsonPrimitive -> runCatching { json.parseToJsonElement(value.content) }.getOrNull() as? JsonObject
            else -> null
        } ?: return emptyMap()
        return obj.mapNotNull { (key, element) ->
            (element as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }.toMap()
    }
}
