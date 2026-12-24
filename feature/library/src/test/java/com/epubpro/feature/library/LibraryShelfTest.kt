package com.epubpro.feature.library

import com.epubpro.domain.model.Book
import com.epubpro.domain.model.LibrarySort
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử thứ tự xếp sách và ô tìm trên kệ. */
class LibraryShelfTest {

    /**
     * Tạo một sách trên kệ.
     *
     * @param title Tên sách.
     * @param author Tác giả.
     * @param addedAt Lúc thêm vào kệ.
     * @param lastReadAt Lần đọc gần nhất.
     * @return Sách để kiểm thử.
     */
    private fun item(title: String, author: String = "Unknown Author", addedAt: Long = 0, lastReadAt: Long = 0) =
        BookItemUiState(
            Book(title, title, author, coverPath = null, filePath = "/b.epub", addedAt = addedAt, lastReadAt = lastReadAt)
        )

    private fun List<BookItemUiState>.titles() = map { it.book.title }

    @Test
    fun titlesFollowVietnameseAlphabetIgnoringLabelsAndCase() {
        val shelf = listOf("Đấu Phá", "[Dịch] Ma Thú", "ăn mày tu tiên", "Dị Giới", "Bá Chủ", "Anh Hùng", "【Full】 Cẩm Y", "[Chỉ có nhãn]")
            .map(::item)

        assertEquals(
            listOf("Anh Hùng", "ăn mày tu tiên", "Bá Chủ", "【Full】 Cẩm Y", "Dị Giới", "Đấu Phá", "[Dịch] Ma Thú"),
            shelf.sortedForShelf(LibrarySort.TITLE).titles() - "[Chỉ có nhãn]"
        )
    }

    @Test
    fun volumesAreOrderedByNumber() {
        val shelf = listOf("Tập 10", "Tập 2", "Tập 1", "Tập 02b").map(::item)

        assertEquals(listOf("Tập 1", "Tập 2", "Tập 02b", "Tập 10"), shelf.sortedForShelf(LibrarySort.TITLE).titles())
    }

    @Test
    fun unknownAuthorsComeLast() {
        val shelf = listOf(item("A"), item("C", "Thổ Đậu"), item("B", "Thổ Đậu"), item("D", "Cổ Long"))

        assertEquals(listOf("D", "B", "C", "A"), shelf.sortedForShelf(LibrarySort.AUTHOR).titles())
    }

    @Test
    fun newestFirstByReadingOrAdding() {
        val shelf = listOf(item("cũ", addedAt = 1, lastReadAt = 9), item("mới", addedAt = 5, lastReadAt = 2))

        assertEquals(listOf("cũ", "mới"), shelf.sortedForShelf(LibrarySort.RECENTLY_READ).titles())
        assertEquals(listOf("mới", "cũ"), shelf.sortedForShelf(LibrarySort.RECENTLY_ADDED).titles())
    }

    @Test
    fun searchAcceptsMissingAccentsButRespectsTypedOnes() {
        val shelf = listOf(item("Đấu Phá Thương Khung", "Thiên Tàm"), item("Dấu Chân"), item("Ma Thú"))

        assertEquals(listOf("Đấu Phá Thương Khung", "Dấu Chân"), shelf.matching("dau").titles())
        assertEquals(listOf("Dấu Chân"), shelf.matching("dấu ").titles())
        assertEquals(listOf("Đấu Phá Thương Khung"), shelf.matching("thien tam").titles())
        assertEquals(emptyList<String>(), shelf.matching("unknown").titles())
        assertEquals(3, shelf.matching("  ").size)
    }
}
