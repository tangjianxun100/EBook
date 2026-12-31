/** Android 平台日志实现，输出到 Logcat。 */
package com.tangjx.ebook.util

import android.util.Log

actual fun logDebug(tag: String, message: String) { Log.d(tag, message) }
actual fun logWarn(tag: String, message: String, error: Throwable?) {
    if (error != null) Log.w(tag, message, error) else Log.w(tag, message)
}
actual fun logError(tag: String, message: String, error: Throwable?) {
    if (error != null) Log.e(tag, message, error) else Log.e(tag, message)
}
