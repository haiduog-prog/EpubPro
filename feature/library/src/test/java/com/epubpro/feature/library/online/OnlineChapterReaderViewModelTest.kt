package com.epubpro.feature.library.online

import androidx.lifecycle.SavedStateHandle
import com.epubpro.domain.model.OnlineChapterContent
import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.repository.BookBibleRepository
import com.epubpro.domain.repository.OnlineNovelRepository
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Kiểm thử đơn vị cho [OnlineChapterReaderViewModel]: xác minh khôi phục vị trí cuộn,
 * lưu tiến độ cục bộ và xếp lịch đồng bộ 1-based khi mở chương, cuộn và flush lúc thoát màn hình.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnlineChapterReaderViewModelTest {

    /** EPUB từ Drive chỉ có một bản đọc, nguồn thư viện cũ vẫn cho đổi phiên bản. */
    @Test
    fun originalVersionIsUnavailableOnlyForDriveBooks() {
        assertEquals(false, ChapterReaderUiState(novelId = "gdrive-sample-12345678").supportsOriginalVersion)
        assertEquals(true, ChapterReaderUiState(novelId = "novel-42").supportsOriginalVersion)
    }

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var mockOnlineNovelRepository: OnlineNovelRepository
    private lateinit var mockBookBibleRepository: BookBibleRepository
    private lateinit var mockOnlineProgressRepository: OnlineReadingProgressRepository
    private lateinit var mockSyncCoordinator: ReadingProgressSyncCoordinator

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockOnlineNovelRepository = mock()
        mockBookBibleRepository = mock()
        mockOnlineProgressRepository = mock()
        mockSyncCoordinator = mock()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun restoresSavedScrollAndPersistsProgressOnLoadScrollAndFlush() = runTest {
        whenever(mockOnlineProgressRepository.getProgress("novel-42")).thenReturn(
            OnlineReadingProgress(
                novelId = "novel-42",
                chapterNumber = 12,
                scrollTop = 450,
                chapterProgress = 0.35f,
                totalChapters = 100
            )
        )
        whenever(mockOnlineNovelRepository.getChapterContent("novel-42", 12, "translated")).thenReturn(
            Result.success(
                OnlineChapterContent(
                    novelId = "novel-42",
                    chapterIndex = 12,
                    version = "translated",
                    content = "Đoạn mở đầu chương 12.\n\nĐoạn giữa câu chuyện.\n\nĐoạn kết thúc chương."
                )
            )
        )
        whenever(mockOnlineNovelRepository.getNovelDetail("novel-42")).thenReturn(Result.failure(Exception("skip")))
        whenever(mockOnlineNovelRepository.getChapterContent("novel-42", 12, "original")).thenReturn(Result.failure(Exception("skip")))

        val savedState = SavedStateHandle(mapOf("novelId" to "novel-42", "chapterIndex" to "12"))
        val viewModel = OnlineChapterReaderViewModel(
            savedStateHandle = savedState,
            onlineNovelRepository = mockOnlineNovelRepository,
            bookBibleRepository = mockBookBibleRepository,
            onlineReadingProgressRepository = mockOnlineProgressRepository,
            readingProgressSyncCoordinator = mockSyncCoordinator
        )

        advanceUntilIdle()

        assertEquals(450, viewModel.uiState.value.initialScrollTop)
        assertEquals(0.35f, viewModel.uiState.value.initialScrollProgress, 0.001f)

        val payloadCaptor = argumentCaptor<ReadingProgressSyncPayload>()
        verify(mockSyncCoordinator, atLeastOnce()).persistOnlineAndScheduleSync(
            onlineProgress = any(),
            syncPayload = payloadCaptor.capture(),
            trigger = eq(ReadingProgressSyncTrigger.IMMEDIATE)
        )
        assertEquals(12, payloadCaptor.lastValue.chapterNumber)
        assertEquals(450, payloadCaptor.lastValue.scrollTop)
        assertEquals("online:novel-42", payloadCaptor.lastValue.syncKey)
        assertEquals(ReadingProgressSource.ONLINE_CHAPTER_READER, payloadCaptor.lastValue.source)

        // Cuộn sâu hơn trong chương -> trigger DEBOUNCED với scrollTop thực
        viewModel.onScrollChanged(scrollTopPx = 820, progress = 0.8f)
        advanceTimeBy(400L)
        advanceUntilIdle()
        verify(mockSyncCoordinator).persistOnlineAndScheduleSync(
            onlineProgress = any(),
            syncPayload = payloadCaptor.capture(),
            trigger = eq(ReadingProgressSyncTrigger.DEBOUNCED)
        )
        assertEquals(820, payloadCaptor.lastValue.scrollTop)
        assertEquals(0.8f, payloadCaptor.lastValue.chapterProgress, 0.001f)

        // Flush khi thoát màn hình -> trigger IMMEDIATE
        viewModel.flushProgress()
        verify(mockSyncCoordinator, atLeastOnce()).persistOnlineAndScheduleSync(
            onlineProgress = any(),
            syncPayload = any(),
            trigger = eq(ReadingProgressSyncTrigger.IMMEDIATE)
        )
    }
}
