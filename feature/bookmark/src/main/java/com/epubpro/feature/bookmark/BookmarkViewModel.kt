package com.epubpro.feature.bookmark

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.reader.tts.SavedPlaceReader
import com.epubpro.core.reader.tts.sortedByPlace
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.Highlight
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookmarkRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Các chỗ đã lưu của một cuốn sách.
 *
 * @property bookId ID sách.
 * @property bookTitle Tên sách, hoặc `null` nếu sách không còn trong thư viện.
 * @property places Dấu trang hoặc đoạn tô màu, theo thứ tự trong sách.
 */
data class BookPlaces<T>(val bookId: String, val bookTitle: String?, val places: List<T>)

/** Chỗ vừa xóa, còn hoàn tác được. */
sealed interface DeletedPlace {
    /** @property bookmark Dấu trang vừa xóa. */
    data class OfBookmark(val bookmark: Bookmark) : DeletedPlace

    /** @property highlight Đoạn tô màu vừa xóa. */
    data class OfHighlight(val highlight: Highlight) : DeletedPlace
}

/**
 * Trạng thái màn dấu trang và đoạn tô màu.
 *
 * @property isLoading `true` khi chưa đọc xong danh sách đã lưu.
 * @property bookmarks Dấu trang gom theo sách; sách có chỗ lưu gần đây nhất đứng trước.
 * @property highlights Đoạn tô màu gom theo sách, cùng thứ tự với [bookmarks].
 * @property excerpts Câu trích theo ID dấu trang, được nạp dần.
 * @property chapterTitles Tên các chương theo ID sách, được nạp dần cho sách có đoạn tô màu.
 * @property selectedTab Tab đang chọn: `0` là dấu trang, `1` là đoạn tô màu.
 * @property deletedPlace Chỗ vừa xóa, để mời hoàn tác.
 */
data class BookmarkUiState(
    val isLoading: Boolean = true,
    val bookmarks: List<BookPlaces<Bookmark>> = emptyList(),
    val highlights: List<BookPlaces<Highlight>> = emptyList(),
    val excerpts: Map<String, String> = emptyMap(),
    val chapterTitles: Map<String, List<String>> = emptyMap(),
    val selectedTab: Int = 0,
    val deletedPlace: DeletedPlace? = null
) {
    /** Tổng số dấu trang. */
    val bookmarkCount: Int get() = bookmarks.sumOf { it.places.size }

    /** Tổng số đoạn tô màu. */
    val highlightCount: Int get() = highlights.sumOf { it.places.size }
}

@HiltViewModel
class BookmarkViewModel @Inject constructor(
    private val bookmarkRepository: BookmarkRepository,
    bookRepository: BookRepository,
    private val savedPlaceReader: SavedPlaceReader,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    val bookId: String = savedStateHandle.get<String>("bookId") ?: ""

    /** Các chỗ đã lưu và sách chứa chúng. */
    private data class SavedPlaces(
        val books: Map<String, Book>,
        val bookmarks: List<BookPlaces<Bookmark>>,
        val highlights: List<BookPlaces<Highlight>>
    )

    /** Phần đọc từ file sách, nạp dần sau khi danh sách đã hiện. */
    private data class PlaceDetails(
        val excerpts: Map<String, String> = emptyMap(),
        val chapterTitles: Map<String, List<String>> = emptyMap()
    )

    private val selectedTab = MutableStateFlow(0)
    private val details = MutableStateFlow(PlaceDetails())
    private val deletedPlace = MutableStateFlow<DeletedPlace?>(null)

    private val savedPlaces: StateFlow<SavedPlaces?> = combine(
        bookmarksOf(bookId),
        highlightsOf(bookId),
        // Chỉ giữ phần cần dùng để tiến độ đọc thay đổi không làm sắp lại danh sách.
        bookRepository.getAllBooks()
            .map { books -> books.associate { it.id to it.copy(lastReadAt = 0L) } }
            .distinctUntilChanged()
    ) { bookmarks, highlights, books ->
        SavedPlaces(
            books = books,
            bookmarks = bookmarks.groupByBook(books, Bookmark::bookId, Bookmark::createdAt)
                .map { it.copy(places = it.places.sortedByPlace(Bookmark::chapterIndex, Bookmark::cfi)) },
            highlights = highlights.groupByBook(books, Highlight::bookId, Highlight::createdAt)
                .map { it.copy(places = it.places.sortedByPlace(Highlight::chapterIndex, Highlight::startCfi)) }
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val uiState: StateFlow<BookmarkUiState> = combine(
        savedPlaces.filterNotNull(), details, selectedTab, deletedPlace
    ) { places, details, tab, deleted ->
        BookmarkUiState(
            isLoading = false,
            bookmarks = places.bookmarks,
            highlights = places.highlights,
            excerpts = details.excerpts,
            chapterTitles = details.chapterTitles,
            selectedTab = tab,
            deletedPlace = deleted
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BookmarkUiState())

    init {
        viewModelScope.launch { savedPlaces.filterNotNull().collectLatest(::loadDetails) }
    }

    /**
     * Đổi tab.
     *
     * @param tab `0` là dấu trang, `1` là đoạn tô màu.
     */
    fun onTabSelected(tab: Int) {
        selectedTab.value = tab
    }

    /**
     * Xóa một dấu trang; hoàn tác được bằng [undoDelete].
     *
     * @param bookmark Dấu trang cần xóa.
     */
    fun deleteBookmark(bookmark: Bookmark) {
        viewModelScope.launch {
            bookmarkRepository.deleteBookmark(bookmark.id)
            deletedPlace.value = DeletedPlace.OfBookmark(bookmark)
        }
    }

    /**
     * Xóa một đoạn tô màu cùng ghi chú của nó; hoàn tác được bằng [undoDelete].
     *
     * @param highlight Đoạn tô màu cần xóa.
     */
    fun deleteHighlight(highlight: Highlight) {
        viewModelScope.launch {
            bookmarkRepository.deleteHighlight(highlight.id)
            deletedPlace.value = DeletedPlace.OfHighlight(highlight)
        }
    }

    /** Lấy lại chỗ vừa xóa, đúng vị trí và thời điểm lưu cũ. */
    fun undoDelete() {
        val deleted = deletedPlace.value ?: return
        deletedPlace.value = null
        viewModelScope.launch {
            when (deleted) {
                is DeletedPlace.OfBookmark -> bookmarkRepository.addBookmark(deleted.bookmark)
                is DeletedPlace.OfHighlight -> bookmarkRepository.addHighlight(deleted.highlight)
            }
        }
    }

    /**
     * Ngừng mời hoàn tác sau khi lời mời đã tắt.
     *
     * @param place Chỗ của lời mời vừa tắt; chỗ xóa sau đó vẫn hoàn tác được.
     */
    fun onUndoExpired(place: DeletedPlace) {
        deletedPlace.compareAndSet(place, null)
    }

    /**
     * Nạp câu trích và tên chương còn thiếu, theo đúng thứ tự đang hiện trên màn.
     *
     * @param places Các chỗ đã lưu.
     */
    private suspend fun loadDetails(places: SavedPlaces) {
        places.highlights.forEach { group ->
            val book = places.books[group.bookId] ?: return@forEach
            if (group.bookId in details.value.chapterTitles) return@forEach
            val titles = savedPlaceReader.chapterTitles(book)
            details.update { it.copy(chapterTitles = it.chapterTitles + (group.bookId to titles)) }
        }
        places.bookmarks.forEach { group ->
            val book = places.books[group.bookId] ?: return@forEach
            val missing = group.places.filter { it.id !in details.value.excerpts }
            if (missing.isEmpty()) return@forEach
            savedPlaceReader.excerpts(book, missing).collect { loaded ->
                details.update { it.copy(excerpts = it.excerpts + loaded) }
            }
        }
    }

    /** Dấu trang cần hiện cho [bookId] trên route. */
    private fun bookmarksOf(bookId: String): Flow<List<Bookmark>> = when (bookId) {
        "" -> flowOf(emptyList())
        ALL_BOOKS_ID -> bookmarkRepository.getAllBookmarks()
        else -> bookmarkRepository.getBookmarksForBook(bookId)
    }

    /** Đoạn tô màu cần hiện cho [bookId] trên route. */
    private fun highlightsOf(bookId: String): Flow<List<Highlight>> = when (bookId) {
        "" -> flowOf(emptyList())
        ALL_BOOKS_ID -> bookmarkRepository.getAllHighlights()
        else -> bookmarkRepository.getHighlightsForBook(bookId)
    }

    /**
     * Gom các chỗ đã lưu theo sách, sách có chỗ lưu gần đây nhất đứng trước.
     *
     * @param books Sách trong thư viện theo ID.
     * @param bookIdOf Lấy ID sách của một chỗ.
     * @param createdAtOf Lấy thời điểm lưu của một chỗ.
     * @return Mỗi sách một nhóm.
     */
    private fun <T> List<T>.groupByBook(
        books: Map<String, Book>,
        bookIdOf: (T) -> String,
        createdAtOf: (T) -> Long
    ): List<BookPlaces<T>> = sortedByDescending(createdAtOf)
        .groupBy(bookIdOf)
        .map { (id, places) -> BookPlaces(id, books[id]?.title, places) }

    companion object {
        /** Giá trị `bookId` trên route khi mở màn hình tổng hợp dấu trang của mọi sách. */
        const val ALL_BOOKS_ID = "global"
    }
}
