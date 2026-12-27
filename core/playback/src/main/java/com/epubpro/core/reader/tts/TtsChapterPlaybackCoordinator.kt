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
import com.epubpro.core.storage.network.ReadingProgressSyncManager
import com.epubpro.domain.model.AiChapterStatus
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.ChapterDescriptor
import com.epubpro.domain.model.ChapterNumberNormalizer
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.repository.AiChapterRepository
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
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
    private val readingProgressSyncCoordinator: ReadingProgressSyncCoordinator,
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

    /**
     * Mốc đoạn gửi kèm tiến độ lên server.
     *
     * @property paragraphIndex Chỉ số đoạn web, hoặc đoạn EPUB/TTS khi [offset] là `null`.
     * @property offset Phần đoạn web đã đọc, `null` khi không quy đổi được sang mốc web.
     */
    private data class SyncAnchor(val paragraphIndex: Int, val offset: Float?)

    private val preparationGeneration = AtomicLong(0L)

    /** Không hủy theo TtsService: lần ghi cuối khi bấm dừng phải xong dù service đã đóng. */
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saveMutex = Mutex()

    /** Số thứ tự lần yêu cầu lưu mới nhất theo sách, để lần ghi nền cũ không đè lên vị trí mới hơn. */
    private val latestSaveSequences = ConcurrentHashMap<String, Long>()

    /** Bảng đổi mốc đoạn web của chương lưu gần nhất, khóa là HTML chương. */
    @Volatile
    private var cachedWebAnchorMap: Pair<String, WebParagraphAnchorMap>? = null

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

    suspend fun saveChapterProgress(chapterIndex: Int) {
        onlineNovel?.let { return it.saveChapterStart(chapterIndex) }
        val activeSession = session ?: return
        val totalChapters = activeSession.headers.size.coerceAtLeast(1)
        saveReadingProgress(
            activeSession = activeSession,
            chapterIndex = chapterIndex,
            progressPercentage = chapterStartProgress(chapterIndex, totalChapters)
        )
    }

    /**
     * Lưu là đã nghe hết sách.
     *
     * @param lastChapterIndex Chỉ số chương vừa nghe xong.
     */
    suspend fun saveBookCompletedProgress(lastChapterIndex: Int) {
        onlineNovel?.let { return it.saveCompleted(lastChapterIndex) }
        val activeSession = session ?: return
        val totalChapters = activeSession.headers.size.coerceAtLeast(1)
        saveReadingProgress(
            activeSession = activeSession,
            chapterIndex = totalChapters - 1,
            progressPercentage = 1f
        )
    }

    /**
     * Lưu chỗ đang nghe giữa chương vào Room rồi xếp lịch đẩy lên server. Chạy nền trên [saveScope] nên gọi
     * được ngay trước khi [clear] phiên hoặc dừng service.
     *
     * @param position Chỗ đang nghe.
     * @param trigger Đẩy lên server ngay hay chờ gom (dùng khi lưu định kỳ lúc đang phát).
     * @return `false` nếu phiên của sách này chưa chuẩn bị xong nên chưa lưu được.
     */
    fun saveListeningPosition(
        position: TtsListeningPosition,
        trigger: ReadingProgressSyncTrigger
    ): Boolean {
        onlineNovel?.takeIf { it.book.id == position.bookId }?.let { novel ->
            novel.savePosition(position, trigger)
            return true
        }
        val activeSession = session?.takeIf { it.book.id == position.bookId } ?: return false
        val sequence = nextSaveSequence(position.bookId)
        val savedAt = System.currentTimeMillis()
        saveScope.launch {
            try {
                writeReadingProgress(
                    sequence = sequence,
                    activeSession = activeSession,
                    chapterIndex = position.chapterIndex,
                    currentCfi = position.toLocator(),
                    progressPercentage = position.bookProgress(activeSession.headers.size),
                    chapterProgress = position.chapterFraction,
                    savedAt = savedAt,
                    trigger = trigger,
                    resolveAnchor = { resolveListeningAnchor(activeSession, position) }
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Không lưu được vị trí đang nghe", error)
            }
        }
        return true
    }

    /**
     * Đánh số một yêu cầu lưu mới của sách; mọi yêu cầu có số nhỏ hơn sẽ bị bỏ qua khi tới lượt ghi.
     *
     * @param bookId ID sách cần lưu.
     * @return Số thứ tự của yêu cầu này.
     */
    private fun nextSaveSequence(bookId: String): Long =
        latestSaveSequences.compute(bookId) { _, latest -> (latest ?: 0L) + 1L } ?: 1L

    /**
     * Đổi chỗ đang nghe thành mốc đoạn web. Bản AI có số đoạn khác nội dung server nên không gửi mốc web,
     * giống Reader.
     *
     * @param activeSession Phiên phát lúc yêu cầu lưu.
     * @param position Chỗ đang nghe.
     * @return Mốc đoạn để gửi lên server.
     */
    private suspend fun resolveListeningAnchor(
        activeSession: Session,
        position: TtsListeningPosition
    ): SyncAnchor {
        val fallback = SyncAnchor(position.paragraphIndex, offset = null)
        val header = activeSession.headers.getOrNull(position.chapterIndex) ?: return fallback
        val spoken = loadSpokenHtml(activeSession, position.chapterIndex, header)
        if (spoken.usesAiContent) return fallback
        val map = cachedWebAnchorMap?.takeIf { it.first == spoken.html }?.second
            ?: WebParagraphAnchorMapper.build(spoken.html).also { cachedWebAnchorMap = spoken.html to it }
        val anchor = map.toWebAnchor(position.paragraphIndex, position.paragraphFraction) ?: return fallback
        return SyncAnchor(anchor.index, anchor.offset)
    }

    /**
     * Lưu tiến độ ở đầu một chương, hoặc 100% khi đã đọc hết sách.
     *
     * @param activeSession Phiên phát đang dùng.
     * @param chapterIndex Chỉ số chương EPUB.
     * @param progressPercentage Tiến độ cả sách; `1f` nghĩa là đã đọc xong.
     */
    private suspend fun saveReadingProgress(
        activeSession: Session,
        chapterIndex: Int,
        progressPercentage: Float
    ) {
        val isCompleted = progressPercentage >= 1f
        writeReadingProgress(
            sequence = nextSaveSequence(activeSession.book.id),
            activeSession = activeSession,
            chapterIndex = chapterIndex,
            currentCfi = "",
            progressPercentage = progressPercentage,
            chapterProgress = if (isCompleted) 1f else 0f,
            savedAt = System.currentTimeMillis(),
            trigger = ReadingProgressSyncTrigger.IMMEDIATE,
            // Đầu chương: mốc web là đoạn 0, offset 0.
            // Lúc đọc xong cả sách không biết số đoạn chương cuối nên không gửi mốc.
            resolveAnchor = { SyncAnchor(paragraphIndex = 0, offset = if (isCompleted) null else 0f) }
        )
    }

    /**
     * Ghi tiến độ vào Room rồi xếp lịch đẩy lên server, bỏ qua nếu đã có yêu cầu lưu mới hơn.
     *
     * @param sequence Số thứ tự lấy từ [nextSaveSequence] lúc yêu cầu lưu.
     * @param activeSession Phiên phát lúc yêu cầu lưu.
     * @param chapterIndex Chỉ số chương EPUB.
     * @param currentCfi Locator trong chương; rỗng nghĩa là đầu chương.
     * @param progressPercentage Tiến độ cả sách (`0f..1f`).
     * @param chapterProgress Tiến độ trong chương (`0f..1f`).
     * @param savedAt Thời điểm yêu cầu lưu (epoch millis).
     * @param trigger Đẩy lên server ngay hay chờ gom.
     * @param resolveAnchor Tính mốc đoạn gửi server; chỉ gọi cho sách gắn truyện online.
     */
    private suspend fun writeReadingProgress(
        sequence: Long,
        activeSession: Session,
        chapterIndex: Int,
        currentCfi: String,
        progressPercentage: Float,
        chapterProgress: Float,
        savedAt: Long,
        trigger: ReadingProgressSyncTrigger,
        resolveAnchor: suspend () -> SyncAnchor
    ) {
        val totalChapters = activeSession.headers.size.coerceAtLeast(1)
        val clampedProgress = progressPercentage.coerceIn(0f, 1f)
        val localProgress = ReadingProgress(
            bookId = activeSession.book.id,
            currentCfi = currentCfi,
            chapterIndex = chapterIndex,
            pageIndex = 1,
            progressPercentage = clampedProgress,
            totalChapters = totalChapters,
            updatedAt = savedAt
        )
        // Ghi Room trước khi tính mốc web để vị trí trên máy không phải chờ phân tích HTML.
        saveMutex.withLock {
            if (sequence != latestSaveSequences[activeSession.book.id]) return
            bookRepository.saveReadingProgress(localProgress)
        }
        // Sách chỉ có trên máy không đồng bộ lên server.
        if (activeSession.book.onlineNovelId.isNullOrBlank()) return
        val anchor = resolveAnchor()
        val descriptors = activeSession.headers.map { header ->
            ChapterDescriptor(
                index = header.index,
                title = header.title,
                entryName = header.entryName,
                countsAsServerChapter = header.countsAsServerChapter
            )
        }
        val canonicalChapterNumber = ChapterNumberNormalizer.toCanonicalChapterNumber(
            chapters = descriptors,
            epubChapterIndex = chapterIndex,
            onlineNovelId = activeSession.book.onlineNovelId
        )
        val contentTotalChapters = ChapterNumberNormalizer.countContentChapters(
            descriptors,
            activeSession.book.onlineNovelId
        )
        val syncPayload = ReadingProgressSyncPayload(
            syncKey = ReadingProgressSyncManager.buildSyncKey(
                localBookId = activeSession.book.id,
                onlineNovelId = activeSession.book.onlineNovelId
            ),
            localBookId = activeSession.book.id,
            onlineNovelId = activeSession.book.onlineNovelId,
            bookTitle = activeSession.book.title,
            bookAuthor = activeSession.book.author,
            chapterNumber = canonicalChapterNumber,
            chapterProgress = chapterProgress,
            overallProgress = clampedProgress,
            totalChapters = contentTotalChapters,
            paragraphIndex = anchor.paragraphIndex,
            paragraphOffset = anchor.offset,
            anchorText = null,
            updatedAt = savedAt,
            source = ReadingProgressSource.TTS_PLAYBACK
        )
        saveMutex.withLock {
            if (sequence != latestSaveSequences[activeSession.book.id]) return
            readingProgressSyncCoordinator.scheduleSync(syncPayload = syncPayload, trigger = trigger)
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
