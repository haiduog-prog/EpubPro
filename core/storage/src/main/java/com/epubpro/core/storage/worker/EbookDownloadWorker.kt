package com.epubpro.core.storage.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.epubpro.core.bookconverter.BookConversionException
import com.epubpro.core.bookconverter.MobiEpubConverter
import com.epubpro.core.comic.ComicReadLimits
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.BookFileTooLargeException
import com.epubpro.core.webnovel.EbookFormat
import com.epubpro.core.webnovel.EbookLinkDetector
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/** Lý do tải ebook thất bại. */
enum class EbookDownloadError {
    /** Mất mạng, máy chủ lỗi hoặc link hết hạn. */
    NETWORK,

    /** File vượt giới hạn dung lượng. */
    TOO_LARGE,

    /** File tải về không phải ebook ứng dụng đọc được (ví dụ trang HTML, file nén mật khẩu). */
    NOT_EBOOK
}

/** Trạng thái tải và nhập một ebook. */
sealed interface EbookDownloadState {
    /**
     * Đang tải.
     *
     * @property bytes Số byte đã tải.
     * @property total Tổng số byte, 0 nếu máy chủ không cho biết.
     */
    data class Downloading(val bytes: Long, val total: Long) : EbookDownloadState

    /** Đang kiểm tra và chuyển đổi để đưa vào thư viện. */
    data object Importing : EbookDownloadState

    /**
     * Đã vào thư viện.
     *
     * @property bookId ID sách.
     * @property readable true nếu mở được bằng Reader chữ.
     */
    data class Imported(val bookId: String, val readable: Boolean) : EbookDownloadState

    /** Sách trùng với sách đang có; người dùng chọn cách xử lý trong thư viện. */
    data object NeedsChoice : EbookDownloadState

    /** Thất bại. */
    data class Failed(val error: EbookDownloadError) : EbookDownloadState

    /** Đã hủy. */
    data object Cancelled : EbookDownloadState
}

/**
 * Tải một ebook mà người dùng chủ động chọn trong trình duyệt rồi chuyển cho luồng nhập sách có sẵn.
 *
 * Dùng HTTP client chỉ kết nối địa chỉ công khai và cookie của WebView theo từng URL, không gắn token của ứng dụng.
 */
@HiltWorker
class EbookDownloadWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val importScheduler: LocalBookImportScheduler
) : CoroutineWorker(appContext, workerParams) {

    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val notificationId = NOTIFICATION_ID_BASE + (id.hashCode() and 0x3FFF)
    private var usesPlainNotification = false

    /**
     * Tải file vào thư mục tạm, chuyển cho luồng nhập sách và dọn file tạm.
     *
     * @return Thành công kèm ID tác vụ nhập hoặc ID sách đã có sẵn (rỗng nếu chờ người dùng chọn vì trùng sách),
     * hoặc thất bại kèm lý do.
     */
    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return Result.failure()
        val name = inputData.getString(KEY_FILE_NAME) ?: return Result.failure()
        val directory = File(appContext.cacheDir, "$DIRECTORY/$id")
        createNotificationChannel()
        return try {
            val file = withContext(Dispatchers.IO) { download(url, File(directory.apply { mkdirs() }, name)) }
            setProgress(workDataOf(KEY_IMPORTING to true))
            Result.success(
                when (val request = importScheduler.enqueue(Uri.fromFile(file), name)) {
                    is LocalImportRequest.Scheduled -> workDataOf(KEY_IMPORT_ID to request.workId.toString())
                    is LocalImportRequest.AlreadyInLibrary -> workDataOf(
                        LocalBookImportWorker.KEY_BOOK_ID to request.book.id,
                        LocalBookImportWorker.KEY_SOURCE_FORMAT to request.book.sourceFormat.name
                    )
                    LocalImportRequest.NeedsChoice -> Data.EMPTY
                }
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: BookFileTooLargeException) {
            failure(EbookDownloadError.TOO_LARGE)
        } catch (_: BookConversionException) {
            failure(EbookDownloadError.NOT_EBOOK)
        } catch (_: IOException) {
            failure(EbookDownloadError.NETWORK)
        } catch (_: Exception) {
            failure(EbookDownloadError.NOT_EBOOK)
        } finally {
            directory.deleteRecursively()
            if (usesPlainNotification) notificationManager.cancel(notificationId)
        }
    }

    /**
     * Tải nội dung URL vào file, kiểm tra dung lượng cả theo header lẫn số byte thực nhận.
     *
     * @param url URL tải.
     * @param target File đích.
     * @return File đã tải đủ.
     * @throws BookFileTooLargeException Khi vượt giới hạn của định dạng.
     * @throws NotEbookException Khi máy chủ trả trang web thay vì file.
     * @throws IOException Khi lỗi mạng, HTTP lỗi hoặc nhận thiếu dữ liệu.
     */
    private suspend fun download(url: String, target: File): File {
        val httpUrl = url.toHttpUrlOrNull() ?: throw IOException("Invalid URL")
        val request = Request.Builder().url(httpUrl).apply {
            inputData.getString(KEY_USER_AGENT)?.takeIf { it.isNotBlank() }?.let { header("User-Agent", it) }
            inputData.getString(KEY_REFERER)?.takeIf { it.startsWith("http") }?.let { header("Referer", it) }
        }.build()
        val maxBytes = if (EbookLinkDetector.formatOf(target.name) == EbookFormat.CBZ) ComicReadLimits.MAX_ARCHIVE_BYTES
        else MobiEpubConverter.MAX_INPUT_BYTES
        WebNovelDownloadWorker.httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty body")
            // Link hết hạn hoặc cần xác nhận thường trả về một trang HTML.
            if (response.header("Content-Type").orEmpty().startsWith("text/html", ignoreCase = true)) {
                throw NotEbookException()
            }
            val total = body.contentLength().coerceAtLeast(0L)
            if (total > maxBytes) throw BookFileTooLargeException(maxBytes)
            var received = 0L
            var reported = -PROGRESS_STEP_BYTES
            body.byteStream().use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        received += read
                        if (received > maxBytes) throw BookFileTooLargeException(maxBytes)
                        output.write(buffer, 0, read)
                        if (received - reported >= PROGRESS_STEP_BYTES) {
                            reported = received
                            reportProgress(target.name, received, total)
                        }
                    }
                }
            }
            if (received == 0L || (total > 0L && received < total)) throw IOException("Incomplete download")
        }
        return target
    }

    /** Máy chủ trả về thứ không phải file ebook. */
    private class NotEbookException : IllegalStateException("Not an ebook")

    /**
     * Cập nhật tiến độ và notification.
     *
     * @param name Tên file.
     * @param bytes Số byte đã tải.
     * @param total Tổng số byte, 0 nếu không rõ.
     */
    private suspend fun reportProgress(name: String, bytes: Long, total: Long) {
        setProgress(workDataOf(KEY_BYTES to bytes, KEY_TOTAL to total))
        val percent = if (total > 0L) (bytes * 100 / total).toInt() else 0
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setContentTitle(appContext.getString(R.string.ebook_download_notification, name))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, percent, total <= 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        val foreground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
        try {
            setForeground(foreground)
        } catch (_: IllegalStateException) {
            // Android 12+ chặn foreground service khi app ở nền: tải tiếp như worker thường.
            usesPlainNotification = true
            notificationManager.notify(notificationId, notification)
        }
    }

    /** Tạo notification channel cho tải ebook. */
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        notificationManager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, appContext.getString(R.string.ebook_download_channel), NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) }
        )
    }

    /**
     * Tạo kết quả thất bại kèm lý do.
     *
     * @param error Lý do.
     * @return Kết quả WorkManager.
     */
    private fun failure(error: EbookDownloadError): Result = Result.failure(workDataOf(KEY_ERROR to error.name))

    internal companion object {
        const val TAG = "ebook_download"
        const val KEY_URL = "url"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_USER_AGENT = "user_agent"
        const val KEY_REFERER = "referer"
        const val KEY_BYTES = "bytes"
        const val KEY_TOTAL = "total"
        const val KEY_IMPORTING = "importing"
        const val KEY_IMPORT_ID = "import_id"
        const val KEY_ERROR = "error"
        private const val DIRECTORY = "ebook_downloads"
        private const val CHANNEL_ID = "ebook_download_channel"
        private const val NOTIFICATION_ID_BASE = 61_000
        private const val BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_STEP_BYTES = 512L * 1024L
    }
}

/**
 * Lập lịch tải ebook và theo dõi tới khi sách vào thư viện.
 */
@Singleton
class EbookDownloadScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {
    /**
     * Đưa lượt tải vào hàng đợi; cùng một URL chỉ tải một lần tại một thời điểm.
     *
     * @param url URL tải http(s).
     * @param fileName Tên file an toàn.
     * @param userAgent User-Agent của WebView.
     * @param referer Trang khởi tạo lượt tải, null nếu không có.
     * @return ID tác vụ.
     * @throws IllegalArgumentException Nếu URL không phải http(s).
     */
    fun enqueue(url: String, fileName: String, userAgent: String?, referer: String?): UUID {
        require(url.startsWith("https://") || url.startsWith("http://")) { "URL không hợp lệ" }
        val workManager = WorkManager.getInstance(context)
        val uniqueName = "${EbookDownloadWorker.TAG}_${UUID.nameUUIDFromBytes(url.toByteArray())}"
        workManager.getWorkInfosForUniqueWork(uniqueName).get().firstOrNull { !it.state.isFinished }?.let { return it.id }
        val request = OneTimeWorkRequestBuilder<EbookDownloadWorker>()
            .setInputData(
                workDataOf(
                    EbookDownloadWorker.KEY_URL to url,
                    EbookDownloadWorker.KEY_FILE_NAME to fileName,
                    EbookDownloadWorker.KEY_USER_AGENT to userAgent,
                    EbookDownloadWorker.KEY_REFERER to referer
                )
            )
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10L, TimeUnit.SECONDS)
            .addTag(EbookDownloadWorker.TAG)
            .build()
        workManager.enqueueUniqueWork(uniqueName, ExistingWorkPolicy.KEEP, request)
        return request.id
    }

    /**
     * Theo dõi lượt tải, rồi theo dõi tiếp việc nhập sách.
     *
     * @param workId ID tác vụ tải.
     * @return Luồng trạng thái.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(workId: UUID): Flow<EbookDownloadState> {
        val workManager = WorkManager.getInstance(context)
        return workManager.getWorkInfoByIdFlow(workId).flatMapLatest { info ->
            when (info?.state) {
                WorkInfo.State.SUCCEEDED -> {
                    val importId = info.outputData.getString(EbookDownloadWorker.KEY_IMPORT_ID)
                    if (importId == null) flowOf(importedBook(info.outputData) ?: EbookDownloadState.NeedsChoice)
                    else workManager.getWorkInfoByIdFlow(UUID.fromString(importId)).map(::importState)
                }
                WorkInfo.State.FAILED -> flowOf(
                    EbookDownloadState.Failed(
                        EbookDownloadError.entries.firstOrNull { it.name == info.outputData.getString(EbookDownloadWorker.KEY_ERROR) }
                            ?: EbookDownloadError.NETWORK
                    )
                )
                WorkInfo.State.CANCELLED, null -> flowOf(EbookDownloadState.Cancelled)
                else -> flowOf(
                    if (info.progress.getBoolean(EbookDownloadWorker.KEY_IMPORTING, false)) EbookDownloadState.Importing
                    else EbookDownloadState.Downloading(
                        info.progress.getLong(EbookDownloadWorker.KEY_BYTES, 0L),
                        info.progress.getLong(EbookDownloadWorker.KEY_TOTAL, 0L)
                    )
                )
            }
        }
    }

    /**
     * Hủy lượt tải.
     *
     * @param workId ID tác vụ.
     */
    fun cancel(workId: UUID) {
        WorkManager.getInstance(context).cancelWorkById(workId)
    }

    /**
     * Chuyển trạng thái tác vụ nhập sách.
     *
     * @param info Thông tin tác vụ nhập, null nếu đã bị xóa.
     * @return Trạng thái.
     */
    private fun importState(info: WorkInfo?): EbookDownloadState = when (info?.state) {
        WorkInfo.State.SUCCEEDED ->
            importedBook(info.outputData) ?: EbookDownloadState.Failed(EbookDownloadError.NOT_EBOOK)
        WorkInfo.State.FAILED -> EbookDownloadState.Failed(EbookDownloadError.NOT_EBOOK)
        WorkInfo.State.CANCELLED, null -> EbookDownloadState.Cancelled
        else -> EbookDownloadState.Importing
    }

    /**
     * Đọc sách đã vào thư viện từ kết quả tác vụ.
     *
     * @param data Kết quả của tác vụ tải hoặc tác vụ nhập.
     * @return Trạng thái đã nhập, hoặc `null` nếu kết quả không có sách.
     */
    private fun importedBook(data: Data): EbookDownloadState.Imported? =
        data.getString(LocalBookImportWorker.KEY_BOOK_ID)?.let { bookId ->
            EbookDownloadState.Imported(
                bookId, readable = data.getString(LocalBookImportWorker.KEY_SOURCE_FORMAT) != CBZ_FORMAT
            )
        }

    private companion object {
        const val CBZ_FORMAT = "CBZ"
    }
}
