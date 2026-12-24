package com.epubpro.core.reader.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParagraphTextLocatorTest {

    private val html = "<html><head><title>Chương 1</title></head><body><h1>Chương 1</h1>" +
        "<p>Rút kiếm ra khỏi vỏ.</p><p>Gió <b>lạnh</b> thổi qua,\n  hắn lại rút kiếm.</p></body></html>"

    /**
     * Tìm vị trí của từ "kiếm" nằm ở lần xuất hiện đầu tiên trong [snippet].
     *
     * @param snippet Đoạn trích.
     * @return Vị trí tìm được trong chương mẫu.
     */
    private fun locateSword(snippet: String) =
        ParagraphTextLocator.locate(html, snippet, snippet.indexOf("kiếm"), "kiếm".length)

    @Test
    fun `uses surrounding text to pick the right occurrence`() {
        assertEquals(EpubParagraphPosition(1, 3f / 16f), locateSword("Rút kiếm ra khỏi vỏ. Gió lạnh"))
        assertEquals(2, locateSword("Gió lạnh thổi qua, hắn lại rút kiếm.")?.index)
    }

    @Test
    fun `falls back to shorter context when the chapter changed`() {
        assertEquals(2, locateSword("Câu đã bị xóa. Gió lạnh thổi qua, hắn lại rút kiếm.")?.index)
        assertEquals(1, locateSword("hoàn toàn khác kiếm hoàn toàn khác")?.index)
    }

    @Test
    fun `returns null when the text is gone`() {
        assertNull(ParagraphTextLocator.locate(html, "thanh đao", 6, 3))
        assertNull(ParagraphTextLocator.locate("", "kiếm", 0, 4))
    }

    private val chapterHtml =
        "<body><h1>Chương 4</h1><p>Một hai   ba bốn năm.</p><p>Đoạn cuối.</p></body>"

    /** Phần đoạn bị làm tròn rơi vào giữa từ thì trích từ đầu từ đó. */
    @Test
    fun `excerpt starts at a whole word`() {
        // "Một hai ba bốn năm." dài 19 ký tự, "bốn" bắt đầu ở 11; 12/19 rơi vào giữa từ.
        val excerpt = ParagraphTextLocator.excerpts(chapterHtml, listOf(EpubParagraphPosition(1, 12f / 19)), 9)

        assertEquals(listOf("…bốn năm."), excerpt)
    }

    /** Dấu trang ở tiêu đề chương lấy thêm chữ của đoạn sau cho đủ nhận ra. */
    @Test
    fun `short paragraphs borrow text from the next ones`() {
        val excerpt = ParagraphTextLocator.excerpts(chapterHtml, listOf(EpubParagraphPosition(0, 0f)), 60)

        assertEquals(listOf("Chương 4 Một hai ba bốn năm. Đoạn cuối."), excerpt)
    }

    /** Nội dung chương đã ngắn đi thì trả chuỗi rỗng đúng thứ tự, không làm hỏng các dấu còn lại. */
    @Test
    fun `missing paragraph gives an empty excerpt in place`() {
        val positions = listOf(EpubParagraphPosition(9, 0f), EpubParagraphPosition(2, 0f))

        assertEquals(listOf("", "Đoạn cuối."), ParagraphTextLocator.excerpts(chapterHtml, positions, 60))
    }
}
