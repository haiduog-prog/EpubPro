package com.epubpro.core.database.repository

import com.epubpro.core.database.dao.BookmarkDao
import com.epubpro.core.database.entity.BookmarkEntity
import com.epubpro.core.database.entity.HighlightEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class BookmarkRepositoryImplTest {

    private val dao = mock(BookmarkDao::class.java)
    private val repository = BookmarkRepositoryImpl(dao)

    @Test
    fun `getAllBookmarks keeps the owning book and locator of every bookmark`() = runBlocking {
        `when`(dao.getAllBookmarks()).thenReturn(
            flowOf(
                listOf(
                    BookmarkEntity("bm-2", "book-b", 4, "Chương 5", "epubpro:paragraph:7", 200L),
                    BookmarkEntity("bm-1", "book-a", 0, "Chương 1", "epubpro:paragraph:3@0.5000", 100L)
                )
            )
        )

        val bookmarks = repository.getAllBookmarks().first()

        assertEquals(listOf("book-b", "book-a"), bookmarks.map { it.bookId })
        assertEquals("epubpro:paragraph:3@0.5000", bookmarks.last().cfi)
    }

    @Test
    fun `getAllHighlights keeps the owning book of every highlight`() = runBlocking {
        `when`(dao.getAllHighlights()).thenReturn(
            flowOf(
                listOf(
                    HighlightEntity("hl-1", "book-a", 1, "epubpro:paragraph:2", "epubpro:paragraph:2", "chữ", "#FFEB3B", null, 100L)
                )
            )
        )

        assertEquals("book-a", repository.getAllHighlights().first().single().bookId)
    }
}
