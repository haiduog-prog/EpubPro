package com.epubpro.core.storage.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.epubpro.core.bookconverter.BookConversionErrorCode
import com.epubpro.core.bookconverter.BookConversionException
import com.epubpro.core.bookconverter.BookConversionResult
import com.epubpro.core.bookconverter.BookConversionStage
import com.epubpro.core.bookconverter.MobiEpubConverter
import com.epubpro.core.bookconverter.PlainTextBookParser
import com.epubpro.core.bookconverter.PlainTextLabels
import com.epubpro.core.comic.ComicArchive
import com.epubpro.core.comic.ComicArchiveException
import com.epubpro.core.comic.ComicPageDecoder
import com.epubpro.core.comic.resolveAuthor
import com.epubpro.core.comic.resolveTitle
import com.epubpro.core.designsystem.R
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.WebNovelMutationLock
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.core.webnovel.EpubMetadata
import com.epubpro.core.webnovel.EpubWriter
import com.epubpro.core.webnovel.WebNovelChapter
import com.epubpro.domain.model.Book
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.SearchRepository
import com.epubpro.domain.model.BookSourceFormat
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Quyết định có dọn file nguồn và output dở khi worker bị dừng giữa chừng hay không.
 *
 * @param stopReason Lý do dừng từ [androidx.work.ListenableWorker.getStopReason].
 * @return `true` chỉ khi tác vụ bị ứng dụng/người dùng hủy (sẽ không chạy lại); `false` khi hệ thống tạm dừng
 *         hoặc không rõ lý do, vì WorkManager có thể chạy lại tác vụ và cần dùng lại file nguồn.
 */
internal fun shouldDiscardFilesOnStop(stopReason: Int): Boolean =
    stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP

/**
 * Worker chuyển đổi file PRC/MOBI/AZW3/TXT thành EPUB (hoặc giữ nguyên archive CBZ) và nạp vào thư viện.
 *
 * File nguồn và file đích đều nằm trong app-private storage nên WorkManager có thể tiếp tục
 * sau khi process bị kill; bản ghi sách chỉ được ghi sau khi EPUB đã commit hoàn chỉnh.
 */
@HiltWorker
class LocalBookImportWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val converter: MobiEpubConverter,
    private val epubEngine: EpubEngine,
    private val bookRepository: BookRepository,
    private val searchRepository: SearchRepository,
    private val replacement: LocalBookReplacement,
    private val storageManager: EpubStorageManager,
    private val retiredFiles: WebNovelSourceStore
) : CoroutineWorker(appContext, workerParams) {

    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /**
     * Thực thi chuyển đổi, kiểm tra EPUB, lưu metadata và lập chỉ mục tìm kiếm.
     *
     * @return Thành công, thất bại xác định hoặc retry khi lỗi I/O tạm thời.
     */
    override suspend fun doWork(): Result {
        val sourcePath = inputData.getString(KEY_SOURCE_PATH) ?: return Result.failure()
        val outputPath = inputData.getString(KEY_OUTPUT_PATH) ?: return Result.failure()
        val originalName = inputData.getString(KEY_ORIGINAL_NAME) ?: File(sourcePath).name
        val sourceFile = File(sourcePath)
        val outputFile = File(outputPath)
        val scheduledSourceFormat = inputData.getString(KEY_SOURCE_FORMAT)
            ?.let { runCatching { BookSourceFormat.valueOf(it) }.getOrNull() }
        if (!sourceFile.isFile && !outputFile.isFile) {
            return failure(BookConversionErrorCode.INVALID_OR_CORRUPTED_FILE)
        }

        createNotificationChannel()
        updateProgress(BookConversionStage.VALIDATING, 0, originalName)
        return try {
            val targetBookId = inputData.getString(KEY_REPLACEMENT_BOOK_ID) ?: outputFile.name
            val committed = bookRepository.getBookById(targetBookId)
            if (committed != null && committed.filePath == outputFile.absolutePath) {
                // Lần chạy trước bị ngắt sau khi sách đã vào kệ: lập nốt dữ liệu tìm kiếm.
                if (!committed.sourceFormat.isComic) {
                    epubEngine.completeIndex(outputFile, committed.id, committed.totalChapters, searchRepository)
                }
                sourceFile.delete()
                return Result.success(workDataOf(KEY_TITLE to committed.title, KEY_BOOK_ID to committed.id, KEY_PROGRESS to 100))
            }
            if (scheduledSourceFormat == BookSourceFormat.CBZ) {
                val comic = importComic(sourceFile, outputFile, originalName)
                updateProgress(BookConversionStage.COMPLETED, 100, comic.title)
                showSuccessNotification(comic.title)
                return Result.success(
                    workDataOf(
                        KEY_TITLE to comic.title,
                        KEY_BOOK_ID to comic.id,
                        KEY_SOURCE_FORMAT to BookSourceFormat.CBZ.name,
                        KEY_PROGRESS to 100
                    )
                )
            }
            var lastProgress = -1
            val conversion = when {
                sourceFile.isFile && scheduledSourceFormat == BookSourceFormat.EPUB -> {
                    copyExistingEpub(sourceFile, outputFile)
                }
                sourceFile.isFile && scheduledSourceFormat == BookSourceFormat.TXT -> {
                    updateProgress(BookConversionStage.DECODING, 10, originalName)
                    convertPlainText(sourceFile, outputFile, originalName)
                }
                sourceFile.isFile -> {
                    converter.convert(sourceFile, outputFile) { progress ->
                        if (progress.progress != lastProgress) {
                            lastProgress = progress.progress
                            updateProgress(progress.stage, progress.progress, originalName)
                        }
                    }
                }
                else -> {
                    // Process death có thể xảy ra sau khi source đã xóa nhưng trước khi DB commit.
                    BookConversionResult(outputFile, scheduledSourceFormat ?: BookSourceFormat.EPUB)
                }
            }
            val parsedBook = epubEngine.parseEpubMetadataStrict(conversion.epubFile)
                .copy(sourceFormat = conversion.sourceFormat)
            updateProgress(BookConversionStage.PACKAGING, 92, parsedBook.title)
            val replacementBookId = inputData.getString(KEY_REPLACEMENT_BOOK_ID)
            if (replacementBookId != null) {
                retirePreviousFile(replacementBookId)
                val replaced = replacement.replace(parsedBook, replacementBookId,
                    inputData.getString(KEY_PUBLICATION_IDENTIFIER).orEmpty())
                // Người dùng đã tự chọn bìa thì bìa vừa lấy từ bản mới không dùng tới.
                if (replaced.coverPath != parsedBook.coverPath) storageManager.deleteCoverFile(parsedBook.coverPath)
            } else {
                bookRepository.insertBook(parsedBook)
                // Sách đã đọc được; báo ID để nơi đang chờ mở ngay, không phải đợi lập chỉ mục tìm kiếm.
                updateProgress(BookConversionStage.PACKAGING, 93, parsedBook.title, readyBook = parsedBook)
                epubEngine.indexBookContent(conversion.epubFile, parsedBook.id, searchRepository)
            }
            updateProgress(BookConversionStage.PACKAGING, 95, parsedBook.title)
            updateProgress(BookConversionStage.COMPLETED, 100, parsedBook.title)
            showSuccessNotification(parsedBook.title)
            sourceFile.delete()
            Result.success(
                workDataOf(
                    KEY_TITLE to parsedBook.title,
                    KEY_BOOK_ID to (replacementBookId ?: parsedBook.id),
                    KEY_SOURCE_FORMAT to conversion.sourceFormat.name,
                    KEY_PROGRESS to 100
                )
            )
        } catch (error: CancellationException) {
            // Chỉ dọn khi ứng dụng/người dùng hủy thật. Khi hệ thống tạm dừng tác vụ (hết quota, ràng buộc,
            // giới hạn foreground...), WorkManager sẽ chạy lại và cần source; lần chạy lại tự ghi đè output dở.
            if (shouldDiscardFilesOnStop(stopReason)) {
                withContext(NonCancellable) { sourceFile.delete() }
                deleteUncommittedOutput(outputFile)
            }
            throw error
        } catch (error: BookConversionException) {
            showErrorNotification(originalName, errorMessage(error.code))
            sourceFile.delete()
            deleteUncommittedOutput(outputFile)
            failure(error.code)
        } catch (error: IOException) {
            if (runAttemptCount < MAX_RETRY_COUNT) {
                Result.retry()
            } else {
                Log.w(TAG, "Nhập sách thất bại khi đọc hoặc ghi file", error)
                showErrorNotification(originalName, errorMessage(BookConversionErrorCode.OUTPUT_FAILED))
                sourceFile.delete()
                deleteUncommittedOutput(outputFile)
                failure(BookConversionErrorCode.OUTPUT_FAILED)
            }
        } catch (error: Exception) {
            Log.w(TAG, "Nhập sách thất bại", error)
            showErrorNotification(originalName, errorMessage(BookConversionErrorCode.INVALID_OR_CORRUPTED_FILE))
            sourceFile.delete()
            deleteUncommittedOutput(outputFile)
            failure(BookConversionErrorCode.INVALID_OR_CORRUPTED_FILE)
        }
    }

    /**
     * Ghi nhận EPUB sắp bị nhập đè để dọn ở lần mở app sau hoặc khi xóa sách. Không xóa ngay vì Reader/TTS có thể
     * còn đọc bản cũ; nếu nhập đè thất bại thì file vẫn là bản đang dùng và được bỏ qua khi dọn.
     *
     * @param bookId ID sách bị nhập đè.
     */
    private suspend fun retirePreviousFile(bookId: String) {
        WebNovelMutationLock.mutex.withLock {
            bookRepository.getBookById(bookId)?.let { retiredFiles.retireFile(bookId, it.filePath) }
        }
    }

    /**
     * Chỉ dọn output chưa được commit, kể cả khi cancellation đến ngay sau transaction.
     *
     * @param outputFile File đích của tác vụ.
     */
    private suspend fun deleteUncommittedOutput(outputFile: File) = withContext(NonCancellable) {
        val targetId = inputData.getString(KEY_REPLACEMENT_BOOK_ID) ?: outputFile.name
        if (bookRepository.getBookById(targetId)?.filePath != outputFile.absolutePath) {
            searchRepository.clearIndexForBook(outputFile.name)
            outputFile.delete()
        }
        Unit
    }

    /**
     * Đưa archive CBZ vào thư viện mà không chuyển đổi: chuyển file vào vị trí đích, đọc metadata,
     * tạo ảnh bìa và ghi bản ghi sách. Truyện tranh không có chữ nên bỏ qua bước index FTS.
     *
     * Hàm idempotent với process death: nếu nguồn đã được chuyển sang đích ở lần chạy trước thì
     * tiếp tục từ file đích.
     *
     * @param sourceFile Bản sao nguồn trong storage nội bộ.
     * @param outputFile File CBZ đích, tên file là ID sách.
     * @param originalName Tên file gốc dùng làm tiêu đề dự phòng.
     * @return Sách đã được ghi vào thư viện.
     * @throws BookConversionException Nếu archive không có trang ảnh hợp lệ.
     * @throws IOException Nếu không chuyển được file nguồn sang đích.
     */
    private suspend fun importComic(sourceFile: File, outputFile: File, originalName: String): Book {
        updateProgress(BookConversionStage.PACKAGING, 30, originalName)
        if (sourceFile.isFile) {
            if (outputFile.exists()) outputFile.delete()
            if (!sourceFile.renameTo(outputFile)) {
                sourceFile.inputStream().use { input ->
                    outputFile.outputStream().use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
                sourceFile.delete()
            }
        }
        val archive = try {
            ComicArchive.open(outputFile)
        } catch (error: ComicArchiveException) {
            throw BookConversionException(BookConversionErrorCode.INVALID_OR_CORRUPTED_FILE, error)
        }
        val book = archive.use {
            val coverPath = runCatching {
                ComicPageDecoder.writeCover(it.readPageBytes(0), storageManager.comicCoverFile(outputFile))
            }.getOrNull()
            val now = System.currentTimeMillis()
            Book(
                id = outputFile.name,
                title = it.info.resolveTitle(originalName.substringBeforeLast('.').ifBlank { originalName }),
                author = it.info.resolveAuthor(),
                coverPath = coverPath,
                filePath = outputFile.absolutePath,
                addedAt = now,
                lastReadAt = now,
                totalChapters = it.pageCount,
                sourceFormat = BookSourceFormat.CBZ
            )
        }
        updateProgress(BookConversionStage.PACKAGING, 92, book.title)
        bookRepository.insertBook(book)
        return book
    }

    /**
     * Sao chép EPUB đã hợp lệ sang file đích để EPUB cũ dùng chung commit/indexing với converter.
     *
     * @param sourceFile EPUB nguồn đã được sao lưu nội bộ.
     * @param outputFile File đích của tác vụ import.
     * @return Kết quả chuyển đổi logic với định dạng nguồn EPUB.
     */
    private fun copyExistingEpub(sourceFile: File, outputFile: File): BookConversionResult {
        sourceFile.inputStream().use { input ->
            outputFile.outputStream().use { output ->
                input.copyTo(output)
                output.fd.sync()
            }
        }
        return BookConversionResult(outputFile, BookSourceFormat.EPUB)
    }

    /**
     * Tách chương file `.txt` rồi đóng gói thành EPUB.
     *
     * @param sourceFile File văn bản đã được sao lưu nội bộ.
     * @param outputFile File EPUB đích.
     * @param originalName Tên file gốc, dùng làm tên sách khi trong file không ghi.
     * @return Kết quả chuyển đổi với định dạng nguồn TXT.
     * @throws BookConversionException Nếu file rỗng, quá lớn hoặc không phải văn bản.
     * @throws IOException Nếu không đọc hoặc ghi được file.
     */
    private suspend fun convertPlainText(
        sourceFile: File,
        outputFile: File,
        originalName: String
    ): BookConversionResult = withContext(Dispatchers.IO) {
        val labels = PlainTextLabels(
            part = { appContext.getString(R.string.plain_text_part_title, it) },
            chapterPart = { title, index, total -> appContext.getString(R.string.plain_text_chapter_part_title, title, index, total) }
        )
        val book = PlainTextBookParser.parse(sourceFile, originalName, labels)
        ensureActive()
        EpubWriter.write(
            outputFile,
            EpubMetadata(title = book.title, author = book.author, language = book.language),
            book.chapters.map { WebNovelChapter(title = it.title, paragraphs = it.paragraphs) }
        )
        BookConversionResult(outputFile, BookSourceFormat.TXT)
    }

    /**
     * Ghi tiến độ WorkManager và cập nhật foreground notification.
     *
     * @param stage Giai đoạn converter đang thực hiện.
     * @param progress Phần trăm hoàn thành.
     * @param title Tên file hoặc tiêu đề sách hiển thị.
     * @param readyBook Sách đã nằm trong thư viện và chỉ còn chờ lập chỉ mục, null khi chưa tới bước đó.
     */
    private suspend fun updateProgress(stage: BookConversionStage, progress: Int, title: String, readyBook: Book? = null) {
        val step = if (readyBook != null) appContext.getString(R.string.book_conversion_notification_indexing) else when (stage) {
            BookConversionStage.VALIDATING -> appContext.getString(R.string.book_conversion_notification_starting)
            BookConversionStage.DECODING -> appContext.getString(R.string.book_conversion_notification_decoding, progress)
            BookConversionStage.PACKAGING, BookConversionStage.VALIDATING_EPUB -> appContext.getString(R.string.book_conversion_notification_packaging, progress)
            BookConversionStage.COMPLETED -> appContext.getString(R.string.book_conversion_notification_success, title)
        }
        setProgress(
            workDataOf(
                KEY_PROGRESS to progress,
                KEY_STAGE to stage.name,
                KEY_TITLE to title,
                KEY_CURRENT_STEP to step,
                KEY_BOOK_ID to readyBook?.id,
                KEY_SOURCE_FORMAT to readyBook?.sourceFormat?.name
            )
        )
        showProgressNotification(title, step, progress)
    }

    /**
     * Tạo kết quả thất bại chứa mã lỗi để UI/diagnostic đọc được.
     *
     * @param code Mã lỗi converter.
     * @return Kết quả WorkManager ở trạng thái thất bại.
     */
    private fun failure(code: BookConversionErrorCode): Result = Result.failure(
        workDataOf(
            KEY_ORIGINAL_NAME to inputData.getString(KEY_ORIGINAL_NAME),
            KEY_ERROR_CODE to code.name,
            KEY_ERROR_MESSAGE to errorMessage(code)
        )
    )

    /**
     * Lấy thông báo bản địa hóa cho mã lỗi converter.
     *
     * @param code Mã lỗi cần hiển thị.
     * @return Chuỗi lỗi từ resources.
     */
    private fun errorMessage(code: BookConversionErrorCode): String = when (code) {
        BookConversionErrorCode.FILE_TOO_LARGE -> appContext.getString(R.string.book_conversion_error_too_large)
        BookConversionErrorCode.ENCRYPTED_OR_DRM -> appContext.getString(R.string.book_conversion_error_drm)
        BookConversionErrorCode.FIXED_LAYOUT_UNSUPPORTED -> appContext.getString(R.string.book_conversion_error_fixed_layout)
        BookConversionErrorCode.OUTPUT_FAILED -> appContext.getString(R.string.book_conversion_error_output)
        BookConversionErrorCode.UNSUPPORTED_EXTENSION,
        BookConversionErrorCode.INVALID_OR_CORRUPTED_FILE -> appContext.getString(R.string.book_conversion_error_invalid)
    }

    /** Tạo notification channel dành riêng cho chuyển đổi sách. */
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    appContext.getString(R.string.book_conversion_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = appContext.getString(R.string.book_conversion_channel_desc)
                    setShowBadge(false)
                }
            )
        }
    }

    /**
     * Đăng ký notification foreground cho tác vụ chuyển đổi dài.
     *
     * @param title Tên sách/file.
     * @param step Mô tả bước hiện tại.
     * @param progress Phần trăm hoàn thành.
     */
    private suspend fun showProgressNotification(title: String, step: String, progress: Int) {
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setContentTitle(appContext.getString(R.string.book_conversion_notification_title, title))
            .setContentText(step)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, progress.coerceIn(0, 100), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(createLaunchAppPendingIntent())
            .build()
        val foreground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
        try {
            setForeground(foreground)
        } catch (_: IllegalStateException) {
            notificationManager.notify(NOTIFICATION_ID, notification)
        }
    }

    /** Hiển thị notification khi EPUB đã được thêm vào thư viện. */
    private fun showSuccessNotification(title: String) {
        notificationManager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setContentTitle(appContext.getString(R.string.book_conversion_channel_name))
                .setContentText(appContext.getString(R.string.book_conversion_notification_success, title))
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setAutoCancel(true)
                .setContentIntent(createLaunchAppPendingIntent())
                .build()
        )
    }

    /**
     * Hiển thị notification lỗi sau khi tác vụ kết thúc thất bại.
     *
     * @param title Tên sách/file.
     * @param message Thông báo lỗi đã bản địa hóa.
     */
    private fun showErrorNotification(title: String, message: String) {
        notificationManager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setContentTitle(appContext.getString(R.string.book_conversion_notification_title, title))
                .setContentText(message)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setAutoCancel(true)
                .setContentIntent(createLaunchAppPendingIntent())
                .build()
        )
    }

    /**
     * Tạo PendingIntent mở lại Activity chính khi người dùng chạm notification.
     *
     * @return PendingIntent bất biến cho package hiện tại.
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

    companion object {
        const val UNIQUE_WORK_NAME = "local_book_import_work"
        const val TAG = "local_book_import"

        /**
         * Gắn cho lượt nhập mà nơi gọi tự báo kết quả, để kệ sách không báo thêm lần nữa.
         * Đổi theo mỗi lần chạy app: app bị đóng giữa chừng thì nơi gọi không còn, kệ sách phải báo thay.
         */
        val TAG_REPORTED_BY_CALLER = "local_book_import_reported_by_caller_${UUID.randomUUID()}"
        const val KEY_REPLACEMENT_BOOK_ID = "replacement_book_id"
        const val KEY_PUBLICATION_IDENTIFIER = "publication_identifier"
        const val KEY_SOURCE_PATH = "source_path"
        const val KEY_OUTPUT_PATH = "output_path"
        const val KEY_ORIGINAL_NAME = "original_name"
        const val KEY_PROGRESS = "progress"
        const val KEY_STAGE = "stage"
        const val KEY_TITLE = "title"
        const val KEY_BOOK_ID = "book_id"
        const val KEY_CURRENT_STEP = "current_step"
        const val KEY_SOURCE_FORMAT = "source_format"
        const val KEY_ERROR_CODE = "error_code"
        const val KEY_ERROR_MESSAGE = "error_message"
        const val CHANNEL_ID = "book_conversion_channel"
        const val NOTIFICATION_ID = 4002
        private const val MAX_RETRY_COUNT = 2
    }
}
