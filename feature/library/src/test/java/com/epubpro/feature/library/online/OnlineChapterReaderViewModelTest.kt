package com.epubpro.feature.library.online

import androidx.compose.ui.graphics.Color
import androidx.lifecycle.SavedStateHandle
import com.epubpro.core.reader.tts.NowListeningMonitor
import com.epubpro.domain.model.OnlineChapterContent
import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.model.RemoteReadingProgress
import com.epubpro.domain.repository.BookBibleRepository
import com.epubpro.domain.repository.OnlineNovelRepository
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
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
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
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
    fun restoresSavedScrollAndPersistsOnlyAfterScrolling() = runTest {
        whenever(mockOnlineProgressRepository.getProgress("novel-42")).thenReturn(
            OnlineReadingProgress(
                novelId = "novel-42",
                chapterNumber = 12,
                scrollTop = 450,
                chapterProgress = 0.35f,
                totalChapters = 100
            )
        )
        val viewModel = openChapter12()

        advanceUntilIdle()

        assertEquals(450, viewModel.uiState.value.initialScrollTop)
        assertEquals(0.35f, viewModel.uiState.value.initialScrollProgress, 0.001f)

        // Mở lại đúng chương đã lưu rồi thoát mà chưa cuộn: không ghi đè bằng vị trí cũ
        viewModel.toggleVersion()
        advanceUntilIdle()
        viewModel.flushProgress()
        verify(mockSyncCoordinator, never()).persistOnlineAndScheduleSync(any(), any(), any())

        val payloadCaptor = argumentCaptor<ReadingProgressSyncPayload>()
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

        // Cuộn thêm rồi thoát ngay, chưa hết debounce -> trigger IMMEDIATE với vị trí cuối
        viewModel.onScrollChanged(scrollTopPx = 900, progress = 0.9f)
        viewModel.flushProgress()
        verify(mockSyncCoordinator).persistOnlineAndScheduleSync(
            onlineProgress = any(),
            syncPayload = payloadCaptor.capture(),
            trigger = eq(ReadingProgressSyncTrigger.IMMEDIATE)
        )
        assertEquals(900, payloadCaptor.lastValue.scrollTop)
    }

    /** Máy này chưa biết chương 12, server có vị trí mới hơn ở chương 12: mở ra không được đẩy vị trí 0 lên. */
    @Test
    fun openingChapterDoesNotOverwriteNewerServerPosition() = runTest {
        whenever(mockOnlineProgressRepository.getProgress("novel-42")).thenReturn(
            OnlineReadingProgress(novelId = "novel-42", chapterNumber = 11, updatedAt = 1_000L)
        )
        whenever(mockSyncCoordinator.pullProgressForNovel("novel-42")).doSuspendableAnswer {
            delay(2_000L)
            RemoteReadingProgress(
                onlineNovelId = "novel-42", chapterNumber = 12, scrollTop = 3_000, updatedAt = 5_000L
            )
        }

        val viewModel = openChapter12()
        advanceUntilIdle()
        viewModel.flushProgress()

        assertEquals(3_000, viewModel.uiState.value.initialScrollTop)
        verify(mockSyncCoordinator, never()).persistOnlineAndScheduleSync(any(), any(), any())
    }

    /** Mở chương mới thì vẫn ghi nhận là chương đang đọc, đúng một lần, kể cả khi server không trả lời. */
    @Test
    fun openingNewChapterIsRecordedOnceEvenWhenServerHangs() = runTest {
        whenever(mockOnlineProgressRepository.getProgress("novel-42")).thenReturn(
            OnlineReadingProgress(novelId = "novel-42", chapterNumber = 11, updatedAt = 1_000L)
        )
        whenever(mockSyncCoordinator.pullProgressForNovel("novel-42")).doSuspendableAnswer { awaitCancellation() }

        val viewModel = openChapter12()
        advanceTimeBy(6_000L)
        viewModel.toggleVersion()
        advanceTimeBy(6_000L)
        viewModel.flushProgress()

        val payloadCaptor = argumentCaptor<ReadingProgressSyncPayload>()
        verify(mockSyncCoordinator).persistOnlineAndScheduleSync(
            onlineProgress = any(),
            syncPayload = payloadCaptor.capture(),
            trigger = eq(ReadingProgressSyncTrigger.IMMEDIATE)
        )
        assertEquals(12, payloadCaptor.lastValue.chapterNumber)
        assertEquals("online:novel-42", payloadCaptor.lastValue.syncKey)
        assertEquals(ReadingProgressSource.ONLINE_CHAPTER_READER, payloadCaptor.lastValue.source)
    }

    /** Sang chương sau: lưu chỗ cuối một lần, sau đó màn cũ đang mờ dần không được ghi đè chương mới. */
    @Test
    fun leavingForNextChapterSavesOnceThenStopsRecording() = runTest {
        val viewModel = openChapter12()
        advanceUntilIdle()
        viewModel.onScrollChanged(scrollTopPx = 900, progress = 1f)

        assertEquals(13, viewModel.leaveForAdjacentChapter(1))
        clearInvocations(mockSyncCoordinator)
        viewModel.onScrollChanged(scrollTopPx = 100, progress = 0.1f)
        viewModel.flushProgress()
        advanceUntilIdle()

        verify(mockSyncCoordinator, never()).persistOnlineAndScheduleSync(any(), any(), any())
        assertEquals("bấm hai lần chỉ chuyển một chương", null, viewModel.leaveForAdjacentChapter(1))
    }

    /** Chương đầu không lùi được, chương cuối không tới được; chưa biết tổng số chương thì vẫn cho thử. */
    @Test
    fun adjacentChaptersStopAtBothEnds() {
        assertEquals(false, ChapterReaderUiState(chapterIndex = 1, totalChapters = 5).hasPreviousChapter)
        assertEquals(false, ChapterReaderUiState(chapterIndex = 5, totalChapters = 5).hasNextChapter)
        assertEquals(true, ChapterReaderUiState(chapterIndex = 5, totalChapters = 0).hasNextChapter)
    }

    /** Khi chuyển chương theo giọng đọc, không ghi lại tiến độ chương cũ đè lên chương mới của dịch vụ đọc. */
    @Test
    fun leavingForListeningChapterDoesNotFlushOldChapter() = runTest {
        val viewModel = openChapter12()
        advanceUntilIdle()
        viewModel.onScrollChanged(scrollTopPx = 900, progress = 1f)
        clearInvocations(mockSyncCoordinator)

        viewModel.leaveForListeningChapter()
        viewModel.flushProgress()
        advanceUntilIdle()

        verify(mockSyncCoordinator, never()).persistOnlineAndScheduleSync(any(), any(), any())
    }

    /** Tô nền đúng khoảng chữ của câu đang đọc trong dòng và giữ nguyên khi không khớp. */
    @Test
    fun highlightSentenceInLineMarksExactSpan() {
        val highlightColor = Color.Yellow
        val annotated = highlightSentenceInLine(
            line = "Câu một. Câu hai đang đọc. Câu ba.",
            activeSentence = "Câu hai đang đọc.",
            highlightColor = highlightColor
        )
        assertEquals(1, annotated.spanStyles.size)
        assertEquals(9, annotated.spanStyles.first().start)
        assertEquals(26, annotated.spanStyles.first().end)
        assertEquals(highlightColor, annotated.spanStyles.first().item.background)

        val unmatched = highlightSentenceInLine(
            line = "Dòng khác hoàn toàn.",
            activeSentence = "Câu không có.",
            highlightColor = highlightColor
        )
        assertEquals(0, unmatched.spanStyles.size)
    }

    /**
     * Mở chương 12 của `novel-42` với nội dung tải thành công ở cả hai phiên bản.
     *
     * @return ViewModel vừa tạo.
     */
    private suspend fun openChapter12(): OnlineChapterReaderViewModel {
        listOf("translated", "original").forEach { version ->
            whenever(mockOnlineNovelRepository.getChapterContent("novel-42", 12, version)).thenReturn(
                Result.success(
                    OnlineChapterContent(
                        novelId = "novel-42",
                        chapterIndex = 12,
                        version = version,
                        content = "Đoạn mở đầu chương 12.\n\nĐoạn giữa câu chuyện.\n\nĐoạn kết thúc chương."
                    )
                )
            )
        }
        whenever(mockOnlineNovelRepository.getNovelDetail("novel-42")).thenReturn(Result.failure(Exception("skip")))
        return OnlineChapterReaderViewModel(
            savedStateHandle = SavedStateHandle(mapOf("novelId" to "novel-42", "chapterIndex" to "12")),
            onlineNovelRepository = mockOnlineNovelRepository,
            bookBibleRepository = mockBookBibleRepository,
            onlineReadingProgressRepository = mockOnlineProgressRepository,
            readingProgressSyncCoordinator = mockSyncCoordinator,
            readerPreferencesManager = mock(),
            offlineChapterKeeper = mock(),
            nowListeningMonitor = NowListeningMonitor()
        )
    }
}
