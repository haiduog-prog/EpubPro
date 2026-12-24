package com.epubpro.core.storage.network

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.FakeTokenSecretStore
import com.epubpro.core.storage.OnlineReadingProgressStore
import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.model.RemoteReadingProgress
import com.epubpro.domain.model.User
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.ReadingProgressRemoteDataSource
import com.google.gson.Gson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Kiểm thử đơn vị cho [OnlineReadingProgressStore], [ReadingProgressPendingSyncStore] và [ReadingProgressSyncManager].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingProgressSyncManagerTest {

    private val gson = Gson()
    private lateinit var authPrefs: AuthPreferencesManager
    private lateinit var onlineStore: OnlineReadingProgressStore
    private lateinit var pendingStore: ReadingProgressPendingSyncStore
    private lateinit var mockBookRepository: BookRepository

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
        authPrefs = AuthPreferencesManager(
            context = context,
            gson = gson,
            accessTokenStore = FakeTokenSecretStore(),
            refreshTokenStore = FakeTokenSecretStore()
        )
        onlineStore = OnlineReadingProgressStore(context, gson)
        pendingStore = ReadingProgressPendingSyncStore(context, gson)
        mockBookRepository = mock()
    }

    @Test
    fun onlineProgressStoreMaintainsMonotonicTimestamps() = runTest {
        onlineStore.saveProgress(
            OnlineReadingProgress(novelId = "novel-1", chapterNumber = 5, chapterProgress = 0.4f, updatedAt = 1000L)
        )
        onlineStore.saveProgress(
            OnlineReadingProgress(novelId = "novel-1", chapterNumber = 6, chapterProgress = 0.2f, updatedAt = 900L)
        )

        val saved = onlineStore.getProgress("novel-1")
        assertNotNull(saved)
        assertEquals(6, saved?.chapterNumber)
        assertEquals(1001L, saved?.updatedAt)
    }

    @Test
    fun pendingStoreCoalescesAndProtectsNewerInFlightUpdates() {
        val first = samplePayload(chapter = 3, updatedAt = 1000L)
        val second = samplePayload(chapter = 4, updatedAt = 2000L)

        pendingStore.upsert(first)
        pendingStore.upsert(second)
        assertEquals(4, pendingStore.get(first.syncKey)?.chapterNumber)

        // Khi request đẩy bản cũ (1000L) hoàn tất, KHÔNG được xóa bản mới hơn (2000L)
        assertFalse(pendingStore.removeIfNotNewer(first.syncKey, pushedUpdatedAt = 1000L))
        assertNotNull(pendingStore.get(first.syncKey))

        // Đẩy bản 2000L xong thì xóa sạch khỏi hàng đợi
        assertTrue(pendingStore.removeIfNotNewer(first.syncKey, pushedUpdatedAt = 2000L))
        assertTrue(pendingStore.getAll().isEmpty())
    }

    @Test
    fun debouncedUpdatesCoalesceIntoSingleRemotePushAndImmediateFlushesRightAway() = runTest {
        authPrefs.saveSession(
            user = User(id = "u1", email = "ban@example.com", displayName = "Ban"),
            accessToken = "jwt_1",
            refreshToken = "ref_1",
            expiresAt = 1999999999L
        )
        val pushed = mutableListOf<ReadingProgressSyncPayload>()
        val fakeRemote = object : ReadingProgressRemoteDataSource {
            override val isConfigured: Boolean = true
            override suspend fun pushProgress(payload: ReadingProgressSyncPayload): Result<Unit> {
                pushed += payload
                return Result.success(Unit)
            }
            override suspend fun fetchProgress(onlineNovelId: String?): Result<List<RemoteReadingProgress>> =
                Result.success(emptyList())
        }

        val dispatcher = StandardTestDispatcher(testScheduler)
        val syncScope = TestScope(dispatcher)
        val manager = ReadingProgressSyncManager(
            bookRepository = mockBookRepository,
            onlineReadingProgressRepository = onlineStore,
            pendingSyncStore = pendingStore,
            remoteDataSource = fakeRemote,
            authPreferencesManager = authPrefs,
            syncScope = syncScope,
            debounceMs = 6_000L
        )
        syncScope.runCurrent()

        // Lật 3 trang liên tiếp trong 2 giây -> chỉ đẩy 1 lần sau khi hết debounce 6s
        manager.scheduleSync(samplePayload(chapter = 10, progress = 0.1f, updatedAt = 1000L), ReadingProgressSyncTrigger.DEBOUNCED)
        syncScope.advanceTimeBy(1_000L)
        manager.scheduleSync(samplePayload(chapter = 10, progress = 0.2f, updatedAt = 2000L), ReadingProgressSyncTrigger.DEBOUNCED)
        syncScope.advanceTimeBy(1_000L)
        manager.scheduleSync(samplePayload(chapter = 10, progress = 0.3f, updatedAt = 3000L), ReadingProgressSyncTrigger.DEBOUNCED)

        syncScope.advanceTimeBy(5_000L)
        assertEquals(0, pushed.size)

        syncScope.advanceTimeBy(1_500L)
        syncScope.advanceUntilIdle()
        assertEquals(1, pushed.size)
        assertEquals(0.3f, pushed.first().chapterProgress, 0.001f)
        assertTrue(pendingStore.getAll().isEmpty())

        // Chuyển chương (IMMEDIATE) -> lưu Room + đẩy ngay không chờ 6s
        val localProgress = ReadingProgress(
            bookId = "local-1",
            currentCfi = "p:0",
            chapterIndex = 10,
            pageIndex = 1,
            progressPercentage = 0.5f,
            totalChapters = 20,
            updatedAt = 9000L
        )
        manager.persistLocalAndScheduleSync(
            localProgress = localProgress,
            syncPayload = samplePayload(chapter = 11, progress = 0f, updatedAt = 9000L),
            trigger = ReadingProgressSyncTrigger.IMMEDIATE
        )
        syncScope.advanceUntilIdle()

        verify(mockBookRepository).saveReadingProgress(localProgress)
        assertEquals(2, pushed.size)
        assertEquals(11, pushed.last().chapterNumber)
    }

    @Test
    fun noOpRemoteKeepsPendingQueueUntilApiIsConfigured() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val syncScope = TestScope(dispatcher)
        val manager = ReadingProgressSyncManager(
            bookRepository = mockBookRepository,
            onlineReadingProgressRepository = onlineStore,
            pendingSyncStore = pendingStore,
            remoteDataSource = NoOpReadingProgressRemoteDataSource(),
            authPreferencesManager = authPrefs,
            syncScope = syncScope,
            debounceMs = 6_000L
        )

        manager.persistOnlineAndScheduleSync(
            onlineProgress = OnlineReadingProgress(novelId = "truyen-a", chapterNumber = 8, chapterProgress = 0.7f, updatedAt = 5000L),
            syncPayload = samplePayload(chapter = 8, progress = 0.7f, updatedAt = 5000L),
            trigger = ReadingProgressSyncTrigger.IMMEDIATE
        )
        syncScope.advanceUntilIdle()

        assertEquals(8, onlineStore.getProgress("truyen-a")?.chapterNumber)
        val pending = manager.getPendingSyncEntries()
        assertEquals(1, pending.size)
        assertEquals(8, pending.first().chapterNumber)
    }

    /**
     * Kiểm tra cooldown 30 giây cho `GET /api/v1/reader/me/state`: gọi lặp trong < 30s dùng lại cache,
     * `force = true` bỏ qua cooldown, qua 30s `syncOnAppForeground()` gọi mới, và đăng xuất xóa cache.
     */
    @Test
    fun pullCooldownCachesWithinWindowRespectsForceAndClearsOnLogout() = runTest {
        authPrefs.saveSession(
            user = User(id = "u1", email = "ban@example.com", displayName = "Ban"),
            accessToken = "jwt_1",
            refreshToken = "ref_1",
            expiresAt = 1999999999L
        )
        var nowMs = 100_000L
        var fetchCount = 0
        val fakeRemote = object : ReadingProgressRemoteDataSource {
            override val isConfigured: Boolean = true
            override suspend fun pushProgress(payload: ReadingProgressSyncPayload): Result<Unit> = Result.success(Unit)
            override suspend fun fetchProgress(onlineNovelId: String?): Result<List<RemoteReadingProgress>> {
                fetchCount++
                return Result.success(
                    listOf(
                        RemoteReadingProgress(
                            onlineNovelId = "truyen-a",
                            chapterNumber = 10 + fetchCount,
                            scrollTop = 300,
                            updatedAt = nowMs
                        )
                    )
                )
            }
        }

        val dispatcher = StandardTestDispatcher(testScheduler)
        val syncScope = TestScope(dispatcher)
        val manager = ReadingProgressSyncManager(
            bookRepository = mockBookRepository,
            onlineReadingProgressRepository = onlineStore,
            pendingSyncStore = pendingStore,
            remoteDataSource = fakeRemote,
            authPreferencesManager = authPrefs,
            syncScope = syncScope,
            debounceMs = 6_000L,
            pullCooldownMs = 30_000L,
            clockMs = { nowMs }
        )
        // Lần khởi tạo khi đã đăng nhập đã thực hiện 1 lần pull ban đầu
        syncScope.advanceUntilIdle()
        assertEquals(1, fetchCount)

        // Gọi tiếp sau 10 giây (chưa hết 30s) -> dùng cache, không gọi API thêm
        nowMs += 10_000L
        val cachedItem = manager.pullProgressForNovel("truyen-a", force = false)
        assertEquals(11, cachedItem?.chapterNumber)
        assertEquals(1, fetchCount)

        // Kéo làm mới (force = true) -> bỏ qua cooldown, gọi API ngay
        val forcedItem = manager.pullProgressForNovel("truyen-a", force = true)
        assertEquals(12, forcedItem?.chapterNumber)
        assertEquals(2, fetchCount)

        // Qua 31 giây và quay lại app (syncOnAppForeground) -> gọi API mới
        nowMs += 31_000L
        manager.syncOnAppForeground()
        syncScope.advanceUntilIdle()
        assertEquals(3, fetchCount)

        // Đăng xuất và đăng nhập lại -> cache bị xóa, kéo mới ngay
        authPrefs.clearSession()
        syncScope.advanceUntilIdle()
        authPrefs.saveSession(
            user = User(id = "u2", email = "other@example.com", displayName = "Other"),
            accessToken = "jwt_2",
            refreshToken = "ref_2",
            expiresAt = 1999999999L
        )
        syncScope.advanceUntilIdle()
        assertEquals(4, fetchCount)
    }

    /**
     * Đăng nhập người dùng thử nghiệm và dựng [ReadingProgressSyncManager] với remote giả cho nhóm test chống ghi đè.
     *
     * @param scope Scope đồng bộ chạy trên scheduler của test.
     * @param remote Nguồn dữ liệu từ xa giả.
     * @param clock Đồng hồ giả trả về thời điểm hiện tại.
     * @return Manager đã khởi tạo và chạy xong lần pull ban đầu.
     */
    private fun createManager(
        scope: TestScope,
        remote: ReadingProgressRemoteDataSource,
        clock: () -> Long
    ): ReadingProgressSyncManager {
        val manager = ReadingProgressSyncManager(
            bookRepository = mockBookRepository,
            onlineReadingProgressRepository = onlineStore,
            pendingSyncStore = pendingStore,
            remoteDataSource = remote,
            authPreferencesManager = authPrefs,
            syncScope = scope,
            debounceMs = 6_000L,
            pullCooldownMs = 30_000L,
            stalePendingMs = 120_000L,
            clockMs = clock
        )
        scope.advanceUntilIdle()
        return manager
    }

    /**
     * Tạo remote giả ghi nhận số lần push/fetch và cho phép cấu hình kết quả fetch.
     *
     * @param pushed Danh sách nhận các payload đã push.
     * @param fetchCount Bộ đếm số lần fetch (phần tử 0).
     * @param fetchResult Kết quả trả về của mỗi lần fetch.
     * @return Remote giả.
     */
    private fun fakeRemote(
        pushed: MutableList<ReadingProgressSyncPayload>,
        fetchCount: IntArray,
        fetchResult: () -> Result<List<RemoteReadingProgress>>
    ) = object : ReadingProgressRemoteDataSource {
        override val isConfigured: Boolean = true
        override suspend fun pushProgress(payload: ReadingProgressSyncPayload): Result<Unit> {
            pushed += payload
            return Result.success(Unit)
        }
        override suspend fun fetchProgress(onlineNovelId: String?): Result<List<RemoteReadingProgress>> {
            fetchCount[0]++
            return fetchResult()
        }
    }

    private fun loginUser(id: String) {
        authPrefs.saveSession(
            user = User(id = id, email = "$id@example.com", displayName = id),
            accessToken = "jwt_$id",
            refreshToken = "ref_$id",
            expiresAt = 1999999999L
        )
    }

    private fun remoteProgress(chapter: Int, updatedAt: Long) = RemoteReadingProgress(
        onlineNovelId = "truyen-a",
        chapterNumber = chapter,
        updatedAt = updatedAt
    )

    @Test
    fun stalePendingIsDroppedWhenServerHasNewerProgress() = runTest {
        loginUser("u1")
        val pushed = mutableListOf<ReadingProgressSyncPayload>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val manager = createManager(
            scope,
            fakeRemote(pushed, IntArray(1)) { Result.success(listOf(remoteProgress(20, 5_000_000L))) }
        ) { 10_000_000L }
        pendingStore.upsert(samplePayload(chapter = 12, updatedAt = 1_000_000L))

        manager.flushPendingSync()
        scope.advanceUntilIdle()

        assertEquals(0, pushed.size)
        assertTrue(pendingStore.getAll().isEmpty())
    }

    @Test
    fun stalePendingIsPushedWhenServerIsOlderOrMissing() = runTest {
        loginUser("u1")
        val pushed = mutableListOf<ReadingProgressSyncPayload>()
        var remoteList: List<RemoteReadingProgress> = listOf(remoteProgress(5, 500_000L))
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val manager = createManager(scope, fakeRemote(pushed, IntArray(1)) { Result.success(remoteList) }) { 10_000_000L }

        // Server cũ hơn bản pending -> vẫn đẩy
        pendingStore.upsert(samplePayload(chapter = 12, updatedAt = 1_000_000L))
        manager.flushPendingSync()
        scope.advanceUntilIdle()
        assertEquals(1, pushed.size)
        assertTrue(pendingStore.getAll().isEmpty())

        // Server không có tiến độ cho truyện -> vẫn đẩy
        remoteList = emptyList()
        pendingStore.upsert(samplePayload(chapter = 13, updatedAt = 2_000_000L))
        manager.flushPendingSync()
        scope.advanceUntilIdle()
        assertEquals(2, pushed.size)
    }

    @Test
    fun freshPendingIsPushedWithoutPulling() = runTest {
        loginUser("u1")
        val pushed = mutableListOf<ReadingProgressSyncPayload>()
        val fetchCount = IntArray(1)
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val manager = createManager(scope, fakeRemote(pushed, fetchCount) { Result.success(emptyList()) }) { 10_000_000L }
        val fetchesAfterInit = fetchCount[0]

        manager.scheduleSync(
            samplePayload(chapter = 12, updatedAt = 10_000_000L - 1_000L),
            ReadingProgressSyncTrigger.IMMEDIATE
        )
        scope.advanceUntilIdle()

        assertEquals(1, pushed.size)
        assertEquals(fetchesAfterInit, fetchCount[0])
    }

    @Test
    fun stalePendingIsKeptWhenPullFails() = runTest {
        loginUser("u1")
        val pushed = mutableListOf<ReadingProgressSyncPayload>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val manager = createManager(
            scope,
            fakeRemote(pushed, IntArray(1)) { Result.failure(java.io.IOException("offline")) }
        ) { 10_000_000L }
        pendingStore.upsert(samplePayload(chapter = 12, updatedAt = 1_000_000L))

        manager.flushPendingSync()
        scope.advanceUntilIdle()

        assertEquals(0, pushed.size)
        assertEquals(1, pendingStore.getAll().size)
    }

    @Test
    fun pendingOfAnotherUserIsNotPushedAndStaysQueued() = runTest {
        loginUser("u1")
        val pushed = mutableListOf<ReadingProgressSyncPayload>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val manager = createManager(scope, fakeRemote(pushed, IntArray(1)) { Result.success(emptyList()) }) { 10_000_000L }
        pendingStore.upsert(samplePayload(chapter = 12, updatedAt = 10_000_000L).copy(ownerUserId = "other-user"))

        manager.flushPendingSync()
        scope.advanceUntilIdle()

        assertEquals(0, pushed.size)
        assertEquals(1, pendingStore.getAll().size)
    }

    @Test
    fun enqueuedPayloadIsStampedWithCurrentUserId() = runTest {
        loginUser("u1")
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val manager = createManager(
            scope,
            NoOpReadingProgressRemoteDataSource()
        ) { 10_000_000L }

        manager.scheduleSync(samplePayload(chapter = 3), ReadingProgressSyncTrigger.IMMEDIATE)
        scope.advanceUntilIdle()

        assertEquals("u1", pendingStore.getAll().single().ownerUserId)
    }

    @Test
    fun switchingOrLoggingOutAccountClearsOnlineProgress() = runTest {
        loginUser("u1")
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        createManager(scope, fakeRemote(mutableListOf(), IntArray(1)) { Result.success(emptyList()) }) { 10_000_000L }
        onlineStore.saveProgress(OnlineReadingProgress(novelId = "truyen-a", chapterNumber = 8, updatedAt = 5000L))

        // Đổi sang tài khoản khác
        loginUser("u2")
        scope.advanceUntilIdle()
        assertEquals(null, onlineStore.getProgress("truyen-a"))

        // Đăng xuất cũng xóa
        onlineStore.saveProgress(OnlineReadingProgress(novelId = "truyen-b", chapterNumber = 2, updatedAt = 6000L))
        authPrefs.clearSession()
        scope.advanceUntilIdle()
        assertEquals(null, onlineStore.getProgress("truyen-b"))
        assertTrue(onlineStore.observeAllProgress().first().isEmpty())
    }

    @Test
    fun onlineProgressStoreClearAllRemovesEverything() = runTest {
        onlineStore.saveProgress(OnlineReadingProgress(novelId = "a", chapterNumber = 1, updatedAt = 1000L))
        onlineStore.saveProgress(OnlineReadingProgress(novelId = "b", chapterNumber = 2, updatedAt = 1000L))

        onlineStore.clearAll()

        assertTrue(onlineStore.observeAllProgress().first().isEmpty())
        assertEquals(null, onlineStore.getProgress("a"))
    }

    /**
     * Tạo nguồn dữ liệu server chỉ trả lời lần đẩy đầu tiên khi [gate] mở, giả lập server chậm.
     *
     * @param pushed Danh sách ghi lại các bản đã gửi xong.
     * @param gate Cổng giữ lần đẩy đầu tiên.
     * @return Nguồn dữ liệu giả.
     */
    private fun slowRemote(
        pushed: MutableList<ReadingProgressSyncPayload>,
        gate: CompletableDeferred<Unit>
    ) = object : ReadingProgressRemoteDataSource {
        override val isConfigured = true
        override suspend fun pushProgress(payload: ReadingProgressSyncPayload): Result<Unit> {
            gate.await()
            pushed += payload
            return Result.success(Unit)
        }
        override suspend fun fetchProgress(onlineNovelId: String?): Result<List<RemoteReadingProgress>> =
            Result.success(emptyList())
    }

    @Test
    fun localSaveDoesNotWaitForSlowPush() = runTest {
        loginUser("u1")
        val pushed = mutableListOf<ReadingProgressSyncPayload>()
        val gate = CompletableDeferred<Unit>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val manager = createManager(scope, slowRemote(pushed, gate)) { 10_000_000L }
        listOf(5 to 9_999_000L, 6 to 9_999_500L).forEach { (chapter, at) ->
            manager.persistOnlineAndScheduleSync(
                OnlineReadingProgress(novelId = "truyen-a", chapterNumber = chapter, updatedAt = at),
                samplePayload(chapter = chapter, updatedAt = at),
                ReadingProgressSyncTrigger.IMMEDIATE
            )
            scope.runCurrent()
        }

        assertTrue(pushed.isEmpty())
        assertEquals(6, onlineStore.getProgress("truyen-a")?.chapterNumber)
        assertEquals(6, pendingStore.getAll().single().chapterNumber)

        gate.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(listOf(5, 6), pushed.map { it.chapterNumber })
        assertTrue(pendingStore.getAll().isEmpty())
    }

    @Test
    fun newSaveDoesNotCancelPushAlreadyInFlight() = runTest {
        loginUser("u1")
        val pushed = mutableListOf<ReadingProgressSyncPayload>()
        val gate = CompletableDeferred<Unit>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val manager = createManager(scope, slowRemote(pushed, gate)) { 10_000_000L }

        manager.scheduleSync(samplePayload(chapter = 5, updatedAt = 9_999_000L), ReadingProgressSyncTrigger.DEBOUNCED)
        scope.advanceTimeBy(60_000)
        manager.scheduleSync(samplePayload(chapter = 6, updatedAt = 9_999_500L), ReadingProgressSyncTrigger.DEBOUNCED)
        gate.complete(Unit)
        scope.advanceUntilIdle()

        assertEquals(listOf(5, 6), pushed.map { it.chapterNumber })
    }

    @Test
    fun switchingAccountCancelsPushInFlight() = runTest {
        loginUser("u1")
        val pushed = mutableListOf<ReadingProgressSyncPayload>()
        val gate = CompletableDeferred<Unit>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val manager = createManager(scope, slowRemote(pushed, gate)) { 10_000_000L }
        scope.runCurrent()

        manager.scheduleSync(samplePayload(chapter = 5, updatedAt = 9_999_000L), ReadingProgressSyncTrigger.DEBOUNCED)
        scope.advanceTimeBy(60_000)
        loginUser("u2")
        scope.runCurrent()
        gate.complete(Unit)
        scope.advanceUntilIdle()

        assertTrue(pushed.isEmpty())
        assertEquals(5, pendingStore.getAll().single().chapterNumber)
    }

    private fun samplePayload(
        chapter: Int,
        progress: Float = 0.5f,
        updatedAt: Long = 1000L
    ) = ReadingProgressSyncPayload(
        syncKey = "online:truyen-a",
        localBookId = "local-1",
        onlineNovelId = "truyen-a",
        chapterNumber = chapter,
        chapterProgress = progress,
        overallProgress = 0.5f,
        totalChapters = 20,
        updatedAt = updatedAt,
        source = ReadingProgressSource.EPUB_READER
    )
}
