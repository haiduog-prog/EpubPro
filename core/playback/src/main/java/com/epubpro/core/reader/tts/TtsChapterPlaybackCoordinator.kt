package com.epubpro.core.reader.tts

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
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.repository.AiChapterRepository
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.MessageDigest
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
    private val readingProgressSyncCoordinator: ReadingProgressSyncCoordinator
) {
    private data class Session(
        val book: Book,
        val file: File,
        val headers: List<EpubChapterHeader>,
        val preferAiContent: Boolean
    )

    private val preparationGeneration = AtomicLong(0L)

    @Volatile
    private var session: Session? = null

    suspend fun prepare(bookId: String, preferAiContent: Boolean) {
        val requestGeneration = preparationGeneration.incrementAndGet()
        withContext(Dispatchers.IO) {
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
            }
        }
    }

    suspend fun loadChapter(chapterIndex: Int): TtsChapterContent? = withContext(Dispatchers.IO) {
        val activeSession = refreshIfBookFileReplaced(session ?: throw TtsPlaybackException(R.string.tts_error_session_not_prepared))
        val header = activeSession.headers.getOrNull(chapterIndex) ?: return@withContext null
        val sourceHtml = epubEngine.loadChapterHtml(activeSession.file, header.entryName)
        val aiHtml = if (activeSession.preferAiContent) {
            loadValidAiCache(activeSession.book.id, chapterIndex, sourceHtml)
        } else {
            null
        }
        val convertedHtml = if (aiHtml == null) loadConvertedHtml(activeSession.book.id, sourceHtml) else null
        val chunks = TtsTextParser.parseHtmlToChunks(aiHtml ?: convertedHtml ?: sourceHtml)
        TtsChapterContent(
            chapterIndex = chapterIndex,
            chapterTitle = header.title,
            chunks = chunks,
            usesAiContent = aiHtml != null
        )
    }

    suspend fun saveChapterProgress(chapterIndex: Int) {
        val activeSession = session ?: return
        val totalChapters = activeSession.headers.size.coerceAtLeast(1)
        saveReadingProgress(
            activeSession = activeSession,
            chapterIndex = chapterIndex,
            progressPercentage = chapterStartProgress(chapterIndex, totalChapters)
        )
    }

    suspend fun saveBookCompletedProgress() {
        val activeSession = session ?: return
        val totalChapters = activeSession.headers.size.coerceAtLeast(1)
        saveReadingProgress(
            activeSession = activeSession,
            chapterIndex = totalChapters - 1,
            progressPercentage = 1f
        )
    }

    private suspend fun saveReadingProgress(
        activeSession: Session,
        chapterIndex: Int,
        progressPercentage: Float
    ) {
        val totalChapters = activeSession.headers.size.coerceAtLeast(1)
        val now = System.currentTimeMillis()
        val clampedProgress = progressPercentage.coerceIn(0f, 1f)
        val localProgress = ReadingProgress(
            bookId = activeSession.book.id,
            currentCfi = "",
            chapterIndex = chapterIndex,
            pageIndex = 1,
            progressPercentage = clampedProgress,
            totalChapters = totalChapters,
            updatedAt = now
        )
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
            chapterProgress = if (clampedProgress >= 1f) 1f else 0f,
            overallProgress = clampedProgress,
            totalChapters = contentTotalChapters,
            // TTS chỉ lưu khi bắt đầu đọc một chương từ đầu: mốc web là đoạn 0, offset 0.
            // Lúc đọc xong cả sách không biết số đoạn chương cuối nên không gửi mốc.
            paragraphIndex = 0,
            paragraphOffset = if (clampedProgress < 1f) 0f else null,
            anchorText = null,
            updatedAt = now,
            source = ReadingProgressSource.TTS_PLAYBACK
        )
        // Ghi trực tiếp Room (đảm bảo tuần tự trong suspend call) và xếp lịch đồng bộ ngay lên backend.
        bookRepository.saveReadingProgress(localProgress)
        readingProgressSyncCoordinator.scheduleSync(
            syncPayload = syncPayload,
            trigger = ReadingProgressSyncTrigger.IMMEDIATE
        )
    }
    fun clear() {
        preparationGeneration.incrementAndGet()
        session = null
    }

    /**
     * Lấy chương kế tiếp của truyện web khi TTS đã đọc hết các chương đang có.
     *
     * @return [TtsWebNovelExtension.EXTENDED] nếu phiên đã có thêm chương.
     */
    suspend fun extendWebNovel(): TtsWebNovelExtension = withContext(Dispatchers.IO) {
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
}

internal fun chapterStartProgress(chapterIndex: Int, totalChapters: Int): Float {
    if (totalChapters <= 0) return 0f
    val normalizedChapterIndex = chapterIndex.coerceIn(0, totalChapters - 1)
    return normalizedChapterIndex.toFloat() / totalChapters.toFloat()
}
