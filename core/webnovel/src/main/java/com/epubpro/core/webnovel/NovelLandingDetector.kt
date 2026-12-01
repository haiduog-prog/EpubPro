package com.epubpro.core.webnovel

import java.net.URI
import org.jsoup.Jsoup

/** Liên kết chương trên trang giới thiệu truyện. */
data class NovelChapterLink(val title: String, val url: String, val number: Int)

/** Kết quả nhận diện trang giới thiệu và các chương được trang cung cấp. */
data class NovelLanding(val chapters: List<NovelChapterLink>, val firstChapter: NovelChapterLink?)

/** Nhận diện trang giới thiệu dựa trên liên kết, không tự tạo đường dẫn chương. */
object NovelLandingDetector {
    private val chapterNumber = Regex("(?iu)^(?:chương|chuong|chapter)\\s*0*(\\d+)\\b|^0*(\\d+)\\s+")
    private val chapterMarker = Regex("(?iu)(?:chương|chuong|chapter|chap|quyển|quyen)[\\s_/.-]*\\d+|第.{1,9}[章节節回话話]")
    private val numberedPage = Regex("\\d+(?:\\.[A-Za-z]{2,5})?/?$")
    private val readFromStart = Regex("(?iu)^(?:đọc từ đầu|bắt đầu đọc|đọc truyện từ đầu|đọc từ chương 1|start reading|read first(?: chapter)?|开始阅读|開始閱讀)$")
    private val leadingSymbols = Regex("^[^\\p{L}\\p{N}]+")
    private const val MIN_SLUG_LENGTH = 3
    private const val MIN_LANDING_CHAPTERS = 5
    private val pageChapter = Regex("(?iu)^(?:chương|chuong|chapter)\\s*\\d+\\b")

    /**
     * Tìm các liên kết chương cùng host trên trang giới thiệu; trang chương không được coi là danh sách.
     *
     * @param html HTML của trang đang hiển thị.
     * @param url URL trang gốc để kiểm tra host và phân giải liên kết.
     * @return Danh sách chương nếu nhận diện được trang giới thiệu, hoặc null.
     */
    fun detect(html: String, url: String): NovelLanding? {
        val page = runCatching { URI(url) }.getOrNull() ?: return null
        val doc = Jsoup.parse(html, url)
        val title = doc.title().trim()
        if (pageChapter.containsMatchIn(title) || doc.select("h1").any { pageChapter.containsMatchIn(it.text().trim()) }) return null
        val chapters = doc.select("a[href]").mapNotNull { link ->
            val label = link.text().trim().replace(Regex("\\s+"), " ")
            val match = chapterNumber.find(label) ?: return@mapNotNull null
            val number = (match.groupValues[1].ifEmpty { match.groupValues[2] }).toIntOrNull() ?: return@mapNotNull null
            if (number <= 0) return@mapNotNull null
            val target = link.absUrl("href").substringBefore('#')
            val uri = runCatching { URI(target) }.getOrNull() ?: return@mapNotNull null
            if (uri.scheme?.lowercase() !in listOf("http", "https") || !WebNovelUrls.isSameSite(uri.host, page.host) || target == url.substringBefore('#')) return@mapNotNull null
            NovelChapterLink(label, target, number)
        }.distinctBy { it.url }.sortedBy { it.number }
        val startLink = findStartLink(doc, url, page.host)
        if (chapters.isEmpty()) {
            val bookMetadata = doc.select("script[type=application/ld+json]").any {
                Regex("\"@type\"\\s*:\\s*\"(?:Book|Novel)\"", RegexOption.IGNORE_CASE).containsMatchIn(it.data())
            } || doc.selectFirst("meta[property=og:type]")?.attr("content")?.equals("book", true) == true
            return if (bookMetadata) NovelLanding(emptyList(), startLink) else null
        }
        val parentPath = page.path.orEmpty().trimEnd('/') + "/"
        val slug = page.path.orEmpty().trimEnd('/').substringAfterLast('/').substringBeforeLast('.')
        val numberedFirst = chapters.filter { it.number == 1 }
        val first = numberedFirst.singleOrNull { URI(it.url).path.orEmpty().startsWith(parentPath) }
            ?: numberedFirst.singleOrNull { slug.length >= MIN_SLUG_LENGTH && URI(it.url).path.orEmpty().contains("/$slug") }
            ?: startLink
        return NovelLanding(chapters, first)
    }

    /**
     * Tìm nút "Đọc từ đầu" trỏ tới chương đầu cùng site.
     *
     * @param doc Trang giới thiệu.
     * @param url URL trang giới thiệu.
     * @param host Host của trang.
     * @return Liên kết chương đầu, hoặc null.
     */
    private fun findStartLink(doc: org.jsoup.nodes.Document, url: String, host: String?): NovelChapterLink? =
        doc.select("a[href]").firstNotNullOfOrNull { link ->
            // Nhiều site đặt biểu tượng trước chữ ("📖 Đọc từ đầu").
            val label = link.text().ifBlank { link.attr("title") }.replace(leadingSymbols, "").trim()
            val target = link.absUrl("href").substringBefore('#')
            val isStart = readFromStart.matches(label) && target.startsWith("http") && target != url.substringBefore('#') &&
                WebNovelUrls.isSameSite(runCatching { URI(target).host }.getOrNull(), host) &&
                !WebNovelUrls.isAncestor(target, url)
            if (isStart) NovelChapterLink(label, target, 1) else null
        }

    /**
     * Kiểm tra chuỗi (tiêu đề hoặc URL) có dấu hiệu số chương.
     *
     * @param value Chuỗi cần kiểm tra.
     * @return true nếu giống chương cụ thể.
     */
    fun hasChapterMarker(value: String): Boolean = chapterMarker.containsMatchIn(value)

    /**
     * Kiểm tra chặt hơn [detect] cho crawler: chỉ kết luận trang giới thiệu khi có nhiều link chương và không có
     * dấu hiệu số chương ở tiêu đề hay URL, để trang chương có danh sách "chương mới" bên lề không bị bỏ nhầm.
     *
     * @param html HTML trang vừa tải.
     * @param url URL trang.
     * @param articleTitle Tiêu đề đã bóc tách.
     * @return true nếu gần như chắc chắn là trang giới thiệu truyện.
     */
    fun isLandingPage(html: String, url: String, articleTitle: String): Boolean {
        val title = Jsoup.parse(html).title()
        if (listOf(articleTitle, title, url.substringAfter("://")).any(chapterMarker::containsMatchIn)) return false
        // URL kết thúc bằng số (`/doc/123.html`) là kiểu đánh số chương phổ biến.
        if (numberedPage.containsMatchIn(url.substringBefore('#'))) return false
        return (detect(html, url)?.chapters?.size ?: 0) >= MIN_LANDING_CHAPTERS
    }
}
