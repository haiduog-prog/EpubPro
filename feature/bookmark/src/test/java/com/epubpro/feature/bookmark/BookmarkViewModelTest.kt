package com.epubpro.feature.bookmark

import androidx.lifecycle.SavedStateHandle
import com.epubpro.core.reader.tts.SavedPlaceReader
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.Highlight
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

@OptIn(ExperimentalCoroutinesApi::class)
class BookmarkViewModelTest {

    private val bookmarkA = Bookmark("bm-1", "book-a", 0, "Chương 1", "epubpro:paragraph:3", 100L)
    private val bookmarkB = Bookmark("bm-2", "book-b", 4, "Chương 5", "epubpro:paragraph:7", 200L)
    private val laterInA = Bookmark("bm-3", "book-a", 2, "Chương 3", "epubpro:paragraph:1", 50L)
    private val highlightA = Highlight(
        "hl-1", "book-a", 1, "epubpro:paragraph:0@0.0", "epubpro:paragraph:0@0.5", "Đoạn tô", "#FFEB3B", "Ghi chú", 150L
    )

    private val bookmarkRepository = mock<BookmarkRepository> {
        on { getAllBookmarks() } doReturn flowOf(listOf(bookmarkB, laterInA, bookmarkA))
        on { getAllHighlights() } doReturn flowOf(listOf(highlightA))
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

    private val savedPlaceReader = mock<SavedPlaceReader> {
        onBlocking { chapterTitles(any()) } doReturn listOf("Chương 1", "Chương 2", "Chương 3")
        on { excerpts(any(), any()) } doReturn flowOf(mapOf("bm-1" to "Câu một"), mapOf("bm-3" to "Câu ba"))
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
        savedPlaceReader = savedPlaceReader,
        savedStateHandle = SavedStateHandle(mapOf("bookId" to bookId))
    )

    /** Sách có chỗ lưu mới nhất đứng trước; trong một sách thì theo thứ tự đọc chứ không theo lúc lưu. */
    @Test
    fun `library entry groups bookmarks by book`() = runTest {
        val state = viewModel(BookmarkViewModel.ALL_BOOKS_ID).uiState.first { !it.isLoading }

        assertEquals(listOf("book-b", "book-a"), state.bookmarks.map { it.bookId })
        assertEquals(listOf(null, "Sách A"), state.bookmarks.map { it.bookTitle })
        assertEquals(listOf("bm-1", "bm-3"), state.bookmarks[1].places.map { it.id })
        assertEquals(3, state.bookmarkCount)
    }

    @Test
    fun `book entry shows only bookmarks of that book`() = runTest {
        val state = viewModel("book-a").uiState.first { !it.isLoading }

        assertEquals(listOf("bm-1"), state.bookmarks.single().places.map { it.id })
    }

    /** Câu trích và tên chương đọc từ file; sách không còn trong thư viện thì không đọc. */
    @Test
    fun `text and chapter titles are filled in for books on the shelf`() = runTest {
        val state = viewModel(BookmarkViewModel.ALL_BOOKS_ID).uiState.first { it.excerpts.size == 2 }

        assertEquals(mapOf("bm-1" to "Câu một", "bm-3" to "Câu ba"), state.excerpts)
        assertEquals("Chương 2", state.chapterTitles.getValue("book-a")[highlightA.chapterIndex])
        verify(savedPlaceReader).excerpts(any(), eq(listOf(bookmarkA, laterInA)))
    }

    /** Hoàn tác phải trả lại nguyên bản ghi, gồm ghi chú và thời điểm lưu. */
    @Test
    fun `undo restores the deleted highlight`() = runTest {
        val viewModel = viewModel(BookmarkViewModel.ALL_BOOKS_ID)
        viewModel.deleteHighlight(highlightA)
        assertEquals(
            DeletedPlace.OfHighlight(highlightA),
            viewModel.uiState.first { it.deletedPlace != null }.deletedPlace
        )

        viewModel.undoDelete()

        verify(bookmarkRepository).deleteHighlight("hl-1")
        verify(bookmarkRepository).addHighlight(highlightA)
        assertNull(viewModel.uiState.first { !it.isLoading && it.deletedPlace == null }.deletedPlace)
    }

    /** Lời mời của lần xóa trước tắt muộn không được làm mất quyền hoàn tác của lần xóa sau. */
    @Test
    fun `an expired prompt does not cancel a newer one`() = runTest {
        val viewModel = viewModel(BookmarkViewModel.ALL_BOOKS_ID)
        viewModel.deleteBookmark(bookmarkA)
        viewModel.deleteBookmark(bookmarkB)

        viewModel.onUndoExpired(DeletedPlace.OfBookmark(bookmarkA))
        viewModel.undoDelete()

        verify(bookmarkRepository).addBookmark(bookmarkB)
        verify(bookmarkRepository, never()).addBookmark(bookmarkA)
    }

    /** Đổi tab chỉ đổi tab đang xem, số lượng trên cả hai tab giữ nguyên. */
    @Test
    fun `switching tabs keeps both counts`() = runTest {
        val viewModel = viewModel(BookmarkViewModel.ALL_BOOKS_ID)

        viewModel.onTabSelected(1)
        val highlights = viewModel.uiState.first { it.selectedTab == 1 }
        viewModel.onTabSelected(0)
        val bookmarks = viewModel.uiState.first { !it.isLoading && it.selectedTab == 0 }

        assertEquals(listOf(3, 1), listOf(highlights.bookmarkCount, highlights.highlightCount))
        assertEquals(listOf(3, 1), listOf(bookmarks.bookmarkCount, bookmarks.highlightCount))
    }

    /** Route thiếu mã sách thì hiện màn trống, không lấy nhầm dấu trang của mọi sách. */
    @Test
    fun `blank book id shows nothing`() = runTest {
        val state = viewModel("").uiState.first { !it.isLoading }

        assertEquals(0, state.bookmarkCount + state.highlightCount)
        verify(bookmarkRepository, never()).getAllBookmarks()
        verify(bookmarkRepository, never()).getAllHighlights()
    }
}
