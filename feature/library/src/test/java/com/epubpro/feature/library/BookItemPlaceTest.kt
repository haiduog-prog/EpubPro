package com.epubpro.feature.library

import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ChapterDescriptor
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.ReadingProgress
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử kệ sách hiện tiến độ mới nhất giữa chỗ đọc và chỗ nghe. */
class BookItemPlaceTest {
    private val book = Book(
        id = "b", title = "Sách", author = "A", coverPath = null, filePath = "/b.epub",
        addedAt = 0L, lastReadAt = 0L, totalChapters = 20
    )
    private val reading = ReadingProgress(
        bookId = "b", currentCfi = "", chapterIndex = 2, pageIndex = 1,
        progressPercentage = 0.1f, totalChapters = 20, updatedAt = 100L
    )
    private val listening = ListeningPlace("b", BookPoint(9, 3), 0.45f, totalChapters = 0, updatedAt = 200L)

    @Test
    fun `latest of reading and listening is shown`() {
        assertEquals(BookItemUiState(book, 10, 20, 0.45f), bookItemOf(book, reading, listening))
        assertEquals(BookItemUiState(book, 3, 20, 0.1f), bookItemOf(book, reading.copy(updatedAt = 300L), listening))
    }

    @Test
    fun `either place alone is enough`() {
        assertEquals(10, bookItemOf(book, null, listening).currentChapter)
        assertEquals(3, bookItemOf(book, reading, null).currentChapter)
        assertEquals(0, bookItemOf(book, null, null).currentChapter)
    }

    @Test
    fun `deleting a download keeps the place for listening online`() {
        val chapters = listOf(
            ChapterDescriptor(0, "Bìa", "cover.xhtml", countsAsServerChapter = false),
            ChapterDescriptor(1, "Chương 1", "c1.xhtml", countsAsServerChapter = true),
            ChapterDescriptor(2, "Chương 2", "c2.xhtml", countsAsServerChapter = true)
        )
        val place = listening.copy(point = BookPoint(2, 7, 0.5f, "cau"))

        val online = onlinePlaceOf(place, "n1", chapters)
        assertEquals(OnlineBookId.of("n1"), online.bookId)
        assertEquals(BookPoint(1, 0, 0f, "cau"), online.point)
        assertEquals(place.updatedAt, online.updatedAt)
    }
}
