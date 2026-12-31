/** [EncodingDetector] 单元测试：验证 UTF-8/UTF-16 BOM 探测与 GB18030 中文解码。 */
package com.tangjx.ebook

import com.tangjx.ebook.data.local.EncodingDetector
import kotlin.test.Test
import kotlin.test.assertEquals

class EncodingDetectorTest {

    /** 带 UTF-8 BOM 的字节流应识别为 UTF-8 且解码去除 BOM。 */
    @Test
    fun detectUtf8WithBom() {
        val content = "第一章 春风又绿江南岸"
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            content.encodeToByteArray()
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

    /** 指定 GB18030 编码时中文正文可无损还原（硬编码「第三章 床前明月光，疑是地上霜。」的 GB18030 字节）。 */
    @Test
    fun decodeGb18030ChineseText() {
        val bytes = byteArrayOf(
            0xB5.toByte(), 0xDA.toByte(), 0xC8.toByte(), 0xFD.toByte(), 0xD5.toByte(), 0xC2.toByte(),
            0x20, 0xB4.toByte(), 0xB2.toByte(), 0xC7.toByte(), 0xB0.toByte(), 0xC3.toByte(),
            0xF7.toByte(), 0xD4.toByte(), 0xC2.toByte(), 0xB9.toByte(), 0xE2.toByte(), 0xA3.toByte(),
            0xAC.toByte(), 0xD2.toByte(), 0xC9.toByte(), 0xCA.toByte(), 0xC7.toByte(), 0xB5.toByte(),
            0xD8.toByte(), 0xC9.toByte(), 0xCF.toByte(), 0xCB.toByte(), 0xAA.toByte(), 0xA1.toByte(), 0xA3.toByte()
        )
        assertEquals("第三章 床前明月光，疑是地上霜。", EncodingDetector.decode(bytes, "GB18030"))
    }
}
