package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookTextQueryTest {

    /**
     * Tìm từ khóa và trả về đúng phần chữ gốc đã khớp.
     *
     * @param query Từ khóa.
     * @param text Nội dung chương.
     * @return Các phần chữ khớp.
     */
    private fun matches(query: String, text: String): List<String> {
        val textQuery = requireNotNull(BookTextQuery.of(query))
        val normalized = BookTextQuery.normalize(text)
        return textQuery.findIn(normalized).map { normalized.substring(it, it + textQuery.matchLength) }
    }

    @Test
    fun `query without accents matches any accent and case`() {
        assertEquals(listOf("Đêm trăng", "đệm trang"), matches("dem trang", "Đêm trăng sáng, đệm trang giấy."))
    }

    @Test
    fun `query with accents must match them but not the case`() {
        assertEquals(listOf("Đêm"), matches("đêm", "Đêm khuya nằm trên đệm."))
    }

    @Test
    fun `match starts at a word start`() {
        assertEquals(listOf("an", "An"), matches("an", "than an lan An"))
        assertEquals(listOf("破境"), matches("破境", "他终于破境了"))
    }

    @Test
    fun `decomposed text and query are matched`() {
        assertEquals(listOf("Việt Nam"), matches("vie\u0302\u0323t  nam", "Người Vie\u0302\u0323t Nam"))
    }

    @Test
    fun `too short query is rejected`() {
        assertNull(BookTextQuery.of("  a "))
        assertNull(BookTextQuery.of(""))
    }

    @Test
    fun `snippet keeps whole words and points at the match`() {
        val text = "một hai ba bốn năm sáu bảy tám chín mười ".repeat(5) + "Kiếm " + "gió mây trăng nước ".repeat(10)
        val query = requireNotNull(BookTextQuery.of("kiếm"))

        val snippet = query.snippetAt(text, query.findIn(text).single())

        assertEquals("Kiếm", snippet.text.substring(snippet.matchStart, snippet.matchStart + 4))
        assertEquals(emptyList<String>(), snippet.text.split(" ") - text.split(" ").toSet())
    }
}
