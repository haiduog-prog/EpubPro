package com.epubpro.core.webnovel

import org.jsoup.Jsoup

/**
 * Nhận diện trang không phải nội dung chương dù có đủ chữ: màn hình xác minh, trang báo chặn, trang yêu cầu đăng nhập
 * hoặc trang lạ xuất hiện giữa truyện. Trang bị nhận diện sẽ không được lưu thành chương.
 */
object WebNovelBlockDetector {
    private const val MAX_BLOCK_PAGE_CHARS = 2_500
    private const val MAX_STRAY_PAGE_CHARS = 1_500
    private val blockedTitle = Regex(
        "(?iu)just a moment|attention required|access denied|verify(?:ing)? (?:that )?you are (?:a )?human|are you (?:a )?robot|" +
            "checking your browser|security check|too many requests|captcha|xác minh|xác thực|truy cập bị (?:chặn|từ chối)|" +
            "403 forbidden|429|503 service|bạn cần đăng nhập|vui lòng đăng nhập|安全验证|人机验证"
    )
    private val challengeMarkup = Regex(
        "(?i)challenges\\.cloudflare\\.com|cf-turnstile|cf-challenge|g-recaptcha|recaptcha/api|h-captcha|hcaptcha\\.com"
    )
    private val lockedText = Regex(
        "(?iu)(?:vui lòng|bạn cần|hãy) (?:đăng nhập|mua|mở khóa|nạp)[^.]{0,60}(?:đọc|chương|xem)|chương (?:vip|này đã bị khóa|trả phí)|" +
            "verify you are (?:a )?human|enable javascript and cookies"
    )

    /**
     * Kiểm tra trang có phải trang chặn hoặc trang khóa không.
     *
     * @param html HTML trang.
     * @param article Nội dung đã bóc tách.
     * @return true nếu không nên lưu thành chương.
     */
    fun isBlocked(html: String, article: WebArticle): Boolean {
        // Trang chương thật dài hơn nhiều; mã captcha của khung bình luận trên trang thật không tính là chặn.
        if (article.textLength > MAX_BLOCK_PAGE_CHARS) return false
        val title = Jsoup.parse(html).title()
        if (blockedTitle.containsMatchIn(title) && !NovelLandingDetector.hasChapterMarker(title)) return true
        val text = article.paragraphs.joinToString(" ")
        if (lockedText.containsMatchIn(text)) return true
        return challengeMarkup.containsMatchIn(html) && !hasChapterSigns(article, title)
    }

    /**
     * Kiểm tra trang lạ xuất hiện ở vị trí chương kế: ngắn, không có số chương và không có nút chuyển chương.
     *
     * @param html HTML trang.
     * @param article Nội dung đã bóc tách.
     * @return true nếu gần như chắc chắn không phải chương kế.
     */
    fun isStrayPage(html: String, article: WebArticle): Boolean =
        article.textLength < MAX_STRAY_PAGE_CHARS && !hasChapterSigns(article, Jsoup.parse(html).title())

    /**
     * Kiểm tra dấu hiệu của một chương: số chương ở tiêu đề/URL hoặc nút chuyển chương.
     *
     * @param article Nội dung đã bóc tách.
     * @param pageTitle Tiêu đề trang.
     * @return true nếu có ít nhất một dấu hiệu.
     */
    private fun hasChapterSigns(article: WebArticle, pageTitle: String): Boolean =
        article.links.next != null || article.links.previous != null ||
            listOf(article.title, pageTitle, article.url.substringAfter("://")).any(NovelLandingDetector::hasChapterMarker)
}
