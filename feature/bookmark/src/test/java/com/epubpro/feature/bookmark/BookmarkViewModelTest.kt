package com.epubpro.feature.bookmark

import androidx.lifecycle.SavedStateHandle
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookmarkRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

@OptIn(ExperimentalCoroutinesApi::class)
class BookmarkViewModelTest {

    private val bookmarkA = Bookmark("bm-1", "book-a", 0, "Chương 1", "epubpro:paragraph:3", 100L)
    private val bookmarkB = Bookmark("bm-2", "book-b", 4, "Chương 5", "epubpro:paragraph:7", 200L)

    private val bookmarkRepository = mock<BookmarkRepository> {
        on { getAllBookmarks() } doReturn flowOf(listOf(bookmarkB, bookmarkA))
        on { getAllHighlights() } doReturn flowOf(emptyList())
        // Giống Room: không có dấu trang nào mang bookId = "global".
        on { getBookmarksForBook(any()) } doReturn flowOf(emptyList())
        on { getBookmarksForBook("book-a") } doReturn flowOf(listOf(bookmarkA))
        on { getHighlightsForBook(any()) } doReturn flowOf(emptyList())
    }
    private val bookRepository = mock<BookRepository> {
        on { getAllBooks() } doReturn flowOf(
            listOf(Book("book-a", "Sách A", "Tác giả", coverPath = null, filePath = "a.epub", addedAt = 0L, lastReadAt = 0L))
        )
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /**
     * Tạo ViewModel với `bookId` như khi mở từ route.
     *
     * @param bookId Giá trị tham số `bookId` trên route.
     * @return ViewModel cần kiểm tra.
     */
    private fun viewModel(bookId: String) = BookmarkViewModel(
        bookmarkRepository = bookmarkRepository,
        bookRepository = bookRepository,
        savedStateHandle = SavedStateHandle(mapOf("bookId" to bookId))
    )

    @Test
    fun `library entry shows bookmarks of every book with titles`() = runTest {
        val state = viewModel(BookmarkViewModel.ALL_BOOKS_ID).uiState.first { it.bookmarks.isNotEmpty() }

        assertEquals(listOf("bm-2", "bm-1"), state.bookmarks.map { it.id })
        assertEquals("Sách A", state.bookTitles["book-a"])
        assertEquals(null, state.bookTitles["book-b"])
    }

    @Test
    fun `book entry shows only bookmarks of that book`() = runTest {
        val state = viewModel("book-a").uiState.first { it.bookmarks.isNotEmpty() }

        assertEquals(listOf("bm-1"), state.bookmarks.map { it.id })
    }
}
