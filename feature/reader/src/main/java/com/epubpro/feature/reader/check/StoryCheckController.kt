package com.epubpro.feature.reader.check

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.ReloadedChapterText
import com.epubpro.core.storage.ReloadedWebChapter
import com.epubpro.core.storage.WebNovelLibrary
import com.epubpro.core.storage.WebNovelNextChapterLoader
import com.epubpro.core.storage.network.StoryReport
import com.epubpro.core.storage.network.StoryReportResult
import com.epubpro.core.storage.network.StoryReportSender
import com.epubpro.domain.model.StoryCheck
import com.epubpro.domain.model.StoryIssue
import com.epubpro.domain.model.StoryIssueStatus
import com.epubpro.domain.model.StoryIssueType
import com.epubpro.domain.repository.BookSearchIndexer
import com.epubpro.domain.repository.SearchRepository
import com.epubpro.domain.repository.StoryCheckRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Bản sách đang mở, cho việc soát lỗi.
 *
 * @property title Tên sách.
 * @property signature Dấu hiệu của file sách, đổi khi file đổi.
 * @property chapterCount Số chương.
 * @property readChapters Các chương đã đọc trọn; đoạn trích ở chương khác có thể lộ chuyện nên phải che.
 * @property serverNovelId ID truyện trên máy chủ; `null` khi sách không từ máy chủ nên không báo lỗi được.
 * @property serverChapterNumber Đổi vị trí chương sang số chương trên máy chủ.
 * @property isWebNovel `true` khi là truyện lưu từ web nên tải lại được từng chương.
 */
internal class StoryCheckBook(
    val title: String,
    val signature: String,
    val chapterCount: Int,
    val readChapters: Set<Int>,
    val serverNovelId: String?,
    val serverChapterNumber: (Int) -> Int,
    val isWebNovel: Boolean
)

/**
 * Tiến độ soát.
 *
 * @property done Số chương đã xong.
 * @property total Tổng số chương.
 * @property isIndexing `true` khi còn đang chuẩn bị chữ của sách.
 */
data class CheckProgress(val done: Int, val total: Int, val isIndexing: Boolean)

/**
 * Góp ý đang cho người đọc xem trước khi gửi.
 *
 * @property issue Lỗi được báo.
 * @property bookTitle Tên sách.
 * @property report Đúng những gì sẽ được gửi.
 * @property isSending `true` khi đang gửi.
 */
data class ReportPreview(
    val issue: StoryIssue,
    val bookTitle: String,
    val report: StoryReport,
    val isSending: Boolean = false
)

/** Việc tải lại một chương truyện web. */
sealed interface ChapterReload {
    /** Đang tải bản trên trang. */
    data object Loading : ChapterReload

    /**
     * Đã tải, chờ người đọc so và chọn.
     *
     * @property chapterIndex Vị trí chương.
     * @property chapterTitle Tên chương đang có.
     * @property oldLength Số ký tự của bản đang có.
     * @property oldExcerpt Phần đầu của bản đang có.
     * @property reloaded Bản trên trang lúc này.
     * @property isSame `true` khi chữ không khác gì.
     * @property isSaving `true` khi đang ghi vào sách.
     */
    class Compare(
        val chapterIndex: Int,
        val chapterTitle: String,
        val oldLength: Int,
        val oldExcerpt: String,
        val reloaded: ReloadedChapterText,
        val isSame: Boolean,
        val isSaving: Boolean = false
    ) : ChapterReload {
        /** @return Bản sao đang ghi vào sách. */
        fun saving() = Compare(chapterIndex, chapterTitle, oldLength, oldExcerpt, reloaded, isSame, isSaving = true)
    }
}

/**
 * Trạng thái của bảng "Soát lỗi truyện".
 *
 * @property check Kết quả gần nhất; `null` khi chưa soát.
 * @property isOutdated `true` khi file sách đã đổi từ lần soát đó.
 * @property progress Tiến độ khi đang soát.
 * @property hasFailed `true` khi lần soát vừa rồi không đọc được sách.
 * @property readChapters Các chương đã đọc trọn.
 * @property canReport `true` khi báo lỗi được cho người biên tập.
 * @property canReload `true` khi tải lại được từng chương.
 * @property report Góp ý đang xem trước.
 * @property reload Việc tải lại chương đang làm.
 * @property messageRes Câu báo kết quả của việc vừa làm.
 */
@Immutable
data class StoryCheckState(
    val check: StoryCheck? = null,
    val isOutdated: Boolean = false,
    val progress: CheckProgress? = null,
    val hasFailed: Boolean = false,
    val readChapters: Set<Int> = emptySet(),
    val canReport: Boolean = false,
    val canReload: Boolean = false,
    val report: ReportPreview? = null,
    val reload: ChapterReload? = null,
    @StringRes val messageRes: Int? = null
) {
    /**
     * Cho biết đoạn trích có thể là chữ người đọc chưa thấy. Vị trí chương đang mở không nói lên điều đó: nhảy từ chương 1
     * tới chương 10 thì chương 2 tới 9 vẫn chưa đọc.
     *
     * @param issue Phát hiện.
     * @return `true` khi phải che đoạn trích.
     */
    fun hidesExcerpt(issue: StoryIssue): Boolean = issue.chapterIndex !in readChapters
}

/** Tạo [StoryCheckController] với các kho dữ liệu của app. */
class StoryCheckFactory @Inject constructor(
    @ApplicationContext private val context: Context,
    private val checks: StoryCheckRepository,
    private val search: SearchRepository,
    private val indexer: BookSearchIndexer,
    private val sender: StoryReportSender,
    private val loader: WebNovelNextChapterLoader,
    private val library: WebNovelLibrary
) {
    /**
     * Tạo bộ điều khiển cho một sách.
     *
     * @param scope Phạm vi sống của màn đọc.
     * @param bookId ID sách.
     * @param book Lấy bản sách đang mở; `null` khi chưa mở được.
     * @param paragraphs Đọc chữ từng đoạn của một chương trong file hiện tại.
     * @param onChapterReplaced Gọi sau khi một chương được thay, kèm chữ từng đoạn của bản cũ.
     * @return Bộ điều khiển.
     */
    internal fun create(
        scope: CoroutineScope,
        bookId: String,
        book: suspend () -> StoryCheckBook?,
        paragraphs: suspend (chapterIndex: Int) -> List<String>,
        onChapterReplaced: suspend (chapterIndex: Int, oldParagraphs: List<String>) -> Unit
    ) = StoryCheckController(
        scope, bookId, book, paragraphs, onChapterReplaced, checks, search, indexer, sender, loader, library,
        noteOf = { issue ->
            val (textRes, args) = issue.reason()
            context.getString(
                R.string.reader_check_report_note, context.getString(issue.type.labelRes()),
                context.getString(textRes, *args)
            )
        }
    )
}

/**
 * Soát lỗi file truyện ở nền, và làm các việc người đọc chọn cho từng lỗi. Không bao giờ tự sửa sách.
 *
 * @param scope Phạm vi sống của màn đọc.
 * @param bookId ID sách.
 * @param book Lấy bản sách đang mở.
 * @param paragraphs Đọc chữ từng đoạn của một chương.
 * @param onChapterReplaced Gọi sau khi một chương được thay.
 * @param checks Kết quả đã lưu.
 * @param search Chữ đã lập chỉ mục.
 * @param indexer Lập nốt chỉ mục còn thiếu.
 * @param sender Gửi góp ý.
 * @param loader Tải lại chương truyện web.
 * @param library Ghi chương truyện web.
 * @param noteOf Viết mô tả lỗi để gửi cho người biên tập.
 */
internal class StoryCheckController(
    private val scope: CoroutineScope,
    private val bookId: String,
    private val book: suspend () -> StoryCheckBook?,
    private val paragraphs: suspend (Int) -> List<String>,
    private val onChapterReplaced: suspend (Int, List<String>) -> Unit,
    private val checks: StoryCheckRepository,
    private val search: SearchRepository,
    private val indexer: BookSearchIndexer,
    private val sender: StoryReportSender,
    private val loader: WebNovelNextChapterLoader,
    private val library: WebNovelLibrary,
    private val noteOf: (StoryIssue) -> String
) {
    private val _state = MutableStateFlow<StoryCheckState?>(null)
    private val _progress = MutableStateFlow<CheckProgress?>(null)

    /** Bảng soát lỗi; `null` khi đang đóng. */
    val state: StateFlow<StoryCheckState?> = _state.asStateFlow()

    /** Lần soát và lần đổi trạng thái cùng sửa một dòng nên phải lần lượt. */
    private val writes = Mutex()
    private var scanJob: Job? = null
    private var sheetJob: Job? = null
    private var actionJob: Job? = null

    /** Mở bảng; chưa soát bản sách này thì soát luôn. */
    fun open() {
        sheetJob?.cancel()
        _state.value = StoryCheckState(progress = _progress.value)
        sheetJob = scope.launch {
            launch { _progress.collect { value -> _state.update { it?.copy(progress = value) } } }
            val current = book() ?: return@launch
            _state.update {
                it?.copy(
                    readChapters = current.readChapters,
                    canReport = current.serverNovelId != null,
                    canReload = current.isWebNovel
                )
            }
            scanIfChanged()
            checks.observe(bookId).collect { check ->
                val signature = book()?.signature
                _state.update { it?.copy(check = check, isOutdated = check != null && check.signature != signature) }
            }
        }
    }

    /** Đóng bảng. Lần soát đang chạy vẫn chạy tiếp. */
    fun close() {
        sheetJob?.cancel()
        // Đang ghi chương mới vào sách thì để ghi xong; tải và gửi thì hủy được.
        if ((_state.value?.reload as? ChapterReload.Compare)?.isSaving != true) actionJob?.cancel()
        _state.value = null
    }

    /** Soát lại từ đầu theo yêu cầu. */
    fun rescan() = scan(force = true)

    /** Soát nếu bản sách này chưa được soát. */
    fun scanIfChanged() = scan(force = false)

    /**
     * Soát sách ở nền.
     *
     * @param force `true` thì soát cả khi file không đổi.
     */
    private fun scan(force: Boolean) {
        if (scanJob?.isActive == true) return
        scanJob = scope.launch {
            _state.update { it?.copy(hasFailed = false) }
            try {
                val current = book() ?: return@launch
                if (current.chapterCount == 0) return@launch
                if (!force && checks.get(bookId)?.signature == current.signature) return@launch
                _progress.value = CheckProgress(0, current.chapterCount, isIndexing = false)
                val issues = findIssues(current)
                writes.withLock {
                    // Khóa gồm cả nội dung chương, nên chương đã đổi thì lần bỏ qua cũ không còn áp dụng.
                    val known = checks.get(bookId)?.issues.orEmpty().associate { it.key to it.status }
                    checks.save(
                        StoryCheck(
                            bookId = bookId,
                            signature = current.signature,
                            chapterCount = current.chapterCount,
                            issues = issues.map { it.copy(status = known[it.key] ?: StoryIssueStatus.NEW) },
                            checkedAt = System.currentTimeMillis()
                        )
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Failed to check story", error)
                _state.update { it?.copy(hasFailed = true) }
            } finally {
                _progress.value = null
            }
        }
    }

    /**
     * Xem lần lượt mọi chương.
     *
     * @param current Bản sách đang mở.
     * @return Các chỗ có vẻ lỗi.
     * @throws IllegalStateException Khi chữ của sách chưa chuẩn bị xong, để không báo nhầm là chương trống.
     */
    private suspend fun findIssues(current: StoryCheckBook): List<StoryIssue> = withContext(Dispatchers.Default) {
        if (search.getIndexedChapterIndices(bookId).size < current.chapterCount) {
            indexer.fillGaps(bookId).collect {
                _progress.value = CheckProgress(it.indexedChapters, it.totalChapters, isIndexing = true)
            }
            check(search.getIndexedChapterIndices(bookId).size >= current.chapterCount) { "Story text is not indexed" }
        }
        val checker = StoryChecker()
        var done = 0
        search.readIndexedChapters(bookId, 0 until current.chapterCount).collect { chapter ->
            checker.add(chapter)
            if (++done % PROGRESS_STEP == 0) {
                _progress.value = CheckProgress(done, current.chapterCount, isIndexing = false)
            }
        }
        checker.finish()
    }

    /**
     * Bỏ qua một phát hiện, hoặc đưa nó trở lại danh sách.
     *
     * @param issue Phát hiện.
     * @param isIgnored `true` để bỏ qua.
     */
    fun setIgnored(issue: StoryIssue, isIgnored: Boolean) {
        scope.launch { saveStatus(issue, if (isIgnored) StoryIssueStatus.IGNORED else StoryIssueStatus.NEW) }
    }

    /**
     * Ghi trạng thái của một phát hiện.
     *
     * @param issue Phát hiện.
     * @param status Trạng thái mới.
     */
    private suspend fun saveStatus(issue: StoryIssue, status: StoryIssueStatus) = writes.withLock {
        val check = checks.get(bookId) ?: return@withLock
        checks.save(check.copy(issues = check.issues.map { if (it.key == issue.key) it.copy(status = status) else it }))
    }

    /**
     * Cho xem đúng những gì sẽ gửi, chưa gửi gì.
     *
     * @param issue Lỗi muốn báo.
     */
    fun previewReport(issue: StoryIssue) {
        scope.launch {
            val current = book() ?: return@launch
            val report = StoryReport(
                novelId = current.serverNovelId ?: return@launch,
                chapterNumber = current.serverChapterNumber(issue.chapterIndex),
                quote = issue.excerpt.ifBlank { issue.chapterTitle }.ifBlank { current.title },
                note = noteOf(issue),
                issueKey = issue.key
            )
            _state.update { it?.copy(report = ReportPreview(issue, current.title, report), messageRes = null) }
        }
    }

    /** Thôi không gửi góp ý đang xem. */
    fun cancelReport() {
        actionJob?.cancel()
        _state.update { it?.copy(report = null) }
    }

    /** Gửi góp ý đang xem trước. */
    fun sendReport() {
        val preview = _state.value?.report?.takeUnless { it.isSending } ?: return
        _state.update { it?.copy(report = preview.copy(isSending = true)) }
        actionJob = scope.launch {
            val result = sender.send(preview.report)
            if (result == StoryReportResult.SENT || result == StoryReportResult.ALREADY_HANDLED) {
                saveStatus(preview.issue, StoryIssueStatus.REPORTED)
            }
            _state.update {
                it?.copy(
                    report = null,
                    messageRes = when (result) {
                        StoryReportResult.SENT -> R.string.reader_check_report_sent
                        StoryReportResult.ALREADY_HANDLED -> R.string.reader_check_report_handled
                        StoryReportResult.NOT_LOGGED_IN -> R.string.reader_check_report_login
                        StoryReportResult.FAILED -> R.string.reader_check_report_failed
                    }
                )
            }
        }
    }

    /**
     * Tải bản trên trang của một chương để so, chưa đổi gì trong sách.
     *
     * @param issue Lỗi của chương cần tải lại.
     */
    fun reload(issue: StoryIssue) {
        if (_state.value?.reload != null) return
        _state.update { it?.copy(reload = ChapterReload.Loading, messageRes = null) }
        actionJob = scope.launch {
            try {
                val message = when (val result = loader.reload(bookId, issue.chapterIndex)) {
                    is ReloadedWebChapter.Ready -> {
                        val old = storyText(paragraphs(issue.chapterIndex), issue.chapterTitle)
                        val new = storyText(result.chapter.paragraphs, result.chapter.title)
                        val compare = ChapterReload.Compare(
                            chapterIndex = issue.chapterIndex,
                            chapterTitle = issue.chapterTitle,
                            oldLength = old.length,
                            oldExcerpt = old.take(EXCERPT_LENGTH),
                            reloaded = result.chapter,
                            isSame = old.filter(Char::isLetterOrDigit) == new.filter(Char::isLetterOrDigit)
                        )
                        _state.update { it?.copy(reload = compare) }
                        return@launch
                    }
                    is ReloadedWebChapter.NeedsBrowser -> R.string.reader_check_reload_blocked
                    ReloadedWebChapter.NoSource -> R.string.reader_check_reload_no_source
                    ReloadedWebChapter.Failed -> R.string.reader_check_reload_failed
                }
                _state.update { it?.copy(reload = null, messageRes = message) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Failed to reload chapter", error)
                _state.update { it?.copy(reload = null, messageRes = R.string.reader_check_reload_failed) }
            }
        }
    }

    /** Giữ bản đang có. */
    fun cancelReload() {
        if ((_state.value?.reload as? ChapterReload.Compare)?.isSaving == true) return
        actionJob?.cancel()
        _state.update { it?.copy(reload = null) }
    }

    /** Thay chương bằng bản vừa so, rồi soát lại sách. */
    fun acceptReload() {
        val compare = (_state.value?.reload as? ChapterReload.Compare)?.takeUnless { it.isSaving } ?: return
        _state.update { it?.copy(reload = compare.saving()) }
        actionJob = scope.launch {
            val message = try {
                val old = paragraphs(compare.chapterIndex)
                // Thoát sách giữa chừng thì vẫn phải dời xong dấu trang và đoạn tô sang bản mới.
                withContext(NonCancellable) {
                    library.replaceChapter(bookId, compare.chapterIndex, compare.reloaded)
                    onChapterReplaced(compare.chapterIndex, old)
                }
                scanIfChanged()
                R.string.reader_check_reload_done
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Failed to replace chapter", error)
                R.string.reader_check_reload_save_failed
            }
            _state.update { it?.copy(reload = null, messageRes = message) }
        }
    }

    /**
     * Ghép chữ của chương để so, bỏ dòng ghi tên chương ở đầu.
     *
     * @param lines Các đoạn.
     * @param title Tên chương.
     * @return Chữ của chương.
     */
    private fun storyText(lines: List<String>, title: String): String =
        lines.map { it.trim() }.filter { it.isNotEmpty() }
            .let { if (it.firstOrNull().equals(title.trim(), ignoreCase = true)) it.drop(1) else it }
            .joinToString(" ")

    private companion object {
        const val TAG = "EpubPro_Check"
        const val PROGRESS_STEP = 25
        const val EXCERPT_LENGTH = 200
    }
}

/**
 * @return Tên loại lỗi để hiển thị.
 */
@StringRes
internal fun StoryIssueType.labelRes(): Int = when (this) {
    StoryIssueType.EMPTY -> R.string.reader_check_type_empty
    StoryIssueType.DUPLICATE_TEXT -> R.string.reader_check_type_duplicate_text
    StoryIssueType.DUPLICATE_NUMBER -> R.string.reader_check_type_duplicate_number
    StoryIssueType.GAP -> R.string.reader_check_type_gap
    StoryIssueType.OUT_OF_ORDER -> R.string.reader_check_type_order
    StoryIssueType.HAN_TEXT -> R.string.reader_check_type_han
    StoryIssueType.AD -> R.string.reader_check_type_ad
    StoryIssueType.SHORT -> R.string.reader_check_type_short
}

/**
 * Lý do một chỗ bị coi là lỗi.
 *
 * @return Câu và các tham số của nó.
 */
internal fun StoryIssue.reason(): Pair<Int, Array<Any>> = when (type) {
    StoryIssueType.EMPTY -> R.string.reader_check_reason_empty to emptyArray()
    StoryIssueType.DUPLICATE_TEXT -> R.string.reader_check_reason_duplicate_text to arrayOf(first)
    StoryIssueType.DUPLICATE_NUMBER -> R.string.reader_check_reason_duplicate_number to arrayOf(first)
    StoryIssueType.GAP -> if (first == second) {
        R.string.reader_check_reason_gap_one to arrayOf(first)
    } else {
        R.string.reader_check_reason_gap to arrayOf(first, second)
    }
    StoryIssueType.OUT_OF_ORDER -> R.string.reader_check_reason_order to arrayOf(first, second)
    StoryIssueType.HAN_TEXT -> R.string.reader_check_reason_han to arrayOf(first)
    StoryIssueType.AD -> R.string.reader_check_reason_ad to arrayOf(first)
    StoryIssueType.SHORT -> R.string.reader_check_reason_short to arrayOf(first, second)
}
