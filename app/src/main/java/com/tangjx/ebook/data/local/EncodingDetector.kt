/**
 * 编码探测模块：自动识别本地 txt 文件的字符编码（UTF-8/UTF-16/GB18030），
 * 并去除 BOM 头后解码为字符串，解决中文小说常见的 GBK/GB18030 乱码问题。
 */
package com.tangjx.ebook.data.local

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** 文本编码探测器与解码器。 */
object EncodingDetector {

    /**
     * 根据字节特征推断字符集。
     * 依次检查 BOM、UTF-16 零字节分布规律，最后严格校验 UTF-8，失败则回退 GB18030。
     */
    fun detect(bytes: ByteArray): Charset {
        if (bytes.isEmpty()) return StandardCharsets.UTF_8

        // UTF-8 BOM：EF BB BF
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) return StandardCharsets.UTF_8

        // UTF-16 小端 / 大端 BOM
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return Charset.forName("UTF-16LE")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return Charset.forName("UTF-16BE")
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
        if (evenNul > 8 && evenNul > oddNul * 4) return Charset.forName("UTF-16LE")
        if (oddNul > 8 && oddNul > evenNul * 4) return Charset.forName("UTF-16BE")

        // 严格按 UTF-8 解码采样，无非法字节才认定为 UTF-8
        if (isValidUtf8(sample)) return StandardCharsets.UTF_8

        // 中文 txt 常见 GBK/GB2312 均可由超集 GB18030 覆盖
        return runCatching { Charset.forName("GB18030") }.getOrDefault(StandardCharsets.UTF_8)
    }

    /** 返回探测到的编码名称（如 UTF-8、GB18030）。 */
    fun detectName(bytes: ByteArray): String = detect(bytes).name()

    /**
     * 将字节数组解码为字符串。
     * @param encoding 已知编码时优先使用；为空或非法时自动探测。
     */
    fun decode(bytes: ByteArray, encoding: String? = null): String {
        if (bytes.isEmpty()) return ""
        val charset = if (encoding.isNullOrBlank()) detect(bytes) else
            runCatching { Charset.forName(encoding) }.getOrDefault(detect(bytes))
        val cleanBytes = stripBom(bytes, charset)
        return charset.decode(ByteBuffer.wrap(cleanBytes)).toString()
    }

    /** 去掉对应编码的 BOM 头，避免解码后正文开头出现不可见字符。 */
    private fun stripBom(bytes: ByteArray, charset: Charset): ByteArray {
        return when (charset.name().uppercase()) {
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

    /** 以 REPORT 模式校验采样字节是否为合法 UTF-8。 */
    private fun isValidUtf8(bytes: ByteArray): Boolean {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: CharacterCodingException) {
            false
        }
    }
}
