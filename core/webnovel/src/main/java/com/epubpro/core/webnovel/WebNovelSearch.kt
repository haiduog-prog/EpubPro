package com.epubpro.core.webnovel

import java.net.URLEncoder
import java.text.Normalizer
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Một truyện tìm thấy trên trang web.
 *
 * @property title Tên truyện.
 * @property url URL trang giới thiệu truyện.
 * @property author Tác giả, null nếu trang không hiển thị.
 * @property coverUrl URL ảnh bìa, null nếu không có.
 */
data class WebNovelSearchResult(
    val title: String,
    val url: String,
    val author: String? = null,
    val coverUrl: String? = null
)

/**
 * Tìm và điền ô tìm kiếm có sẵn của trang truyện, để hỗ trợ trang mới mà không cần viết mã riêng.
 */
object WebSearchForm {
    /** Vị trí từ khóa trong mẫu URL tìm kiếm. */
    const val QUERY_PLACEHOLDER = "{q}"

    private val searchHint = Regex("(?iu)search|tim-?kiem|tìm|tukhoa|tu-khoa|keyword|搜")
    private val queryNames = setOf("q", "s", "k", "key", "keyword", "keywords", "tukhoa", "term", "query", "searchkey", "wd")

    /**
     * Dò form tìm kiếm (GET) trên trang.
     *
     * @param html HTML trang chủ.
     * @param baseUrl URL trang chủ.
     * @return Mẫu URL chứa [QUERY_PLACEHOLDER], hoặc null nếu trang không có form phù hợp.
     */
    fun detect(html: String, baseUrl: String): String? {
        val document = Jsoup.parse(html, baseUrl)
        return document.select("form").firstNotNullOfOrNull { form -> templateOf(form, baseUrl) }
    }

    /**
     * Thay từ khóa vào mẫu URL.
     *
     * @param template Mẫu URL.
     * @param query Từ khóa người dùng nhập.
     * @return URL tìm kiếm.
     */
    fun buildUrl(template: String, query: String): String =
        template.replace(QUERY_PLACEHOLDER, URLEncoder.encode(query.trim(), "UTF-8"))

    /**
     * Chuyển một form thành mẫu URL nếu đó là form tìm kiếm cùng site.
     *
     * @param form Thẻ form.
     * @param baseUrl URL trang.
     * @return Mẫu URL hoặc null.
     */
    private fun templateOf(form: Element, baseUrl: String): String? {
        if (form.attr("method").equals("post", ignoreCase = true)) return null
        val input = form.select("input[name]").firstOrNull { field ->
            val type = field.attr("type").lowercase()
            (type.isEmpty() || type == "text" || type == "search") &&
                (field.attr("name").lowercase() in queryNames ||
                    searchHint.containsMatchIn(field.attr("name") + " " + field.attr("placeholder") + " " + form.attr("action")))
        } ?: return null
        val action = form.absUrl("action").ifBlank { baseUrl }.substringBefore('#').substringBefore('?')
        if (!WebNovelUrls.isSameSite(WebNovelUrls.siteOf(action), WebNovelUrls.siteOf(baseUrl))) return null
        val hidden = form.select("input[type=hidden][name]").joinToString("") { field ->
            "&" + encode(field.attr("name")) + "=" + encode(field.attr("value"))
        }
        return action + "?" + encode(input.attr("name")) + "=" + QUERY_PLACEHOLDER + hidden
    }

    /**
     * Mã hóa một thành phần query.
     *
     * @param value Giá trị gốc.
     * @return Giá trị đã mã hóa.
     */
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}

/** Đọc danh sách truyện từ trang kết quả tìm kiếm của một site bất kỳ. */
object WebNovelSearchParser {
    private const val MAX_RESULTS = 40
    private const val MAX_TITLE_LENGTH = 160
    private const val RESULT_CONTAINERS =
        "[itemtype*=schema.org/Book], article, li, tr, .row, .item, .book, .story, .novel, .card"
    private const val AUTHOR_SELECTOR = "[itemprop=author], a[href*=/tac-gia/], a[href*=/author/], .author, .tac-gia, [class*=author]"
    private val notNovelUrl = Regex(
        "(?iu)/(?:the-loai|danh-sach|tac-gia|author|genre|category|tag|tim-kiem|search|login|dang-nhap|dang-ky|user|page)(?:/|\\?|$)"
    )
    private val authorNoise = Regex("(?iu)^[^\\p{L}\\p{N}]+|^\\s*tác giả\\s*:?\\s*")
    private val titleNoise = Regex("(?iu)^(?:đọc )?truyện\\s+|\\s+đọc online$")
    private val combiningMarks = Regex("\\p{Mn}+")
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    /**
     * Đọc kết quả tìm kiếm. Mục có đánh dấu `schema.org/Book` được nhận trực tiếp; trang không đánh dấu thì chỉ
     * nhận liên kết có tên khớp từ khóa, để menu và truyện đề cử không lẫn vào kết quả.
     *
     * @param html HTML trang kết quả.
     * @param pageUrl URL trang kết quả.
     * @param query Từ khóa.
     * @return Danh sách truyện, khớp nhiều hơn đứng trước; rỗng nếu không có.
     */
    fun parse(html: String, pageUrl: String, query: String): List<WebNovelSearchResult> {
        val document: Document = Jsoup.parse(html, pageUrl)
        document.select("header, footer, nav, script, style").remove()
        val marked = document.select("[itemtype*=schema.org/Book]").mapNotNull { container ->
            val link = container.selectFirst("[itemprop=name] a[href], a[itemprop=url][href], h2 a[href], h3 a[href]")
            link?.let { toResult(it, container, pageUrl) }
        }
        val results = marked.ifEmpty {
            val words = wordsOf(query)
            document.select("a[href]").filter { link -> matchCount(titleOf(link), words) == words.size && words.isNotEmpty() }
                .mapNotNull { link -> toResult(link, link.closest(RESULT_CONTAINERS) ?: link, pageUrl) }
        }
        return rank(mergeSameNovel(results), query).take(MAX_RESULTS)
    }

    /**
     * Gộp các liên kết tới cùng một truyện (thường một liên kết ảnh và một liên kết chữ): lấy tên ngắn nhất vì
     * thuộc tính `title` của ảnh hay kèm chữ quảng bá, và lấy tác giả, bìa từ liên kết nào có.
     *
     * @param results Kết quả thô.
     * @return Mỗi truyện một kết quả, giữ thứ tự xuất hiện.
     */
    private fun mergeSameNovel(results: List<WebNovelSearchResult>): List<WebNovelSearchResult> =
        results.groupBy { it.url.trimEnd('/') }.values.map { group ->
            group.minBy { it.title.length }.copy(
                author = group.firstNotNullOfOrNull { it.author },
                coverUrl = group.firstNotNullOfOrNull { it.coverUrl }
            )
        }

    /**
     * Sắp xếp kết quả: trùng tên, rồi bắt đầu bằng từ khóa, rồi khớp nhiều từ hơn; giữ thứ tự gốc khi bằng nhau.
     *
     * @param results Kết quả.
     * @param query Từ khóa.
     * @return Kết quả đã sắp xếp.
     */
    fun rank(results: List<WebNovelSearchResult>, query: String): List<WebNovelSearchResult> {
        val words = wordsOf(query)
        val phrase = words.joinToString(" ")
        return results.sortedByDescending { result ->
            val title = wordsOf(result.title).joinToString(" ")
            when {
                title == phrase -> 1000
                title.startsWith("$phrase ") -> 500
                " $title ".contains(" $phrase ") -> 200
                else -> matchCount(result.title, words)
            }
        }
    }

    /**
     * Chuyển liên kết thành kết quả nếu trỏ tới trang truyện cùng site.
     *
     * @param link Thẻ liên kết tên truyện.
     * @param container Khối chứa thông tin truyện.
     * @param pageUrl URL trang kết quả.
     * @return Kết quả, hoặc null nếu liên kết không phải trang truyện.
     */
    private fun toResult(link: Element, container: Element, pageUrl: String): WebNovelSearchResult? {
        val url = WebNovelUrls.withoutFragment(link.absUrl("href"))
        val title = titleOf(link)
        if (title.isEmpty() || title.length > MAX_TITLE_LENGTH) return null
        if (!WebNovelUrls.isSameSite(WebNovelUrls.siteOf(url), WebNovelUrls.siteOf(pageUrl))) return null
        if (WebNovelUrls.isAncestor(url, pageUrl) || notNovelUrl.containsMatchIn(url.substringAfter("://"))) return null
        if (NovelLandingDetector.hasChapterMarker(url.substringAfter("://")) || NovelLandingDetector.hasChapterMarker(title)) return null
        val author = container.selectFirst(AUTHOR_SELECTOR)?.text()
            ?.replace(authorNoise, "")?.trim()?.takeIf { it.isNotEmpty() && it.length < 80 }
        return WebNovelSearchResult(title, url, author, coverOf(link) ?: coverOf(container))
    }

    /**
     * Lấy tên truyện từ liên kết: tiêu đề nằm trong liên kết (thẻ truyện gồm cả bìa, tác giả), chữ hiển thị, hoặc thuộc tính `title` khi liên kết chỉ chứa ảnh.
     *
     * @param link Thẻ liên kết.
     * @return Tên đã cắt khoảng trắng.
     */
    private fun titleOf(link: Element): String = (link.selectFirst("h1, h2, h3, h4, [class*=title]")?.text()?.trim().orEmpty())
        .ifEmpty { link.text().trim() }.ifEmpty { link.attr("title").trim() }.replace(titleNoise, "").trim()

    /**
     * Tìm ảnh bìa trong khối, kể cả ảnh tải chậm.
     *
     * @param container Khối chứa thông tin truyện.
     * @return URL ảnh http(s) hoặc null.
     */
    private fun coverOf(container: Element): String? =
        container.select("img, [data-image]").firstNotNullOfOrNull { image ->
            listOf("data-image", "data-src", "data-original", "data-lazy-src", "src").firstNotNullOfOrNull { attribute ->
                image.attr(attribute).takeIf { it.isNotBlank() && !it.startsWith("data:") }
                    ?.let { image.absUrl(attribute) }
                    ?.takeIf { it.startsWith("http") }
            }
        }

    /**
     * Đếm số từ khóa có trong tên, không phân biệt dấu và hoa thường.
     *
     * @param title Tên truyện.
     * @param words Các từ khóa đã chuẩn hóa.
     * @return Số từ khớp.
     */
    private fun matchCount(title: String, words: List<String>): Int {
        val titleWords = wordsOf(title).toSet()
        val compactTitle = titleWords.joinToString("")
        // Chữ Hán không có khoảng trắng nên so theo chuỗi con.
        return words.count { word -> word in titleWords || (word.any { it.code > 0x2E7F } && compactTitle.contains(word)) }
    }

    /**
     * Tách chuỗi thành các từ không dấu, chữ thường.
     *
     * @param value Chuỗi gốc.
     * @return Danh sách từ.
     */
    internal fun wordsOf(value: String): List<String> =
        Normalizer.normalize(value.lowercase().replace('đ', 'd'), Normalizer.Form.NFD)
            .replace(combiningMarks, "")
            .split(nonWord)
            .filter { it.isNotEmpty() }
}
