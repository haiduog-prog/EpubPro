package com.epubpro.core.storage.sync

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.BookVoiceCastStore
import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.core.storage.worker.LibrarySyncScheduler
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.repository.LibrarySyncCoordinator
import com.epubpro.domain.repository.LibrarySyncStatus
import com.epubpro.domain.repository.ListeningOffer
import com.epubpro.domain.repository.ListeningPlaceRepository
import com.epubpro.domain.repository.OpenListeningSession
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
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
    private val listeningKind: ListeningSyncKind,
    voiceKind: VoiceProfileSyncKind,
    castKind: VoiceCastSyncKind,
    private val places: ListeningPlaceRepository,
    private val profiles: BookVoiceProfileStore,
    private val casts: BookVoiceCastStore,
    private val openSession: OpenListeningSession,
    private val scheduler: LibrarySyncScheduler
) : LibrarySyncCoordinator, SyncCursorStore {
    private val prefs = context.getSharedPreferences("library_sync", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val engine = LibrarySyncEngine(
        dao = dao,
        api = api,
        kinds = listOf(listeningKind, voiceKind, castKind),
        cursors = this,
        deviceId = deviceId(),
        deviceName = deviceName(),
        onKindSkipped = { kind, error -> Log.w(TAG, "Bỏ qua loại $kind: ${error.javaClass.simpleName}") }
    )

    @Volatile
    private var lastAttemptAt = 0L

    /** Máy chủ trả lời là không có API này; lâu lâu mới hỏi lại, trừ khi người dùng bấm. */
    @Volatile
    private var isUnsupported = false

    @Volatile
    private var isLastFailed = false

    private val _status = MutableStateFlow(restingStatus())
    override val status: StateFlow<LibrarySyncStatus> = _status.asStateFlow()

    override val arrivedPlaces: SharedFlow<String> = listeningKind.arrivals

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
            merge(listening.drop(1), places.observeAll().drop(1), profiles.profiles.drop(1), casts.changes.drop(1))
                // Áp dụng dữ liệu nhận được cũng phát ở đây; sổ đã khớp nên không gửi lại gì.
                .debounce {
                    // Đang nghe thì chỗ nghe đổi liên tục: gửi thưa ra; tạm dừng là gửi ngay.
                    val sinceLast = System.currentTimeMillis() - lastAttemptAt
                    if (isSpeaking) (WHILE_LISTENING_MS - sinceLast).coerceIn(CHANGE_SETTLE_MS, WHILE_LISTENING_MS)
                    else CHANGE_SETTLE_MS
                }
                .collect { if (canSync() && !isUnsupported && hasLocalChanges()) syncNow() }
        }
    }

    override fun requestSync(isUserRequest: Boolean) {
        val now = System.currentTimeMillis()
        val cooldown = if (isUnsupported) UNSUPPORTED_RETRY_MS else PULL_COOLDOWN_MS
        if (!isUserRequest && now - lastAttemptAt in 0 until cooldown) return
        scope.launch { syncNow() }
    }

    /**
     * Đồng bộ và đợi xong.
     *
     * @return `false` khi chưa tới được máy chủ và nên thử lại.
     */
    suspend fun syncNow(): Boolean = syncMutex.withLock {
        val ownerId = ownerToSync() ?: run {
            _status.value = restingStatus()
            return true
        }
        lastAttemptAt = System.currentTimeMillis()
        _status.value = LibrarySyncStatus.Syncing
        val isDone = try {
            engine.sync(ownerId)
            isUnsupported = false
            isLastFailed = false
            prefs.edit { putLong(KEY_LAST_SYNC_AT, System.currentTimeMillis()) }
            true
        } catch (error: CancellationException) {
            _status.value = restingStatus()
            throw error
        } catch (error: LibrarySyncEngine.SyncTransportException) {
            isUnsupported = (error.cause as? HttpException)?.code() in UNSUPPORTED_CODES
            isLastFailed = !isUnsupported
            isUnsupported
        } catch (error: Exception) {
            Log.w(TAG, "Đồng bộ dừng giữa chừng: ${error.javaClass.simpleName}")
            isLastFailed = true
            false
        }
        _status.value = restingStatus()
        // App có thể bị tắt trước khi có mạng lại: nhờ WorkManager gửi nốt.
        if (!isDone) scheduler.retryWhenOnline()
        isDone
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

    /**
     * Mã của máy này đối với máy chủ. Lấy từ mã Android cấp riêng cho app trên từng máy rồi băm, nên không đi theo khi
     * chuyển dữ liệu sang máy mới và không lộ mã gốc.
     *
     * @return Mã 32 ký tự hex.
     */
    @SuppressLint("HardwareIds")
    private fun deviceId(): String = SyncBooks.sha256(
        "epubpro-sync:" + Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
    )

    /**
     * Tên máy hiện cho người dùng ở máy kia, ví dụ "Galaxy S25 Ultra" thay vì mã "SM-S938B".
     *
     * @return Tên người dùng đặt trong Cài đặt, hoặc mã máy khi không có.
     */
    private fun deviceName(): String =
        (Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() }
            ?: Build.MODEL.orEmpty()).take(MAX_DEVICE_NAME)

    private companion object {
        const val TAG = "LibrarySync"
        const val KEY_ENABLED = "enabled"
        const val KEY_OWNER = "data_owner"
        const val KEY_LAST_SYNC_AT = "last_sync_at"
        const val KEY_CURSOR_PREFIX = "cursor_"
        const val MAX_DEVICE_NAME = 80

        /** Đợi người dùng chỉnh xong, ví dụ kéo thanh tốc độ. */
        const val CHANGE_SETTLE_MS = 3_000L

        /** Khoảng cách giữa hai lần gửi khi đang nghe. */
        const val WHILE_LISTENING_MS = 60_000L

        /** Mở nhanh vài sách liền nhau chỉ kéo một lần. */
        const val PULL_COOLDOWN_MS = 15_000L

        const val UNSUPPORTED_RETRY_MS = 60 * 60_000L

        val UNSUPPORTED_CODES = setOf(404, 405)
    }
}
