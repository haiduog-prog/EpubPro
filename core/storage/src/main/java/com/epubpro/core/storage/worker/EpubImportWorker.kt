package com.epubpro.core.storage.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.epubpro.core.designsystem.R
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.domain.model.ChapterDescriptor
import com.epubpro.domain.model.ImportJobStatus
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.OnlineNovelRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File

/**
 * Phân loại lỗi khi hỏi tiến trình xử lý trên server: lỗi tạm thời thì hỏi lại, còn lại là hỏng hẳn.
 *
 * @param error Lỗi trả về từ lần hỏi tiến trình.
 * @return `true` với lỗi mạng, 5xx, 401 (phiên có thể được làm mới), 408 và 429; `false` với các lỗi 4xx khác.
 */
internal fun isTransientImportStatusError(error: Throwable?): Boolean {
    val code = (error as? retrofit2.HttpException)?.code() ?: return true
    return code !in 400..499 || code == 401 || code == 408 || code == 429
}

/**
 * Worker chạy ngầm phụ trách tải file EPUB lên Server và thực hiện Polling tiến trình xử lý,
 * đồng thời hiển thị thông báo (Notification) tiến độ thời gian thực cho người dùng ngay cả khi thoát ứng dụng.
 *
 * @property onlineNovelRepository Repository tương tác với API Kho Truyện Online.
 */
@HiltWorker
class EpubImportWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val onlineNovelRepository: OnlineNovelRepository,
    private val bookRepository: BookRepository,
    private val readingProgressSyncCoordinator: ReadingProgressSyncCoordinator,
    private val epubEngine: EpubEngine
) : CoroutineWorker(appContext, workerParams) {

    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /**
     * Thực thi quy trình Upload file EPUB và Polling trạng thái ngầm.
     *
     * @return [Result.success] khi hoàn tất nạp truyện 100%, [Result.retry] khi tạm mất liên lạc với server lúc
     *         theo dõi tiến trình, hoặc [Result.failure] khi có lỗi không thể thử lại.
     */
    override suspend fun doWork(): Result {
        val filePath = inputData.getString(KEY_FILE_PATH) ?: return Result.failure()
        val originalName = inputData.getString(KEY_ORIGINAL_NAME) ?: "book.epub"
        val isTranslated = inputData.getBoolean(KEY_IS_TRANSLATED, true)
        val autoScanCharacters = inputData.getBoolean(KEY_AUTO_SCAN_CHARACTERS, true)
        val novelId = inputData.getString(KEY_NOVEL_ID)
        val contentType = inputData.getString(KEY_CONTENT_TYPE)
        val localBookId = inputData.getString(KEY_LOCAL_BOOK_ID)

        createNotificationChannel()

        var bookTitle = originalName
        showProgressNotification(
            title = bookTitle,
            step = appContext.getString(R.string.epub_import_notification_starting),
            progress = 0
        )

        val file = File(filePath)
        val jobCheckpoint = jobCheckpointFile(file)

        /**
         * Kết thúc tác vụ ở trạng thái cuối (thành công hoặc thất bại hẳn): dọn file EPUB chờ upload và mốc
         * jobId. Không gọi khi bị hủy/tạm dừng, vì WorkManager có thể chạy lại tác vụ và cần dùng lại file.
         *
         * @param result Kết quả trả về cho WorkManager.
         * @return Chính [result].
         */
        fun finish(result: Result): Result {
            file.delete()
            jobCheckpoint.delete()
            return result
        }

        // Lần chạy trước đã upload xong nhưng bị dừng giữa lúc theo dõi tiến trình: chỉ theo dõi tiếp,
        // không upload lại (tránh tạo truyện trùng trên máy chủ).
        val resumedJobId = jobCheckpoint.takeIf { it.isFile }
            ?.let { runCatching { it.readText(Charsets.UTF_8).trim() }.getOrNull() }
            ?.takeIf { it.isNotBlank() }

        if (resumedJobId == null && !file.exists()) {
            val errorMsg = appContext.getString(R.string.epub_import_error_file_missing)
            showErrorNotification(
                title = bookTitle,
                error = appContext.getString(R.string.epub_import_notification_failed, errorMsg)
            )
            return finish(Result.failure(workDataOf(KEY_ERROR_MESSAGE to errorMsg)))
        }

        try {
            val jobId = if (resumedJobId != null) {
                resumedJobId
            } else {
                // Bước 1: Gửi file EPUB lên Server
                val uploadResult = onlineNovelRepository.uploadEpub(
                    filePath = filePath,
                    isTranslated = isTranslated,
                    novelId = novelId,
                    autoScanCharacters = autoScanCharacters,
                    contentType = contentType,
                    originalName = originalName
                )

                val initialJob = uploadResult.getOrElse { error ->
                    if (error is CancellationException) throw error
                    val errorMsg = error.message ?: appContext.getString(R.string.epub_import_error_upload)
                    showErrorNotification(
                        title = bookTitle,
                        error = appContext.getString(R.string.epub_import_notification_failed, errorMsg)
                    )
                    return finish(Result.failure(workDataOf(KEY_ERROR_MESSAGE to errorMsg)))
                }

                // Ghi mốc ngay sau khi upload thành công để lần chạy lại không upload trùng.
                runCatching { jobCheckpoint.writeText(initialJob.jobId, Charsets.UTF_8) }

                bookTitle = initialJob.title ?: bookTitle

                // Cập nhật trạng thái khởi tạo
                updateWorkerProgress(initialJob)
                showProgressNotification(
                    title = bookTitle,
                    step = initialJob.currentStep ?: appContext.getString(R.string.epub_import_notification_starting),
                    progress = initialJob.progressPercentage
                )
                initialJob.jobId
            }

            // Bước 2: Vòng lặp Polling hỏi vòng tiến trình từ Server
            var consecutiveNetworkErrors = 0
            while (true) {
                delay(POLL_INTERVAL_MS)

                val statusResult = onlineNovelRepository.getImportJobStatus(jobId)
                val status = statusResult.getOrNull()
                if (status != null) {
                    consecutiveNetworkErrors = 0
                    bookTitle = status.title ?: bookTitle
                    updateWorkerProgress(status)

                    if (status.isCompleted) {
                        linkUploadedNovelAndSyncProgress(
                            localBookId = localBookId,
                            remoteNovelId = status.novelId
                        )
                        showSuccessNotification(title = bookTitle)
                        return finish(
                            Result.success(
                                workDataOf(
                                    KEY_STATUS to status.status,
                                    KEY_TITLE to bookTitle,
                                    KEY_NOVEL_ID to status.novelId,
                                    KEY_PROGRESS to 100
                                )
                            )
                        )
                    } else if (status.isFailed) {
                        val errorMsg = status.errorMessage ?: appContext.getString(R.string.epub_import_error_processing)
                        showErrorNotification(
                            title = bookTitle,
                            error = appContext.getString(R.string.epub_import_notification_failed, errorMsg)
                        )
                        return finish(
                            Result.failure(
                                workDataOf(
                                    KEY_STATUS to status.status,
                                    KEY_ERROR_MESSAGE to errorMsg
                                )
                            )
                        )
                    } else {
                        // Cập nhật % và mô tả bước hiện tại lên Notification
                        val stepText = status.currentStep ?: appContext.getString(R.string.epub_import_step_processing)
                        showProgressNotification(
                            title = bookTitle,
                            step = stepText,
                            progress = status.progressPercentage
                        )
                    }
                    continue
                }

                val e = statusResult.exceptionOrNull()
                if (e is CancellationException) throw e
                // Kiểm tra lỗi 4xx từ Server (đặc biệt 404: job không tồn tại / đã bị xóa)
                val fatalErrorMsg = when {
                    e is retrofit2.HttpException && !isTransientImportStatusError(e) -> {
                        val code = e.code()
                        val rawBody = runCatching { e.response()?.errorBody()?.string() }.getOrNull()
                        val detail = runCatching {
                            org.json.JSONObject(rawBody ?: "").optString("detail", "")
                        }.getOrNull().takeIf { !it.isNullOrBlank() }

                        if (code == 404) {
                            detail ?: appContext.getString(R.string.epub_import_error_job_not_found)
                        } else {
                            detail ?: appContext.getString(R.string.epub_import_error_http, code)
                        }
                    }
                    else -> null
                }

                if (fatalErrorMsg != null) {
                    showErrorNotification(
                        title = bookTitle,
                        error = appContext.getString(R.string.epub_import_notification_failed, fatalErrorMsg)
                    )
                    return finish(
                        Result.failure(
                            workDataOf(
                                KEY_STATUS to "failed",
                                KEY_ERROR_MESSAGE to fatalErrorMsg
                            )
                        )
                    )
                }

                consecutiveNetworkErrors++
                if (consecutiveNetworkErrors >= MAX_CONSECUTIVE_NETWORK_ERRORS) {
                    // Server có thể vẫn đang xử lý: giữ mốc jobId rồi theo dõi tiếp sau, nếu báo hỏng ngay
                    // người dùng sẽ upload lại và tạo truyện trùng.
                    if (jobCheckpoint.isFile && runAttemptCount < MAX_TRACKING_RETRIES) return Result.retry()
                    val networkErrorMsg = appContext.getString(R.string.epub_import_error_connection_lost)
                    showErrorNotification(
                        title = bookTitle,
                        error = appContext.getString(R.string.epub_import_notification_failed, networkErrorMsg)
                    )
                    return finish(
                        Result.failure(
                            workDataOf(
                                KEY_STATUS to "failed",
                                KEY_ERROR_MESSAGE to networkErrorMsg
                            )
                        )
                    )
                }
            }
        } catch (e: CancellationException) {
            // Bị hủy hoặc bị hệ thống tạm dừng (ví dụ mất mạng vì tác vụ yêu cầu NetworkType.CONNECTED):
            // giữ file và mốc jobId để lần chạy lại tiếp tục. File của lần upload bị người dùng hủy được
            // EpubImportScheduler dọn ở lần upload kế tiếp.
            throw e
        } catch (e: Exception) {
            val errorMsg = e.message ?: appContext.getString(R.string.epub_import_error_unknown)
            showErrorNotification(
                title = bookTitle,
                error = appContext.getString(R.string.epub_import_notification_failed, errorMsg)
            )
            return finish(Result.failure(workDataOf(KEY_ERROR_MESSAGE to errorMsg)))
        }
    }

    /**
     * File đánh dấu jobId của lần upload đã thành công, đặt cạnh file EPUB chờ upload.
     *
     * @param epubFile File EPUB chờ upload.
     * @return File chứa jobId (có thể chưa tồn tại).
     */
    private fun jobCheckpointFile(epubFile: File): File = File(epubFile.path + JOB_CHECKPOINT_SUFFIX)

    /**
     * Phát dữ liệu tiến độ cho các thành phần UI (ViewModel/Compose) lắng nghe qua WorkManager.
     */
    private suspend fun updateWorkerProgress(status: ImportJobStatus) {
        setProgress(
            workDataOf(
                KEY_STATUS to status.status,
                KEY_TITLE to status.title,
                KEY_NOVEL_ID to status.novelId,
                KEY_PROGRESS to status.progressPercentage,
                KEY_CURRENT_STEP to status.currentStep,
                KEY_ERROR_MESSAGE to status.errorMessage
            )
        )
    }

    /**
     * Tạo Notification Channel cho các thiết bị Android 8.0 (API 26) trở lên.
     */
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                appContext.getString(R.string.epub_import_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = appContext.getString(R.string.epub_import_channel_desc)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    /**
     * Tạo [ForegroundInfo] để đăng ký dịch vụ chạy ngầm ưu tiên cao với hệ thống Android.
     */
    private fun createForegroundInfo(title: String, step: String, progress: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setContentTitle(appContext.getString(R.string.epub_import_notification_title, title))
            .setContentText(step)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setProgress(100, progress.coerceIn(0, 100), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(createLaunchAppPendingIntent())
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    /**
     * Hiển thị hoặc cập nhật Notification tiến độ đang chạy.
     */
    private suspend fun showProgressNotification(title: String, step: String, progress: Int) {
        val foregroundInfo = createForegroundInfo(title, step, progress)
        try {
            setForeground(foregroundInfo)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notificationManager.notify(NOTIFICATION_ID, foregroundInfo.notification)
        }
    }

    /**
     * Hiển thị Notification khi nạp truyện thành công.
     */
    private fun showSuccessNotification(title: String) {
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setContentTitle(appContext.getString(R.string.epub_import_channel_name))
            .setContentText(appContext.getString(R.string.epub_import_notification_success, title))
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(createLaunchAppPendingIntent())
            .build()

        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    /**
     * Hiển thị Notification khi có lỗi xảy ra.
     */
    private fun showErrorNotification(title: String, error: String) {
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setContentTitle(appContext.getString(R.string.epub_import_notification_title, title))
            .setContentText(error)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(createLaunchAppPendingIntent())
            .build()

        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    /**
     * Tạo PendingIntent khởi chạy lại Activity chính của ứng dụng khi người dùng bấm vào Notification.
     */
    private fun createLaunchAppPendingIntent(): PendingIntent {
        val launchIntent = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)
            ?: Intent()
        launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getActivity(appContext, 0, launchIntent, flags)
    }

    /**
     * Sau khi upload một sách từ thư viện cục bộ lên VPS thành công, tự động gắn `onlineNovelId`
     * vào bản ghi sách trong Room và đẩy ngay tiến độ đọc hiện tại lên server (nếu đã đọc dở).
     *
     * Số chương được chuẩn hóa bằng header chương của file EPUB giống trình đọc; nếu không đọc được
     * sách/file hoặc header rỗng thì chỉ gắn `onlineNovelId`, không đẩy tiến độ để tránh đẩy số sai.
     *
     * @param localBookId ID sách cục bộ trong Room.
     * @param remoteNovelId ID truyện trên server sau khi upload xong.
     */
    private suspend fun linkUploadedNovelAndSyncProgress(
        localBookId: String?,
        remoteNovelId: String?
    ) {
        val bookId = localBookId?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val novelId = remoteNovelId?.trim()?.takeIf { it.isNotEmpty() } ?: return
        try {
            bookRepository.updateOnlineNovelId(bookId, novelId)
            val progress = bookRepository.getReadingProgressDirect(bookId) ?: return
            val book = bookRepository.getBookById(bookId) ?: return
            val bookFile = File(book.filePath)
            if (!bookFile.isFile) return
            val descriptors = epubEngine.extractChapterHeaders(bookFile).map { header ->
                ChapterDescriptor(
                    index = header.index,
                    title = header.title,
                    entryName = header.entryName,
                    countsAsServerChapter = header.countsAsServerChapter
                )
            }
            val payload = buildUploadProgressPayload(
                descriptors = descriptors,
                progress = progress,
                book = book,
                bookId = bookId,
                novelId = novelId
            ) ?: return
            readingProgressSyncCoordinator.scheduleSync(
                syncPayload = payload,
                trigger = ReadingProgressSyncTrigger.IMMEDIATE
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Gắn truyện/đẩy tiến độ là việc phụ, không làm hỏng kết quả upload.
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "epub_import_work"
        const val CHANNEL_ID = "epub_import_channel"
        const val NOTIFICATION_ID = 4001
        // Render Free cần chu kỳ thăm dò thưa hơn để tránh tạo quá nhiều request.
        private const val POLL_INTERVAL_MS = 10_000L
        private const val MAX_CONSECUTIVE_NETWORK_ERRORS = 12
        private const val MAX_TRACKING_RETRIES = 5

        /** Hậu tố file đánh dấu jobId đặt cạnh file EPUB chờ upload. */
        private const val JOB_CHECKPOINT_SUFFIX = ".job"

        const val KEY_FILE_PATH = "file_path"
        const val KEY_ORIGINAL_NAME = "original_name"
        const val KEY_IS_TRANSLATED = "is_translated"
        const val KEY_AUTO_SCAN_CHARACTERS = "auto_scan_characters"
        const val KEY_NOVEL_ID = "novel_id"
        const val KEY_CONTENT_TYPE = "content_type"
        const val KEY_LOCAL_BOOK_ID = "local_book_id"

        const val KEY_PROGRESS = "progress"
        const val KEY_CURRENT_STEP = "current_step"
        const val KEY_STATUS = "status"
        const val KEY_TITLE = "title"
        const val KEY_ERROR_MESSAGE = "error_message"
    }
}
