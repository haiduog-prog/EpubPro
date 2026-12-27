package com.epubpro.core.storage.network

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.FakeTokenSecretStore
import com.epubpro.core.storage.OnlineReadingProgressStore
import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.model.User
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.ReadingProgressPermanentRejectionException
import com.google.gson.Gson
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

/**
 * Kiểm thử đơn vị cho [RemoteReadingProgressDataSourceImpl] theo contract:
 * - `GET /api/v1/reader/me/state`
 * - `PUT /api/v1/reader/me/progress/{novel_id}` với `{ chapter_index, scroll_top }`
 * - Xử lý HTTP 404/422 (xóa khỏi pending queue) vs lỗi mạng tạm thời (giữ lại retry).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteReadingProgressDataSourceImplTest {

    private val gson = Gson()
    private lateinit var mockApiService: ReaderStateApiService
    private lateinit var onlineStore: OnlineReadingProgressStore
    private lateinit var pendingStore: ReadingProgressPendingSyncStore
    private lateinit var authPrefs: AuthPreferencesManager
    private lateinit var mockBookRepository: BookRepository
    private lateinit var dataSource: RemoteReadingProgressDataSourceImpl

    private fun createMockContextWithMemoryPrefs(): Context {
        val backing = mutableMapOf<String, MutableMap<String, Any?>>()
        val context: Context = mock()
        whenever(context.getSharedPreferences(any(), any())).thenAnswer { inv ->
            val name = inv.arguments[0] as String
            val map = backing.getOrPut(name) { mutableMapOf() }
            val prefs: SharedPreferences = mock()
            val editor: SharedPreferences.Editor = mock()
            whenever(prefs.getString(any(), anyOrNull())).thenAnswer { pInv ->
                (map[pInv.arguments[0] as String] as? String) ?: (pInv.arguments[1] as? String)
            }
            whenever(prefs.getBoolean(any(), any())).thenAnswer { pInv ->
                (map[pInv.arguments[0] as String] as? Boolean) ?: (pInv.arguments[1] as Boolean)
            }
            whenever(prefs.getLong(any(), any())).thenAnswer { pInv ->
                (map[pInv.arguments[0] as String] as? Long) ?: (pInv.arguments[1] as Long)
            }
            whenever(prefs.edit()).thenReturn(editor)
            whenever(editor.putString(any(), anyOrNull())).thenAnswer { eInv ->
                map[eInv.arguments[0] as String] = eInv.arguments[1] as? String
                editor
            }
            whenever(editor.putBoolean(any(), any())).thenAnswer { eInv ->
                map[eInv.arguments[0] as String] = eInv.arguments[1] as Boolean
                editor
            }
            whenever(editor.putLong(any(), any())).thenAnswer { eInv ->
                map[eInv.arguments[0] as String] = eInv.arguments[1] as Long
                editor
            }
            whenever(editor.remove(any())).thenAnswer { eInv ->
                map.remove(eInv.arguments[0] as String)
                editor
            }
            prefs
        }
        return context
    }

    @Before
    fun setUp() {
        val context = createMockContextWithMemoryPrefs()
        mockApiService = mock()
        onlineStore = OnlineReadingProgressStore(context, gson)
        pendingStore = ReadingProgressPendingSyncStore(context, gson)
        authPrefs = AuthPreferencesManager(
            context = context,
            gson = gson,
            accessTokenStore = FakeTokenSecretStore(),
            refreshTokenStore = FakeTokenSecretStore()
        )
        mockBookRepository = mock()
        dataSource = RemoteReadingProgressDataSourceImpl(mockApiService, onlineStore)
            .apply { clockMs = { 100_000L } }
    }

    @Test
    fun fetchProgressFiltersByNovelIdAndDoesNotOverwriteNewerLocalRecord() = runTest {
        val newerLocalTime = RemoteReadingProgressDataSourceImpl.parseIsoTimestampToEpochMillis("2026-08-25T10:00:00Z")
        onlineStore.saveProgress(
            OnlineReadingProgress(
                novelId = "novel-local-newer",
                chapterNumber = 20,
                scrollTop = 900,
                updatedAt = newerLocalTime
            )
        )

        whenever(mockApiService.getReaderState()).thenReturn(
            ReaderStateResponseDto(
                userId = "user-1",
                progress = listOf(
                    ReaderProgressItemDto(
                        novelId = "novel-remote-newer",
                        chapterIndex = 12,
                        scrollTop = 450,
                        updatedAt = "2026-08-24T10:05:00Z"
                    ),
                    ReaderProgressItemDto(
                        novelId = "novel-local-newer",
                        chapterIndex = 15,
                        scrollTop = 100,
                        updatedAt = "2026-08-24T09:00:00Z"
                    )
                )
            )
        )

        val result = dataSource.fetchProgress(onlineNovelId = "novel-remote-newer")
        assertTrue(result.isSuccess)
        val filtered = result.getOrNull().orEmpty()
        assertEquals(1, filtered.size)
        assertEquals(12, filtered.first().chapterNumber)
        assertEquals(450, filtered.first().scrollTop)

        // Kho cục bộ được cập nhật cho novel-remote-newer nhưng KHÔNG bị ghi đè bản mới hơn của novel-local-newer
        assertEquals(12, onlineStore.getProgress("novel-remote-newer")?.chapterNumber)
        assertEquals(450, onlineStore.getProgress("novel-remote-newer")?.scrollTop)
        assertEquals(20, onlineStore.getProgress("novel-local-newer")?.chapterNumber)
        assertEquals(900, onlineStore.getProgress("novel-local-newer")?.scrollTop)
    }

    @Test
    fun pushProgressSendsChapterIndexAndScrollTop() = runTest {
        whenever(
            mockApiService.updateReadingProgress(
                novelId = eq("example-novel-id"),
                body = eq(ReaderProgressUpdatePayloadDto(chapterIndex = 12, scrollTop = 450, ageSeconds = 90.0))
            )
        ).thenReturn(
            ReaderStateResponseDto(
                userId = "user-1",
                progress = listOf(
                    ReaderProgressItemDto(
                        novelId = "example-novel-id",
                        chapterIndex = 12,
                        scrollTop = 450,
                        updatedAt = "2026-08-24T10:05:00Z"
                    )
                )
            )
        )

        val payload = ReadingProgressSyncPayload(
            syncKey = "online:example-novel-id",
            onlineNovelId = "example-novel-id",
            chapterNumber = 12,
            scrollTop = 450,
            chapterProgress = 0.5f,
            overallProgress = 0.2f,
            updatedAt = 10_000L,
            source = ReadingProgressSource.ONLINE_CHAPTER_READER
        )

        val result = dataSource.pushProgress(payload)
        assertTrue(result.isSuccess)
        verify(mockApiService).updateReadingProgress(
            novelId = eq("example-novel-id"),
            body = eq(ReaderProgressUpdatePayloadDto(chapterIndex = 12, scrollTop = 450, ageSeconds = 90.0))
        )
    }

    @Test
    fun http404And422DropPendingEntryWhileTransientErrorKeepsItForRetry() = runTest {
        authPrefs.saveSession(
            user = User(id = "u1", email = "ban@example.com", displayName = "Ban"),
            accessToken = "jwt",
            refreshToken = "ref",
            expiresAt = 1999999999L
        )
        whenever(mockApiService.getReaderState()).thenReturn(ReaderStateResponseDto())

        val error404 = HttpException(
            Response.error<ResponseBody>(404, "{}".toResponseBody("application/json".toMediaTypeOrNull()))
        )
        whenever(mockApiService.updateReadingProgress(eq("missing-novel"), any())).thenThrow(error404)
        whenever(mockApiService.updateReadingProgress(eq("offline-novel"), any()))
            .thenAnswer { throw IOException("Network timeout") }

        val dispatcher = StandardTestDispatcher(testScheduler)
        val syncScope = TestScope(dispatcher)
        val manager = ReadingProgressSyncManager(
            bookRepository = mockBookRepository,
            onlineReadingProgressRepository = onlineStore,
            pendingSyncStore = pendingStore,
            remoteDataSource = dataSource,
            authPreferencesManager = authPrefs,
            syncScope = syncScope,
            debounceMs = 6_000L
        )
        syncScope.runCurrent()

        // Lỗi 404 -> phải bị loại khỏi hàng đợi pending
        val directResult = dataSource.pushProgress(
            ReadingProgressSyncPayload(
                syncKey = "online:missing-novel",
                onlineNovelId = "missing-novel",
                chapterNumber = 99,
                scrollTop = 0,
                chapterProgress = 0f,
                overallProgress = 0f
            )
        )
        assertTrue(directResult.exceptionOrNull() is ReadingProgressPermanentRejectionException)

        manager.scheduleSync(
            ReadingProgressSyncPayload(
                syncKey = "online:missing-novel",
                onlineNovelId = "missing-novel",
                chapterNumber = 99,
                scrollTop = 0,
                chapterProgress = 0f,
                overallProgress = 0f,
                updatedAt = 1000L
            ),
            ReadingProgressSyncTrigger.IMMEDIATE
        )
        // Lỗi mạng tạm thời -> giữ lại trong hàng đợi pending
        manager.scheduleSync(
            ReadingProgressSyncPayload(
                syncKey = "online:offline-novel",
                onlineNovelId = "offline-novel",
                chapterNumber = 5,
                scrollTop = 120,
                chapterProgress = 0.2f,
                overallProgress = 0.1f,
                updatedAt = 2000L
            ),
            ReadingProgressSyncTrigger.IMMEDIATE
        )
        // Sách local không có onlineNovelId -> bỏ qua không đẩy
        manager.scheduleSync(
            ReadingProgressSyncPayload(
                syncKey = "local:book-1",
                localBookId = "book-1",
                onlineNovelId = null,
                chapterNumber = 3,
                scrollTop = 0,
                chapterProgress = 0.1f,
                overallProgress = 0.1f,
                updatedAt = 3000L
            ),
            ReadingProgressSyncTrigger.IMMEDIATE
        )
        syncScope.advanceUntilIdle()

        val remaining = pendingStore.getAll()
        assertEquals(1, remaining.size)
        assertEquals("online:offline-novel", remaining.first().syncKey)
    }

    @Test
    fun pushResponseDoesNotRollBackProgressSavedWhileWaiting() = runTest {
        onlineStore.saveProgress(OnlineReadingProgress(novelId = "truyen-a", chapterNumber = 5, updatedAt = 1_000L))
        whenever(mockApiService.updateReadingProgress(any(), any())).thenAnswer {
            // Người dùng sang chương 6 trong lúc server còn xử lý chương 5.
            runBlocking {
                onlineStore.saveProgress(
                    OnlineReadingProgress(novelId = "truyen-a", chapterNumber = 6, updatedAt = 2_000L)
                )
            }
            ReaderStateResponseDto(
                userId = "user-1",
                progress = listOf(
                    ReaderProgressItemDto(
                        novelId = "truyen-a",
                        chapterIndex = 5,
                        scrollTop = 0,
                        updatedAt = "2026-08-25T10:00:00Z"
                    )
                )
            )
        }

        val result = dataSource.pushProgress(
            ReadingProgressSyncPayload(
                syncKey = "online:truyen-a",
                localBookId = null,
                onlineNovelId = "truyen-a",
                chapterNumber = 5,
                chapterProgress = 0f,
                overallProgress = 0f,
                totalChapters = 20,
                updatedAt = 1_000L,
                source = ReadingProgressSource.ONLINE_CHAPTER_READER
            )
        )

        assertTrue(result.isSuccess)
        assertEquals(6, onlineStore.getProgress("truyen-a")?.chapterNumber)
    }

    @Test
    fun parsesIso8601TimestampsWithZOffsetAndMicroseconds() {
        val zMillis = RemoteReadingProgressDataSourceImpl.parseIsoTimestampToEpochMillis("2026-08-24T10:05:00Z")
        val offsetMillis = RemoteReadingProgressDataSourceImpl.parseIsoTimestampToEpochMillis("2026-08-24T10:05:00+00:00")
        val microMillis = RemoteReadingProgressDataSourceImpl.parseIsoTimestampToEpochMillis("2026-08-24T10:05:00.500000+00:00")
        assertTrue(zMillis > 0L)
        assertEquals(zMillis, offsetMillis)
        assertEquals(zMillis + 500L, microMillis)
        assertEquals(0L, RemoteReadingProgressDataSourceImpl.parseIsoTimestampToEpochMillis("not-a-date"))
    }

    /** Đồng hồ máy bị chỉnh lùi hoặc bản ghi không có giờ thì không được gửi số âm mà server từ chối. */
    @Test
    fun ageSecondsStaysWithinServerRange() {
        assertEquals(90.0, RemoteReadingProgressDataSourceImpl.ageSeconds(10_000L, 100_000L)!!, 0.0)
        assertEquals(0.0, RemoteReadingProgressDataSourceImpl.ageSeconds(100_000L, 10_000L)!!, 0.0)
        assertEquals(3_153_600_000.0, RemoteReadingProgressDataSourceImpl.ageSeconds(1L, Long.MAX_VALUE)!!, 0.0)
        assertNull(RemoteReadingProgressDataSourceImpl.ageSeconds(0L, 100_000L))
    }

    /** Gửi mốc đoạn khi có offset, bỏ mốc khi chỉ có chỉ số đoạn theo DOM EPUB, và lưu mốc server về máy. */
    @Test
    fun sendsParagraphAnchorOnlyWithOffsetAndStoresRemoteAnchor() = runTest {
        val anchoredBody = ReaderProgressUpdatePayloadDto(
            chapterIndex = 2,
            scrollTop = 6142,
            paragraphIndex = 30,
            paragraphOffset = 0.25,
            ageSeconds = 0.0
        )
        whenever(mockApiService.updateReadingProgress(any(), any())).thenReturn(
            ReaderStateResponseDto(
                progress = listOf(
                    ReaderProgressItemDto(
                        novelId = "gdrive-sample",
                        chapterIndex = 2,
                        scrollTop = 6142,
                        paragraphIndex = 30,
                        paragraphOffset = 0.25,
                        updatedAt = "2026-12-18T15:06:55.154006"
                    )
                )
            )
        )
        val base = ReadingProgressSyncPayload(
            syncKey = "online:gdrive-sample",
            onlineNovelId = "gdrive-sample",
            chapterNumber = 2,
            scrollTop = 6142,
            chapterProgress = 0.4f,
            overallProgress = 0.1f,
            paragraphIndex = 30,
            updatedAt = 100_000L,
            source = ReadingProgressSource.ONLINE_CHAPTER_READER
        )

        assertTrue(dataSource.pushProgress(base.copy(paragraphOffset = 0.25f)).isSuccess)
        verify(mockApiService).updateReadingProgress(eq("gdrive-sample"), eq(anchoredBody))

        assertTrue(dataSource.pushProgress(base.copy(source = ReadingProgressSource.EPUB_READER)).isSuccess)
        verify(mockApiService).updateReadingProgress(
            eq("gdrive-sample"),
            eq(ReaderProgressUpdatePayloadDto(chapterIndex = 2, scrollTop = 6142, ageSeconds = 0.0))
        )

        val stored = onlineStore.getProgress("gdrive-sample")
        assertEquals(30, stored?.paragraphIndex)
        assertEquals(0.25f, stored?.paragraphOffset ?: -1f, 0.0001f)
    }
}
