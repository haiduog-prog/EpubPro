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
}
