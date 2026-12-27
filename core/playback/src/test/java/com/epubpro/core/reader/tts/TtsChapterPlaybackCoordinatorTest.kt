package com.epubpro.core.reader.tts

import com.epubpro.core.reader.engine.EpubChapterHeader
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.ConvertDictionaryStore
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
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
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

class TtsChapterPlaybackCoordinatorTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val bookRepository = mock<BookRepository>()
    private val syncCoordinator = mock<ReadingProgressSyncCoordinator>()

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
            readingProgressSyncCoordinator = syncCoordinator,
            onlineSource = OnlineListeningSource(mock(), syncCoordinator)
        ).also { it.prepare(BOOK_ID, preferAiContent = false) }
    }

    /** Bấm dừng gọi clear() ngay sau khi lưu: vị trí giữa chương vẫn phải được ghi. */
    @Test
    fun `listening position survives clearing the session right after saving`() {
        val coordinator = preparedCoordinator(onlineNovelId = null)
        val position = requireNotNull(TtsListeningPosition.of(BOOK_ID, 2, chunks, currentIndex = 1))

        assertTrue(coordinator.saveListeningPosition(position, ReadingProgressSyncTrigger.IMMEDIATE))
        coordinator.clear()

        val saved = argumentCaptor<ReadingProgress>()
        verifyBlocking(bookRepository, timeout(WAIT_MS)) { saveReadingProgress(saved.capture()) }
        assertEquals(2, saved.firstValue.chapterIndex)
        assertEquals("epubpro:paragraph:1", saved.firstValue.currentCfi)
        assertTrue(saved.firstValue.progressPercentage > 0.5f)
        assertTrue(saved.firstValue.progressPercentage < 0.75f)
        verify(syncCoordinator, never()).scheduleSync(any(), any())
    }

    /** Sách gắn truyện online phải gửi kèm mốc đoạn web và tiến độ trong chương. */
    @Test
    fun `online book syncs web paragraph anchor of the spoken sentence`() {
        val coordinator = preparedCoordinator(onlineNovelId = "novel-1")
        val position = requireNotNull(TtsListeningPosition.of(BOOK_ID, 2, chunks, currentIndex = 2))

        assertTrue(coordinator.saveListeningPosition(position, ReadingProgressSyncTrigger.DEBOUNCED))

        val payload = argumentCaptor<ReadingProgressSyncPayload>()
        verify(syncCoordinator, timeout(WAIT_MS))
            .scheduleSync(payload.capture(), eq(ReadingProgressSyncTrigger.DEBOUNCED))
        assertEquals(1, payload.firstValue.paragraphIndex)
        assertEquals(0.5f, requireNotNull(payload.firstValue.paragraphOffset), 0.05f)
        assertEquals(position.chapterFraction, payload.firstValue.chapterProgress, 0.0001f)
    }

    /** Phiên đang giữ sách khác thì không được ghi vị trí của sách này vào nhầm sách. */
    @Test
    fun `position of another book is rejected`() {
        val coordinator = preparedCoordinator(onlineNovelId = null)
        val position = requireNotNull(TtsListeningPosition.of("other-book", 0, chunks, currentIndex = 1))

        assertFalse(coordinator.saveListeningPosition(position, ReadingProgressSyncTrigger.IMMEDIATE))
    }

    private companion object {
        const val BOOK_ID = "book-1"
        const val WAIT_MS = 5_000L
    }
}
