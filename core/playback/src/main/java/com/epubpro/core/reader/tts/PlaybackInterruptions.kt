package com.epubpro.core.reader.tts

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.epubpro.core.storage.TtsPreferencesManager
import com.epubpro.domain.model.TtsPlayerState
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Nhận ra lần nghe bị máy tắt giữa chừng, để chỉ người dùng cách cho app chạy nền.
 *
 * Trong lúc đọc, app gửi hệ thống một dấu "đang nghe". Khi tiến trình bị tắt, Android 11 trở lên giữ dấu này
 * cùng lý do tắt, nên lần mở sau biết chắc có đang nghe hay không mà không cần tự ghi trạng thái ra đĩa.
 *
 * @param context Context của ứng dụng.
 * @param preferences Nơi nhớ lần đã báo.
 */
@Singleton
class PlaybackInterruptions @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: TtsPreferencesManager
) {
    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private var isMarked = false

    /**
     * Cập nhật dấu "đang nghe" theo trạng thái phát. Gọi trên Main thread của [TtsService].
     *
     * @param state Trạng thái phát mới nhất.
     */
    internal fun update(state: TtsPlayerState) {
        val isPlaying = TtsWakeLockPolicy.shouldHold(state)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || isPlaying == isMarked) return
        isMarked = isPlaying
        activityManager.setProcessStateSummary(if (isPlaying) PLAYING_MARK else null)
    }

    /**
     * Tìm lần nghe gần nhất bị máy tắt giữa chừng mà chưa báo. Gọi ngoài Main thread.
     *
     * @return Lúc bị tắt (epoch ms), hoặc `null` nếu không có hoặc máy chạy Android cũ hơn 11.
     */
    fun findLatest(): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val lastExit = activityManager.getHistoricalProcessExitReasons(null, 0, 0)
            .firstOrNull { it.processName == context.packageName }
            ?: return null
        return lastExit.timestamp.takeIf {
            it > preferences.acknowledgedInterruptionAt && isCutOff(lastExit.reason, lastExit.processStateSummary)
        }
    }

    /**
     * Nhớ là đã báo, để không báo lại cùng một lần.
     *
     * @param interruptedAt Lúc bị tắt đã báo.
     */
    fun acknowledge(interruptedAt: Long) {
        preferences.acknowledgedInterruptionAt = interruptedAt
    }

    internal companion object {
        val PLAYING_MARK = "tts-playing".toByteArray()

        /**
         * Xét một lần tiến trình kết thúc có phải do máy tắt khi đang nghe hay không. Không tính app tự lỗi, và
         * không tính lần người dùng buộc dừng hoặc cài bản mới.
         *
         * @param reason Lý do trong [ApplicationExitInfo].
         * @param mark Dấu app để lại trước khi bị tắt.
         * @return `true` nếu máy đã ngắt lần nghe.
         */
        fun isCutOff(reason: Int, mark: ByteArray?): Boolean = PLAYING_MARK.contentEquals(mark) && when (reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_SIGNALED,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
            ApplicationExitInfo.REASON_FREEZER,
            ApplicationExitInfo.REASON_OTHER -> true
            else -> false
        }
    }
}
