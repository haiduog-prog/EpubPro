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
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.WebNovelBookRemovedException
import com.epubpro.core.storage.WebNovelJob
import com.epubpro.core.storage.WebNovelLibrary
import com.epubpro.core.storage.WebNovelSitePaceStore
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.core.storage.publishBatchSize
import com.epubpro.core.webnovel.ArticleExtractor
import com.epubpro.core.webnovel.CrawlResult
import com.epubpro.core.webnovel.CrawlStopReason
import com.epubpro.core.webnovel.PublicAddressPolicy
import com.epubpro.core.webnovel.WebArticle
import com.epubpro.core.webnovel.WebFetchException
import com.epubpro.core.webnovel.WebNovelCrawler
import com.epubpro.core.webnovel.isClientRenderedPage
import com.epubpro.core.webnovel.isReadableWebChapter
import com.epubpro.domain.model.Book
import com.epubpro.domain.repository.BookRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient

/**
 * Worker tải truyện từ trang web bất kỳ theo liên kết "chương sau" và đóng gói thành EPUB trong thư viện.
 *
 * Dùng OkHttp client riêng, không có interceptor xác thực của server EpubPro, để token không bao giờ bị gửi
 * tới site bên thứ ba. Cookie của WebView (ví dụ sau khi vượt màn hình xác minh) được gửi kèm cho đúng host
 * qua [WebViewCookieJar]. Mỗi chương được ghi vào database ngay khi tải xong qua [WebNovelLibrary].
 */
@HiltWorker
class WebNovelDownloadWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val storageManager: EpubStorageManager,
    private val bookRepository: BookRepository,
    private val sourceStore: WebNovelSourceStore,
    private val library: WebNovelLibrary,
    private val paceStore: WebNovelSitePaceStore,
    private val pageLoader: WebViewPageLoader
) : CoroutineWorker(appContext, workerParams) {

    /** User-Agent dùng cho mọi request của tác vụ này; khớp WebView để cookie Cloudflare còn hiệu lực. */
    private var userAgent: String = DEFAULT_USER_AGENT

    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /** Số lần đã nghỉ vì trang nguồn hạn chế. */
    private var cooldowns = 0

    /** true khi không chạy được foreground service và phải tự hiện notification tiến độ. */
    private var usesPlainNotification = false

    /** ID notification tiến độ riêng cho tác vụ, để nhiều truyện tải cùng lúc không đè nhau. */
    private val progressNotificationId = NOTIFICATION_ID_BASE + (id.hashCode() and 0x3FFF)

    /**
     * Chạy chế độ tải truyện mới hoặc tải thêm chương cho truyện đã lưu (khi có [KEY_APPEND_BOOK_ID]).
     *
     * @return Thành công kèm ID sách và số chương mới, hoặc thất bại.
     */
    override suspend fun doWork(): Result {
        createNotificationChannel()
        return try {
            var result = runOnce()
            // Nghỉ ngay trong tác vụ thay vì dùng backoff của WorkManager: backoff đó cũng áp dụng khi tiến trình bị
            // dừng hoặc mất mạng, làm việc tải nối lại chậm nhiều phút. Khóa tải của sách đã được nhả trước khi nghỉ.
            while (result is Result.Retry) {
                showCooldown()
                delay(COOLDOWN_MS shl cooldowns)
                cooldowns++
                result = runOnce()
            }
            result
        } finally {
            if (usesPlainNotification) notificationManager.cancel(progressNotificationId)
        }
    }

    /**
     * Chạy một lượt tải.
     *
     * @return Kết quả; [Result.Retry] nghĩa là trang đang hạn chế và cần nghỉ rồi chạy lượt nữa.
     */
    private suspend fun runOnce(): Result =
        inputData.getString(KEY_APPEND_BOOK_ID)?.let { appendChapters(it) } ?: downloadNewNovel()

    /** Báo cho giao diện biết tác vụ đang nghỉ vì trang nguồn hạn chế. */
    private suspend fun showCooldown() {
        setProgress(workDataOf(KEY_COOLING_DOWN to true, KEY_BOOK_ID to sourceStore.getJob(id.toString())?.bookId))
    }

    /**
     * Tải truyện mới: tạo sách ngay từ chương đầu tiên rồi lưu dần các chương sau vào thư viện.
     *
     * Khi WorkManager chạy lại tác vụ (mất mạng, tiến trình bị dừng), tiếp tục từ chương cuối đã lưu thay vì
     * tải lại từ đầu hoặc tạo sách trùng.
     *
     * @return Thành công kèm ID sách, hoặc thất bại khi không tải được chương nào.
     */
    private suspend fun downloadNewNovel(): Result {
        val startUrl = inputData.getString(KEY_START_URL) ?: return Result.failure()
        val webViewAgent = inputData.getString(KEY_USER_AGENT)?.takeIf { it.isNotBlank() }
        webViewAgent?.let { userAgent = it }
        val maxChapters = inputData.getInt(KEY_MAX_CHAPTERS, DEFAULT_MAX_CHAPTERS).coerceIn(1, MAX_CHAPTERS)
        val titleOverride = inputData.getString(KEY_TITLE)?.trim()?.takeIf { it.isNotEmpty() }

        updateProgress(titleOverride ?: startUrl, 0, maxChapters)
        val savedJob = sourceStore.getJob(id.toString())
        if (savedJob != null) {
            val exists = bookRepository.getBookById(savedJob.bookId) != null
            if (exists) return continueBook(savedJob.bookId, savedJob.baseChapters, maxChapters, isNewBook = true)
            if (savedJob.created) {
                // Người dùng đã xóa sách trong lúc tác vụ chờ chạy lại: không tự tạo lại.
                sourceStore.removeJob(id.toString())
                return Result.failure()
            }
        }

        val outputFile = storageManager.createConvertedEpubFile()
        val bookId = outputFile.name
        sourceStore.saveJob(id.toString(), WebNovelJob(bookId, baseChapters = 0, created = false))
        return library.downloadLock(bookId).withLock {
            var session: DownloadSession? = null
            runSaving(bookId, titleOverride ?: startUrl, startUrl) {
                val result = createCrawler(startUrl).crawl(startUrl, maxChapters) { article ->
                    val current = session
                    if (current == null) {
                        val book = library.createBook(outputFile, article, titleOverride, webViewAgent)
                        sourceStore.saveJob(id.toString(), WebNovelJob(bookId, baseChapters = 0, created = true))
                        session = DownloadSession(book, downloaded = 1, max = maxChapters)
                            .also { updateProgress(it.title, 1, maxChapters, it) }
                    } else {
                        saveChapter(current, article)
                    }
                }
                val finished = session
                if (finished == null) {
                    showResultNotification(
                        titleOverride ?: startUrl,
                        appContext.getString(R.string.web_novel_download_failed_empty),
                        result.failedUrl
                    )
                    Result.failure(workDataOf(KEY_STOP_REASON to result.stoppedReason.name, KEY_FAILED_URL to result.failedUrl))
                } else {
                    finish(finished, result, isNewBook = true)
                }
            }
        }
    }

    /**
     * Tải các chương sau chương cuối đã lưu của một sách.
     *
     * @param bookId ID sách đã lưu từ web.
     * @return Thành công kèm số chương mới (0 nếu truyện chưa có chương mới), hoặc thất bại.
     */
    private suspend fun appendChapters(bookId: String): Result {
        val maxChapters = inputData.getInt(KEY_MAX_CHAPTERS, DEFAULT_MAX_CHAPTERS).coerceIn(1, MAX_CHAPTERS)
        val book = bookRepository.getBookById(bookId) ?: return Result.failure()
        updateProgress(book.title, 0, maxChapters)
        return continueBook(bookId, sourceStore.getJob(id.toString())?.baseChapters, maxChapters, isNewBook = false)
    }

    /**
     * Tải nối từ chương cuối đã lưu tới khi đủ số chương của tác vụ hoặc hết truyện.
     *
     * @param bookId ID sách.
     * @param savedBase Số chương của sách lúc tác vụ bắt đầu; null nếu đây là lần chạy đầu.
     * @param maxChapters Tổng số chương tác vụ cần tải, tính cả phần đã tải ở lần chạy trước.
     * @param isNewBook true nếu tác vụ là tải truyện mới.
     * @return Kết quả tác vụ.
     */
    private suspend fun continueBook(bookId: String, savedBase: Int?, maxChapters: Int, isNewBook: Boolean): Result =
        library.downloadLock(bookId).withLock {
            val fallbackTitle = bookRepository.getBookById(bookId)?.title.orEmpty()
            runSaving(bookId, fallbackTitle, sourceStore.get(bookId)?.lastChapterUrl) {
                // Gộp phần còn chờ từ lần trước để mốc chương cuối là chính xác.
                val book = library.publish(bookId) ?: throw WebNovelBookRemovedException()
                val source = sourceStore.get(bookId) ?: throw WebNovelBookRemovedException()
                source.userAgent?.let { userAgent = it }
                val base = savedBase ?: book.totalChapters
                if (savedBase == null) sourceStore.saveJob(id.toString(), WebNovelJob(bookId, base, created = true))
                val session = DownloadSession(book, (book.totalChapters - base).coerceAtLeast(0), maxChapters)
                updateProgress(session.title, session.downloaded, maxChapters, session)
                val remaining = maxChapters - session.downloaded
                val crawler = createCrawler(source.lastChapterUrl)
                val nextUrl = if (remaining > 0) {
                    sourceStore.getNextUrl(bookId, source.lastChapterUrl) ?: crawler.findNextChapterUrl(source.lastChapterUrl)
                } else {
                    null
                }
                val result = if (nextUrl == null) {
                    CrawlResult(0, if (remaining > 0) CrawlStopReason.NO_NEXT_LINK else CrawlStopReason.LIMIT_REACHED)
                } else {
                    crawler.crawl(
                        startUrl = nextUrl,
                        maxChapters = remaining,
                        previousUrl = source.lastChapterUrl,
                        knownUrls = library.knownChapterUrls(book) + source.startUrl + source.lastChapterUrl
                    ) { article -> saveChapter(session, article) }
                }
                finish(session, result, isNewBook)
            }
        }

    /**
     * Ghi một chương vào database, cập nhật tiến độ và gộp vào EPUB khi đủ một đợt.
     *
     * @param session Phiên tải hiện tại.
     * @param article Chương vừa tải.
     */
    private suspend fun saveChapter(session: DownloadSession, article: WebArticle) {
        val pending = library.stage(session.bookId, article)
        session.downloaded++
        if (pending >= publishBatchSize(session.publishedChapters)) {
            session.publishedChapters = library.publish(session.bookId)?.totalChapters ?: throw WebNovelBookRemovedException()
        }
        updateProgress(session.title, session.downloaded, session.max, session)
    }

    /**
     * Gộp các chương còn lại, hiện notification và đóng tác vụ.
     *
     * @param session Phiên tải.
     * @param result Kết quả thu thập.
     * @param isNewBook true nếu tác vụ là tải truyện mới.
     * @return Kết quả WorkManager.
     */
    private suspend fun finish(session: DownloadSession, result: CrawlResult, isNewBook: Boolean): Result {
        library.publish(session.bookId) ?: throw WebNovelBookRemovedException()
        val count = session.downloaded
        val siteUrl = result.failedUrl ?: result.lastChapterUrl
        if (siteUrl != null) {
            if (result.isRateLimited) paceStore.onRateLimited(siteUrl) else if (result.chapterCount > 0) paceStore.onSuccess(siteUrl)
        }
        // Trang đang hạn chế: giữ phần đã tải, nghỉ vài phút rồi tải tiếp thay vì gọi dồn.
        if (result.isRateLimited && cooldowns < MAX_COOLDOWNS) return Result.retry()
        // Chương kế trỏ lại chương đã có nghĩa là truyện chưa có chương mới.
        val reason = if (result.stoppedReason == CrawlStopReason.LOOP_DETECTED && result.chapterCount == 0) {
            CrawlStopReason.NO_NEXT_LINK
        } else {
            result.stoppedReason
        }
        if (count == 0 && reason.isInterruption) {
            showResultNotification(session.title, appContext.getString(R.string.web_novel_download_failed), result.failedUrl)
            return Result.failure(workDataOf(KEY_STOP_REASON to reason.name, KEY_FAILED_URL to result.failedUrl))
        }
        val message = when {
            count == 0 -> appContext.getString(R.string.web_novel_no_new_chapters)
            reason.isInterruption -> appContext.getString(R.string.web_novel_append_partial, count, session.title)
            isNewBook -> appContext.getString(R.string.web_novel_download_success, session.title, count)
            else -> appContext.getString(R.string.web_novel_append_success, count, session.title)
        }
        showResultNotification(session.title, message, result.failedUrl)
        return Result.success(
            workDataOf(
                KEY_BOOK_ID to session.bookId,
                KEY_CHAPTER_COUNT to count,
                KEY_STOP_REASON to reason.name,
                KEY_FAILED_URL to result.failedUrl
            )
        )
    }

    /**
     * Chạy phần tải và bảo đảm các chương đã tải được gộp vào sách kể cả khi bị hủy hoặc gặp lỗi.
     *
     * @param bookId ID sách (có thể chưa được tạo nếu chưa tải xong chương đầu).
     * @param title Tiêu đề notification khi lỗi.
     * @param failedUrl Trang nguồn báo cho người dùng khi lỗi, null nếu không rõ.
     * @param block Phần tải chính.
     * @return Kết quả của [block], hoặc thất bại.
     */
    private suspend fun runSaving(bookId: String, title: String, failedUrl: String?, block: suspend () -> Result): Result =
        try {
            block().also { result ->
                // Tác vụ nghỉ rồi chạy lại vẫn cần biết sách và số chương đã tải.
                if (result !is Result.Retry) sourceStore.removeJob(id.toString())
            }
        } catch (error: CancellationException) {
            // Giữ thông tin tác vụ: WorkManager có thể chạy lại khi có mạng và tiếp tục từ chương cuối.
            publishQuietly(bookId)
            throw error
        } catch (_: WebNovelBookRemovedException) {
            sourceStore.removeJob(id.toString())
            Result.failure()
        } catch (error: Exception) {
            Log.w(LOG_TAG, "Web novel download failed: ${error.javaClass.simpleName}")
            publishQuietly(bookId)
            sourceStore.removeJob(id.toString())
            showResultNotification(title, appContext.getString(R.string.web_novel_download_failed), failedUrl)
            Result.failure(workDataOf(KEY_STOP_REASON to CrawlStopReason.FETCH_FAILED.name, KEY_FAILED_URL to failedUrl))
        }

    /**
     * Gộp các chương đã tải khi tác vụ kết thúc bất thường; lỗi được bỏ qua vì chương vẫn còn trong database.
     *
     * @param bookId ID sách.
     */
    private suspend fun publishQuietly(bookId: String) {
        withContext(NonCancellable) { runCatching { library.publish(bookId) } }
    }

    /**
     * Trạng thái một lần chạy tải chương.
     *
     * @param book Sách đích lúc bắt đầu.
     * @property downloaded Số chương tác vụ đã tải.
     * @property max Tổng số chương tác vụ cần tải.
     */
    private class DownloadSession(book: Book, var downloaded: Int, val max: Int) {
        val bookId: String = book.id
        val title: String = book.title
        var publishedChapters: Int = book.totalChapters
    }

    /**
     * Tạo crawler với nhịp tải phù hợp của site.
     *
     * @param url URL bất kỳ của site.
     * @return Crawler.
     */
    private fun createCrawler(url: String) = WebNovelCrawler(fetch = ::fetchHtml, politeDelayMs = paceStore.delayMs(url))

    /**
     * Tải HTML với User-Agent của tác vụ. Trang chỉ trả khung (chương do JavaScript vẽ) được nạp lại bằng WebView
     * ẩn như trình duyệt, vẫn theo nhịp tải của site.
     *
     * @param url URL cần tải.
     * @return HTML.
     * @throws WebFetchException Khi không tải được trang.
     */
    private suspend fun fetchHtml(url: String): String {
        val html = fetchWebNovelPage(url, userAgent)
        if (!isClientRenderedPage(html) || hasChapterContent(html, url)) return html
        return pageLoader.load(url) { rendered -> hasChapterContent(rendered, url) }
    }

    /**
     * Kiểm tra trang đã có nội dung chương, kể cả phần xem trước kèm lời nhắc đăng nhập (crawler sẽ từ chối lưu).
     *
     * @param html HTML trang.
     * @param url URL trang.
     * @return true nếu không cần chờ thêm.
     */
    private fun hasChapterContent(html: String, url: String): Boolean =
        ArticleExtractor.extract(html, url)?.let { it.truncated || isReadableWebChapter(it) } == true

    /**
     * Cập nhật tiến độ WorkManager và notification foreground.
     *
     * @param title Tên truyện hoặc URL.
     * @param count Số chương đã tải.
     * @param max Số chương tối đa.
     * @param session Phiên tải, null khi sách chưa được tạo.
     */
    private suspend fun updateProgress(title: String, count: Int, max: Int, session: DownloadSession? = null) {
        setProgress(
            workDataOf(
                KEY_CHAPTER_COUNT to count,
                KEY_MAX_CHAPTERS to max,
                KEY_BOOK_ID to session?.bookId,
                KEY_PUBLISHED_COUNT to (session?.publishedChapters ?: 0)
            )
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setContentTitle(appContext.getString(R.string.web_novel_download_notification_title, title))
            .setContentText(appContext.getString(R.string.web_novel_download_notification_progress, count, max))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(max, count.coerceIn(0, max), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(createLaunchAppPendingIntent())
            .build()
        val foreground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(progressNotificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(progressNotificationId, notification)
        }
        try {
            setForeground(foreground)
        } catch (_: IllegalStateException) {
            // Android 12+ chặn chạy foreground service khi app ở nền (ForegroundServiceStartNotAllowedException):
            // vẫn tải tiếp như worker thường, chỉ cập nhật notification tiến độ.
            usesPlainNotification = true
            notificationManager.notify(progressNotificationId, notification)
        }
    }

    /**
     * Hiển thị notification kết quả sau khi tác vụ kết thúc.
     *
     * @param title Tiêu đề notification.
     * @param message Nội dung đã bản địa hóa.
     * @param failedUrl Trang nguồn gặp lỗi để người dùng mở kiểm tra, hoặc null.
     */
    private fun showResultNotification(title: String, message: String, failedUrl: String? = null) {
        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setAutoCancel(true)
            .setContentIntent(createLaunchAppPendingIntent())
        failedUrl?.let { url ->
            val intent = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)?.apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            if (intent != null) {
                val pending = PendingIntent.getActivity(appContext, url.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                builder.addAction(android.R.drawable.ic_menu_view, appContext.getString(R.string.reader_web_open_source), pending)
            }
        }
        // Tag theo tác vụ để kết quả của truyện này không đè kết quả của truyện khác.
        notificationManager.notify(id.toString(), RESULT_NOTIFICATION_ID, builder.build())
    }

    /** Tạo notification channel riêng cho tải truyện từ web. */
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    appContext.getString(R.string.web_novel_download_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
            )
        }
    }

    /**
     * Tạo PendingIntent mở lại ứng dụng khi chạm notification.
     *
     * @return PendingIntent bất biến.
     */
    private fun createLaunchAppPendingIntent(): PendingIntent {
        val launchIntent = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName) ?: Intent()
        launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        return PendingIntent.getActivity(
            appContext, 0, launchIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val TAG = "web_novel_download"
        const val KEY_START_URL = "start_url"
        const val KEY_MAX_CHAPTERS = "max_chapters"
        const val KEY_TITLE = "title"
        const val KEY_BOOK_ID = "book_id"
        const val KEY_CHAPTER_COUNT = "chapter_count"
        const val KEY_PUBLISHED_COUNT = "published_count"
        const val KEY_COOLING_DOWN = "cooling_down"
        const val KEY_STOP_REASON = "stop_reason"
        const val KEY_FAILED_URL = "failed_url"
        const val KEY_USER_AGENT = "user_agent"
        const val KEY_APPEND_BOOK_ID = "append_book_id"
        const val DEFAULT_MAX_CHAPTERS = 50
        const val MAX_CHAPTERS = 2000
        private const val CHANNEL_ID = "web_novel_download_channel"
        private const val NOTIFICATION_ID_BASE = 41_000
        private const val RESULT_NOTIFICATION_ID = 4011
        internal const val BLOCKED_STATUS = 403
        internal const val BLOCKED_MESSAGE = "Blocked non-public address"
        private const val MAX_COOLDOWNS = 3
        private const val COOLDOWN_MS = 3L * 60L * 1000L
        private const val LOG_TAG = "WebNovelDownload"
        internal const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

        /**
         * Client HTTP dùng chung, không gắn interceptor xác thực của server EpubPro.
         *
         * Chỉ kết nối tới địa chỉ công khai: [Dns] lọc kết quả phân giải, còn network interceptor kiểm tra
         * địa chỉ socket thực tế của mọi request (kể cả sau redirect và URL dạng IP mà OkHttp không qua DNS),
         * chặn SSRF vào localhost/mạng LAN và DNS rebinding.
         */
        internal val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .cookieJar(WebViewCookieJar)
                .dns(PublicOnlyDns)
                .addNetworkInterceptor { chain ->
                    val remote = chain.connection()?.socket()?.inetAddress
                    if (remote != null && !PublicAddressPolicy.isPublic(remote)) {
                        throw WebFetchException(BLOCKED_STATUS, BLOCKED_MESSAGE)
                    }
                    chain.proceed(chain.request())
                }
                .build()
        }

        /** DNS chỉ trả về địa chỉ công khai; host chỉ phân giải ra địa chỉ nội bộ bị coi như không tồn tại. */
        private object PublicOnlyDns : Dns {
            /**
             * Phân giải host và loại địa chỉ nội bộ.
             *
             * @param hostname Tên host.
             * @return Danh sách địa chỉ công khai.
             * @throws UnknownHostException Nếu không còn địa chỉ công khai nào.
             */
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname).filter(PublicAddressPolicy::isPublic)
                if (addresses.isEmpty()) throw UnknownHostException(BLOCKED_MESSAGE)
                return addresses
            }
        }
    }
}
