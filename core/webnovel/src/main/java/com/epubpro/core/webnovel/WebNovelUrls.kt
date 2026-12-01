package com.epubpro.core.webnovel

import java.net.URI

/** Các phép so sánh URL dùng chung cho trình duyệt, bộ dò liên kết và crawler truyện web. */
object WebNovelUrls {
    private val extensionPattern = Regex("\\.[A-Za-z]{2,5}$")
    private val pageParameter = Regex("(^|&)page=")

    /**
     * Bỏ fragment để so sánh hai URL cùng trỏ tới một trang.
     *
     * @param url URL gốc.
     * @return URL không có phần `#...`.
     */
    fun withoutFragment(url: String): String = url.substringBefore('#')

    /**
     * Khóa so trùng chương: bỏ scheme, `www.`, fragment và dấu `/` cuối, vì cùng một chương có thể được dẫn bằng
     * nhiều dạng URL.
     *
     * @param url URL chương.
     * @return Khóa so sánh; không dùng để tải trang.
     */
    fun chapterKey(url: String): String {
        val address = withoutFragment(url).substringAfter("://")
        val host = address.substringBefore('/').substringBefore('?').lowercase()
        return host.removePrefix("www.") + address.substring(host.length).trimEnd('/')
    }

    /**
     * Lấy host đã chuẩn hóa của URL: chữ thường, bỏ tiền tố `www.`.
     *
     * @param url URL tuyệt đối.
     * @return Host, hoặc null nếu URL không hợp lệ.
     */
    fun siteOf(url: String): String? =
        runCatching { URI(url).host }.getOrNull()?.lowercase()?.removePrefix("www.")

    /**
     * Kiểm tra hai host thuộc cùng một site (coi `www.example.com` và `example.com` là một).
     *
     * @param first Host thứ nhất.
     * @param second Host thứ hai.
     * @return true nếu cùng site.
     */
    fun isSameSite(first: String?, second: String?): Boolean {
        if (first == null || second == null) return false
        return first.lowercase().removePrefix("www.") == second.lowercase().removePrefix("www.")
    }

    /**
     * Kiểm tra URL ứng viên là thư mục cha của trang hiện tại, tức trang giới thiệu truyện hoặc trang chủ.
     * Nút "chương sau" ở chương cuối của nhiều site trỏ về trang này.
     *
     * @param candidate URL ứng viên.
     * @param pageUrl URL trang hiện tại.
     * @return true nếu ứng viên không có query và đường dẫn là cha thực sự của trang hiện tại.
     */
    fun isAncestor(candidate: String, pageUrl: String): Boolean {
        val candidateUri = runCatching { URI(candidate) }.getOrNull() ?: return false
        // `/?p=12` là một trang riêng, không phải trang chủ.
        if (!candidateUri.rawQuery.isNullOrEmpty()) return false
        val candidatePath = candidateUri.rawPath.orEmpty().trimEnd('/')
        val pagePath = runCatching { URI(pageUrl).rawPath }.getOrNull().orEmpty().trimEnd('/')
        return pagePath.startsWith("$candidatePath/")
    }

    /**
     * Kiểm tra URL là phần thứ [part] của cùng một chương bị site chia nhỏ (`123.html` → `123_2.html`,
     * hoặc thêm `page=2` vào query).
     *
     * @param root URL phần đầu của chương.
     * @param candidate URL ứng viên.
     * @param part Số thứ tự phần, bắt đầu từ 2.
     * @return true nếu ứng viên là phần kế tiếp của chương.
     */
    fun isChapterPart(root: String, candidate: String, part: Int): Boolean {
        val rootUrl = withoutFragment(root)
        val candidateUrl = withoutFragment(candidate)
        val rootPath = rootUrl.substringBefore('?')
        val rootQuery = rootUrl.substringAfter('?', "")
        val extension = extensionPattern.find(rootPath.substringAfterLast('/'))?.value.orEmpty()
        val numbered = rootPath.removeSuffix(extension) + "_$part" + extension
        if (candidateUrl == (if (rootQuery.isEmpty()) numbered else "$numbered?$rootQuery")) return true
        if (pageParameter.containsMatchIn(rootQuery)) return false
        return candidateUrl == rootUrl + (if (rootQuery.isEmpty()) "?" else "&") + "page=$part"
    }
}

/** Đoán ngôn ngữ chính của truyện web để ghi `dc:language`. */
object WebNovelLanguage {
    private const val SAMPLE_CHARS = 2000

    /**
     * Đoán ngôn ngữ từ nội dung chương.
     *
     * @param paragraphs Các đoạn văn của một chương.
     * @return `zh` nếu phần lớn là chữ Hán, ngược lại `vi`.
     */
    fun guess(paragraphs: List<String>): String {
        val sample = paragraphs.joinToString("").take(SAMPLE_CHARS)
        if (sample.isEmpty()) return "vi"
        val han = sample.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        return if (han * 10 > sample.length * 3) "zh" else "vi"
    }
}
