/**
 * 编码探测模块：自动识别本地 txt 文件的字符编码（UTF-8/UTF-16/GB18030），
 * 并去除 BOM 头后解码为字符串，解决中文小说常见的 GBK/GB18030 乱码问题。
 */
package com.tangjx.ebook.data.local

/** 文本编码探测器与解码器；探测算法纯 Kotlin 实现，字节解码委托平台实现。 */
object EncodingDetector {

    /**
     * 根据字节特征推断字符集名。
     * 依次检查 BOM、UTF-16 零字节分布规律，最后严格校验 UTF-8，失败则回退 GB18030。
     */
    fun detect(bytes: ByteArray): String {
        if (bytes.isEmpty()) return "UTF-8"

        // UTF-8 BOM：EF BB BF
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) return "UTF-8"

        // UTF-16 小端 / 大端 BOM
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return "UTF-16LE"
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return "UTF-16BE"
        }

        // 无 BOM 时取前 64KB 采样，统计偶数位与奇数位零字节数量判断 UTF-16 字节序
        val sample = bytes.copyOfRange(0, minOf(bytes.size, 65536))
        var evenNul = 0
        var oddNul = 0
        for (i in sample.indices) {
            if (sample[i] == 0.toByte()) {
                if (i % 2 == 0) evenNul++ else oddNul++
            }
        }
        if (evenNul > 8 && evenNul > oddNul * 4) return "UTF-16LE"
        if (oddNul > 8 && oddNul > evenNul * 4) return "UTF-16BE"

        // 严格按 UTF-8 解码采样，无非法字节才认定为 UTF-8
        if (isValidUtf8(sample)) return "UTF-8"

        // 中文 txt 常见 GBK/GB2312 均可由超集 GB18030 覆盖
        return "GB18030"
    }

    /** 返回探测到的编码名称（如 UTF-8、GB18030）。 */
    fun detectName(bytes: ByteArray): String = detect(bytes)

    /**
     * 将字节数组解码为字符串。
     * @param encoding 已知编码时优先使用；为空或非法时自动探测。
     */
    fun decode(bytes: ByteArray, encoding: String? = null): String {
        if (bytes.isEmpty()) return ""
        val name = if (encoding.isNullOrBlank()) detect(bytes) else encoding
        val cleanBytes = stripBom(bytes, name)
        return decodeBytes(cleanBytes, name)
    }

    /** 去掉对应编码的 BOM 头，避免解码后正文开头出现不可见字符。 */
    private fun stripBom(bytes: ByteArray, encoding: String): ByteArray {
        return when (encoding.uppercase()) {
            "UTF-8" -> if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
            ) bytes.copyOfRange(3, bytes.size) else bytes

            "UTF-16LE" -> if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xFE.toByte()
            ) bytes.copyOfRange(2, bytes.size) else bytes

            "UTF-16BE" -> if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() &&
                bytes[1] == 0xFF.toByte()
            ) bytes.copyOfRange(2, bytes.size) else bytes

            else -> bytes
        }
    }

    /** 纯 Kotlin 校验采样字节是否为严格合法的 UTF-8 序列。 */
    private fun isValidUtf8(bytes: ByteArray): Boolean {
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            when {
                b <= 0x7F -> i++
                b in 0xC2..0xDF -> {
                    if (i + 1 >= bytes.size || !isContinuation(bytes[i + 1])) return false
                    i += 2
                }
                b == 0xE0 -> {
                    if (i + 2 >= bytes.size) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    if (b1 !in 0xA0..0xBF || !isContinuation(bytes[i + 2])) return false
                    i += 3
                }
                b in 0xE1..0xEC || b in 0xEE..0xEF -> {
                    if (i + 2 >= bytes.size || !isContinuation(bytes[i + 1]) ||
                        !isContinuation(bytes[i + 2])
                    ) return false
                    i += 3
                }
                b == 0xED -> {
                    if (i + 2 >= bytes.size) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    if (b1 !in 0x80..0x9F || !isContinuation(bytes[i + 2])) return false
                    i += 3
                }
                b == 0xF0 -> {
                    if (i + 3 >= bytes.size) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    if (b1 !in 0x90..0xBF || !isContinuation(bytes[i + 2]) ||
                        !isContinuation(bytes[i + 3])
                    ) return false
                    i += 4
                }
                b in 0xF1..0xF3 -> {
                    if (i + 3 >= bytes.size || !isContinuation(bytes[i + 1]) ||
                        !isContinuation(bytes[i + 2]) || !isContinuation(bytes[i + 3])
                    ) return false
                    i += 4
                }
                b == 0xF4 -> {
                    if (i + 3 >= bytes.size) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    if (b1 !in 0x80..0x8F || !isContinuation(bytes[i + 2]) ||
                        !isContinuation(bytes[i + 3])
                    ) return false
                    i += 4
                }
                else -> return false
            }
        }
        return true
    }

    private fun isContinuation(byte: Byte): Boolean = (byte.toInt() and 0xC0) == 0x80
}

/** 按指定编码名将去 BOM 后的字节解码为字符串；未知编码时回退 UTF-8。 */
expect fun decodeBytes(bytes: ByteArray, encoding: String): String
