package com.epubpro.feature.reader.ask

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import com.epubpro.core.ai.AiVietnameseService
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.AiPreferencesManager
import com.epubpro.core.storage.BookVoiceCastStore
import com.epubpro.core.storage.StoryAskConsentStore
import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.StoryQuestion
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.repository.BookSearchIndexer
import com.epubpro.domain.repository.ReadHistorySharing
import com.epubpro.domain.repository.ReadRangeRepository
import com.epubpro.domain.repository.SharedReadHistory
import com.epubpro.domain.repository.SearchRepository
import com.epubpro.domain.repository.StoryQuestionRepository
import com.epubpro.feature.reader.aiErrorText
import com.epubpro.feature.reader.cast.StoryNameFinder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

/**
 * Bản sách và chỗ đang đọc tại lúc hỏi.
 *
 * @property titles Tên chương như trong mục lục, có thể rỗng.
 * @property currentIndex Chương đang xem.
 * @property pageStart Đầu trang đang xem, theo [ReadRange.position].
 * @property isAtBookEnd `true` khi đang ở trang cuối của chương cuối.
 * @property isConverted `true` khi đang đọc bản Convert, lúc đó chỉ mục tìm kiếm khác ngôn ngữ với trang đọc.
 * @property isAiVersion `true` khi đang đọc bản AI.
 * @property displayTitle Tên chương để hiển thị.
 * @property loadSentences Nạp câu của một chương theo bản đang đọc.
 */
internal class StoryAskSource(
    val titles: List<String>,
    val currentIndex: Int,
    val pageStart: Double,
    val isAtBookEnd: Boolean,
    val isConverted: Boolean,
    val isAiVersion: Boolean,
    val displayTitle: (Int) -> String,
    val loadSentences: suspend (Int) -> List<TtsChunk>
)

/**
 * Đoạn đang bôi đen lúc mở bảng hỏi.
 *
 * @property text Chữ được bôi đen.
 * @property chapterIndex Chương chứa đoạn đó.
 * @property end Cuối đoạn theo [ReadRange.position]; `null` khi không định vị được.
 */
data class AskSelection(val text: String, val chapterIndex: Int, val end: Double?)

/** Bước đang làm của câu hỏi gần nhất. */
sealed interface AskProgress {
    /** Chưa hỏi gì, hoặc đã có kết quả. */
    data object Idle : AskProgress

    /**
     * Đang tìm trên máy.
     *
     * @property done Số chương đã xem; `null` khi chưa có tiến độ.
     * @property total Tổng số chương.
     * @property isIndexing `true` khi đang lập dữ liệu tìm kiếm.
     */
    data class Searching(val done: Int? = null, val total: Int? = null, val isIndexing: Boolean = false) : AskProgress

    /** Đã có đoạn khớp, đang chờ AI. */
    data object WaitingAi : AskProgress

    /** Không tìm được vì lỗi đọc sách. */
    data object Failed : AskProgress
}

/**
 * Trạng thái của bảng "Hỏi về truyện".
 *
 * @property selection Đoạn đang bôi đen; `null` khi hỏi chung về sách.
 * @property readChapterCount Số chương đã đọc trọn; `null` khi đang tính.
 * @property hasRead `true` khi có ít nhất một đoạn đã đọc.
 * @property unreadBefore Số chương đứng trước chỗ đang đọc mà app chưa thấy đọc trọn.
 * @property names Tên hay gặp trong phần đã đọc, để gợi ý câu hỏi.
 * @property usesAi `true` khi người đọc cho phép gửi đoạn đã đọc cho AI.
 * @property isAiVersion `true` khi đang đọc bản AI.
 * @property sharing Tình trạng dùng chung phần đã đọc với máy khác; `null` khi sách này không dùng chung được.
 * @property progress Bước đang làm.
 * @property result Kết quả đang hiện.
 * @property aiError Lý do AI không trả lời được.
 * @property history Các câu đã hỏi, mới nhất trước.
 */
@Immutable
data class StoryAskState(
    val selection: AskSelection? = null,
    val readChapterCount: Int? = null,
    val hasRead: Boolean = false,
    val unreadBefore: Int = 0,
    val names: List<String> = emptyList(),
    val usesAi: Boolean = false,
    val isAiVersion: Boolean = false,
    val sharing: SharedReadHistory? = null,
    val progress: AskProgress = AskProgress.Idle,
    val result: StoryQuestion? = null,
    val aiError: String? = null,
    val history: List<StoryQuestion> = emptyList()
) {
    /** `true` khi đang xử lý một câu hỏi. */
    val isBusy: Boolean get() = progress is AskProgress.Searching || progress == AskProgress.WaitingAi
}

/** Tạo [StoryAskController] với các kho dữ liệu của app. */
class StoryAskFactory @Inject constructor(
    @ApplicationContext private val context: Context,
    private val readRanges: ReadRangeRepository,
    private val questions: StoryQuestionRepository,
    private val search: SearchRepository,
    private val indexer: BookSearchIndexer,
    private val ai: AiVietnameseService,
    private val aiPreferences: AiPreferencesManager,
    private val casts: BookVoiceCastStore,
    private val consent: StoryAskConsentStore,
    private val sharing: ReadHistorySharing
) {
    /**
     * Tạo bộ điều khiển cho một sách.
     *
     * @param scope Phạm vi sống của màn đọc.
     * @param bookId ID sách.
     * @param source Lấy bản sách và chỗ đang đọc, chờ chương nạp xong; `null` khi chưa mở được sách.
     * @return Bộ điều khiển.
     */
    internal fun create(scope: CoroutineScope, bookId: String, source: suspend () -> StoryAskSource?) =
        StoryAskController(
            scope, bookId, source, readRanges, questions, search, indexer, ai, aiPreferences, casts, consent,
            sharing,
            aiErrorText = { context.aiErrorText(it, R.string.reader_ask_ai_failed) }
        )
}

/**
 * Hỏi đáp về phần truyện đã đọc: tìm trên máy trước, chỉ gửi các đoạn đã đọc cho AI khi người đọc cho phép.
 *
 * @param scope Phạm vi sống của màn đọc.
 * @param bookId ID sách.
 * @param source Lấy bản sách và chỗ đang đọc.
 * @param readRanges Phần đã đọc, đã nghe.
 * @param questions Lịch sử câu hỏi.
 * @param search Chữ đã lập chỉ mục.
 * @param indexer Lập nốt chỉ mục còn thiếu.
 * @param ai Dịch vụ AI.
 * @param aiPreferences Cấu hình AI.
 * @param casts Nhân vật và bí danh do người đọc tự gộp.
 * @param consent Lựa chọn cho phép gửi AI.
 * @param sharing Dùng chung phần đã đọc giữa các máy.
 * @param aiErrorText Đổi lỗi AI thành câu cho người đọc.
 */
internal class StoryAskController(
    private val scope: CoroutineScope,
    private val bookId: String,
    private val source: suspend () -> StoryAskSource?,
    private val readRanges: ReadRangeRepository,
    private val questions: StoryQuestionRepository,
    private val search: SearchRepository,
    private val indexer: BookSearchIndexer,
    private val ai: AiVietnameseService,
    private val aiPreferences: AiPreferencesManager,
    private val casts: BookVoiceCastStore,
    private val consent: StoryAskConsentStore,
    private val sharing: ReadHistorySharing,
    private val aiErrorText: (Throwable) -> String
) {
    private val _state = MutableStateFlow<StoryAskState?>(null)

    /** Bảng hỏi đáp; `null` khi đang đóng. */
    val state: StateFlow<StoryAskState?> = _state.asStateFlow()

    private var scopeJob: Job? = null
    private var historyJob: Job? = null
    private var askJob: Job? = null
    private var sharingJob: Job? = null

    /**
     * Mở bảng.
     *
     * @param selection Đoạn đang bôi đen; `null` khi hỏi chung về sách.
     */
    fun open(selection: AskSelection? = null) {
        cancelJobs()
        _state.value = StoryAskState(selection = selection, usesAi = consent.isAllowed(bookId))
        historyJob = scope.launch {
            questions.observe(bookId).collect { rows -> _state.update { it?.copy(history = rows) } }
        }
        refreshScope()
        sharingJob = scope.launch {
            var isFirst = true
            sharing.observe(bookId).catch { Log.w(TAG, "Failed to read shared history", it) }.collect { shared ->
                _state.update { it?.copy(sharing = shared) }
                // Máy khác vừa gửi thêm phần đã đọc: tính lại số chương ngay trên bảng đang mở.
                if (!isFirst && shared?.isShared == true) refreshScope()
                isFirst = false
            }
        }
    }

    /** Đóng bảng và hủy việc đang làm. */
    fun close() {
        cancelJobs()
        _state.value = null
    }

    /**
     * Cho phép hoặc thôi gửi đoạn đã đọc cho AI ở sách này.
     *
     * @param allowed Lựa chọn mới.
     * @return `false` khi chưa có API key nên chưa bật được.
     */
    fun setAiAllowed(allowed: Boolean): Boolean {
        if (allowed && !aiPreferences.getSettings().hasApiKey) return false
        consent.setAllowed(bookId, allowed)
        // Tắt trong lúc đang chờ thì thôi luôn lượt gửi đó; đoạn tìm trên máy vẫn giữ.
        if (!allowed && _state.value?.progress == AskProgress.WaitingAi) {
            askJob?.cancel()
            _state.update { it?.copy(progress = AskProgress.Idle) }
        }
        _state.update { it?.copy(usesAi = allowed) }
        return true
    }

    /**
     * Bật hoặc tắt dùng chung phần đã đọc của sách này với các máy cùng tài khoản.
     *
     * @param isShared Lựa chọn mới.
     */
    fun setShared(isShared: Boolean) {
        scope.launch {
            try {
                sharing.setShared(bookId, isShared)
            } catch (error: IOException) {
                Log.w(TAG, "Failed to save sharing choice", error)
            }
        }
    }

    /**
     * Trả lời một câu hỏi chỉ bằng phần đã đọc.
     *
     * @param question Câu hỏi; rỗng thì bỏ qua.
     */
    fun ask(question: String) {
        val text = question.trim().take(MAX_QUESTION_LENGTH)
        val opened = _state.value ?: return
        if (text.isEmpty()) return
        askJob?.cancel()
        _state.update { it?.copy(progress = AskProgress.Searching(), result = null, aiError = null) }
        askJob = scope.launch {
            try {
                answer(text, opened.selection)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Failed to answer story question", error)
                _state.update { it?.copy(progress = AskProgress.Failed) }
            }
        }
    }

    /**
     * Mở lại một câu đã hỏi.
     *
     * @param question Câu trong lịch sử.
     */
    fun show(question: StoryQuestion) {
        askJob?.cancel()
        _state.update { it?.copy(result = question, progress = AskProgress.Idle, aiError = null) }
    }

    /**
     * Xóa một câu đã hỏi.
     *
     * @param question Câu cần xóa.
     */
    fun delete(question: StoryQuestion) {
        if (_state.value?.result?.id == question.id) {
            // Đang chờ AI thì hủy luôn, kẻo câu vừa xóa lại được lưu cùng câu trả lời.
            askJob?.cancel()
            _state.update { it?.copy(result = null, progress = AskProgress.Idle, aiError = null) }
        }
        scope.launch { questions.delete(question.id) }
    }

    /** Xóa mọi câu đã hỏi của sách. */
    fun clearHistory() {
        askJob?.cancel()
        _state.update { it?.copy(result = null, progress = AskProgress.Idle, aiError = null) }
        scope.launch { questions.clear(bookId) }
    }

    /** Người đọc xác nhận đã đọc hết mọi thứ trước trang này, chẳng hạn đọc ở nơi khác hoặc trước bản app này. */
    fun markEarlierRead() {
        scope.launch {
            val book = source() ?: return@launch
            readRanges.markWhole(bookId, (0 until book.currentIndex).associateWith { book.titles[it] })
            if (book.pageStart > 0.0) {
                val title = book.titles[book.currentIndex]
                readRanges.add(bookId, book.currentIndex, title, ReadRange(0.0, book.pageStart))
            }
            refreshScope()
        }
    }

    /** Hủy mọi việc đang chạy của bảng. */
    private fun cancelJobs() {
        listOf(scopeJob, historyJob, askJob, sharingJob).forEach { it?.cancel() }
    }

    /** Tính lại phạm vi đã đọc và các tên gợi ý. */
    private fun refreshScope() {
        scopeJob?.cancel()
        scopeJob = scope.launch {
            try {
                val book = source() ?: return@launch
                val read = readParts(book, _state.value?.selection)
                val wholeCount = read.values.count { it.isWhole }
                val unread = (0 until book.currentIndex).count { read[it]?.isWhole != true }
                _state.update {
                    it?.copy(
                        readChapterCount = wholeCount,
                        hasRead = read.values.any { chapter -> chapter.ranges.isNotEmpty() },
                        unreadBefore = unread,
                        isAiVersion = book.isAiVersion
                    )
                }
                val names = suggestNames(book, read)
                _state.update { it?.copy(names = names) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Failed to read story scope", error)
                _state.update { it?.copy(readChapterCount = it.readChapterCount ?: 0) }
            }
        }
    }

    /**
     * Phần được phép dùng để trả lời: những khoảng đã lưu, cộng đoạn đang bôi đen và trang cuối sách đang xem.
     *
     * @param book Bản sách đang đọc.
     * @param selection Đoạn đang bôi đen.
     * @return Phần đã đọc theo vị trí chương.
     */
    private suspend fun readParts(book: StoryAskSource, selection: AskSelection?): Map<Int, ReadChapter> {
        val read = alignWithChapters(readRanges.get(bookId), book.titles).toMutableMap()
        fun include(index: Int, range: ReadRange) {
            val old = read[index] ?: ReadChapter(index, book.titles.getOrElse(index) { "" }, emptyList())
            read[index] = old.copy(ranges = ReadChapter.merge(old.ranges, range))
        }
        if (selection?.end != null && selection.chapterIndex == book.currentIndex) {
            // Người đọc phải thấy từ đầu trang tới đoạn này mới bôi đen được nó.
            include(book.currentIndex, ReadRange(book.pageStart, selection.end))
        }
        if (book.isAtBookEnd) include(book.currentIndex, ReadRange(book.pageStart, ReadRange.CHAPTER_END))
        return read
    }

    /**
     * Gợi ý tên từ vài chương đã đọc gần nhất.
     *
     * @param book Bản sách đang đọc.
     * @param read Phần đã đọc.
     * @return Tối đa [MAX_NAMES] tên.
     */
    private suspend fun suggestNames(book: StoryAskSource, read: Map<Int, ReadChapter>): List<String> {
        val recent = read.values.filter { it.ranges.isNotEmpty() }.sortedBy { it.chapterIndex }.takeLast(NAME_CHAPTERS)
        val paragraphs = recent.flatMap { chapter ->
            val sentences = book.loadSentences(chapter.chapterIndex)
            withContext(Dispatchers.Default) {
                sentences.filter(chapter::covers).groupBy { it.paragraphIndex }.values.map { part -> part.map { it.text } }
            }
        }
        return withContext(Dispatchers.Default) { StoryNameFinder.find(paragraphs) }.take(MAX_NAMES).map { it.name }
    }

    /**
     * Tìm đoạn khớp, lưu lại rồi nhờ AI nếu được phép.
     *
     * @param text Câu hỏi.
     * @param selection Đoạn đang bôi đen.
     */
    private suspend fun answer(text: String, selection: AskSelection?) {
        val book = checkNotNull(source()) { "Book is not open" }
        val read = readParts(book, selection)
        val query = StoryQuery.of(text, selection?.text, casts.read(bookId))
        val finder = StoryPassageFinder(
            chapterTitle = book.displayTitle,
            loadSentences = book.loadSentences,
            indexedChapters = if (!book.isConverted && isIndexReady(read)) {
                { range -> search.readIndexedChapters(bookId, range) }
            } else {
                null
            }
        )
        val found = finder.find(query, read) { done, total ->
            _state.update { it?.copy(progress = AskProgress.Searching(done, total)) }
        }
        // Bản AI có thể viết tên khác bản gốc đã lập chỉ mục, nên không chắc là không còn lần nào sớm hơn.
        val isComplete = found.isCoverageComplete && !book.isAiVersion
        // Đọc lại đúng lúc cần gửi, phòng khi người đọc vừa đổi lựa chọn trong lúc tìm.
        val asksAi = consent.isAllowed(bookId) && found.passages.isNotEmpty()
        var result = StoryQuestion(
            bookId = bookId,
            question = text,
            passages = found.passages,
            isCoverageComplete = isComplete,
            isAboutFirstTime = query.focus == QueryFocus.FIRST,
            askedAt = System.currentTimeMillis()
        )
        result = result.copy(id = questions.save(result))
        _state.update { it?.copy(result = result, progress = if (asksAi) AskProgress.WaitingAi else AskProgress.Idle) }
        if (!asksAi) return
        try {
            val parts = ai.answerQuestion(text, found.passages, isComplete)
            result = result.copy(answer = parts, isAskedAi = true)
            questions.save(result)
            _state.update { it?.copy(result = result, progress = AskProgress.Idle) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Failed to answer story question with AI", error)
            _state.update { it?.copy(progress = AskProgress.Idle, aiError = aiErrorText(error)) }
        }
    }

    /**
     * Lập nốt chỉ mục nếu thiếu.
     *
     * @param read Phần đã đọc.
     * @return `false` khi vẫn còn thiếu, lúc đó phải nạp từng chương để không bỏ sót.
     */
    private suspend fun isIndexReady(read: Map<Int, ReadChapter>): Boolean {
        val needed = read.values.filter { it.isWhole }.map { it.chapterIndex }
        if (needed.isEmpty() || search.getIndexedChapterIndices(bookId).containsAll(needed)) return true
        indexer.fillGaps(bookId).collect { progress ->
            _state.update {
                it?.copy(progress = AskProgress.Searching(progress.indexedChapters, progress.totalChapters, true))
            }
        }
        return search.getIndexedChapterIndices(bookId).containsAll(needed)
    }

    private companion object {
        const val TAG = "EpubPro_Ask"
        const val MAX_QUESTION_LENGTH = 500
        const val NAME_CHAPTERS = 3
        const val MAX_NAMES = 3
    }
}

/**
 * @param sentence Câu trong chương.
 * @return `true` khi câu nằm trọn trong phần đã đọc.
 */
internal fun ReadChapter.covers(sentence: TtsChunk): Boolean = covers(
    ReadRange.position(sentence.paragraphIndex, sentence.startFraction),
    ReadRange.position(sentence.paragraphIndex, sentence.endFraction)
)
