package com.epubpro.core.storage

import android.content.Context
import android.webkit.WebSettings
import com.epubpro.core.storage.worker.WebNovelDownloadWorker
import com.epubpro.core.storage.worker.WebViewPageLoader
import com.epubpro.core.storage.worker.fetchWebNovelPage
import com.epubpro.core.webnovel.ArticleExtractor
import com.epubpro.core.webnovel.CrawlStopReason
import com.epubpro.core.webnovel.WebFetchException
import com.epubpro.core.webnovel.WebNovelBlockDetector
import com.epubpro.core.webnovel.WebNovelCrawler
import com.epubpro.core.webnovel.isReadableWebChapter
import com.epubpro.domain.repository.BookRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Kết quả lấy chương kế tiếp cho người đang đọc. */
sealed interface NextWebChapter {
    /** Sách đã có thêm chương. */
    data object Added : NextWebChapter

    /** Truyện chưa có chương mới. */
    data object NoMore : NextWebChapter

    /** Trang cần người dùng mở trong trình duyệt (xác minh, đăng nhập). */
    data class NeedsBrowser(val url: String) : NextWebChapter

    /** Lỗi mạng hoặc lỗi ghi sách. */
    data object Failed : NextWebChapter
}

/**
 * Lấy đúng một chương kế tiếp cho người đang đọc tới chương cuối, ưu tiên thứ đã có:
 * chương đang chờ trong database → chương mà tác vụ nền đang tải → gọi trực tiếp → mở bằng WebView không hiển thị.
 */
@Singleton
class WebNovelNextChapterLoader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val books: BookRepository,
    private val sources: WebNovelSourceStore,
    private val library: WebNovelLibrary,
    private val paceStore: WebNovelSitePaceStore,
    private val pageLoader: WebViewPageLoader
) {
    private val defaultUserAgent: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: WebNovelDownloadWorker.DEFAULT_USER_AGENT
    }

    /**
     * Lấy chương kế tiếp.
     *
     * @param bookId ID sách truyện web.
     * @param knownChapters Số chương caller đang có; sách nhiều hơn số này được coi là đã có chương mới.
     * @return Kết quả; không ném lỗi ngoài huỷ coroutine.
     */
    suspend fun load(bookId: String, knownChapters: Int): NextWebChapter = withContext(Dispatchers.IO) {
        try {
            val lock = library.downloadLock(bookId)
            while (true) {
                val total = library.publish(bookId)?.totalChapters ?: return@withContext NextWebChapter.Failed
                if (total > knownChapters) return@withContext NextWebChapter.Added
                // Tác vụ nền đang tải chính sách này: chờ chương tiếp của nó thay vì gọi trang lần nữa.
                if (lock.tryLock()) break
                delay(WAIT_INTERVAL_MS)
            }
            try {
                fetchOne(bookId)
            } finally {
                lock.unlock()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            NextWebChapter.Failed
        }
    }

    /**
     * Tải chương sau chương cuối, thử gọi trực tiếp trước rồi mới mở bằng WebView.
     *
     * @param bookId ID sách; caller đã giữ khóa tải của sách.
     * @return Kết quả.
     */
    private suspend fun fetchOne(bookId: String): NextWebChapter {
        val book = books.getBookById(bookId) ?: return NextWebChapter.Failed
        val source = sources.get(bookId) ?: return NextWebChapter.Failed
        val site = source.lastChapterUrl
        val knownUrls = library.knownChapterUrls(book) + source.startUrl + source.lastChapterUrl
        var directStatus: Int? = null
        var blockedUrl = sources.getNextUrl(bookId, source.lastChapterUrl) ?: source.lastChapterUrl

        if (!paceStore.needsBrowser(site)) {
            val direct = attempt(bookId, source, knownUrls) { url ->
                try {
                    fetchWebNovelPage(url, source.userAgent ?: defaultUserAgent)
                } catch (error: WebFetchException) {
                    directStatus = error.statusCode ?: OFFLINE_STATUS
                    throw error
                }
            }
            when (direct) {
                Attempt.Added -> return NextWebChapter.Added
                Attempt.NoMore -> return NextWebChapter.NoMore
                is Attempt.Blocked -> blockedUrl = direct.url
            }
            if (directStatus == RATE_LIMITED_STATUS) paceStore.onRateLimited(site)
            // Không có mạng thì WebView cũng không nạp được.
            if (directStatus == OFFLINE_STATUS) return NextWebChapter.Failed
        }

        return when (val rendered = attempt(bookId, source, knownUrls) { url -> pageLoader.load(url) { isChapterReady(it, url) } }) {
            Attempt.Added -> {
                // Chỉ ghi nhớ khi gọi trực tiếp thất bại còn trình duyệt đọc được.
                if (directStatus != RATE_LIMITED_STATUS) paceStore.markNeedsBrowser(site)
                NextWebChapter.Added
            }
            Attempt.NoMore -> NextWebChapter.NoMore
            is Attempt.Blocked -> NextWebChapter.NeedsBrowser(rendered.url.ifEmpty { blockedUrl })
        }
    }

    /** Kết quả một cách tải. */
    private sealed interface Attempt {
        data object Added : Attempt
        data object NoMore : Attempt

        /** Trang không trả nội dung chương. */
        data class Blocked(val url: String) : Attempt
    }

    /**
     * Thử tải chương kế bằng một cách lấy trang.
     *
     * @param bookId ID sách.
     * @param source Nguồn web của sách.
     * @param knownUrls URL các chương đã có.
     * @param fetch Cách lấy HTML.
     * @return Kết quả.
     */
    private suspend fun attempt(
        bookId: String,
        source: WebNovelSource,
        knownUrls: Set<String>,
        fetch: suspend (String) -> String
    ): Attempt {
        val crawler = WebNovelCrawler(fetch = fetch, politeDelayMs = PART_DELAY_MS, maxRetries = 0)
        val nextUrl = sources.getNextUrl(bookId, source.lastChapterUrl) ?: try {
            crawler.findNextChapterUrl(source.lastChapterUrl) ?: return Attempt.NoMore
        } catch (_: WebFetchException) {
            return Attempt.Blocked(source.lastChapterUrl)
        }
        val result = crawler.crawl(nextUrl, 1, previousUrl = source.lastChapterUrl, knownUrls = knownUrls) { article ->
            library.stage(bookId, article)
        }
        if (result.chapterCount > 0) {
            library.publish(bookId)
            return Attempt.Added
        }
        return if (result.stoppedReason == CrawlStopReason.FETCH_FAILED || result.stoppedReason == CrawlStopReason.EXTRACTION_FAILED ||
            result.stoppedReason == CrawlStopReason.LOGIN_REQUIRED
        ) {
            Attempt.Blocked(result.failedUrl ?: nextUrl)
        } else {
            Attempt.NoMore
        }
    }

    /**
     * Kiểm tra trang đã hiện nội dung chương đọc được.
     *
     * @param html HTML đang hiển thị.
     * @param url URL trang.
     * @return true nếu đủ nội dung, hoặc trang đã hiện lời nhắc đăng nhập (chờ thêm cũng không có chương đầy đủ).
     */
    private fun isChapterReady(html: String, url: String): Boolean =
        ArticleExtractor.extract(html, url)?.let { article ->
            article.truncated || isReadableWebChapter(article) && !WebNovelBlockDetector.isBlocked(html, article) &&
                !WebNovelBlockDetector.isStrayPage(html, article)
        } == true

    private companion object {
        const val WAIT_INTERVAL_MS = 700L
        const val PART_DELAY_MS = 500L
        const val RATE_LIMITED_STATUS = 429
        const val OFFLINE_STATUS = -1
    }
}
