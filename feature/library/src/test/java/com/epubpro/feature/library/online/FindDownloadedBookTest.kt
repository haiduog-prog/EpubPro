package com.epubpro.feature.library.online

import com.epubpro.domain.model.Book
import com.epubpro.domain.model.OnlineNovelDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FindDownloadedBookTest {

    private val detail = OnlineNovelDetail(novelId = "pham-nhan", title = "Phàm Nhân Tu Tiên", author = "Vong Ngữ")

    /**
     * Tạo sách trong Tủ Sách.
     *
     * @param id ID sách.
     * @param onlineNovelId ID truyện online đã gắn, `null` với sách cũ.
     * @param title Tên sách.
     * @param lastReadAt Lần đọc gần nhất.
     * @return Sách thử.
     */
    private fun book(
        id: String,
        onlineNovelId: String? = null,
        title: String = "Phàm Nhân Tu Tiên",
        lastReadAt: Long = 0L
    ) = Book(
        id = id,
        title = title,
        author = "Vong Ngữ",
        coverPath = null,
        filePath = "$id.epub",
        addedAt = 0L,
        lastReadAt = lastReadAt,
        onlineNovelId = onlineNovelId
    )

    @Test
    fun `linked id wins over a book that only shares the title`() {
        val books = listOf(book("cu", lastReadAt = 9), book("da-gan", onlineNovelId = "pham-nhan"))

        assertEquals("da-gan", findDownloadedBook("pham-nhan", detail, books)?.id)
    }

    @Test
    fun `old book without id is matched by title and author`() {
        val books = listOf(book("cu", title = " phàm nhân tu tiên "))

        assertEquals("cu", findDownloadedBook("pham-nhan", detail, books)?.id)
        assertNull(findDownloadedBook("pham-nhan", detail = null, localBooks = books))
    }

    @Test
    fun `book linked to another novel is not opened`() {
        val books = listOf(book("khac", onlineNovelId = "truyen-khac"))

        assertNull(findDownloadedBook("pham-nhan", detail, books))
    }

    @Test
    fun `most recently read copy is opened when there are several`() {
        val books = listOf(
            book("a", onlineNovelId = "pham-nhan", lastReadAt = 1),
            book("b", onlineNovelId = "pham-nhan", lastReadAt = 5)
        )

        assertEquals("b", findDownloadedBook("pham-nhan", detail, books)?.id)
    }
}
