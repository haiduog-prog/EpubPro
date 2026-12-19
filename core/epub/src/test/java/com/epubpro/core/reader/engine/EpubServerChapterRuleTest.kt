package com.epubpro.core.reader.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm tra quy tắc bỏ mục spine gần như không có chữ, khớp backend Web Reader. */
class EpubServerChapterRuleTest {

    /** Trang bìa chỉ có ảnh (và tiêu đề trong head) không được tính là chương server. */
    @Test
    fun imageOnlyCoverIsDropped() {
        val html = """
            <html><head><title>Bìa sách rất dài để không được tính vào</title>
            <style>body { margin: 0; content: "chữ trong style không tính"; }</style></head>
            <body><div><img src="cover.jpg" alt="cover"/></div></body></html>
        """.trimIndent()

        assertEquals(0, EpubServerChapterRule.serverTextLength(html))
        assertFalse(EpubServerChapterRule.countsAsServerChapter(html))
    }

    /** Đếm như server: gộp khoảng trắng trong đoạn, nối đoạn bằng "\n\n", giải mã entity. */
    @Test
    fun countsTextLikeServer() {
        val html = "<body><h1>Chương&nbsp;1</h1><p>Một   hai\n ba</p><br/><p>  </p></body>"

        // "Chương 1" (8) + "\n\n" (2) + "Một hai ba" (10)
        assertEquals(20, EpubServerChapterRule.serverTextLength(html))
        assertTrue(EpubServerChapterRule.countsAsServerChapter(html))
    }

    /** Văn bản ngắn hơn 20 ký tự bị bỏ, kể cả khi nằm trong nhiều thẻ inline. */
    @Test
    fun shortTextIsDropped() {
        val html = "<body><p><span>Hết</span> <i>quyển</i> một</p><script>var a = 'dài dài dài dài dài';</script></body>"

        assertEquals(13, EpubServerChapterRule.serverTextLength(html))
        assertFalse(EpubServerChapterRule.countsAsServerChapter(html))
    }
}
