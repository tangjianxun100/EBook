/** 跨平台日志抽象：共享层通过它输出调试与异常信息，各平台映射到 Logcat 或标准输出。 */
package com.tangjx.ebook.util

/** 输出调试级别日志。 */
expect fun logDebug(tag: String, message: String)

/** 输出警告级别日志，可附带异常。 */
expect fun logWarn(tag: String, message: String, error: Throwable? = null)

/** 输出错误级别日志，可附带异常。 */
expect fun logError(tag: String, message: String, error: Throwable? = null)
