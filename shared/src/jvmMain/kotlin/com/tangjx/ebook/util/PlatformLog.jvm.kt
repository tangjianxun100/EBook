/** JVM 平台日志实现，输出到标准输出/错误流。 */
package com.tangjx.ebook.util

actual fun logDebug(tag: String, message: String) = println("D/$tag: $message")
actual fun logWarn(tag: String, message: String, error: Throwable?) {
    System.err.println("W/$tag: $message")
    error?.printStackTrace()
}
actual fun logError(tag: String, message: String, error: Throwable?) {
    System.err.println("E/$tag: $message")
    error?.printStackTrace()
}
