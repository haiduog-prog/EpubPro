package com.epubpro.feature.reader.toc

import com.epubpro.core.reader.engine.EpubChapterHeader
import org.junit.Assert.assertEquals
import org.junit.Test

class TocSearchTest {

    /**
     * Dựng danh sách chương từ tên chương.
     *
     * @param titles Tên các chương theo thứ tự.
     * @return Bộ lọc mục lục tương ứng.
     */
    private fun searchOf(vararg titles: String) = TocSearch(chaptersOf(*titles))

    /**
     * Tạo danh sách chương mẫu.
     *
     * @param titles Tên các chương theo thứ tự.
     * @return Danh sách chương tương ứng.
     */
    private fun chaptersOf(vararg titles: String) =
        titles.mapIndexed { index, title -> EpubChapterHeader(index, title, "c$index.xhtml") }

    @Test
    fun `display number follows chapter title`() {
        val chapters = chaptersOf("Bìa", "Lời mở đầu", "Chương 1: A", "Ngoại truyện")

        assertEquals(1, displayChapterNumber(chapters, 2))
        assertEquals(4, displayChapterNumber(chapters, 3))
        assertEquals(1, displayChapterNumber(emptyList(), 0))
    }

    @Test
    fun `blank query returns every chapter in order`() {
        assertEquals(listOf(0, 1), searchOf("Bìa", "Chương 1").find("  "))
    }

    @Test
    fun `number matches chapter title instead of position`() {
        val search = searchOf("Bìa", "Lời mở đầu", "Chương 1: A", "Chương 2: B", "Chương 12: C", "Chương 21: D")

        assertEquals(listOf(3, 5), search.find("2"))
        assertEquals(listOf(2, 4), search.find("1"))
        assertEquals(listOf(4), search.find("012"))
    }

    @Test
    fun `chapter without number falls back to its position`() {
        assertEquals(listOf(1), searchOf("Khởi đầu", "Gặp lại", "Chia tay").find("2"))
    }

    @Test
    fun `text ignores accents case and word order`() {
        val search = searchOf("Chương 1: Đêm trăng", "Chương 2: Trăng tàn", "Chương 3: Bình minh")

        assertEquals(listOf(0), search.find("trang dem"))
        assertEquals(listOf(0, 1), search.find("TRĂNG"))
        assertEquals(emptyList<Int>(), search.find("hoàng hôn"))
    }
}
