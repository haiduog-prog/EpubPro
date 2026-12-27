package com.epubpro.core.reader.tts

import android.util.Log
import com.epubpro.core.reader.engine.EpubChapterHeader
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.convert.HtmlConverter
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.ConvertDictionaryStore
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.NextWebChapter
import com.epubpro.core.storage.WebNovelNextChapterLoader
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.domain.model.AiChapterStatus
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.repository.AiChapterRepository
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.ListeningPlaceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

data class TtsChapterContent(
    val chapterIndex: Int,
    val chapterTitle: String,
    val chunks: List<TtsChunk>,
    val usesAiContent: Boolean
)

/** Thời gian TTS chờ chương kế tiếp trước khi báo lỗi. */
private const val WEB_CHAPTER_TIMEOUT_MS = 90_000L

/** Kết quả nối thêm chương truyện web khi TTS đọc hết các chương đã có. */
enum class TtsWebNovelExtension {
    /** Đã có thêm chương để đọc tiếp. */
    EXTENDED,

    /** Sách không phải truyện web hoặc truyện chưa có chương mới. */
    FINISHED,

    /** Còn chương nhưng chưa lấy được (trang chặn, mất mạng). */
    BLOCKED
}

class TtsChapterPlaybackCoordinator @Inject constructor(
    private val bookRepository: BookRepository,
    private val aiChapterRepository: AiChapterRepository,
    private val storageManager: EpubStorageManager,
    private val epubEngine: EpubEngine,
    private val convertStore: ConvertDictionaryStore,
    private val webNovelSources: WebNovelSourceStore,
    private val nextChapterLoader: WebNovelNextChapterLoader,
    private val listeningPlaces: ListeningPlaceRepository,
    private val onlineSource: OnlineListeningSource
) {
    private data class Session(
        val book: Book,
        val file: File,
        val headers: List<EpubChapterHeader>,
        val preferAiContent: Boolean
    )

    /**
     * HTML một chương đúng như TTS đang đọc.
     *
     * @property html HTML bản AI, bản Convert hoặc bản gốc.
     * @property usesAiContent `true` nếu [html] là bản AI thuần Việt.
     */
    private data class SpokenChapterHtml(val html: String, val usesAiContent: Boolean)

    private val preparationGeneration = AtomicLong(0L)

    /** Không hủy theo TtsService: lần ghi cuối khi bấm dừng phải xong dù service đã đóng. */
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saveMutex = Mutex()

    /** Số thứ tự lần yêu cầu lưu mới nhất theo sách, để lần ghi nền cũ không đè lên vị trí mới hơn. */
    private val latestSaveSequences = ConcurrentHashMap<String, Long>()

    @Volatile
    private var session: Session? = null

    /** Truyện online đang nghe mà chưa tải về; khác `null` thì thay cho [session]. */
    @Volatile
    private var onlineNovel: OnlineListeningNovel? = null

    /**
     * Tìm sách của một phiên nghe.
     *
     * @param bookId ID sách trong thư viện, hoặc ID của [OnlineBookId] với truyện online chưa tải về.
     * @return Sách, hoặc `null` nếu không còn trong thư viện.
     * @throws TtsPlaybackException Khi chưa lấy được thông tin truyện online.
     */
    suspend fun findBook(bookId: String): Book? =
        if (OnlineBookId.novelIdOrNull(bookId) != null) {
            onlineSource.open(bookId).book
        } else {
            bookRepository.getBookById(bookId)
        }

    suspend fun prepare(bookId: String, preferAiContent: Boolean) {
        val requestGeneration = preparationGeneration.incrementAndGet()
        withContext(Dispatchers.IO) {
            if (OnlineBookId.novelIdOrNull(bookId) != null) {
                val novel = onlineSource.open(bookId)
                if (requestGeneration == preparationGeneration.get()) {
                    session = null
                    onlineNovel = novel
                }
                return@withContext
            }
            val current = session
            if (current?.book?.id == bookId && current.preferAiContent == preferAiContent) {
                return@withContext
            }
            val book = bookRepository.getBookById(bookId)
                ?: throw TtsPlaybackException(R.string.tts_error_book_not_found)
            val file = storageManager.getBookFile(book.filePath)
            if (!file.isFile) throw TtsPlaybackException(R.string.tts_error_book_file_missing)
            val preparedSession = Session(
                book = book,
                file = file,
                headers = epubEngine.extractChapterHeaders(file),
                preferAiContent = preferAiContent
            )
            if (requestGeneration == preparationGeneration.get()) {
                session = preparedSession
                onlineNovel = null
            }
        }
    }

    /**
     * Tải sẵn chương của truyện online để lúc sang chương không phải chờ mạng. Sách trên máy không cần.
     *
     * @param chapterIndex Chỉ số chương.
     */
    fun preloadChapter(chapterIndex: Int) {
        onlineNovel?.preloadChapter(chapterIndex)
    }

    suspend fun loadChapter(chapterIndex: Int): TtsChapterContent? = withContext(Dispatchers.IO) {
        onlineNovel?.let { return@withContext it.loadChapter(chapterIndex) }
        val activeSession = refreshIfBookFileReplaced(session ?: throw TtsPlaybackException(R.string.tts_error_session_not_prepared))
        val header = activeSession.headers.getOrNull(chapterIndex) ?: return@withContext null
        val spoken = loadSpokenHtml(activeSession, chapterIndex, header)
        TtsChapterContent(
            chapterIndex = chapterIndex,
            chapterTitle = header.title,
            chunks = TtsTextParser.parseHtmlToChunks(spoken.html),
            usesAiContent = spoken.usesAiContent
        )
    }

    /**
     * Đọc HTML chương theo đúng bản TTS sẽ đọc: AI nếu phiên yêu cầu và còn hợp lệ, rồi Convert, rồi bản gốc.
     *
     * @param activeSession Phiên phát đang dùng.
     * @param chapterIndex Chỉ số chương EPUB.
     * @param header Thông tin chương trong EPUB.
     * @return HTML chương kèm cờ cho biết có phải bản AI không.
     */
    private suspend fun loadSpokenHtml(
        activeSession: Session,
        chapterIndex: Int,
        header: EpubChapterHeader
    ): SpokenChapterHtml {
        val sourceHtml = epubEngine.loadChapterHtml(activeSession.file, header.entryName)
        val aiHtml = if (activeSession.preferAiContent) {
            loadValidAiCache(activeSession.book.id, chapterIndex, sourceHtml)
        } else {
            null
        }
        if (aiHtml != null) return SpokenChapterHtml(aiHtml, usesAiContent = true)
        return SpokenChapterHtml(
            html = loadConvertedHtml(activeSession.book.id, sourceHtml) ?: sourceHtml,
            usesAiContent = false
        )
    }

    /**
     * Lưu chỗ nghe ở đầu một chương vừa sang. Đã nghe qua hẳn chương cũ nên không còn mời nghe lại từ lúc bật hẹn giờ.
     *
     * @param chapterIndex Chỉ số chương.
     */
    suspend fun saveChapterProgress(chapterIndex: Int) {
        val target = activeBook() ?: return
        writeListeningPlace(
            sequence = nextSaveSequence(target.bookId),
            place = ListeningPlace(
                bookId = target.bookId,
                point = BookPoint(chapterIndex, paragraphIndex = 0),
                bookProgress = chapterStartProgress(chapterIndex, target.totalChapters),
                totalChapters = target.totalChapters,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    /**
     * Lưu là đã nghe hết sách.
     *
     * @param lastChapterIndex Chỉ số chương vừa nghe xong.
     */
    suspend fun saveBookCompletedProgress(lastChapterIndex: Int) {
        val target = activeBook() ?: return
        writeListeningPlace(
            sequence = nextSaveSequence(target.bookId),
            place = ListeningPlace(
                bookId = target.bookId,
                point = BookPoint(lastChapterIndex.coerceAtLeast(0), paragraphIndex = 0),
                bookProgress = 1f,
                totalChapters = target.totalChapters,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    /**
     * Lưu chỗ đang nghe giữa chương. Chạy nền trên [saveScope] nên gọi được ngay trước khi [clear] phiên hoặc dừng
     * service. Không đụng tới chỗ đọc và không gửi gì lên server.
     *
     * @param position Chỗ đang nghe.
     * @param sleepTimerStart Chỗ lúc bật hẹn giờ, chỉ truyền khi phiên dừng vì hết giờ hẹn; `null` thì giữ chỗ đã lưu.
     * @return `false` nếu phiên của sách này chưa chuẩn bị xong nên chưa lưu được.
     */
    fun saveListeningPosition(position: TtsListeningPosition, sleepTimerStart: BookPoint? = null): Boolean {
        val target = activeBook()?.takeIf { it.bookId == position.bookId } ?: return false
        val sequence = nextSaveSequence(position.bookId)
        val place = ListeningPlace(
            bookId = position.bookId,
            point = position.point,
            bookProgress = position.bookProgress(target.totalChapters),
            totalChapters = target.totalChapters,
            updatedAt = System.currentTimeMillis(),
            sleepTimerStart = sleepTimerStart
        )
        saveScope.launch {
            try {
                writeListeningPlace(sequence, place, keepsTimerStart = sleepTimerStart == null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Không lưu được vị trí đang nghe", error)
            }
        }
        return true
    }

    /**
     * Tìm chỗ nghe dở của một sách.
     *
     * @param bookId ID sách.
     * @return Chỗ để nghe tiếp, hoặc `null` khi chưa nghe lần nào hay đã nghe hết.
     */
    suspend fun resumePointOf(bookId: String): BookPoint? =
        listeningPlaces.get(bookId)?.let { it.resumePoint(it.totalChapters.takeIf { total -> total > 0 } ?: Int.MAX_VALUE) }

    /**
     * Bỏ lời mời nghe lại từ lúc bật hẹn giờ của một sách.
     *
     * @param bookId ID sách.
     */
    fun forgetSleepTimerStart(bookId: String) {
        saveScope.launch {
            saveMutex.withLock {
                runCatching { listeningPlaces.setSleepTimerStart(bookId, null) }
                    .onFailure { Log.w(TAG, "Không bỏ được chỗ bật hẹn giờ", it) }
            }
        }
    }

    /**
     * Sách của phiên đang mở, trên máy hoặc online.
     *
     * @property bookId ID sách.
     * @property totalChapters Số chương đang có, `0` khi server không cho biết.
     */
    private class ActiveBook(val bookId: String, val totalChapters: Int)

    /**
     * Lấy sách của phiên đang mở.
     *
     * @return Sách, hoặc `null` khi chưa chuẩn bị xong.
     */
    private fun activeBook(): ActiveBook? =
        onlineNovel?.let { ActiveBook(it.book.id, it.book.totalChapters) }
            ?: session?.let { ActiveBook(it.book.id, it.headers.size) }

    /**
     * Đánh số một yêu cầu lưu mới của sách; mọi yêu cầu có số nhỏ hơn sẽ bị bỏ qua khi tới lượt ghi.
     *
     * @param bookId ID sách cần lưu.
     * @return Số thứ tự của yêu cầu này.
     */
    private fun nextSaveSequence(bookId: String): Long =
        latestSaveSequences.compute(bookId) { _, latest -> (latest ?: 0L) + 1L } ?: 1L

    /**
     * Ghi chỗ nghe, bỏ qua nếu đã có yêu cầu lưu mới hơn.
     *
     * @param sequence Số thứ tự lấy từ [nextSaveSequence] lúc yêu cầu lưu.
     * @param place Chỗ nghe cần ghi.
     * @param keepsTimerStart `true` để giữ chỗ bật hẹn giờ đã lưu thay vì xóa.
     */
    private suspend fun writeListeningPlace(sequence: Long, place: ListeningPlace, keepsTimerStart: Boolean = false) {
        saveMutex.withLock {
            if (sequence != latestSaveSequences[place.bookId]) return
            val timerStart = if (keepsTimerStart) listeningPlaces.get(place.bookId)?.sleepTimerStart else null
            listeningPlaces.save(if (timerStart != null) place.copy(sleepTimerStart = timerStart) else place)
        }
    }

    fun clear() {
        preparationGeneration.incrementAndGet()
        session = null
        onlineNovel = null
        onlineSource.close()
    }

    /**
     * Lấy chương kế tiếp của truyện web hoặc truyện online khi TTS đã đọc hết các chương đang có.
     *
     * @return [TtsWebNovelExtension.EXTENDED] nếu phiên đã có thêm chương.
     */
    suspend fun extendWebNovel(): TtsWebNovelExtension = withContext(Dispatchers.IO) {
        onlineNovel?.let { novel ->
            return@withContext if (novel.findNewChapters()) TtsWebNovelExtension.EXTENDED else TtsWebNovelExtension.FINISHED
        }
        val current = session ?: return@withContext TtsWebNovelExtension.FINISHED
        val bookId = current.book.id
        if (webNovelSources.get(bookId) == null) return@withContext TtsWebNovelExtension.FINISHED
        val generation = preparationGeneration.get()
        when (withTimeoutOrNull(WEB_CHAPTER_TIMEOUT_MS) { nextChapterLoader.load(bookId, current.headers.size) }) {
            NextWebChapter.Added -> {
                val book = bookRepository.getBookById(bookId) ?: return@withContext TtsWebNovelExtension.BLOCKED
                val file = storageManager.getBookFile(book.filePath)
                if (!file.isFile) return@withContext TtsWebNovelExtension.BLOCKED
                val extended = Session(book, file, epubEngine.extractChapterHeaders(file), current.preferAiContent)
                if (preparationGeneration.get() == generation) session = extended
                if (extended.headers.size > current.headers.size) TtsWebNovelExtension.EXTENDED else TtsWebNovelExtension.BLOCKED
            }
            NextWebChapter.NoMore -> TtsWebNovelExtension.FINISHED
            else -> TtsWebNovelExtension.BLOCKED
        }
    }

    /**
     * Nạp lại phiên khi file EPUB của sách đã bị thay (ví dụ truyện web vừa tải thêm chương),
     * để TTS chạy nền đọc file mới thay vì file cũ đã bị xóa.
     *
     * @param current Phiên đang dùng.
     * @return Phiên mới nếu file đã đổi, ngược lại chính phiên hiện tại.
     */
    private suspend fun refreshIfBookFileReplaced(current: Session): Session {
        val expectedGeneration = preparationGeneration.get()
        if (current.file.isFile) return current
        val book = bookRepository.getBookById(current.book.id) ?: return current
        val file = storageManager.getBookFile(book.filePath)
        if (!file.isFile) return current
        return Session(book, file, epubEngine.extractChapterHeaders(file), current.preferAiContent)
            .also { if (preparationGeneration.get() == expectedGeneration) session = it }
    }

    /**
     * Convert chương bằng từ điển Hán-Việt khi sách đang bật Convert, để TTS chuyển chương ngầm
     * (màn hình tắt, Reader không hoạt động) vẫn đọc bản tiếng Việt giống Reader.
     *
     * @param bookId ID sách.
     * @param sourceHtml HTML gốc của chương.
     * @return HTML đã convert, hoặc null nếu không bật Convert, chưa có từ điển hoặc convert lỗi.
     */
    private suspend fun loadConvertedHtml(bookId: String, sourceHtml: String): String? {
        if (!convertStore.isConvertEnabled(bookId)) return null
        val converter = convertStore.createConverter(bookId) ?: return null
        return withContext(Dispatchers.Default) {
            try {
                HtmlConverter.convert(sourceHtml, converter)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }
    }

    private suspend fun loadValidAiCache(
        bookId: String,
        chapterIndex: Int,
        sourceHtml: String
    ): String? {
        val cache = aiChapterRepository.getChapterCache(bookId, chapterIndex)
            ?.takeIf { it.status == AiChapterStatus.COMPLETE }
            ?.takeIf { it.sourceHash == sha256(sourceHtml) }
            ?: return null
        return storageManager.readAiChapter(cache.filePath)
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "TtsChapterPlayback"
    }
}

internal fun chapterStartProgress(chapterIndex: Int, totalChapters: Int): Float {
    if (totalChapters <= 0) return 0f
    val normalizedChapterIndex = chapterIndex.coerceIn(0, totalChapters - 1)
    return normalizedChapterIndex.toFloat() / totalChapters.toFloat()
}
