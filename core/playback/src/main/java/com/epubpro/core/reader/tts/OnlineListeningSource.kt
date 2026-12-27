package com.epubpro.core.reader.tts

import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.network.ReadingProgressSyncManager
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.OnlineNovelDetail
import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.model.ReadingParagraphAnchor
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.repository.OnlineNovelRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

/**
 * Mở truyện online chưa tải về máy để nghe. Mỗi lúc chỉ giữ một truyện.
 *
 * @param novelRepository Kho truyện trên server.
 * @param progressSync Nơi lưu và đồng bộ tiến độ đọc trực tuyến.
 */
class OnlineListeningSource @Inject constructor(
    private val novelRepository: OnlineNovelRepository,
    private val progressSync: ReadingProgressSyncCoordinator
) {
    private val openMutex = Mutex()
    private val closeGeneration = AtomicLong(0L)

    @Volatile
    private var opened: OnlineListeningNovel? = null

    /**
     * Mở truyện theo ID của phiên nghe; truyện đang mở thì trả lại ngay, không gọi server lần nữa.
     *
     * @param bookId ID tạo bằng [OnlineBookId.of].
     * @return Truyện sẵn sàng để nạp chương.
     * @throws TtsPlaybackException Khi ID không phải truyện online hoặc chưa lấy được thông tin truyện.
     */
    suspend fun open(bookId: String): OnlineListeningNovel = openMutex.withLock {
        opened?.takeIf { it.book.id == bookId }?.let { return it }
        val gen = closeGeneration.get()
        val novelId = OnlineBookId.novelIdOrNull(bookId)
            ?: throw TtsPlaybackException(R.string.tts_error_book_not_found)
        val detail = novelRepository.getNovelDetail(novelId).getOrElse { throw onlineUnreachable() }
        if (closeGeneration.get() != gen) {
            throw CancellationException("OnlineListeningSource đã bị đóng trong lúc mở truyện")
        }
        opened?.close()
        OnlineListeningNovel(novelId, detail, novelRepository, progressSync).also { opened = it }
    }

    /** Bỏ truyện đang mở và dừng các chương đang tải sẵn. */
    fun close() {
        closeGeneration.incrementAndGet()
        opened?.close()
        opened = null
    }
}

/**
 * Truyện online đang nghe. Chương đếm từ 0 như sách EPUB, trên server là `chapterIndex + 1`.
 *
 * Chương kế tiếp được tải trong lúc đang nghe chương này, để sang chương không bị ngắt tiếng và mất mạng chốc lát
 * không làm dừng giọng đọc.
 */
class OnlineListeningNovel internal constructor(
    private val novelId: String,
    detail: OnlineNovelDetail,
    private val novelRepository: OnlineNovelRepository,
    private val progressSync: ReadingProgressSyncCoordinator
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Nội dung các chương quanh chỗ đang nghe, khóa là chỉ số chương. Chỉ đụng tới khi giữ khóa của chính nó. */
    private val contents = mutableMapOf<Int, Deferred<String>>()

    /** Thông tin truyện dưới dạng sách, để thông báo, widget và màn nghe dùng chung với sách trên máy. */
    @Volatile
    var book: Book = detail.toBook()
        private set

    @Volatile
    private var chapterTitles: Map<Int, String> = detail.titlesByNumber()

    /** Số chương server đang có, `0` khi server không cho biết. */
    private val chapterCount: Int get() = book.totalChapters

    /**
     * Lấy một chương để đọc, đồng thời tải sẵn chương sau nó.
     *
     * @param chapterIndex Chỉ số chương.
     * @return Nội dung đã tách, hoặc `null` khi truyện không có chương này.
     * @throws TtsPlaybackException Khi không tải được hoặc chương chưa có bản dịch.
     */
    suspend fun loadChapter(chapterIndex: Int): TtsChapterContent? {
        if (!hasChapter(chapterIndex)) return null
        val content = contentOf(chapterIndex).await()
        val keepWindow = (chapterIndex - 1..chapterIndex + 1).toSet()
        val evicted = synchronized(contents) {
            val staleKeys = contents.keys.filter { it !in keepWindow }
            staleKeys.mapNotNull { contents.remove(it) }
        }
        evicted.forEach { it.cancel() }
        preloadChapter(chapterIndex + 1)
        // Bỏ qua chương trống như sách EPUB sẽ khiến máy lặng lẽ gọi server cho từng chương chưa dịch tới hết truyện.
        if (content.isBlank()) throw TtsPlaybackException(R.string.tts_error_online_chapter_not_translated)
        return TtsChapterContent(
            chapterIndex = chapterIndex,
            chapterTitle = chapterTitles[chapterIndex + 1].orEmpty(),
            chunks = TtsTextParser.parsePlainTextToChunks(content),
            usesAiContent = false
        )
    }

    /**
     * Tải sẵn một chương ở nền. Tải hỏng thì thôi, lúc cần tới sẽ tải lại.
     *
     * @param chapterIndex Chỉ số chương.
     */
    fun preloadChapter(chapterIndex: Int) {
        if (hasChapter(chapterIndex)) contentOf(chapterIndex)
    }

    /**
     * Hỏi lại server xem truyện có thêm chương từ lúc mở không.
     *
     * @return `true` nếu có thêm chương để nghe tiếp.
     */
    suspend fun findNewChapters(): Boolean {
        val detail = novelRepository.getNovelDetail(novelId).getOrNull() ?: return false
        val updated = detail.toBook()
        if (updated.totalChapters <= chapterCount) return false
        chapterTitles = detail.titlesByNumber()
        book = updated
        return true
    }

    /**
     * Lưu chỗ đang nghe giữa chương.
     *
     * @param position Chỗ đang nghe.
     * @param trigger Đẩy lên server ngay hay chờ gom.
     */
    fun savePosition(position: TtsListeningPosition, trigger: ReadingProgressSyncTrigger) = save(
        chapterIndex = position.chapterIndex,
        chapterProgress = position.chapterFraction,
        overallProgress = position.bookProgress(chapterCount),
        anchor = ReadingParagraphAnchor(position.paragraphIndex, position.paragraphFraction),
        trigger = trigger
    )

    /**
     * Lưu chỗ đọc ở đầu một chương vừa sang.
     *
     * @param chapterIndex Chỉ số chương.
     */
    fun saveChapterStart(chapterIndex: Int) = save(
        chapterIndex = chapterIndex,
        chapterProgress = 0f,
        overallProgress = chapterStartProgress(chapterIndex, chapterCount),
        anchor = ReadingParagraphAnchor.START,
        trigger = ReadingProgressSyncTrigger.IMMEDIATE
    )

    /**
     * Lưu là đã nghe hết các chương hiện có.
     *
     * @param lastChapterIndex Chỉ số chương vừa nghe xong.
     */
    fun saveCompleted(lastChapterIndex: Int) = save(
        chapterIndex = lastChapterIndex,
        chapterProgress = 1f,
        overallProgress = 1f,
        // Lúc này không biết chương cuối có mấy đoạn nên không gửi mốc đoạn.
        anchor = null,
        trigger = ReadingProgressSyncTrigger.IMMEDIATE
    )

    /** Dừng các chương đang tải sẵn. */
    fun close() = scope.cancel()

    /**
     * Kiểm tra truyện có chương này không; chưa biết tổng số chương thì cứ thử.
     *
     * @param chapterIndex Chỉ số chương.
     * @return `true` nếu có thể tải chương.
     */
    private fun hasChapter(chapterIndex: Int): Boolean =
        chapterIndex >= 0 && (chapterCount <= 0 || chapterIndex < chapterCount)

    /**
     * Lấy lượt tải của một chương, bắt đầu tải nếu chưa có.
     *
     * @param chapterIndex Chỉ số chương.
     * @return Lượt tải đang chạy hoặc đã xong. Lượt hỏng bị gỡ ra để lần sau tải lại.
     */
    private fun contentOf(chapterIndex: Int): Deferred<String> = synchronized(contents) {
        contents.getOrPut(chapterIndex) {
            scope.async {
                try {
                    fetchContent(chapterIndex + 1)
                } catch (error: Exception) {
                    synchronized(contents) { contents.remove(chapterIndex) }
                    throw error
                }
            }
        }
    }

    /**
     * Tải bản dịch của một chương, thử lại vài lần khi mạng chập chờn.
     *
     * @param chapterNumber Số chương trên server.
     * @return Chữ của chương.
     * @throws TtsPlaybackException Khi vẫn không tải được.
     */
    private suspend fun fetchContent(chapterNumber: Int): String {
        var result = novelRepository.getChapterContent(novelId, chapterNumber)
        for (waitMs in RETRY_DELAYS_MS) {
            if (result.exceptionOrNull() !is IOException) break
            delay(waitMs)
            result = novelRepository.getChapterContent(novelId, chapterNumber)
        }
        return result.getOrElse { throw onlineUnreachable() }.content
    }

    /**
     * Ghi tiến độ vào kho đọc trực tuyến và xếp lịch đẩy lên server.
     *
     * @param chapterIndex Chỉ số chương.
     * @param chapterProgress Tiến độ trong chương (`0f..1f`).
     * @param overallProgress Tiến độ cả truyện (`0f..1f`).
     * @param anchor Mốc đoạn, `null` khi không biết.
     * @param trigger Đẩy lên server ngay hay chờ gom.
     */
    private fun save(
        chapterIndex: Int,
        chapterProgress: Float,
        overallProgress: Float,
        anchor: ReadingParagraphAnchor?,
        trigger: ReadingProgressSyncTrigger
    ) {
        val now = System.currentTimeMillis()
        progressSync.persistOnlineAndScheduleSync(
            onlineProgress = OnlineReadingProgress(
                novelId = novelId,
                chapterNumber = chapterIndex + 1,
                chapterProgress = chapterProgress,
                totalChapters = chapterCount,
                paragraphIndex = anchor?.index,
                paragraphOffset = anchor?.offset,
                updatedAt = now
            ),
            syncPayload = ReadingProgressSyncPayload(
                syncKey = ReadingProgressSyncManager.buildSyncKey(localBookId = null, onlineNovelId = novelId),
                onlineNovelId = novelId,
                bookTitle = book.title,
                bookAuthor = book.author,
                chapterNumber = chapterIndex + 1,
                chapterProgress = chapterProgress,
                overallProgress = overallProgress,
                totalChapters = chapterCount,
                paragraphIndex = anchor?.index,
                paragraphOffset = anchor?.offset,
                updatedAt = now,
                source = ReadingProgressSource.TTS_PLAYBACK
            ),
            trigger = trigger
        )
    }

    /**
     * Dựng thông tin sách từ chi tiết truyện trên server.
     *
     * @receiver Chi tiết truyện.
     * @return Sách không có file; ảnh bìa là URL.
     */
    private fun OnlineNovelDetail.toBook(): Book = Book(
        id = OnlineBookId.of(this@OnlineListeningNovel.novelId),
        title = title,
        author = author,
        coverPath = coverUrl,
        filePath = "",
        addedAt = 0L,
        lastReadAt = 0L,
        totalChapters = totalChapters.takeIf { it > 0 } ?: chapters.size,
        onlineNovelId = this@OnlineListeningNovel.novelId
    )

    /**
     * Lập bảng tra tên chương.
     *
     * @receiver Chi tiết truyện.
     * @return Tên chương theo số chương trên server.
     */
    private fun OnlineNovelDetail.titlesByNumber(): Map<Int, String> =
        chapters.associate { it.chapterIndex to it.chapterTitle }

    private companion object {
        val RETRY_DELAYS_MS = longArrayOf(2_000L, 5_000L)
    }
}

/**
 * Lỗi chưa lấy được dữ liệu truyện từ server; thử lại có thể được nên chỗ đang nghe phải giữ nguyên.
 *
 * @return Lỗi kèm câu nhắc cho người nghe.
 */
private fun onlineUnreachable() = TtsPlaybackException(R.string.tts_error_online_unreachable, isRetryable = true)
