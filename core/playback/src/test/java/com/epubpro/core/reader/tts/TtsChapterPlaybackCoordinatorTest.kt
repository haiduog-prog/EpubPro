package com.epubpro.core.reader.tts

import com.epubpro.core.reader.engine.EpubChapterHeader
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.ConvertDictionaryStore
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.ListeningPlaceRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

class TtsChapterPlaybackCoordinatorTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val bookRepository = mock<BookRepository>()
    private val listeningPlaces = mock<ListeningPlaceRepository>()

    private val chunks = listOf(
        TtsChunk(id = 0, paragraphIndex = 0, text = "Đoạn mở đầu của chương."),
        TtsChunk(id = 1, paragraphIndex = 1, text = "Câu một của đoạn hai."),
        TtsChunk(id = 2, paragraphIndex = 1, text = "Câu hai của đoạn hai.")
    )

    /**
     * Tạo coordinator đã chuẩn bị sẵn một sách bốn chương.
     *
     * @param onlineNovelId ID truyện online gắn với sách, `null` nếu là sách chỉ có trên máy.
     * @return Coordinator có phiên phát sẵn sàng.
     */
    private fun preparedCoordinator(onlineNovelId: String?): TtsChapterPlaybackCoordinator = runBlocking {
        val file = temporaryFolder.newFile("book.epub")
        val book = Book(
            id = BOOK_ID,
            title = "Sách",
            author = "Tác giả",
            coverPath = null,
            filePath = file.path,
            addedAt = 0L,
            lastReadAt = 0L,
            onlineNovelId = onlineNovelId
        )
        val storageManager = mock<EpubStorageManager> { on { getBookFile(any()) } doReturn file }
        val epubEngine = mock<EpubEngine> {
            onBlocking { extractChapterHeaders(any()) } doReturn List(4) { index ->
                EpubChapterHeader(index, "Chương ${index + 1}", "chapter$index.xhtml")
            }
            onBlocking { loadChapterHtml(any(), any()) } doReturn
                "<html><body><p>Đoạn mở đầu của chương.</p>" +
                "<p>Câu một của đoạn hai. Câu hai của đoạn hai.</p></body></html>"
        }
        val convertStore = mock<ConvertDictionaryStore> { on { isConvertEnabled(any()) } doReturn false }
        whenever(bookRepository.getBookById(BOOK_ID)).thenReturn(book)
        TtsChapterPlaybackCoordinator(
            bookRepository = bookRepository,
            aiChapterRepository = mock(),
            storageManager = storageManager,
            epubEngine = epubEngine,
            convertStore = convertStore,
            webNovelSources = mock(),
            nextChapterLoader = mock(),
            listeningPlaces = listeningPlaces,
            onlineSource = OnlineListeningSource(mock(), mock())
        ).also { it.prepare(BOOK_ID, preferAiContent = false) }
    }

    /**
     * Lấy chỗ nghe mới nhất đã ghi vào kho.
     *
     * @return Chỗ nghe vừa ghi.
     */
    private fun savedPlace(): ListeningPlace {
        val saved = argumentCaptor<ListeningPlace>()
        verifyBlocking(listeningPlaces, timeout(WAIT_MS)) { save(saved.capture()) }
        return saved.lastValue
    }

    /** Bấm dừng gọi clear() ngay sau khi lưu: vị trí giữa chương vẫn phải được ghi, và không đụng chỗ đọc. */
    @Test
    fun `listening position survives clearing the session and never touches reading progress`() {
        val coordinator = preparedCoordinator(onlineNovelId = null)
        val position = requireNotNull(TtsListeningPosition.of(BOOK_ID, 2, chunks, currentIndex = 1))

        assertTrue(coordinator.saveListeningPosition(position))
        coordinator.clear()

        val saved = savedPlace()
        assertEquals(position.point, saved.point)
        assertEquals(BookPoint(2, 1), saved.point.copy(sentenceKey = null))
        assertEquals(4, saved.totalChapters)
        assertTrue(saved.bookProgress > 0.5f)
        assertTrue(saved.bookProgress < 0.75f)
        verifyBlocking(bookRepository, never()) { saveReadingProgress(any()) }
    }

    /** Lần lưu định kỳ sau khi mở lại không được làm mất chỗ bật hẹn giờ mà người nghe chưa kịp dùng. */
    @Test
    fun `saving while listening keeps the stored sleep timer start`() {
        val timerStart = BookPoint(1, 5)
        val coordinator = preparedCoordinator(onlineNovelId = null)
        listeningPlaces.stub {
            onBlocking { get(BOOK_ID) } doReturn ListeningPlace(BOOK_ID, BookPoint(2, 0), 0.5f, 4, 1L, timerStart)
        }
        val position = requireNotNull(TtsListeningPosition.of(BOOK_ID, 2, chunks, currentIndex = 1))

        coordinator.saveListeningPosition(position)

        assertEquals(timerStart, savedPlace().sleepTimerStart)
    }

    @Test
    fun `stopping by the sleep timer stores where it was set`() {
        val coordinator = preparedCoordinator(onlineNovelId = null)
        val position = requireNotNull(TtsListeningPosition.of(BOOK_ID, 2, chunks, currentIndex = 1))

        coordinator.saveListeningPosition(position, sleepTimerStart = BookPoint(1, 7))

        assertEquals(BookPoint(1, 7), savedPlace().sleepTimerStart)
    }

    /** Phiên đang giữ sách khác thì không được ghi vị trí của sách này vào nhầm sách. */
    @Test
    fun `position of another book is rejected`() {
        val coordinator = preparedCoordinator(onlineNovelId = null)
        val position = requireNotNull(TtsListeningPosition.of("other-book", 0, chunks, currentIndex = 1))

        assertFalse(coordinator.saveListeningPosition(position))
    }

    private companion object {
        const val BOOK_ID = "book-1"
        const val WAIT_MS = 5_000L
    }
}
