package com.epubpro.core.webnovel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử gợi ý đọc bằng Reader khi lướt web. */
class WebNovelPageDetectorTest {
    private val text = (1..20).joinToString("<br>") { "Đoạn $it nội dung chương truyện đủ dài để được coi là chương đọc được." }

    /** Trang chương có số chương và nút chuyển chương. */
    @Test
    fun detectsChapter() {
        val html = "<html><head><title>Truyện hay - Chương 5: Mở đầu</title></head><body><h1>Chương 5: Mở đầu</h1>" +
            "<div class='content'>$text</div><a href='/truyen/chuong-6'>Chương sau</a></body></html>"
        assertTrue(WebNovelPageDetector.detect(html, "https://a.com/truyen/chuong-5") is WebNovelPage.Chapter)
    }

    /** Phần tiêu đề có số chương không được lấy làm tên truyện. */
    @Test
    fun chapterPartIsNotNovelTitle() {
        val html = "<html><head><title>Đọc Chương 1: Mở đầu | Phàm Nhân</title></head><body><h1>Chương 1: Mở đầu</h1>" +
            "<div class='content'>$text</div></body></html>"
        assertEquals("Phàm Nhân", ArticleExtractor.extract(html, "https://a.com/1")?.novelTitle)
    }

    /** Trang giới thiệu có danh sách chương, kể cả khi phần mô tả dài. */
    @Test
    fun detectsLanding() {
        val links = (1..8).joinToString("") { "<a href='/truyen-hay/chuong-$it'>Chương $it</a>" }
        val html = "<html><head><title>Truyện hay - Site</title></head><body><h1>Truyện hay</h1><div class='desc'>$text</div>$links</body></html>"
        assertEquals(WebNovelPage.Landing("Truyện hay"), WebNovelPageDetector.detect(html, "https://a.com/truyen-hay/"))
    }

    /** Trang tin dài có link phân trang nhưng không có số chương thì không gợi ý. */
    @Test
    fun ignoresNews() {
        val html = "<html><head><title>Tin nóng trong ngày</title></head><body><div class='content'>$text</div><a href='/tin?page=2'>Next</a></body></html>"
        assertNull(WebNovelPageDetector.detect(html, "https://news.com/tin"))
    }

    /** Tít báo bắt đầu bằng số và trang chủ liệt kê chương mới không phải trang giới thiệu truyện. */
    @Test
    fun ignoresNumberedHeadlinesAndHomePages() {
        val headlines = (1..9).joinToString("") { "<a href='/bai-$it.html'>$it điều cần biết</a>" }
        assertNull(WebNovelPageDetector.detect("<html><head><title>Báo</title></head><body>$headlines</body></html>", "https://bao.net/doi-song"))
        val latest = (1..9).joinToString("") { "<a href='/truyen-$it/chuong-1'>Chương 1</a>" }
        assertNull(WebNovelPageDetector.detect("<html><head><title>Site</title></head><body>$latest</body></html>", "https://a.com/"))
    }

    /** Truyện tranh không gợi ý đọc bằng Reader chữ. */
    @Test
    fun ignoresComics() {
        val links = (1..8).joinToString("") { "<a href='/one/chapter-$it'>Chapter $it</a>" }
        val html = "<html><head><title>Đọc truyện tranh One</title></head><body>$links</body></html>"
        assertNull(WebNovelPageDetector.detect(html, "https://a.com/one"))
    }

    /** Trang tìm kiếm và mạng xã hội bị loại, site truyện có tên gần giống thì không. */
    @Test
    fun excludesSearchEngines() {
        listOf("https://www.google.com/search?q=a", "https://www.google.com.vn/", "https://m.facebook.com/x", "https://vi.wikipedia.org/wiki/A")
            .forEach { assertFalse(it, WebNovelPageDetector.isCandidate(it)) }
        listOf("https://truyenfull.io.vn/", "https://truyenx.com/", "https://googletruyen.com/")
            .forEach { assertTrue(it, WebNovelPageDetector.isCandidate(it)) }
    }
}
