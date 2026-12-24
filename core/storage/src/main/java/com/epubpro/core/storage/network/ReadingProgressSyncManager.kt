package com.epubpro.core.storage.network

import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.BuildConfig
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.model.RemoteReadingProgress
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.epubpro.domain.repository.ReadingProgressPermanentRejectionException
import com.epubpro.domain.repository.ReadingProgressRemoteDataSource
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bộ điều phối đồng bộ tiến độ đọc tập trung trên vòng đời toàn ứng dụng (`SingletonComponent`).
 *
 * Giải quyết triệt để các vấn đề:
 * - Chạy lưu trữ + đồng bộ trên [syncScope] độc lập, không bị hủy khi `ViewModel.onCleared()` chạy lúc thoát màn đọc.
 * - Gom nhóm các thao tác lật trang/cuộn bằng debounce dài ([debounceMs] mặc định 6 giây) để tránh spam API.
 * - Đẩy ngay lập tức khi đổi chương, rời màn hình hoặc TTS chuyển chương/dừng.
 * - Lưu bền vững vào [ReadingProgressPendingSyncStore] khi offline hoặc API backend chưa cấu hình,
 *   và tự động đẩy bù khi người dùng đăng nhập thành công.
 */
@Singleton
class ReadingProgressSyncManager internal constructor(
    private val bookRepository: BookRepository,
    private val onlineReadingProgressRepository: OnlineReadingProgressRepository,
    private val pendingSyncStore: ReadingProgressPendingSyncStore,
    private val remoteDataSource: ReadingProgressRemoteDataSource,
    private val authPreferencesManager: AuthPreferencesManager,
    private val syncScope: CoroutineScope,
    private val debounceMs: Long,
    private val pullCooldownMs: Long = DEFAULT_PULL_COOLDOWN_MS,
    private val stalePendingMs: Long = DEFAULT_STALE_PENDING_MS,
    private val clockMs: () -> Long = System::currentTimeMillis
) : ReadingProgressSyncCoordinator {

    @Inject
    constructor(
        bookRepository: BookRepository,
        onlineReadingProgressRepository: OnlineReadingProgressRepository,
        pendingSyncStore: ReadingProgressPendingSyncStore,
        remoteDataSource: ReadingProgressRemoteDataSource,
        authPreferencesManager: AuthPreferencesManager
    ) : this(
        bookRepository = bookRepository,
        onlineReadingProgressRepository = onlineReadingProgressRepository,
        pendingSyncStore = pendingSyncStore,
        remoteDataSource = remoteDataSource,
        authPreferencesManager = authPreferencesManager,
        syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        debounceMs = DEFAULT_REMOTE_DEBOUNCE_MS,
        pullCooldownMs = DEFAULT_PULL_COOLDOWN_MS,
        stalePendingMs = DEFAULT_STALE_PENDING_MS,
        clockMs = System::currentTimeMillis
    )

    private val debounceJobs = ConcurrentHashMap<String, Job>()

    // Các lần đẩy đã hết thời gian chờ và đang gửi: lần lưu mới không hủy, chỉ hủy khi đổi tài khoản.
    private val activePushJobs = ConcurrentHashMap.newKeySet<Job>()
    private val keyMutexes = ConcurrentHashMap<String, Mutex>()

    // Khóa đẩy tách khỏi khóa lưu cục bộ: server chậm không được chặn việc ghi tiến độ xuống máy.
    private val pushMutexes = ConcurrentHashMap<String, Mutex>()
    private val pullMutex = Mutex()
    private var cachedRemoteProgress: List<RemoteReadingProgress>? = null
    private var lastPullAtMs: Long = 0L

    init {
        observeAuthForPendingFlush()
    }

    override fun persistLocalAndScheduleSync(
        localProgress: ReadingProgress,
        syncPayload: ReadingProgressSyncPayload,
        trigger: ReadingProgressSyncTrigger
    ) {
        val mutex = mutexFor(syncPayload.syncKey)
        syncScope.launch {
            mutex.withLock {
                runCatching {
                    bookRepository.saveReadingProgress(localProgress)
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    logDebug("⚠️ [SYNC] Lưu tiến độ local thất bại: ${error.message}")
                }
            }
            enqueueAndDispatch(syncPayload, trigger)
        }
    }

    override fun persistOnlineAndScheduleSync(
        onlineProgress: OnlineReadingProgress,
        syncPayload: ReadingProgressSyncPayload,
        trigger: ReadingProgressSyncTrigger
    ) {
        val mutex = mutexFor(syncPayload.syncKey)
        syncScope.launch {
            mutex.withLock {
                runCatching {
                    onlineReadingProgressRepository.saveProgress(onlineProgress)
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    logDebug("⚠️ [SYNC] Lưu tiến độ online thất bại: ${error.message}")
                }
            }
            enqueueAndDispatch(syncPayload, trigger)
        }
    }

    override fun scheduleSync(
        syncPayload: ReadingProgressSyncPayload,
        trigger: ReadingProgressSyncTrigger
    ) {
        enqueueAndDispatch(syncPayload, trigger)
    }

    override fun flushPendingSync() {
        if (!canPushRemote()) return
        syncScope.launch {
            val entries = pendingSyncStore.getAll()
            if (entries.any { isStalePending(it) }) {
                // Kéo trạng thái server một lần để các lần đẩy sau dùng chung cache vừa kéo.
                try {
                    pullAllProgress(force = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logDebug("⚠️ [SYNC] Kéo trạng thái server trước khi đẩy bù thất bại: ${e.message}")
                }
            }
            for (entry in entries) {
                if (debounceJobs[entry.syncKey]?.isActive == true) continue
                pushSingleKeyLocked(entry.syncKey)
            }
        }
    }

    override suspend fun getPendingSyncEntries(): List<ReadingProgressSyncPayload> {
        return pendingSyncStore.getAll()
    }

    override fun syncOnAppForeground() {
        if (!canPushRemote()) return
        flushPendingSync()
        syncScope.launch {
            runCatching { pullAllProgress(force = false) }
        }
    }

    override suspend fun pullProgressForNovel(
        onlineNovelId: String,
        force: Boolean
    ): RemoteReadingProgress? {
        if (!canPushRemote() || onlineNovelId.isBlank()) return null
        return pullAllProgress(force = force)
            .getOrNull()
            ?.firstOrNull { it.onlineNovelId == onlineNovelId }
    }

    override suspend fun pullAllProgress(force: Boolean): Result<List<RemoteReadingProgress>> {
        if (!canPushRemote()) return Result.success(emptyList())
        return pullMutex.withLock {
            val now = clockMs()
            val cached = cachedRemoteProgress
            if (!force && cached != null && (now - lastPullAtMs) in 0 until pullCooldownMs) {
                logDebug("⚡ [SYNC] Dùng cache reader/me/state trong cửa sổ cooldown (${now - lastPullAtMs}ms < ${pullCooldownMs}ms).")
                return@withLock Result.success(cached)
            }

            val result = try {
                remoteDataSource.fetchProgress(onlineNovelId = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            result.onSuccess { list ->
                cachedRemoteProgress = list
                lastPullAtMs = clockMs()
            }
            result
        }
    }

    /**
     * Lưu bản ghi vào hàng đợi pending ngay lập tức để chống mất dữ liệu khi process death,
     * sau đó quyết định đẩy ngay ([ReadingProgressSyncTrigger.IMMEDIATE]) hay debounce ([ReadingProgressSyncTrigger.DEBOUNCED]).
     * Sách thuần cục bộ chưa có `onlineNovelId` sẽ không đẩy lên endpoint `/api/v1/reader/me/progress/{novel_id}`.
     */
    private fun enqueueAndDispatch(
        payload: ReadingProgressSyncPayload,
        trigger: ReadingProgressSyncTrigger
    ) {
        if (payload.onlineNovelId.isNullOrBlank()) return

        val normalized = payload.copy(
            ownerUserId = payload.ownerUserId ?: currentUserId(),
            chapterNumber = payload.chapterNumber.coerceAtLeast(1),
            scrollTop = payload.scrollTop.coerceAtLeast(0),
            chapterProgress = payload.chapterProgress.coerceIn(0f, 1f),
            overallProgress = payload.overallProgress.coerceIn(0f, 1f),
            totalChapters = payload.totalChapters.coerceAtLeast(0),
            updatedAt = if (payload.updatedAt > 0L) payload.updatedAt else System.currentTimeMillis()
        )
        pendingSyncStore.upsert(normalized)

        if (!canPushRemote()) return

        when (trigger) {
            ReadingProgressSyncTrigger.DEBOUNCED -> {
                debounceJobs.remove(normalized.syncKey)?.cancel()
                val job = syncScope.launch {
                    delay(debounceMs)
                    // Rời danh sách debounce để lần lưu kế tiếp không hủy ngang request đang gửi.
                    val self = coroutineContext.job
                    activePushJobs.add(self)
                    try {
                        debounceJobs.remove(normalized.syncKey, self)
                        pushSingleKeyLocked(normalized.syncKey)
                    } finally {
                        activePushJobs.remove(self)
                    }
                }
                debounceJobs[normalized.syncKey] = job
            }
            ReadingProgressSyncTrigger.IMMEDIATE -> {
                debounceJobs.remove(normalized.syncKey)?.cancel()
                syncScope.launch {
                    pushSingleKeyLocked(normalized.syncKey)
                }
            }
        }
    }

    /**
     * Đẩy bản ghi mới nhất của một [syncKey] lên backend dưới khóa đẩy [Mutex] theo từng sách,
     * đảm bảo thứ tự request và chỉ xóa khỏi hàng đợi nếu thành công hoặc bị từ chối vĩnh viễn (404/422).
     *
     * Không đẩy khi bản ghi thuộc tài khoản khác (giữ lại trong hàng đợi). Với bản pending "cũ"
     * ([isStalePending]) sẽ đối chiếu với server trước: nếu server đã có tiến độ mới hơn thì bỏ bản pending,
     * nếu không kéo được trạng thái server thì giữ lại trong hàng đợi thay vì đẩy mù.
     */
    private suspend fun pushSingleKeyLocked(syncKey: String) {
        if (!canPushRemote()) return
        val pushMutex = pushMutexes.computeIfAbsent(syncKey) { Mutex() }
        pushMutex.withLock {
            val latest = pendingSyncStore.get(syncKey) ?: return@withLock
            val owner = latest.ownerUserId
            if (owner != null && owner != currentUserId()) {
                logDebug("⏸️ [SYNC] Bản ghi key=$syncKey thuộc tài khoản khác, giữ lại trong hàng đợi.")
                return@withLock
            }
            if (isStalePending(latest)) {
                val remoteList = pullAllProgress(force = false).getOrNull()
                if (remoteList == null) {
                    logDebug("⚠️ [SYNC] Không kéo được trạng thái server để đối chiếu key=$syncKey, giữ lại trong hàng đợi.")
                    return@withLock
                }
                val remote = remoteList.firstOrNull { it.onlineNovelId == latest.onlineNovelId }
                if (remote != null && remote.updatedAt > latest.updatedAt) {
                    pendingSyncStore.removeIfNotNewer(syncKey, latest.updatedAt)
                    logDebug("⏭️ [SYNC] Server đã có tiến độ mới hơn cho key=$syncKey, bỏ bản pending cũ.")
                    return@withLock
                }
            }
            val result = try {
                remoteDataSource.pushProgress(latest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (result.isSuccess) {
                pendingSyncStore.removeIfNotNewer(syncKey, latest.updatedAt)
                logDebug("✅ [SYNC] Đẩy tiến độ đọc thành công cho key=$syncKey (ch.${latest.chapterNumber}, scroll=${latest.scrollTop})")
            } else {
                val error = result.exceptionOrNull()
                if (error is ReadingProgressPermanentRejectionException) {
                    // Backend trả 404 (không tìm thấy truyện/chương) hoặc 422 (dữ liệu không hợp lệ) -> bỏ khỏi hàng đợi tránh retry vô hạn
                    pendingSyncStore.removeIfNotNewer(syncKey, latest.updatedAt)
                    logDebug("⚠️ [SYNC] Backend từ chối vĩnh viễn (HTTP ${error.httpCode}) cho key=$syncKey, đã loại khỏi hàng đợi.")
                } else {
                    logDebug("⚠️ [SYNC] Đẩy tiến độ đọc tạm thất bại cho key=$syncKey, giữ lại trong hàng đợi.")
                }
            }
        }
    }

    /**
     * Lắng nghe trạng thái đăng nhập để tự động đẩy bù hàng đợi pending, kéo trạng thái mới nhất từ backend
     * khi đăng nhập và xóa cache pull khi người dùng đăng xuất.
     *
     * Khi tài khoản đổi sang người khác hoặc đăng xuất: hủy mọi debounce đang chờ và xóa tiến độ online cục bộ
     * của tài khoản cũ. Hàng đợi pending được giữ nguyên vì đã lọc theo `ownerUserId` khi đẩy.
     */
    private fun observeAuthForPendingFlush() {
        syncScope.launch {
            var lastUserId: String? = null
            authPreferencesManager.authStateFlow
                .distinctUntilChangedBy { (it as? AuthState.Authenticated)?.user?.id }
                .collect { state ->
                    val userId = (state as? AuthState.Authenticated)?.user?.id
                    val previousUserId = lastUserId
                    lastUserId = userId
                    if (previousUserId != null && previousUserId != userId) {
                        debounceJobs.values.forEach { it.cancel() }
                        debounceJobs.clear()
                        activePushJobs.forEach { it.cancel() }
                        try {
                            onlineReadingProgressRepository.clearAll()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logDebug("⚠️ [SYNC] Xóa tiến độ online của tài khoản cũ thất bại: ${e.message}")
                        }
                        clearPullCache()
                    }
                    if (state is AuthState.Authenticated) {
                        clearPullCache()
                        flushPendingSync()
                        pullAllProgress(force = true)
                    } else {
                        clearPullCache()
                    }
                }
        }
    }

    /**
     * Xóa bộ nhớ đệm của `GET /api/v1/reader/me/state` (khi đổi tài khoản hoặc đăng xuất).
     */
    private suspend fun clearPullCache() {
        pullMutex.withLock {
            cachedRemoteProgress = null
            lastPullAtMs = 0L
        }
    }

    /**
     * Lấy ID tài khoản đang đăng nhập.
     *
     * @return ID người dùng hiện tại, hoặc `null` nếu chưa đăng nhập.
     */
    private fun currentUserId(): String? {
        return (authPreferencesManager.authStateFlow.value as? AuthState.Authenticated)?.user?.id
    }

    /**
     * Kiểm tra bản pending có "cũ" không, tức không phải đang đọc liên tục (đã lâu hơn [stalePendingMs]).
     *
     * @param payload Bản ghi trong hàng đợi.
     * @return `true` nếu `updatedAt` cách đồng hồ hiện tại quá [stalePendingMs].
     */
    private fun isStalePending(payload: ReadingProgressSyncPayload): Boolean {
        return clockMs() - payload.updatedAt > stalePendingMs
    }

    private fun canPushRemote(): Boolean {
        return remoteDataSource.isConfigured && authPreferencesManager.isLoggedIn()
    }

    private fun mutexFor(syncKey: String): Mutex {
        return keyMutexes.computeIfAbsent(syncKey) { Mutex() }
    }

    private fun logDebug(message: String) {
        if (!BuildConfig.DEBUG) return
        try {
            android.util.Log.d(TAG, message)
        } catch (_: Throwable) {
            // Bỏ qua trong môi trường JVM unit test.
        }
    }

    companion object {
        private const val TAG = "PROGRESS_SYNC"

        /** Thời gian debounce mặc định khi người dùng đang lật trang/cuộn trong cùng chương (6 giây). */
        const val DEFAULT_REMOTE_DEBOUNCE_MS = 6_000L

        /** Thời gian cooldown mặc định cho `GET /api/v1/reader/me/state` để tránh gọi lặp khi chuyển màn hình (30 giây). */
        const val DEFAULT_PULL_COOLDOWN_MS = 30_000L

        /**
         * Ngưỡng tuổi của bản pending (2 phút) để coi là "cũ": bản cũ hơn ngưỡng này phải đối chiếu với server
         * trước khi đẩy, tránh ghi đè tiến độ mới hơn từ thiết bị khác.
         */
        const val DEFAULT_STALE_PENDING_MS = 120_000L

        /**
         * Tạo khóa đồng bộ nhất quán cho đầu sách: ưu tiên `online:{onlineNovelId}`,
         * fallback sang `local:{localBookId}` khi sách chưa gắn với truyện online.
         *
         * @param localBookId ID sách cục bộ trong Room (nếu có).
         * @param onlineNovelId Mã định danh truyện trên backend (nếu có).
         * @return Chuỗi khóa duy nhất đại diện cho sách.
         */
        fun buildSyncKey(localBookId: String?, onlineNovelId: String?): String {
            val cleanOnline = onlineNovelId?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanOnline != null) return "online:$cleanOnline"
            val cleanLocal = localBookId?.trim()?.takeIf { it.isNotEmpty() } ?: "unknown"
            return "local:$cleanLocal"
        }
    }
}
