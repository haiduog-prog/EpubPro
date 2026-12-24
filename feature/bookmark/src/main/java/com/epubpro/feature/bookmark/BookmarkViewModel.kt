package com.epubpro.feature.bookmark

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.Highlight
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookmarkRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Trạng thái màn dấu trang và highlight.
 *
 * @property bookmarks Dấu trang đang hiển thị, mới nhất trước.
 * @property highlights Highlight đang hiển thị, mới nhất trước.
 * @property bookTitles Tên sách theo ID sách; sách đã xóa khỏi thư viện thì không có trong bảng.
 * @property selectedTab Tab đang chọn: `0` là dấu trang, `1` là highlight.
 */
data class BookmarkUiState(
    val bookmarks: List<Bookmark> = emptyList(),
    val highlights: List<Highlight> = emptyList(),
    val bookTitles: Map<String, String> = emptyMap(),
    val selectedTab: Int = 0
)

@HiltViewModel
class BookmarkViewModel @Inject constructor(
    private val bookmarkRepository: BookmarkRepository,
    bookRepository: BookRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    val bookId: String = savedStateHandle.get<String>("bookId") ?: ""

    private val _selectedTab = MutableStateFlow(0)

    val uiState: StateFlow<BookmarkUiState> = combine(
        when (bookId) {
            "" -> flowOf(emptyList())
            ALL_BOOKS_ID -> bookmarkRepository.getAllBookmarks()
            else -> bookmarkRepository.getBookmarksForBook(bookId)
        },
        when (bookId) {
            "" -> flowOf(emptyList())
            ALL_BOOKS_ID -> bookmarkRepository.getAllHighlights()
            else -> bookmarkRepository.getHighlightsForBook(bookId)
        },
        bookRepository.getAllBooks()
            .map { books -> books.associate { it.id to it.title } }
            .distinctUntilChanged(),
        _selectedTab
    ) { bookmarks, highlights, bookTitles, tab ->
        BookmarkUiState(
            bookmarks = bookmarks,
            highlights = highlights,
            bookTitles = bookTitles,
            selectedTab = tab
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BookmarkUiState())

    fun onTabSelected(tab: Int) {
        _selectedTab.value = tab
    }

    fun deleteBookmark(id: String) {
        viewModelScope.launch {
            bookmarkRepository.deleteBookmark(id)
        }
    }

    fun deleteHighlight(id: String) {
        viewModelScope.launch {
            bookmarkRepository.deleteHighlight(id)
        }
    }

    companion object {
        /** Giá trị `bookId` trên route khi mở màn hình tổng hợp dấu trang của mọi sách. */
        const val ALL_BOOKS_ID = "global"
    }
}
