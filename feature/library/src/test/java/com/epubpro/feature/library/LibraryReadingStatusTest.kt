package com.epubpro.feature.library

import com.epubpro.domain.model.Book
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử cách chia sách vào các bộ lọc Thư viện: mỗi sách thuộc đúng một nhóm. */
class LibraryReadingStatusTest {

    /**
     * Lấy nhóm của một sách 10 chương theo tiến độ đọc.
     *
     * @param chapter Chương đang đọc (1-based), 0 nếu chưa có tiến độ.
     * @param progress Tiến độ toàn sách từ 0 đến 1.
     * @param total Tổng số chương.
     * @return Nhóm bộ lọc của sách.
     */
    private fun status(chapter: Int, progress: Float, total: Int = 10) = BookItemUiState(
        book = Book(
            id = "b", title = "Sách", author = "A", coverPath = null, filePath = "/b.epub",
            addedAt = 0L, lastReadAt = 0L
        ),
        currentChapter = chapter,
        totalChapters = total,
        progressPercentage = progress
    ).readingStatus

    @Test
    fun bookOpenedAtFirstPageIsReading() {
        assertEquals(LibraryFilter.UNREAD, status(chapter = 0, progress = 0f))
        assertEquals(LibraryFilter.READING, status(chapter = 1, progress = 0f))
    }

    @Test
    fun lastChapterIsCompletedOnlyWhenFinished() {
        assertEquals(LibraryFilter.READING, status(chapter = 10, progress = 0.9f))
        assertEquals(LibraryFilter.READING, status(chapter = 1, progress = 0f, total = 1))
        assertEquals(LibraryFilter.COMPLETED, status(chapter = 10, progress = 1f))
    }
}
