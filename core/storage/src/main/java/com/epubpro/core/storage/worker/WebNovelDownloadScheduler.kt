package com.epubpro.core.storage.worker

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.epubpro.core.webnovel.CrawlStopReason
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Trạng thái một tác vụ tải truyện web, đã tách khỏi kiểu của WorkManager cho tầng UI. */
sealed interface WebNovelDownloadState {
    /**
     * Đang tải.
     *
     * @property downloaded Số chương đã tải.
     * @property max Số chương tối đa.
     * @property waitingForNetwork Tác vụ đang chờ kết nối Internet.
     * @property coolingDown Trang nguồn đang hạn chế, tác vụ tạm nghỉ và sẽ tự tải tiếp.
     * @property readableBookId ID sách khi đã có đủ vài chương đầu để mở đọc ngay, null nếu chưa.
     */
    data class Running(
        val downloaded: Int,
        val max: Int,
        val waitingForNetwork: Boolean = false,
        val readableBookId: String? = null,
        val coolingDown: Boolean = false
    ) : WebNovelDownloadState

    /**
     * Hoàn tất.
     *
     * @property bookId ID sách trong thư viện.
     * @property newChapters Số chương mới được thêm (0 nếu truyện chưa ra chương mới).
     * @property interrupted Tác vụ đã lưu một phần trước khi bị gián đoạn.
     * @property failedUrl Trang không tải hoặc bóc tách được.
     * @property loginRequired true nếu dừng vì trang chỉ cho khách đọc phần đầu chương.
     */
    data class Succeeded(
        val bookId: String,
        val newChapters: Int,
        val interrupted: Boolean = false,
        val failedUrl: String? = null,
        val loginRequired: Boolean = false
    ) : WebNovelDownloadState

    /** Thất bại hoặc bị hủy. */
    data object Failed : WebNovelDownloadState

    /**
     * Tác vụ thất bại tại trang nguồn cụ thể.
     *
     * @property url Trang lỗi.
     * @property loginRequired true nếu trang chỉ cho khách đọc phần đầu chương, cần đăng nhập trên trang.
     */
    data class FailedAt(val url: String, val loginRequired: Boolean = false) : WebNovelDownloadState
}

/**
 * Lập lịch tải truyện từ web thành EPUB bằng WorkManager.
 */
@Singleton
class WebNovelDownloadScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {
    /**
     * Đưa tác vụ tải truyện mới vào hàng đợi; cùng một URL bắt đầu chỉ chạy một tác vụ tại một thời điểm.
     *
     * @param startUrl URL chương đầu tiên (http/https).
     * @param maxChapters Số chương tối đa cần tải.
     * @param title Tên truyện người dùng nhập, null để tự đoán.
     * @param userAgent User-Agent của WebView để cookie chống bot còn hiệu lực, null để dùng mặc định.
     * @return ID tác vụ WorkManager.
     * @throws IllegalArgumentException Nếu URL không phải http/https.
     */
    fun enqueue(startUrl: String, maxChapters: Int, title: String?, userAgent: String? = null): UUID {
        require(startUrl.startsWith("http://") || startUrl.startsWith("https://")) { "URL không hợp lệ" }
        return enqueueRequest(
            uniqueName = "${WebNovelDownloadWorker.TAG}_$startUrl",
            input = workDataOf(
                WebNovelDownloadWorker.KEY_START_URL to startUrl,
                WebNovelDownloadWorker.KEY_MAX_CHAPTERS to maxChapters,
                WebNovelDownloadWorker.KEY_TITLE to title,
                WebNovelDownloadWorker.KEY_USER_AGENT to userAgent
            )
        )
    }

    /**
     * Đưa tác vụ tải thêm chương cho truyện web đã lưu; mỗi sách chỉ chạy một tác vụ tại một thời điểm.
     *
     * @param bookId ID sách đã lưu từ web.
     * @param maxChapters Số chương mới tối đa.
     * @param skipCooldown true khi người dùng chủ động yêu cầu: bỏ thời gian nghỉ của tác vụ đang chờ.
     * @return ID tác vụ WorkManager (tác vụ đang chạy nếu đã có).
     */
    fun enqueueAppend(bookId: String, maxChapters: Int, skipCooldown: Boolean = false): UUID = enqueueRequest(
        uniqueName = "${WebNovelDownloadWorker.TAG}_append_$bookId",
        input = workDataOf(
            WebNovelDownloadWorker.KEY_APPEND_BOOK_ID to bookId,
            WebNovelDownloadWorker.KEY_MAX_CHAPTERS to maxChapters
        ),
        skipCooldown = skipCooldown
    )

    /**
     * Theo dõi trạng thái một tác vụ.
     *
     * @param workId ID tác vụ.
     * @return Luồng trạng thái; kết thúc ở [WebNovelDownloadState.Succeeded] hoặc [WebNovelDownloadState.Failed].
     */
    fun observe(workId: UUID): Flow<WebNovelDownloadState> =
        WorkManager.getInstance(context).getWorkInfoByIdFlow(workId).map { info ->
            when (info?.state) {
                WorkInfo.State.SUCCEEDED -> info.outputData.getString(WebNovelDownloadWorker.KEY_BOOK_ID)
                    ?.let {
                        val reason = info.outputData.getString(WebNovelDownloadWorker.KEY_STOP_REASON)
                        WebNovelDownloadState.Succeeded(
                            it, info.outputData.getInt(WebNovelDownloadWorker.KEY_CHAPTER_COUNT, 0),
                            CrawlStopReason.entries.any { entry -> entry.name == reason && entry.isInterruption },
                            info.outputData.getString(WebNovelDownloadWorker.KEY_FAILED_URL),
                            loginRequired = reason == CrawlStopReason.LOGIN_REQUIRED.name
                        )
                    }
                    ?: WebNovelDownloadState.Failed
                WorkInfo.State.FAILED -> info.outputData.getString(WebNovelDownloadWorker.KEY_FAILED_URL)?.let {
                    val loginRequired = info.outputData.getString(WebNovelDownloadWorker.KEY_STOP_REASON) == CrawlStopReason.LOGIN_REQUIRED.name
                    WebNovelDownloadState.FailedAt(it, loginRequired)
                } ?: WebNovelDownloadState.Failed
                WorkInfo.State.CANCELLED, null -> WebNovelDownloadState.Failed
                else -> WebNovelDownloadState.Running(
                    downloaded = info.progress.getInt(WebNovelDownloadWorker.KEY_CHAPTER_COUNT, 0),
                    max = info.progress.getInt(WebNovelDownloadWorker.KEY_MAX_CHAPTERS, 0),
                    waitingForNetwork = info.state == WorkInfo.State.ENQUEUED && !hasInternet(),
                    readableBookId = info.progress.getString(WebNovelDownloadWorker.KEY_BOOK_ID)?.takeIf {
                        info.progress.getInt(WebNovelDownloadWorker.KEY_PUBLISHED_COUNT, 0) >= MIN_READABLE_CHAPTERS
                    } ?: info.progress.getString(WebNovelDownloadWorker.KEY_BOOK_ID)?.takeIf { isCoolingDown(info) },
                    coolingDown = isCoolingDown(info)
                )
            }
        }

    /**
     * Kiểm tra tác vụ đang tạm nghỉ.
     *
     * @param info Thông tin tác vụ.
     * @return true nếu trang nguồn đang hạn chế và tác vụ đang nghỉ.
     */
    private fun isCoolingDown(info: WorkInfo): Boolean =
        info.state == WorkInfo.State.RUNNING && info.progress.getBoolean(WebNovelDownloadWorker.KEY_COOLING_DOWN, false)

    /**
     * Kiểm tra mạng đang có khả năng truy cập Internet để thông báo khi tác vụ phải chờ.
     *
     * @return true nếu mạng đã được hệ thống xác nhận có Internet.
     */
    private fun hasInternet(): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * Hủy tác vụ tải.
     *
     * @param workId ID tác vụ.
     */
    fun cancel(workId: UUID) {
        WorkManager.getInstance(context).cancelWorkById(workId)
    }

    /**
     * Tạo và đưa request vào hàng đợi duy nhất; nếu đã có tác vụ cùng tên đang chạy thì trả về ID của tác vụ đó.
     *
     * @param uniqueName Tên duy nhất.
     * @param input Dữ liệu đầu vào worker.
     * @param skipCooldown true để thay tác vụ đang tạm nghỉ bằng tác vụ chạy ngay.
     * @return ID tác vụ.
     */
    private fun enqueueRequest(uniqueName: String, input: androidx.work.Data, skipCooldown: Boolean = false): UUID {
        val workManager = WorkManager.getInstance(context)
        workManager.getWorkInfosForUniqueWork(uniqueName).get()
            .firstOrNull { !it.state.isFinished && !(skipCooldown && isCoolingDown(it)) }
            ?.let { return it.id }
        val request = OneTimeWorkRequestBuilder<WebNovelDownloadWorker>()
            .setInputData(input)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            // Chạy lại sau khi tiến trình bị dừng hoặc mất mạng càng sớm càng tốt.
            .setBackoffCriteria(BackoffPolicy.LINEAR, RESTART_DELAY_SECONDS, TimeUnit.SECONDS)
            .addTag(WebNovelDownloadWorker.TAG)
            .build()
        workManager.enqueueUniqueWork(uniqueName, if (skipCooldown) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
        return request.id
    }

    private companion object {
        /** Đủ chương để Reader mở ở chương 1 mà chưa kích hoạt tự tải tiếp (còn 2 chương chưa đọc). */
        const val MIN_READABLE_CHAPTERS = 4

        /** Thời gian chờ trước khi chạy lại tác vụ bị gián đoạn. */
        const val RESTART_DELAY_SECONDS = 10L
    }
}
