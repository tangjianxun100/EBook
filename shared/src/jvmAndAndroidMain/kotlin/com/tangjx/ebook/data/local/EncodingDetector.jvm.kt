/** JVM/Android 平台基于 java.nio.charset 的字节解码实现。 */
package com.tangjx.ebook.data.local

import java.nio.ByteBuffer
import java.nio.charset.Charset

actual fun decodeBytes(bytes: ByteArray, encoding: String): String {
    val charset = runCatching { Charset.forName(encoding) }.getOrDefault(Charsets.UTF_8)
    return charset.decode(ByteBuffer.wrap(bytes)).toString()
}
