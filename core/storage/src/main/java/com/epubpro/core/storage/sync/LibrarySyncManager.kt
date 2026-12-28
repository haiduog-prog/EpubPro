package com.epubpro.core.storage.sync

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.worker.LibrarySyncScheduler
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.repository.LibrarySyncCoordinator
import com.epubpro.domain.repository.LibrarySyncReport
import com.epubpro.domain.repository.LibrarySyncStatus
import com.epubpro.domain.repository.ListeningOffer
import com.epubpro.domain.repository.OpenListeningSession
import com.epubpro.domain.repository.OtherDeviceBook
import com.epubpro.domain.repository.RefusedSyncItem
import com.epubpro.domain.repository.SyncDataType
import com.epubpro.domain.repository.SyncRefusal
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Quyết định khi nào đồng bộ và với tài khoản nào; việc so và gộp nằm ở [LibrarySyncEngine].
 *
 * Dữ liệu trên máy thuộc về tài khoản đồng bộ đầu tiên. Đăng nhập tài khoản khác thì dừng lại hỏi, để chỗ nghe và
 * giọng của người này không lẫn sang người kia.
 */
@Singleton
class LibrarySyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val auth: AuthPreferencesManager,
    private val dao: LibrarySyncDao,
    api: LibrarySyncApi,
    private val kinds: SyncKinds,
    device: SyncDevice,
    private val openSession: OpenListeningSession,
    private val scheduler: LibrarySyncScheduler,
    private val books: SyncBooks
) : LibrarySyncCoordinator, SyncCursorStore {
    private val prefs = context.getSharedPreferences("library_sync", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val refusedItems = RefusedItemPreferences(prefs)

    /** Các loại không đọc hay ghi được trên máy ở lượt đang chạy. */
    private val skippedKinds = mutableSetOf<String>()

    private val engine = LibrarySyncEngine(
        dao = dao,
        api = api,
        kinds = kinds.all,
        cursors = this,
        refused = refusedItems,
        doubts = DoubtfulItemPreferences(prefs),
        deviceId = device.id,
        deviceName = device.name,
        isCurrentOwner = { it == userId(auth.authStateFlow.value) && canSync() },
        onKindSkipped = { kind, error ->
            skippedKinds += kind
            Log.w(TAG, "Bỏ qua loại $kind: ${error.javaClass.simpleName}")
        }
    )

    @Volatile
    private var lastAttemptAt = 0L

    /** Lần gần nhất so dữ liệu trên máy với sổ, kể cả khi không có gì để gửi. */
    @Volatile
    private var lastCheckAt = 0L

    /** Máy chủ trả lời là không có API này; lâu lâu mới hỏi lại, trừ khi người dùng bấm. */
    @Volatile
    private var isUnsupported = false

    @Volatile
    private var isLastFailed = false

    private val _status = MutableStateFlow(restingStatus())
    override val status: StateFlow<LibrarySyncStatus> = _status.asStateFlow()

    private val _report = MutableStateFlow(LibrarySyncReport())
    override val report: StateFlow<LibrarySyncReport> = _report.asStateFlow()

    override val arrivedPlaces: SharedFlow<String> = kinds.listening.arrivals

    override val arrivedReading: SharedFlow<ReadingProgress> = kinds.reading.arrivals

    @OptIn(ExperimentalCoroutinesApi::class)
    override val otherDeviceBooks: Flow<List<OtherDeviceBook>> = _status
        .map { if (canSync()) userId(auth.authStateFlow.value) else null }
        .distinctUntilChanged()
        .flatMapLatest { ownerId -> ownerId?.let(kinds.shelf::observeElsewhere) ?: flowOf(emptyList()) }

    @OptIn(FlowPreview::class)
    override fun start() {
        scope.launch {
            auth.authStateFlow.map { userId(it) }.distinctUntilChanged().collect {
                _status.value = restingStatus()
                if (it != null) requestSync(isUserRequest = true)
            }
        }
        scope.launch {
            var isSpeaking = false
            val listening = openSession.isSpeaking.distinctUntilChanged().onEach { isSpeaking = it }
            merge(listening.drop(1).map { false }, kinds.changes())
                .debounce { isPageTurn ->
                    // Đang nghe hay đang lật trang thì chỗ nghe, chỗ đọc đổi liên tục: gửi thưa ra; tạm dừng hoặc rời
                    // app là gửi ngay.
                    val sinceLast = System.currentTimeMillis() - maxOf(lastAttemptAt, lastCheckAt)
                    if (isSpeaking || isPageTurn) (FREQUENT_CHANGE_MS - sinceLast).coerceIn(CHANGE_SETTLE_MS, FREQUENT_CHANGE_MS)
                    else CHANGE_SETTLE_MS
                }
                .collect { sendIfChanged() }
        }
    }

    override fun requestSync(isUserRequest: Boolean) {
        val now = System.currentTimeMillis()
        val cooldown = if (isUnsupported) UNSUPPORTED_RETRY_MS else PULL_COOLDOWN_MS
        if (!isUserRequest && now - lastAttemptAt in 0 until cooldown) return
        scope.launch { syncNow() }
    }

    override fun sendPendingChanges() {
        scope.launch { sendIfChanged() }
    }

    /** Đồng bộ khi trên máy có thứ chưa gửi. */
    private suspend fun sendIfChanged() {
        lastCheckAt = System.currentTimeMillis()
        if (canSync() && !isUnsupported && hasLocalChanges()) syncNow()
    }

    /**
     * Đồng bộ và đợi xong.
     *
     * @return `false` khi chưa tới được máy chủ và nên thử lại.
     */
    suspend fun syncNow(): Boolean = syncMutex.withLock {
        val ownerId = ownerToSync() ?: run {
            _report.value = LibrarySyncReport()
            _status.value = restingStatus()
            return true
        }
        lastAttemptAt = System.currentTimeMillis()
        skippedKinds.clear()
        var isAllSent = false
        _status.value = LibrarySyncStatus.Syncing
        val isDone = try {
            isAllSent = whileOwner(ownerId, auth.authStateFlow.map(::userId)) { engine.sync(ownerId) }
            isUnsupported = false
            isLastFailed = false
            prefs.edit { putLong(KEY_LAST_SYNC_AT, System.currentTimeMillis()) }
            true
        } catch (error: CancellationException) {
            _status.value = restingStatus()
            currentCoroutineContext().ensureActive()
            // Chỉ lượt của tài khoản cũ bị hủy; lượt của tài khoản mới do nơi theo dõi đăng nhập gọi.
            _report.value = LibrarySyncReport()
            return true
        } catch (error: LibrarySyncEngine.SyncTransportException) {
            isUnsupported = (error.cause as? HttpException)?.code() in UNSUPPORTED_CODES
            isLastFailed = !isUnsupported
            isUnsupported
        } catch (error: Exception) {
            Log.w(TAG, "Đồng bộ dừng giữa chừng: ${error.javaClass.simpleName}")
            isLastFailed = true
            false
        }
        _report.value = makeReport(ownerId, isAllSent)
        _status.value = restingStatus()
        // App có thể bị tắt trước khi có mạng lại: nhờ WorkManager gửi nốt.
        if (!isDone) scheduler.retryWhenOnline()
        isDone
    }

    /**
     * Gom những gì chưa sang được máy chủ sau một lượt đồng bộ.
     *
     * @param ownerId Tài khoản.
     * @param isAllSent `true` khi lượt vừa rồi đã gửi hết, khỏi phải so lại toàn bộ dữ liệu.
     * @return Báo cáo cho người dùng; không đọc được phần nào thì bỏ phần đó.
     */
    private suspend fun makeReport(ownerId: String, isAllSent: Boolean): LibrarySyncReport {
        val skipped = skippedKinds.mapNotNullTo(mutableSetOf(), SyncDataType::of)
        val refused = refusedItems.refusedOf(ownerId)
        return try {
            val waiting = if (isAllSent) emptyMap() else engine.waitingCounts(ownerId)
            val shelf = if (refused.isEmpty()) null else books.shelf()
            LibrarySyncReport(
                waiting = waiting.mapNotNull { (kind, count) -> SyncDataType.of(kind)?.let { it to count } }.toMap(),
                refused = refused.mapNotNull { item ->
                    SyncDataType.of(item.kind)?.let {
                        RefusedSyncItem(it, shelf?.titleOf(item.itemId), refusalOf(item.reason))
                    }
                }.sortedWith(compareBy({ it.type }, { it.bookTitle.orEmpty() })),
                unreadable = skipped
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Không lập được báo cáo đồng bộ: ${error.javaClass.simpleName}")
            LibrarySyncReport(unreadable = skipped)
        }
    }

    override fun setEnabled(isEnabled: Boolean) {
        prefs.edit { putBoolean(KEY_ENABLED, isEnabled) }
        _status.value = restingStatus()
        if (isEnabled) requestSync(isUserRequest = true)
    }

    override fun useDataForCurrentAccount() {
        val current = userId(auth.authStateFlow.value) ?: return
        prefs.edit { putString(KEY_OWNER, current) }
        _status.value = restingStatus()
        requestSync(isUserRequest = true)
    }

    override fun observeOffer(bookId: String): Flow<ListeningOffer?> =
        dao.observeOffer(bookId).map { offer -> offer?.let { ListeningOffer(it.toPlace(), it.deviceName) } }

    override fun dismissOffer(bookId: String) {
        scope.launch { dao.deleteOffers(listOf(bookId)) }
    }

    override fun cursorOf(ownerId: String): Long = prefs.getLong(KEY_CURSOR_PREFIX + ownerId, 0L)

    override fun saveCursor(ownerId: String, cursor: Long) =
        prefs.edit { putLong(KEY_CURSOR_PREFIX + ownerId, cursor) }

    /**
     * Kiểm tra trên máy có gì chưa gửi.
     *
     * @return `true` khi có; `false` cả khi không đọc được sổ.
     */
    private suspend fun hasLocalChanges(): Boolean = syncMutex.withLock {
        val ownerId = ownerToSync() ?: return false
        try {
            engine.hasLocalChanges(ownerId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Không so được dữ liệu trên máy: ${error.javaClass.simpleName}")
            false
        }
    }

    /**
     * Kiểm tra được phép đồng bộ lúc này không.
     *
     * @return `true` khi đang bật, đã đăng nhập và dữ liệu trên máy thuộc tài khoản này.
     */
    private fun canSync(): Boolean = blockingStatus() == null

    /**
     * Lấy tài khoản để đồng bộ, gắn dữ liệu trên máy với tài khoản này nếu chưa gắn với ai.
     *
     * @return Tài khoản, `null` khi chưa được phép đồng bộ.
     */
    private fun ownerToSync(): String? {
        if (!canSync()) return null
        val current = userId(auth.authStateFlow.value) ?: return null
        if (prefs.getString(KEY_OWNER, null) == null) prefs.edit { putString(KEY_OWNER, current) }
        return current
    }

    /**
     * Tính tình trạng khi không có gì đang chạy.
     *
     * @return Tình trạng để hiện cho người dùng.
     */
    private fun restingStatus(): LibrarySyncStatus = blockingStatus()
        ?: if (isUnsupported) LibrarySyncStatus.Unsupported
        else LibrarySyncStatus.Idle(prefs.getLong(KEY_LAST_SYNC_AT, 0L), isLastFailed)

    /**
     * Tìm lý do không được đồng bộ.
     *
     * @return Lý do, `null` khi được phép.
     */
    private fun blockingStatus(): LibrarySyncStatus? {
        val current = userId(auth.authStateFlow.value)
        val owner = prefs.getString(KEY_OWNER, null)
        return when {
            !prefs.getBoolean(KEY_ENABLED, true) -> LibrarySyncStatus.Off
            current == null -> LibrarySyncStatus.SignedOut
            owner != null && owner != current -> LibrarySyncStatus.OtherAccount
            else -> null
        }
    }

    /**
     * Lấy ID tài khoản.
     *
     * @param state Trạng thái đăng nhập.
     * @return ID, `null` khi chưa đăng nhập.
     */
    private fun userId(state: AuthState): String? = (state as? AuthState.Authenticated)?.user?.id

    private companion object {
        const val TAG = "LibrarySync"
        const val KEY_ENABLED = "enabled"
        const val KEY_OWNER = "data_owner"
        const val KEY_LAST_SYNC_AT = "last_sync_at"
        const val KEY_CURSOR_PREFIX = "cursor_"

        /** Đợi người dùng chỉnh xong, ví dụ kéo thanh tốc độ. */
        const val CHANGE_SETTLE_MS = 3_000L

        /** Khoảng cách giữa hai lần gửi khi đang nghe hoặc đang lật trang. */
        const val FREQUENT_CHANGE_MS = 60_000L

        /** Mở nhanh vài sách liền nhau chỉ kéo một lần. */
        const val PULL_COOLDOWN_MS = 15_000L

        const val UNSUPPORTED_RETRY_MS = 60 * 60_000L

        val UNSUPPORTED_CODES = setOf(404, 405)

        /**
         * Đổi lý do của máy chủ sang lý do cho người dùng.
         *
         * @param reason Lý do máy chủ trả về.
         * @return Lý do tương ứng.
         */
        fun refusalOf(reason: String): SyncRefusal = when (reason) {
            "too_large" -> SyncRefusal.TOO_LARGE
            "too_many" -> SyncRefusal.TOO_MANY
            else -> SyncRefusal.UNKNOWN
        }
    }
}

/**
 * Làm một việc dưới tên một tài khoản và hủy ngay, kể cả request đang chạy, khi máy sang tài khoản khác.
 *
 * @param ownerId Tài khoản của việc này.
 * @param currentOwner ID tài khoản đang đăng nhập.
 * @param work Việc cần làm.
 * @return Kết quả của [work].
 * @throws LibrarySyncEngine.OwnerChangedException Khi tài khoản đổi trước khi xong.
 */
internal suspend fun <T> whileOwner(ownerId: String, currentOwner: Flow<String?>, work: suspend () -> T): T = coroutineScope {
    val watcher = launch {
        currentOwner.first { it != ownerId }
        this@coroutineScope.cancel(LibrarySyncEngine.OwnerChangedException())
    }
    work().also { watcher.cancel() }
}
