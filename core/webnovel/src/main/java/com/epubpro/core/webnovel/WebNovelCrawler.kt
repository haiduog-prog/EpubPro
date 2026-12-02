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

    /** Trang chỉ cho đọc phần đầu chương và đòi đăng nhập hoặc mua để đọc tiếp. */
    LOGIN_REQUIRED(true),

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
        val visited = knownUrls.mapTo(mutableSetOf(), WebNovelUrls::chapterKey)
        var lastParagraphs: List<String>? = null
        var count = 0
        var previous = previousUrl
        var url: String? = startUrl
        var failedUrl: String? = null
        var skipped = 0
        var reason = CrawlStopReason.NO_NEXT_LINK

        while (url != null) {
            currentCoroutineContext().ensureActive()
            if (count >= maxChapters) {
                reason = CrawlStopReason.LIMIT_REACHED
                break
            }
            if (!visited.add(WebNovelUrls.chapterKey(url))) {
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
            val skipTo = if (firstPart == null && previous != null && skipped < MAX_SKIPPED_NOTES) noteNextUrl(html, url, previous) else null
            if (skipTo != null) {
                skipped++
                url = skipTo
                delay(politeDelayMs)
                continue
            }
            val rejected = firstPart != null && (WebNovelBlockDetector.isBlocked(html, firstPart) ||
                (previous != null && ChapterLinkDetector.compareSequentialUrls(previous, url) != 1 &&
                    WebNovelBlockDetector.isStrayPage(html, firstPart)))
            if (firstPart == null || rejected) {
                reason = if (firstPart?.truncated == true) CrawlStopReason.LOGIN_REQUIRED else CrawlStopReason.EXTRACTION_FAILED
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
                reason = if (article.truncated) CrawlStopReason.LOGIN_REQUIRED else CrawlStopReason.EXTRACTION_FAILED
                failedUrl = url
                break
            }
            // Site trả lại đúng chương trước ở URL khác (hết truyện, lỗi trang): không lưu lặp.
            if (article.paragraphs == lastParagraphs) {
                reason = CrawlStopReason.LOOP_DETECTED
                break
            }
            lastParagraphs = article.paragraphs
            onChapter(article)
            count++
            skipped = 0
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
     * Nhận ra thông báo ngắn của tác giả nằm giữa các chương (xin nghỉ, cầu phiếu) để bỏ qua thay vì dừng tải.
     *
     * Chỉ bỏ qua khi trang nối đúng với chương trước, có chương sau và không mang số chương, để chương bị khóa
     * không bị bỏ sót âm thầm.
     *
     * @param html HTML trang quá ngắn để là chương.
     * @param url URL trang.
     * @param previousUrl URL chương liền trước.
     * @return URL chương sau, hoặc null nếu không phải thông báo.
     */
    private fun noteNextUrl(html: String, url: String, previousUrl: String): String? {
        val document = org.jsoup.Jsoup.parse(html, url)
        val heading = document.selectFirst("h1")?.text().orEmpty()
        if (listOf(url.substringAfter("://"), document.title(), heading).any(NovelLandingDetector::hasChapterMarker)) return null
        val links = ChapterLinkDetector.detect(document, url)
        val followsPrevious = links.previous?.let(WebNovelUrls::withoutFragment) == WebNovelUrls.withoutFragment(previousUrl)
        return links.next.takeIf { followsPrevious }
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
        val complete = appendChapterParts(article, mutableSetOf(WebNovelUrls.chapterKey(chapterUrl)))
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
            if (!visited.add(WebNovelUrls.chapterKey(next))) return withoutNext
            delay(politeDelayMs)
            val html = fetchWithRetry(next) ?: return null
            // Phần cuối có thể quá ngắn để bóc tách: giữ các phần đã có và dừng ở chương này.
            val partArticle = ArticleExtractor.extract(html, next) ?: return withoutNext
            // `page=2` thường là phân trang bình luận: nội dung chương lặp lại nguyên vẹn nên không ghép.
            val seen = first.paragraphs.toSet()
            if (partArticle.paragraphs.count { it in seen } * 2 >= partArticle.paragraphs.size) return withoutNext
            article = article.copy(
                paragraphs = joinParts(article.paragraphs, partArticle.paragraphs, first.title),
                links = partArticle.links.copy(previous = first.links.previous)
            )
        }
        return article
    }

    /**
     * Nối hai phần của một chương: bỏ dòng nhắc chuyển trang và tiêu đề lặp lại ở đầu phần sau.
     *
     * @param previous Đoạn văn các phần trước.
     * @param part Đoạn văn phần sau.
     * @param title Tiêu đề chương.
     * @return Đoạn văn đã nối.
     */
    private fun joinParts(previous: List<String>, part: List<String>, title: String): List<String> {
        val head = previous.dropLastWhile { partNotice.containsMatchIn(it) && it.length < MAX_NOTICE_LENGTH }
        val tail = part.dropWhile { line ->
            line.length < MAX_NOTICE_LENGTH &&
                (partNotice.containsMatchIn(line) || line.replace(partNumber, "").trim().equals(title.replace(partNumber, "").trim(), ignoreCase = true))
        }
        return head + tail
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
        const val MAX_CHAPTER_PARTS = 50
        const val MAX_NOTICE_LENGTH = 80
        val partNotice = Regex("(?iu)本章未完|点击下一页|點擊下一頁|请翻页|\\(?(?:còn tiếp|xem tiếp trang sau|chương này chưa hết)")
        val partNumber = Regex("[(（]?\\s*(?:第)?\\d+\\s*/\\s*\\d+\\s*(?:页|頁)?\\s*[)）]?")
        /** Số thông báo liên tiếp tối đa được bỏ qua giữa hai chương. */
        const val MAX_SKIPPED_NOTES = 3
        const val MAX_RETRY_DELAY_MS = 60_000L
    }
}
