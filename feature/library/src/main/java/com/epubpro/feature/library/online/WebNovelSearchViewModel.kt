package com.epubpro.feature.library.online

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.EbookSiteStore
import com.epubpro.core.storage.SavedWebChapter
import com.epubpro.core.storage.WebNovelOpenTarget
import com.epubpro.core.storage.WebNovelSearchRepository
import com.epubpro.core.storage.WebSearchSite
import com.epubpro.core.storage.WebSearchUnsupportedException
import com.epubpro.core.storage.worker.WebNovelDownloadScheduler
import com.epubpro.core.storage.worker.WebNovelDownloadState
import com.epubpro.core.webnovel.WebNovelSearchResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.net.URLEncoder
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Trạng thái tìm kiếm trên một trang. */
sealed interface WebSearchSectionState {
    /** Đang tìm. */
    data object Loading : WebSearchSectionState

    /** Tìm xong; danh sách có thể rỗng. */
    data class Loaded(val results: List<WebNovelSearchResult>) : WebSearchSectionState

    /** Tìm lỗi; người dùng có thể thử lại hoặc mở trang trong trình duyệt. */
    data class Failed(@StringRes val messageRes: Int) : WebSearchSectionState
}

/**
 * Kết quả tìm kiếm của một trang.
 *
 * @property site Trang web.
 * @property state Trạng thái.
 */
data class WebSearchSection(val site: WebSearchSite, val state: WebSearchSectionState)

/**
 * Truyện đang được chuẩn bị để mở.
 *
 * @property title Tên truyện.
 * @property downloaded Số chương đã tải.
 */
data class OpeningWebNovel(val title: String, val downloaded: Int = 0)

/**
 * Trạng thái tìm truyện trên trang web.
 *
 * @property query Từ khóa đang nhập.
 * @property searchedQuery Từ khóa của kết quả đang hiển thị, rỗng nếu chưa tìm.
 * @property sites Các trang đã biết.
 * @property sections Kết quả theo từng trang đang bật.
 * @property opening Truyện đang chuẩn bị mở, null nếu không có.
 * @property showSites Đang hiện hộp thoại quản lý trang.
 * @property addingSite Đang kiểm tra trang mới.
 * @property addSiteErrorRes Lỗi thêm trang, null nếu không có.
 */
data class WebNovelSearchUiState(
    val query: String = "",
    val searchedQuery: String = "",
    val sites: List<WebSearchSite> = emptyList(),
    val sections: List<WebSearchSection> = emptyList(),
    val opening: OpeningWebNovel? = null,
    val showSites: Boolean = false,
    val addingSite: Boolean = false,
    @StringRes val addSiteErrorRes: Int? = null
)

/** Sự kiện một lần của màn hình tìm truyện web. */
sealed interface WebNovelSearchEvent {
    /** Mở sách trong Reader. */
    data class OpenBook(val chapter: SavedWebChapter) : WebNovelSearchEvent

    /** Mở trang trong trình duyệt tích hợp. */
    data class OpenBrowser(val url: String) : WebNovelSearchEvent

    /** Hiện thông báo. */
    data class Message(@StringRes val textRes: Int) : WebNovelSearchEvent
}

/**
 * ViewModel tìm truyện trên nhiều trang web và mở truyện bằng Reader.
 */
@HiltViewModel
class WebNovelSearchViewModel @Inject constructor(
    private val repository: WebNovelSearchRepository,
    private val scheduler: WebNovelDownloadScheduler,
    private val ebookSiteStore: EbookSiteStore
) : ViewModel() {
    /** Tên miền các trang ebook. */
    val ebookHosts: StateFlow<List<String>> = ebookSiteStore.hosts

    private val _uiState = MutableStateFlow(WebNovelSearchUiState())
    val uiState: StateFlow<WebNovelSearchUiState> = _uiState.asStateFlow()

    private val _events = Channel<WebNovelSearchEvent>(Channel.BUFFERED)

    /** Sự kiện điều hướng và thông báo. */
    val events: Flow<WebNovelSearchEvent> = _events.receiveAsFlow()

    private val siteJobs = mutableMapOf<String, Job>()
    private var openJob: Job? = null
    private var openWorkId: UUID? = null

    init {
        refreshSites()
    }

    /**
     * Cập nhật từ khóa đang nhập.
     *
     * @param query Từ khóa.
     */
    fun onQueryChanged(query: String) = _uiState.update { it.copy(query = query) }

    /** Tìm từ khóa hiện tại trên mọi trang đang bật; kết quả hiện dần theo từng trang. */
    fun search() {
        val query = _uiState.value.query.trim()
        if (query.isEmpty()) return
        siteJobs.values.forEach(Job::cancel)
        siteJobs.clear()
        viewModelScope.launch {
            val sites = loadSites()
            val enabled = sites.filter { it.enabled }
            _uiState.update {
                it.copy(
                    sites = sites,
                    searchedQuery = query,
                    sections = enabled.map { site -> WebSearchSection(site, WebSearchSectionState.Loading) }
                )
            }
            enabled.forEach { searchSite(it, query) }
        }
    }

    /**
     * Tìm lại trên một trang bị lỗi.
     *
     * @param site Trang web.
     */
    fun retry(site: WebSearchSite) {
        val query = _uiState.value.searchedQuery
        if (query.isEmpty()) return
        updateSection(site, WebSearchSectionState.Loading)
        searchSite(site, query)
    }

    /**
     * Mở Google trong trình duyệt tích hợp để tìm rộng hơn; trình duyệt tự gợi ý đọc khi gặp trang truyện.
     *
     * @param googleQuery Từ khóa đã ghép, rỗng thì bỏ qua.
     */
    fun searchGoogle(googleQuery: String) {
        if (_uiState.value.query.isBlank()) return
        val url = GOOGLE_SEARCH_URL + URLEncoder.encode(googleQuery, "UTF-8")
        _events.trySend(WebNovelSearchEvent.OpenBrowser(url))
    }

    /**
     * Tìm ebook trọn bộ: mở Google giới hạn trong các trang ebook; trình duyệt tự gợi ý tải khi gặp trang sách.
     *
     * @param searchText Từ khóa đã ghép, rỗng thì bỏ qua.
     */
    fun searchEbooks(searchText: String) {
        if (_uiState.value.query.isBlank()) return
        val query = ebookSiteStore.googleQuery(searchText)
        _events.trySend(
            if (query == null) WebNovelSearchEvent.Message(R.string.ebook_no_sites)
            else WebNovelSearchEvent.OpenBrowser(GOOGLE_SEARCH_URL + URLEncoder.encode(query, "UTF-8"))
        )
    }

    /**
     * Thêm trang ebook.
     *
     * @param address Địa chỉ trang.
     */
    fun addEbookSite(address: String) {
        val errorRes = if (ebookSiteStore.add(address)) null else R.string.web_search_site_invalid
        _uiState.update { it.copy(addSiteErrorRes = errorRes) }
    }

    /**
     * Xóa trang ebook.
     *
     * @param host Tên miền.
     */
    fun removeEbookSite(host: String) = ebookSiteStore.remove(host)

    /**
     * Mở trang kết quả của site trong trình duyệt.
     *
     * @param site Trang web.
     */
    fun openSiteInBrowser(site: WebSearchSite) {
        _events.trySend(WebNovelSearchEvent.OpenBrowser(repository.browserUrl(site, _uiState.value.searchedQuery)))
    }

    /**
     * Mở truyện tìm được: đọc tiếp nếu đã lưu, nếu chưa thì tải vài chương đầu rồi mở Reader.
     *
     * @param result Truyện người dùng chọn.
     */
    fun open(result: WebNovelSearchResult) {
        if (openJob?.isActive == true) return
        _uiState.update { it.copy(opening = OpeningWebNovel(result.title)) }
        openJob = viewModelScope.launch {
            try {
                when (val target = repository.open(result)) {
                    is WebNovelOpenTarget.Saved -> _events.send(WebNovelSearchEvent.OpenBook(target.chapter))
                    is WebNovelOpenTarget.NeedsBrowser -> openInBrowser(target.url)
                    is WebNovelOpenTarget.Downloading -> awaitReadable(target.workId, result)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _events.send(WebNovelSearchEvent.Message(R.string.web_novel_download_failed))
            } finally {
                openWorkId = null
                _uiState.update { it.copy(opening = null) }
            }
        }
    }

    /** Hủy việc chuẩn bị mở truyện và tác vụ tải của nó; các chương đã tải vẫn nằm trong thư viện. */
    fun cancelOpening() {
        openWorkId?.let(scheduler::cancel)
        openJob?.cancel()
    }

    /** Ẩn hộp thoại chuẩn bị; truyện tiếp tục tải vào thư viện nhưng không tự mở. */
    fun continueInBackground() {
        openJob?.cancel()
        _events.trySend(WebNovelSearchEvent.Message(R.string.browser_save_started))
    }

    /**
     * Mở/đóng hộp thoại quản lý trang tìm kiếm.
     *
     * @param visible true để mở.
     */
    fun setSitesVisible(visible: Boolean) {
        _uiState.update { it.copy(showSites = visible, addSiteErrorRes = null) }
        if (visible) refreshSites()
    }

    /**
     * Bật/tắt một trang.
     *
     * @param site Trang web.
     * @param enabled true để dùng khi tìm.
     */
    fun setSiteEnabled(site: WebSearchSite, enabled: Boolean) {
        repository.setSiteEnabled(site, enabled)
        refreshSites()
    }

    /**
     * Xóa một trang khỏi danh sách.
     *
     * @param site Trang web.
     */
    fun removeSite(site: WebSearchSite) {
        repository.removeSite(site)
        refreshSites()
    }

    /**
     * Chuyển một trang sang tên miền mới khi site đổi địa chỉ, rồi báo kết quả bằng thông báo.
     *
     * @param site Trang đang dùng tên miền cũ.
     * @param address Địa chỉ mới người dùng nhập.
     */
    fun renameSite(site: WebSearchSite, address: String) {
        if (address.isBlank()) return
        viewModelScope.launch {
            val messageRes = try {
                repository.renameSite(site, address)
                R.string.web_search_site_renamed
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                R.string.web_search_site_invalid
            }
            _events.send(WebNovelSearchEvent.Message(messageRes))
            refreshSites()
        }
    }

    /**
     * Thêm trang mới từ địa chỉ người dùng nhập.
     *
     * @param address Địa chỉ trang.
     */
    fun addSite(address: String) {
        if (_uiState.value.addingSite || address.isBlank()) return
        _uiState.update { it.copy(addingSite = true, addSiteErrorRes = null) }
        viewModelScope.launch {
            val errorRes = try {
                repository.addSite(address)
                null
            } catch (error: CancellationException) {
                throw error
            } catch (_: IllegalArgumentException) {
                R.string.web_search_site_invalid
            } catch (_: WebSearchUnsupportedException) {
                R.string.web_search_site_unsupported
            } catch (_: Exception) {
                R.string.web_search_site_unreachable
            }
            _uiState.update { it.copy(addingSite = false, addSiteErrorRes = errorRes) }
            refreshSites()
        }
    }

    /**
     * Tìm trên một trang và cập nhật phần kết quả của trang đó.
     *
     * @param site Trang web.
     * @param query Từ khóa.
     */
    private fun searchSite(site: WebSearchSite, query: String) {
        siteJobs.remove(site.host)?.cancel()
        siteJobs[site.host] = viewModelScope.launch {
            val state = try {
                WebSearchSectionState.Loaded(repository.search(site, query))
            } catch (error: CancellationException) {
                throw error
            } catch (_: WebSearchUnsupportedException) {
                WebSearchSectionState.Failed(R.string.web_search_site_unsupported)
            } catch (_: Exception) {
                WebSearchSectionState.Failed(R.string.web_search_site_unreachable)
            }
            updateSection(site, state)
        }
    }

    /**
     * Chờ tới khi có đủ vài chương đầu rồi mở Reader; phần còn lại tiếp tục tải nền.
     *
     * @param workId ID tác vụ tải.
     * @param result Truyện đang mở.
     */
    private suspend fun awaitReadable(workId: UUID, result: WebNovelSearchResult) {
        openWorkId = workId
        val state = scheduler.observe(workId)
            .onEach { state ->
                if (state is WebNovelDownloadState.Running) {
                    _uiState.update { it.copy(opening = OpeningWebNovel(result.title, state.downloaded)) }
                }
            }
            .first { it !is WebNovelDownloadState.Running || it.readableBookId != null }
        when (state) {
            is WebNovelDownloadState.Running -> state.readableBookId?.let { openBook(it) }
            is WebNovelDownloadState.Succeeded -> openBook(state.bookId)
            // Trang cần xác minh hoặc chỉ hiện nội dung bằng JavaScript: để người dùng mở trang gốc.
            is WebNovelDownloadState.FailedAt -> openInBrowser(state.url)
            WebNovelDownloadState.Failed -> _events.send(WebNovelSearchEvent.Message(R.string.web_novel_download_failed))
        }
    }

    /**
     * Yêu cầu mở sách theo tiến độ đã lưu.
     *
     * @param bookId ID sách.
     */
    private suspend fun openBook(bookId: String) =
        _events.send(WebNovelSearchEvent.OpenBook(SavedWebChapter(bookId, null)))

    /**
     * Yêu cầu mở trang trong trình duyệt tích hợp. Trình duyệt che màn hình này nên không kèm thông báo.
     *
     * @param url URL trang.
     */
    private suspend fun openInBrowser(url: String) = _events.send(WebNovelSearchEvent.OpenBrowser(url))

    /**
     * Cập nhật kết quả của một trang trong danh sách đang hiển thị.
     *
     * @param site Trang web.
     * @param state Trạng thái mới.
     */
    private fun updateSection(site: WebSearchSite, state: WebSearchSectionState) = _uiState.update { current ->
        current.copy(sections = current.sections.map { if (it.site.host == site.host) it.copy(state = state) else it })
    }

    /** Nạp lại danh sách trang. */
    private fun refreshSites() {
        viewModelScope.launch {
            val sites = loadSites()
            _uiState.update { it.copy(sites = sites) }
        }
    }

    /**
     * Đọc danh sách trang; lỗi đọc thư viện được coi như chưa có trang nào.
     *
     * @return Các trang.
     */
    private suspend fun loadSites(): List<WebSearchSite> = try {
        repository.sites()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        emptyList()
    }

    private companion object {
        const val GOOGLE_SEARCH_URL = "https://www.google.com/search?q="
    }
}
