package com.epubpro.core.storage.update

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Giữ trạng thái cập nhật app dùng chung cho hộp thoại và hàng "Kiểm tra cập nhật" ở tab Cá nhân.
 *
 * Mọi hàm công khai phải gọi trên Main thread. Việc tải sống theo tiến trình nên vẫn chạy khi đóng hộp thoại.
 *
 * @param repository Hỏi máy chủ và tải APK.
 * @param preferences Nơi nhớ lần nhắc kế tiếp và bản đã bỏ qua.
 * @param scope Scope chạy trên Main thread.
 * @param clockMs Đồng hồ (epoch ms).
 */
@Singleton
class AppUpdateManager internal constructor(
    private val repository: AppUpdateRepository,
    private val preferences: SharedPreferences,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long
) {
    @Inject
    constructor(@ApplicationContext context: Context, repository: AppUpdateRepository) : this(
        repository = repository,
        preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        clockMs = System::currentTimeMillis
    )

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)

    /** Trạng thái cập nhật hiện tại. */
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private val _promptVisible = MutableStateFlow(false)

    /** `true` khi cần hiện hộp thoại cập nhật. */
    val promptVisible: StateFlow<Boolean> = _promptVisible.asStateFlow()

    private var job: Job? = null
    private var lastAutoAttemptAt: Long? = null

    /**
     * Tự kiểm tra khi app ra màn hình, tối đa một lần mỗi ngày. Lỗi mạng thì im lặng và thử lại sau một giờ.
     * Không báo lại bản đã chọn "Bỏ qua", trừ khi máy chủ không còn hỗ trợ bản đang cài.
     */
    fun checkIfDue() {
        val now = clockMs()
        val attemptedRecently = lastAutoAttemptAt?.let { now - it in 0 until RETRY_INTERVAL_MS } ?: false
        // Giờ hẹn quá xa nghĩa là đồng hồ máy từng bị chỉnh sai; coi như đã tới hạn.
        val waitMs = preferences.getLong(KEY_NEXT_CHECK_AT, 0L) - now
        if (attemptedRecently || waitMs in 1..CHECK_INTERVAL_MS || isBusy()) return
        lastAutoAttemptAt = now
        check(isManual = false)
    }

    /** Kiểm tra ngay theo yêu cầu người dùng, báo cả khi không có bản mới hoặc khi lỗi. Đang bận thì bỏ qua. */
    fun checkNow() {
        if (!isBusy()) check(isManual = true)
    }

    /** Tải bản mới, hoặc tải lại sau khi lỗi. Tải xong thì trạng thái thành [AppUpdateState.Ready]. */
    fun download() {
        val update = when (val current = _state.value) {
            is AppUpdateState.Available -> current.update
            is AppUpdateState.DownloadFailed -> current.update
            else -> return
        }
        _state.value = AppUpdateState.Downloading(update, 0)
        job = scope.launch {
            _state.value = try {
                val file = repository.download(update) { percent ->
                    // Gọi từ luồng tải: chỉ cập nhật khi vẫn đang tải, để không đè lên trạng thái sau khi hủy.
                    val current = _state.value
                    if (current is AppUpdateState.Downloading) {
                        _state.compareAndSet(current, current.copy(percent = percent))
                    }
                }
                AppUpdateState.Ready(update, file)
            } catch (error: AppUpdateException) {
                AppUpdateState.DownloadFailed(update, error.reason)
            }
        }
    }

    /** Dừng tải và quay về lúc chưa tải. */
    fun cancelDownload() {
        val current = _state.value as? AppUpdateState.Downloading ?: return
        job?.cancel()
        _state.value = AppUpdateState.Available(current.update)
    }

    /**
     * Lấy file APK để mở trình cài đặt. Hệ thống có thể đã dọn bộ nhớ đệm, khi đó quay về lúc chưa tải.
     *
     * @return File sẵn sàng cài, hoặc `null` nếu chưa tải xong hay file không còn.
     */
    fun fileToInstall(): File? {
        val ready = _state.value as? AppUpdateState.Ready ?: return null
        if (ready.file.isFile) return ready.file
        _state.value = AppUpdateState.Available(ready.update)
        return null
    }

    /** Mở lại hộp thoại cho bản mới đang chờ. Không làm gì nếu chưa có bản mới. */
    fun showPrompt() {
        if (_state.value.hasUpdate) _promptVisible.value = true
    }

    /** Đóng hộp thoại và nhắc lại sau một ngày. Đang tải thì chỉ ẩn đi, việc tải vẫn tiếp tục. */
    fun remindLater() {
        _promptVisible.value = false
        if (_state.value !is AppUpdateState.Downloading) scheduleNextCheck()
    }

    /** Đóng hộp thoại và không tự báo lại bản này nữa; vẫn thấy khi bấm kiểm tra ở tab Cá nhân. */
    fun skipThisVersion() {
        val update = (_state.value as? AppUpdateState.Available)?.update ?: return
        preferences.edit().putLong(KEY_SKIPPED_CODE, update.versionCode).apply()
        remindLater()
    }

    /**
     * Hỏi máy chủ và cập nhật trạng thái.
     *
     * @param isManual `true` nếu người dùng bấm, khi đó báo cả lỗi và bản đã bỏ qua.
     */
    private fun check(isManual: Boolean) {
        val previous = _state.value
        _state.value = AppUpdateState.Checking
        job = scope.launch {
            try {
                val update = repository.checkLatest()
                when {
                    update == null -> {
                        scheduleNextCheck()
                        _state.value = AppUpdateState.UpToDate
                        repository.clearDownloads()
                    }
                    isManual || update.isRequired || update.versionCode != skippedCode() -> {
                        // Chưa hẹn lần sau: tới khi người dùng trả lời, mở lại app vẫn phải báo.
                        _state.value = AppUpdateState.Available(update)
                        _promptVisible.value = true
                    }
                    else -> {
                        scheduleNextCheck()
                        _state.value = AppUpdateState.Available(update)
                    }
                }
            } catch (error: AppUpdateException) {
                _state.value = if (isManual) AppUpdateState.CheckFailed(error.reason) else previous
            }
        }
    }

    /** Hẹn lần tự kiểm tra kế tiếp sau một ngày. */
    private fun scheduleNextCheck() {
        preferences.edit().putLong(KEY_NEXT_CHECK_AT, clockMs() + CHECK_INTERVAL_MS).apply()
    }

    /** Mã phiên bản đã chọn "Bỏ qua", `0` nếu chưa có. */
    private fun skippedCode(): Long = preferences.getLong(KEY_SKIPPED_CODE, 0L)

    /** `true` khi đang hỏi máy chủ, đang tải, hoặc đã có file chờ cài. */
    private fun isBusy(): Boolean = when (_state.value) {
        is AppUpdateState.Checking, is AppUpdateState.Downloading, is AppUpdateState.Ready -> true
        else -> _promptVisible.value
    }

    private companion object {
        const val PREFS_NAME = "app_update_prefs"
        const val KEY_NEXT_CHECK_AT = "next_check_at"
        const val KEY_SKIPPED_CODE = "skipped_version_code"
        val CHECK_INTERVAL_MS = TimeUnit.DAYS.toMillis(1)
        val RETRY_INTERVAL_MS = TimeUnit.HOURS.toMillis(1)
    }
}

/** `true` khi trạng thái có một bản mới để hiện trong hộp thoại. */
val AppUpdateState.hasUpdate: Boolean
    get() = this is AppUpdateState.Available || this is AppUpdateState.Downloading ||
        this is AppUpdateState.Ready || this is AppUpdateState.DownloadFailed
