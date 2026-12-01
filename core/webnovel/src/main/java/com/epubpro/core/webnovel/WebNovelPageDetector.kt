package com.epubpro.core.webnovel

import org.jsoup.Jsoup

/** Trang đang duyệt có thể đọc bằng Reader. */
sealed interface WebNovelPage {
    /** Tên truyện hoặc tên chương để hiển thị. */
    val title: String

    /** Trang giới thiệu truyện có danh sách chương hoặc nút đọc từ đầu. */
    data class Landing(override val title: String) : WebNovelPage

    /** Trang nội dung một chương. */
    data class Chapter(override val title: String) : WebNovelPage
}

/**
 * Nhận diện trang truyện chữ khi người dùng lướt web (ví dụ từ kết quả Google) để gợi ý đọc bằng Reader.
 *
 * Ưu tiên không gợi ý nhầm hơn là gợi ý đủ: trang tin, mạng xã hội, trang tìm kiếm và truyện tranh bị loại;
 * người dùng vẫn mở được Reader bằng nút trên thanh công cụ khi trang không được gợi ý.
 */
object WebNovelPageDetector {
    private const val MIN_CHAPTER_CHARS = 800
    private const val MIN_LANDING_CHAPTERS = 5
    private val excludedSites = Regex(
        "(?:^|\\.)(?:google|bing|duckduckgo|yahoo|coccoc|brave|facebook|youtube|tiktok|twitter|x|instagram|reddit|" +
            "wikipedia|wikimedia|pinterest|zalo|shopee|tiki|lazada)(?:\\.[a-z]{2,3}){1,2}$"
    )
    private val comicPattern = Regex("(?iu)truyện tranh|truyen-?tranh|\\bmanga\\b|\\bmanhwa\\b|\\bmanhua\\b|webtoon|\\bcomics?\\b")

    /**
     * Kiểm tra nhanh URL có đáng để lấy nội dung trang không.
     *
     * @param url URL trang.
     * @return false với trang tìm kiếm, mạng xã hội, trang bán hàng.
     */
    fun isCandidate(url: String): Boolean {
        val site = WebNovelUrls.siteOf(url) ?: return false
        return !excludedSites.containsMatchIn(site)
    }

    /**
     * Nhận diện trang.
     *
     * @param html HTML đang hiển thị.
     * @param url URL trang.
     * @return Loại trang truyện, hoặc null nếu không đủ chắc chắn.
     */
    fun detect(html: String, url: String): WebNovelPage? {
        if (!isCandidate(url)) return null
        val pageTitle = Jsoup.parse(html).title().trim()
        if (comicPattern.containsMatchIn(pageTitle) || comicPattern.containsMatchIn(url)) return null
        detectChapter(html, url, pageTitle)?.let { return it }
        // Trang chủ liệt kê chương mới của nhiều truyện (hoặc tít báo) chứ không phải một truyện.
        if (isHomePage(url)) return null
        val landing = NovelLandingDetector.detect(html, url) ?: return null
        // Tít dạng "5 điều cần biết" cũng bắt đầu bằng số nên chỉ tính link ghi rõ chương ở chữ hoặc URL.
        val marked = landing.chapters.filter { isExplicitChapter(it) }
        val first = landing.firstChapter
        val hasStart = first != null && (isExplicitChapter(first) || landing.chapters.none { it.url == first.url })
        return if (hasStart || marked.size >= MIN_LANDING_CHAPTERS) WebNovelPage.Landing(shortTitle(html, pageTitle)) else null
    }

    /**
     * Kiểm tra URL là trang chủ của site.
     *
     * @param url URL trang.
     * @return true nếu không có đường dẫn lẫn query.
     */
    private fun isHomePage(url: String): Boolean =
        WebNovelUrls.withoutFragment(url).substringAfter("://").substringAfter('/', "").isBlank()

    /**
     * Kiểm tra liên kết ghi rõ là chương ở chữ hiển thị hoặc URL.
     *
     * @param link Liên kết chương.
     * @return true nếu có dấu hiệu số chương.
     */
    private fun isExplicitChapter(link: NovelChapterLink): Boolean =
        NovelLandingDetector.hasChapterMarker(link.title) || NovelLandingDetector.hasChapterMarker(link.url.substringAfter("://"))

    /**
     * Nhận diện trang chương: có dấu hiệu số chương, đủ nội dung đọc được và có liên kết chương kề.
     *
     * @param html HTML trang.
     * @param url URL trang.
     * @param pageTitle Tiêu đề trang.
     * @return Trang chương hoặc null.
     */
    private fun detectChapter(html: String, url: String, pageTitle: String): WebNovelPage.Chapter? {
        val path = url.substringAfter("://")
        val article = ArticleExtractor.extract(html, url) ?: return null
        val marked = NovelLandingDetector.hasChapterMarker(path) || NovelLandingDetector.hasChapterMarker(pageTitle) ||
            NovelLandingDetector.hasChapterMarker(article.title)
        if (!marked || article.textLength < MIN_CHAPTER_CHARS || !isReadableWebChapter(article)) return null
        if (article.links.next == null && article.links.previous == null) return null
        // Trang giới thiệu có phần mô tả dài và link "chương mới nhất" không phải là trang chương.
        if (!NovelLandingDetector.hasChapterMarker(path) && NovelLandingDetector.isLandingPage(html, url, article.title)) return null
        return WebNovelPage.Chapter(article.novelTitle?.let { "$it - ${article.title}" } ?: article.title)
    }

    /**
     * Tên truyện trên trang giới thiệu: `h1` nếu có, nếu không thì phần đầu của tiêu đề trang.
     *
     * @param html HTML trang.
     * @param pageTitle Tiêu đề trang.
     * @return Tên hiển thị.
     */
    private fun shortTitle(html: String, pageTitle: String): String =
        Jsoup.parse(html).selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: pageTitle.split(" - ", " | ", " – ").first().trim()
}
