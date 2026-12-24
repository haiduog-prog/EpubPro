package com.epubpro.core.webnovel

import java.net.URI
import java.net.URLDecoder
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/** Định dạng ebook ứng dụng nhập được, theo thứ tự ưu tiên khi trang có nhiều định dạng. */
enum class EbookFormat(val extension: String) {
    EPUB("epub"), AZW3("azw3"), MOBI("mobi"), PRC("prc"), CBZ("cbz"), TXT("txt")
}

/**
 * Liên kết tải ebook trên trang đang duyệt.
 *
 * @property format Định dạng.
 * @property url URL mở trong trình duyệt để tải.
 */
data class EbookLink(val format: EbookFormat, val url: String)

/**
 * Các liên kết ebook của một trang sách.
 *
 * @property title Tên sách để hiển thị.
 * @property links Liên kết theo thứ tự ưu tiên, mỗi định dạng một liên kết.
 */
data class EbookPage(val title: String, val links: List<EbookLink>)

/**
 * Tìm liên kết tải ebook trên trang để gợi ý tải, thay vì bắt người dùng cuộn tìm.
 *
 * Chỉ nhận liên kết trỏ thẳng tới file ebook hoặc tới kho lưu file phổ biến có ghi định dạng; nhãn "EPUB" dẫn tới
 * trang thẻ, thể loại hay bài hướng dẫn không được nhận.
 */
object EbookLinkDetector {
    private const val MAX_LABEL_LENGTH = 60
    private val fileHosts = setOf(
        "drive.google.com", "drive.usercontent.google.com", "docs.google.com", "mediafire.com", "dropbox.com",
        "1drv.ms", "onedrive.live.com", "archive.org", "box.com", "app.box.com", "pcloud.com"
    )
    /** File .txt phục vụ website hoặc phần mềm, không phải truyện. */
    private val technicalTextFiles = setOf(
        "robots", "ads", "app-ads", "humans", "security", "llms", "llms-full", "sitemap", "license", "licence",
        "copying", "notice", "readme", "changelog", "requirements"
    )
    private val driveFile = Regex("^https?://(?:drive|docs)\\.google\\.com/file/d/([\\w-]+)")
    private val driveOpen = Regex("^https?://drive\\.google\\.com/open\\?(?:.*&)?id=([\\w-]+)")

    /**
     * Tìm liên kết ebook.
     *
     * @param html HTML đang hiển thị.
     * @param url URL trang.
     * @return Trang sách kèm liên kết, hoặc null nếu không có.
     */
    fun detect(html: String, url: String): EbookPage? {
        val document = Jsoup.parse(html, url)
        val links = document.select("a[href]").mapNotNull { toLink(it) }
            .distinctBy { it.format }
            .sortedBy { it.format.ordinal }
        if (links.isEmpty()) return null
        val title = document.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: document.title().split(" - ", " | ", " – ").first().trim()
        return EbookPage(title, links)
    }

    /**
     * Chuyển một thẻ liên kết thành liên kết ebook.
     *
     * @param anchor Thẻ `<a>`.
     * @return Liên kết, hoặc null nếu không phải.
     */
    private fun toLink(anchor: Element): EbookLink? {
        val href = anchor.absUrl("href")
        val uri = runCatching { URI(href) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        formatOf(uri.path.orEmpty().substringAfterLast('/'))?.let { format ->
            return EbookLink(format, href).takeUnless { format == EbookFormat.TXT && !isTextFile(href) }
        }
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        if (host !in fileHosts) return null
        val label = listOf(anchor.text(), anchor.attr("title"), anchor.attr("download"))
            .firstOrNull { it.isNotBlank() && it.length <= MAX_LABEL_LENGTH } ?: return null
        val format = EbookFormat.entries.firstOrNull { format ->
            Regex("(?i)(?:^|[^a-z0-9])${format.extension}(?:$|[^a-z0-9])").containsMatchIn(label)
        } ?: return null
        return EbookLink(format, directUrl(href))
    }

    /**
     * Kiểm tra URL trỏ thẳng tới một file chữ có thể là truyện. Trình duyệt mở file này thành trang chữ thay vì
     * tải về, nên phải chủ động tải.
     *
     * @param url URL cần kiểm tra.
     * @return true nếu là file .txt và không phải file kỹ thuật như `robots.txt`.
     */
    fun isTextFile(url: String): Boolean {
        val name = runCatching { URI(url).path }.getOrNull().orEmpty().substringAfterLast('/')
        return formatOf(name) == EbookFormat.TXT && name.substringBeforeLast('.').lowercase() !in technicalTextFiles
    }

    /**
     * Gợi ý cho file chữ đang mở. Chỉ dùng địa chỉ, không đọc nội dung, vì file có thể nặng hàng chục MB.
     *
     * @param url URL đang mở.
     * @return Trang có một liên kết trỏ tới chính nó, hoặc null nếu không phải file chữ.
     */
    fun textFilePage(url: String): EbookPage? {
        if (!isTextFile(url)) return null
        val fileName = EbookFileName.resolve(url, null, null) ?: return null
        return EbookPage(fileName.substringBeforeLast('.'), listOf(EbookLink(EbookFormat.TXT, url)))
    }

    /**
     * Đổi trang xem trước của Google Drive thành địa chỉ tải.
     *
     * @param url URL gốc.
     * @return URL tải, hoặc URL gốc nếu không phải trang xem trước.
     */
    private fun directUrl(url: String): String {
        val id = driveFile.find(url)?.groupValues?.get(1) ?: driveOpen.find(url)?.groupValues?.get(1) ?: return url
        return "https://drive.google.com/uc?export=download&id=$id"
    }

    /**
     * Định dạng theo phần mở rộng tên file.
     *
     * @param name Tên file.
     * @return Định dạng, hoặc null nếu không phải ebook ứng dụng nhập được.
     */
    fun formatOf(name: String): EbookFormat? {
        val extension = name.substringAfterLast('.', "").lowercase()
        return EbookFormat.entries.firstOrNull { it.extension == extension }
    }
}

/** Xác định tên file của một lượt tải do trang web khởi tạo. */
object EbookFileName {
    private const val MAX_LENGTH = 120
    private val extendedName = Regex("(?i)filename\\*\\s*=\\s*(?:UTF-8|utf8)?'[^']*'([^;]+)")
    private val quotedName = Regex("(?i)filename\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
    private val plainName = Regex("(?i)filename\\s*=\\s*([^;\"]+)")
    private val unsafe = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    /**
     * Lấy tên file từ header `Content-Disposition`, nếu không có thì từ URL; bổ sung phần mở rộng theo kiểu nội dung.
     *
     * @param url URL tải.
     * @param contentDisposition Header `Content-Disposition`, có thể null.
     * @param mimeType Kiểu nội dung, có thể null.
     * @return Tên file an toàn, hoặc null nếu không phải ebook ứng dụng nhập được.
     */
    fun resolve(url: String, contentDisposition: String?, mimeType: String?): String? {
        val header = contentDisposition.orEmpty()
        val raw = extendedName.find(header)?.groupValues?.get(1)?.let(::decode)
            ?: quotedName.find(header)?.groupValues?.get(1)?.replace("\\\"", "\"")?.let(::repairUtf8)
            ?: plainName.find(header)?.groupValues?.get(1)?.let(::repairUtf8)
            ?: decode(runCatching { URI(url).rawPath }.getOrNull().orEmpty().substringAfterLast('/'))
        val name = raw.trim().replace(unsafe, "_").trim('.', ' ').ifEmpty { "ebook" }
        if (EbookLinkDetector.formatOf(name) != null) return shorten(name)
        val extension = when (mimeType?.substringBefore(';')?.trim()?.lowercase()) {
            "application/epub+zip", "application/epub" -> EbookFormat.EPUB
            "application/x-mobipocket-ebook" -> EbookFormat.MOBI
            "application/vnd.amazon.mobi8-ebook", "application/vnd.amazon.ebook" -> EbookFormat.AZW3
            "application/vnd.comicbook+zip", "application/x-cbz" -> EbookFormat.CBZ
            "text/plain" -> EbookFormat.TXT
            else -> null
        } ?: return null
        return shorten("$name.${extension.extension}")
    }

    /**
     * Cắt tên quá dài, giữ phần mở rộng.
     *
     * @param name Tên file.
     * @return Tên không dài quá giới hạn.
     */
    private fun shorten(name: String): String {
        val extension = "." + name.substringAfterLast('.')
        return name.removeSuffix(extension).take(MAX_LENGTH).trimEnd() + extension
    }

    /**
     * Giải mã phần trăm; chuỗi hỏng được giữ nguyên.
     *
     * @param value Chuỗi mã hóa.
     * @return Chuỗi đã giải mã.
     */
    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value.trim().replace("+", "%2B"), "UTF-8") }.getOrDefault(value)

    /**
     * Sửa tên UTF-8 bị đọc như Latin-1 trong header, hoặc đã mã hóa phần trăm.
     *
     * @param value Tên trong header.
     * @return Tên đọc được.
     */
    private fun repairUtf8(value: String): String {
        if ('%' in value) return decode(value)
        if (value.none { it.code in 0x80..0xFF } || value.any { it.code > 0xFF }) return value
        val repaired = String(value.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
        return if ('\uFFFD' in repaired) value else repaired
    }
}
