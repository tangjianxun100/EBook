/**
 * 网络请求模块：基于 OkHttp 的轻量 HTTP 客户端，统一设置超时、移动端 UA、
 * 书源自定义请求头，并复用 [EncodingDetector] 自动解码响应正文。
 */
package com.tangjx.ebook.source

import com.tangjx.ebook.data.local.EncodingDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** HTTP 响应结果：正文、最终重定向后的 URL 与状态码。 */
data class NetworkResponse(
    val body: String,
    val url: String,
    val code: Int
)

/** 执行书源网络请求的客户端；底层 OkHttpClient 全应用共享，避免重复创建连接池与线程池。 */
class NetworkClient {

    /** 在 IO 线程发起 GET 请求，默认附带移动端 User-Agent，支持书源自定义请求头覆盖。 */
    suspend fun fetch(url: String, headers: Map<String, String> = emptyMap()): NetworkResponse =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0 Mobile Safari/537.36"
                )
                .apply {
                    headers.forEach { (key, value) ->
                        if (value.isNotBlank()) header(key, value)
                    }
                }
                .build()

            SHARED_CLIENT.newCall(request).execute().use { response ->
                val bytes = response.body?.bytes() ?: ByteArray(0)
                NetworkResponse(
                    body = EncodingDetector.decode(bytes),
                    url = response.request.url.toString(),
                    code = response.code
                )
            }
        }

    companion object {
        /** OkHttp 设计为长生命周期复用，全应用共享单一实例以复用连接池与线程池。 */
        private val SHARED_CLIENT: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
