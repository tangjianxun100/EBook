/** [EncodingDetector] 单元测试：验证 UTF-8/UTF-16 BOM 探测与 GB18030 中文解码。 */
package com.tangjx.ebook

import com.tangjx.ebook.data.local.EncodingDetector
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.StandardCharsets

class EncodingDetectorTest {

    /** 带 UTF-8 BOM 的字节流应识别为 UTF-8 且解码去除 BOM。 */
    @Test
    fun detectUtf8WithBom() {
        val content = "第一章 春风又绿江南岸"
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            content.toByteArray(StandardCharsets.UTF_8)
        assertEquals("UTF-8", EncodingDetector.detectName(bytes))
        assertEquals(content, EncodingDetector.decode(bytes))
    }

    /** 带 UTF-16LE BOM 的字节流应正确探测并解码。 */
    @Test
    fun detectUtf16Le() {
        val content = "第二章 明月几时有"
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            content.toByteArray(Charsets.UTF_16LE)
        assertEquals("UTF-16LE", EncodingDetector.detectName(bytes))
        assertEquals(content, EncodingDetector.decode(bytes))
    }

    /** 指定 GB18030 编码时中文正文可无损还原。 */
    @Test
    fun decodeGb18030ChineseText() {
        val content = "第三章 床前明月光，疑是地上霜。"
        val bytes = content.toByteArray(java.nio.charset.Charset.forName("GB18030"))
        assertEquals(content, EncodingDetector.decode(bytes, "GB18030"))
    }
}
