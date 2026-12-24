package com.epubpro.core.bookconverter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.text.Normalizer

/** Kiểm tra đoán bảng mã và làm sạch dòng của file `.txt`. */
class PlainTextDecoderTest {

    private val vietnamese = "Chương 1: Thiếu niên\nTiêu Viêm nhìn lên bầu trời, khẽ thở dài một tiếng.\n".repeat(40)

    @Test
    fun readsVietnameseInEveryCommonEncoding() {
        val expected = vietnamese.trimEnd('\n').lines()
        val withBom = "\uFEFF" + vietnamese
        val encoded = listOf(
            vietnamese.toByteArray(Charsets.UTF_8),
            withBom.toByteArray(Charsets.UTF_8),
            withBom.toByteArray(Charsets.UTF_16LE),
            withBom.toByteArray(Charsets.UTF_16BE),
            vietnamese.toByteArray(Charsets.UTF_16LE),
            vietnamese.replace("\n", "\r\n").toByteArray(Charsets.UTF_8),
            toWindows1258(vietnamese)
        )
        encoded.forEach { bytes -> assertEquals(expected, read(bytes)) }
    }

    @Test
    fun readsChineseLegacyEncoding() {
        val text = "第一章 陨落的天才\n萧炎望着测验魔石碑上面闪亮的五个大字，面无表情。\n".repeat(20)

        assertEquals(text.trimEnd('\n').lines(), read(text.toByteArray(Charset.forName("GB18030"))))
    }

    @Test
    fun aFewBrokenBytesDoNotChangeTheEncoding() {
        val broken = byteArrayOf(0xC3.toByte()) + vietnamese.toByteArray(Charsets.UTF_8) + byteArrayOf(0xE1.toByte())

        assertEquals("Tiêu Viêm nhìn lên bầu trời, khẽ thở dài một tiếng.", read(broken)[1])
    }

    @Test
    fun binaryDataIsRejected() {
        assertNull(PlainTextDecoder.detectCharset(ByteArray(4096) { (it % 7).toByte() }))
    }

    @Test
    fun removesHiddenCharactersAndKeepsIndentation() {
        val decomposed = Normalizer.normalize("Tiếng Việt", Normalizer.Form.NFD)

        val lines = read("\u3000\u3000Đoạn\u200B một\u0007 \n$decomposed\u00A0đẹp\n\nhết".toByteArray(Charsets.UTF_8))

        assertEquals(listOf("  Đoạn một", "Tiếng Việt đẹp", "", "hết"), lines)
    }

    /**
     * Đọc nội dung qua file tạm.
     *
     * @param bytes Nội dung file.
     * @return Các dòng đã làm sạch.
     */
    private fun read(bytes: ByteArray): List<String> {
        val file = File.createTempFile("decoder", ".txt")
        return try {
            file.writeBytes(bytes)
            PlainTextDecoder.readLines(file)
        } finally {
            file.delete()
        }
    }

    /**
     * Mã hóa Windows-1258: bảng mã này viết dấu thanh rời sau nguyên âm.
     *
     * @param text Văn bản dựng sẵn.
     * @return Dữ liệu Windows-1258.
     */
    private fun toWindows1258(text: String): ByteArray {
        val tones = "\u0300\u0301\u0303\u0309\u0323"
        val split = text.map { char ->
            val parts = Normalizer.normalize(char.toString(), Normalizer.Form.NFD)
            val tone = parts.filter { it in tones }
            Normalizer.normalize(parts.filterNot { it in tones }, Normalizer.Form.NFC) + tone
        }.joinToString("")
        return split.toByteArray(Charset.forName("windows-1258"))
    }
}
