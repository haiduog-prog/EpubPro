package com.epubpro.core.webnovel

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Lỗi khi tải một trang thất bại.
 *
 * @property statusCode Mã HTTP nếu có (ví dụ 429), null nếu lỗi mạng.
 * @param message Mô tả kỹ thuật phục vụ chẩn đoán.
 * @property retryAfterMs Thời gian chờ máy chủ yêu cầu (`Retry-After`), null nếu không có.
 */
class WebFetchException(val statusCode: Int?, message: String, val retryAfterMs: Long? = null) :
    java.io.IOException(message)

/**
 * Kết quả một lần thu thập. Nội dung từng chương được giao ngay cho callback của [WebNovelCrawler.crawl] nên
 * không giữ lại ở đây, tránh chiếm bộ nhớ khi tải hàng nghìn chương.
 *
 * @property chapterCount Số chương đã tải.
 * @property stoppedReason Lý do dừng.
 * @property lastChapterUrl URL chương cuối cùng tải thành công, null nếu chưa tải được chương nào.
 * @property failedUrl URL trang không tải hoặc bóc tách được, null nếu không gặp lỗi.
 * @property failedStatus Mã HTTP của lần tải lỗi cuối, null nếu không lỗi hoặc lỗi mạng.
 */
data class CrawlResult(
    val chapterCount: Int,
    val stoppedReason: CrawlStopReason,
    val lastChapterUrl: String? = null,
    val failedUrl: String? = null,
    val failedStatus: Int? = null
) {
    /** true nếu trang báo quá tải và nên nghỉ lâu trước khi tải tiếp. */
    val isRateLimited: Boolean get() = stoppedReason == CrawlStopReason.FETCH_FAILED && (failedStatus == 429 || failedStatus == 503)
}

/**
 * Lý do dừng thu thập.
 *
 * @property isInterruption true nếu việc tải bị gián đoạn chứ không kết thúc bình thường.
 */
enum class CrawlStopReason(val isInterruption: Boolean) {
    /** Đã đủ số chương yêu cầu. */
    LIMIT_REACHED(false),

    /** Không còn liên kết chương sau, hoặc liên kết trỏ về trang giới thiệu truyện. */
    NO_NEXT_LINK(false),

    /** Liên kết chương sau quay về trang đã tải (vòng lặp). */
    LOOP_DETECTED(true),

    /** Trang không bóc tách được nội dung đọc được. */
    EXTRACTION_FAILED(true),

    /** Trang tải lỗi sau khi đã thử lại. */
    FETCH_FAILED(true)
}

/**
 * Thu thập lần lượt các chương bằng cách đi theo liên kết "chương sau".
 *
 * Tải tuần tự với khoảng nghỉ giữa các trang và lùi thời gian khi máy chủ trả `429`/`503` để không gây tải
 * cho site nguồn. Lớp không phụ thuộc HTTP client cụ thể nên kiểm thử được bằng hàm [fetch] giả.
 *
 * @param fetch Hàm tải HTML của một URL; ném [WebFetchException] khi lỗi.
 * @param politeDelayMs Khoảng nghỉ giữa hai lần tải.
 * @param maxRetries Số lần thử lại cho lỗi tạm thời.
 */
class WebNovelCrawler(
    private val fetch: suspend (url: String) -> String,
    private val politeDelayMs: Long = 800L,
    private val maxRetries: Int = 3
) {
    /** Mã HTTP của lần tải lỗi gần nhất. */
    private var lastFailedStatus: Int? = null

    /**
     * Tải tối đa [maxChapters] chương bắt đầu từ [startUrl].
     *
     * @param startUrl URL chương đầu tiên.
     * @param maxChapters Số chương tối đa.
     * @param previousUrl URL chương liền trước nếu đang tải nối, để nhận ra liên kết trỏ về trang giới thiệu.
     * @param knownUrls URL các chương đã có; gặp lại thì dừng vì vòng lặp.
     * @param onChapter Nhận từng chương ngay khi tải xong, theo đúng thứ tự.
     * @return Kết quả thu thập; có thể ít chương hơn yêu cầu.
     */
    suspend fun crawl(
        startUrl: String,
        maxChapters: Int,
        previousUrl: String? = null,
        knownUrls: Set<String> = emptySet(),
        onChapter: suspend (article: WebArticle) -> Unit = {}
    ): CrawlResult {
        val visited = knownUrls.mapTo(mutableSetOf(), WebNovelUrls::withoutFragment)
        var count = 0
        var previous = previousUrl
        var url: String? = startUrl
        var failedUrl: String? = null
        var reason = CrawlStopReason.NO_NEXT_LINK

        while (url != null) {
            currentCoroutineContext().ensureActive()
            if (count >= maxChapters) {
                reason = CrawlStopReason.LIMIT_REACHED
                break
            }
            if (!visited.add(WebNovelUrls.withoutFragment(url))) {
                reason = CrawlStopReason.LOOP_DETECTED
                break
            }
            val html = fetchWithRetry(url)
            if (html == null) {
                reason = CrawlStopReason.FETCH_FAILED
                failedUrl = url
                break
            }
            val firstPart = ArticleExtractor.extract(html, url)
            if (previous != null && isLanding(html, url, previous, firstPart?.title.orEmpty())) break
            val rejected = firstPart != null && (WebNovelBlockDetector.isBlocked(html, firstPart) ||
                (previous != null && ChapterLinkDetector.compareSequentialUrls(previous, url) != 1 &&
                    WebNovelBlockDetector.isStrayPage(html, firstPart)))
            if (firstPart == null || rejected) {
                reason = CrawlStopReason.EXTRACTION_FAILED
                failedUrl = url
                break
            }
            val article = appendChapterParts(firstPart, visited)
            if (article == null) {
                reason = CrawlStopReason.FETCH_FAILED
                failedUrl = url
                break
            }
            // Trang chặn bot hoặc chữ bị mã hóa bằng font riêng không được lưu thành chương.
            if (!isReadableWebChapter(article)) {
                reason = CrawlStopReason.EXTRACTION_FAILED
                failedUrl = url
                break
            }
            onChapter(article)
            count++
            previous = url
            url = article.links.next
            if (url != null && count < maxChapters) delay(politeDelayMs)
        }
        return CrawlResult(
            count, reason, previous.takeIf { count > 0 }, failedUrl,
            lastFailedStatus.takeIf { reason == CrawlStopReason.FETCH_FAILED }
        )
    }

    /**
     * Tìm URL chương kế tiếp của một chương đã tải trước đó (truyện đang ra có thể đã có chương mới).
     *
     * @param chapterUrl URL chương cuối đã tải.
     * @return URL chương sau, hoặc null nếu chưa có chương mới.
     * @throws WebFetchException Nếu không tải hoặc bóc tách được trang chương cuối.
     */
    suspend fun findNextChapterUrl(chapterUrl: String): String? {
        val html = fetchWithRetry(chapterUrl) ?: throw WebFetchException(null, "Cannot fetch last chapter")
        val article = ArticleExtractor.extract(html, chapterUrl)
            ?: throw WebFetchException(null, "Cannot extract last chapter")
        val complete = appendChapterParts(article, mutableSetOf(WebNovelUrls.withoutFragment(chapterUrl)))
            ?: throw WebFetchException(null, "Cannot fetch last chapter parts")
        return complete.links.next
    }

    /**
     * Kiểm tra trang vừa tải là trang giới thiệu truyện chứ không phải chương kế tiếp.
     *
     * @param html HTML trang.
     * @param url URL trang.
     * @param previousUrl URL chương liền trước.
     * @param title Tiêu đề đã bóc tách, rỗng nếu không có.
     * @return true nếu là trang giới thiệu.
     */
    private fun isLanding(html: String, url: String, previousUrl: String, title: String): Boolean =
        WebNovelUrls.isAncestor(url, previousUrl) || NovelLandingDetector.isLandingPage(html, url, title)

    /**
     * Ghép các trang còn lại của một chương bị site chia nhỏ thành một chương duy nhất.
     *
     * @param first Phần đầu của chương.
     * @param visited URL đã tải; được bổ sung URL các phần.
     * @return Chương đầy đủ với liên kết chương sau của phần cuối, hoặc null nếu một phần không tải được.
     */
    private suspend fun appendChapterParts(first: WebArticle, visited: MutableSet<String>): WebArticle? {
        var article = first
        for (part in 2..MAX_CHAPTER_PARTS) {
            val next = article.links.next ?: return article
            if (!WebNovelUrls.isChapterPart(first.url, next, part)) return article
            val withoutNext = article.copy(links = article.links.copy(next = null))
            if (!visited.add(WebNovelUrls.withoutFragment(next))) return withoutNext
            delay(politeDelayMs)
            val html = fetchWithRetry(next) ?: return null
            // Phần cuối có thể quá ngắn để bóc tách: giữ các phần đã có và dừng ở chương này.
            val partArticle = ArticleExtractor.extract(html, next) ?: return withoutNext
            // `page=2` thường là phân trang bình luận: nội dung chương lặp lại nguyên vẹn nên không ghép.
            val seen = first.paragraphs.toSet()
            if (partArticle.paragraphs.count { it in seen } * 2 >= partArticle.paragraphs.size) return withoutNext
            article = article.copy(
                paragraphs = article.paragraphs + partArticle.paragraphs,
                links = partArticle.links.copy(previous = first.links.previous)
            )
        }
        return article
    }

    /**
     * Tải một trang, thử lại với thời gian chờ tăng dần cho lỗi mạng, `429` và `5xx`.
     *
     * @param url URL cần tải.
     * @return HTML, hoặc null nếu vẫn lỗi sau khi thử lại hoặc gặp lỗi vĩnh viễn (`4xx` khác 429).
     */
    private suspend fun fetchWithRetry(url: String): String? {
        var attempt = 0
        while (true) {
            try {
                return fetch(url)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: java.io.IOException) {
                val fetchError = error as? WebFetchException
                val status = fetchError?.statusCode
                val transient = status == null || status == 429 || status >= 500
                lastFailedStatus = status
                // Trang đang hạn chế: chỉ thử lại một lần rồi để caller nghỉ lâu, không dồn thêm request.
                val retries = if (status == 429 || status == 503) minOf(maxRetries, 1) else maxRetries
                if (!transient || attempt >= retries) return null
                attempt++
                val backoff = politeDelayMs * (1L shl attempt.coerceIn(0, 10)) * 2
                delay(maxOf(backoff, fetchError?.retryAfterMs ?: 0L).coerceAtMost(MAX_RETRY_DELAY_MS))
            }
        }
    }

    private companion object {
        /** Số trang tối đa của một chương bị chia nhỏ. */
        const val MAX_CHAPTER_PARTS = 20
        const val MAX_RETRY_DELAY_MS = 60_000L
    }
}
