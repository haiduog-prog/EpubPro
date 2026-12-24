package com.epubpro.feature.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.domain.model.BookSearchProgress
import com.epubpro.domain.model.BookTextQuery
import com.epubpro.domain.model.SearchIndexProgress
import com.epubpro.domain.model.SearchResultItem
import com.epubpro.domain.repository.BookSearchIndexer
import com.epubpro.domain.repository.SearchRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Các chỗ khớp trong cùng một chương. */
data class ChapterMatches(
    val chapterIndex: Int,
    val chapterTitle: String,
    val matches: List<SearchResultItem>
)

/**
 * Trạng thái màn tìm trong sách.
 *
 * @property query Chữ đang có trong ô tìm.
 * @property chapters Kết quả gom theo chương.
 * @property matchCount Tổng số chỗ khớp đã tìm được.
 * @property isSearching `true` khi còn đang quét sách.
 * @property isIndexed `false` nếu sách chưa có dữ liệu tìm kiếm.
 * @property reachedLimit `true` nếu chỉ hiện một phần kết quả.
 * @property indexing Tiến độ chuẩn bị dữ liệu tìm kiếm, `null` khi không có gì phải chuẩn bị. Trong lúc này kết quả có
 *   thể chưa đủ.
 */
data class SearchUiState(
    val query: String = "",
    val chapters: List<ChapterMatches> = emptyList(),
    val matchCount: Int = 0,
    val isSearching: Boolean = false,
    val isIndexed: Boolean = true,
    val reachedLimit: Boolean = false,
    val indexing: SearchIndexProgress? = null
) {
    /** `true` khi từ khóa đủ dài để tìm. */
    val canSearch: Boolean get() = query.trim().length >= BookTextQuery.MIN_LENGTH
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    private val searchIndexer: BookSearchIndexer,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val bookId: String = savedStateHandle.get<String>(ARG_BOOK_ID).orEmpty()
    private val initialQuery: String = savedStateHandle.get<String>(ARG_QUERY).orEmpty()

    private val _uiState = MutableStateFlow(SearchUiState(query = initialQuery))
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    /** Tăng lên khi sách có thêm dữ liệu, để tìm lại từ khóa đang hiện. */
    private val indexVersion = MutableStateFlow(0)
    private var searchedVersion = 0

    init {
        combine(_uiState.map { it.query.trim() }.distinctUntilChanged(), indexVersion, ::Pair)
            .flatMapLatest { (query, version) ->
                val isRefresh = version != searchedVersion
                searchedVersion = version
                // Tìm lại thì giữ kết quả đang hiện tới khi có đủ kết quả mới, để danh sách không chớp dưới tay người đọc.
                if (isRefresh) searchRepository.searchInBook(bookId, query).filter { it.isFinished }
                else searchWhenSettled(query)
            }
            .onEach(::showProgress)
            .launchIn(viewModelScope)
        viewModelScope.launch { fillIndexGaps() }
    }

    /** Lập nốt dữ liệu tìm kiếm nếu sách còn thiếu, xong thì tìm lại. */
    private suspend fun fillIndexGaps() {
        var hadGaps = false
        searchIndexer.fillGaps(bookId).collect { progress ->
            hadGaps = true
            _uiState.update { it.copy(indexing = progress) }
        }
        if (!hadGaps) return
        _uiState.update { it.copy(indexing = null) }
        // Đã đủ số kết quả tối đa thì các chương sau không thêm được gì.
        if (!_uiState.value.reachedLimit) indexVersion.update { it + 1 }
    }

    /**
     * Cập nhật từ khóa và xóa ngay kết quả của từ khóa cũ.
     *
     * @param query Chữ mới trong ô tìm.
     */
    fun onQueryChanged(query: String) {
        savedStateHandle[ARG_QUERY] = query
        _uiState.update {
            if (query.trim() == it.query.trim()) it.copy(query = query)
            else SearchUiState(query = query, indexing = it.indexing).let { next -> next.copy(isSearching = next.canSearch) }
        }
    }

    /**
     * Chờ người đọc ngừng gõ rồi mới quét sách; lần quét cũ bị hủy khi từ khóa đổi.
     *
     * @param query Từ khóa đã bỏ khoảng trắng hai đầu.
     * @return Luồng kết quả tăng dần; rỗng nếu từ khóa quá ngắn.
     */
    private fun searchWhenSettled(query: String): Flow<BookSearchProgress> = flow {
        if (BookTextQuery.of(query) == null) {
            emit(BookSearchProgress(isFinished = true))
            return@flow
        }
        if (query != initialQuery.trim()) delay(TYPING_PAUSE_MS)
        emit(BookSearchProgress())
        emitAll(searchRepository.searchInBook(bookId, query))
    }

    /**
     * Đưa kết quả mới nhất lên màn hình.
     *
     * @param progress Kết quả tính tới lúc này.
     */
    private fun showProgress(progress: BookSearchProgress) {
        _uiState.update {
            it.copy(
                chapters = progress.matches
                    .groupBy { match -> match.chapterIndex }
                    .map { (index, matches) -> ChapterMatches(index, matches.first().chapterTitle, matches) },
                matchCount = progress.matches.size,
                isSearching = !progress.isFinished,
                isIndexed = progress.isIndexed,
                reachedLimit = progress.reachedLimit
            )
        }
    }

    companion object {
        const val ARG_BOOK_ID = "bookId"
        const val ARG_QUERY = "query"
        private const val TYPING_PAUSE_MS = 300L
    }
}
