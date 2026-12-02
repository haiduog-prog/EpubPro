package com.epubpro.core.webnovel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Kiểm thử trang chương dựng bằng JavaScript: chương kề trong dữ liệu Next.js và trang chỉ cho đọc phần đầu. */
class JsRenderedChapterTest {
    private val body = (1..20).joinToString("") { "<p>Đoạn văn thứ $it của chương, đủ dài để được coi là nội dung truyện thật sự.</p>" }

    /**
     * Dựng trang chương Next.js với nút chuyển chương là `<button>`.
     *
     * @param slug Slug của chương ghi trong dữ liệu trang.
     * @param extra HTML thêm vào cuối thân trang.
     * @return HTML trang.
     */
    private fun page(slug: String, extra: String = ""): String = """
        <html><head><title>Chương 2 - Tầm Tần Ký</title></head><body>
        <div class="chapter-content-element">$body</div><button>Trước</button><button>Tiếp</button>$extra
        <script id="__NEXT_DATA__" type="application/json">{"page":"/chapter/[slug]","query":{"slug":"$slug"},
        "props":{"pageProps":{"slug":"$slug","chapterLeft":{"slug":"Chuong-1-A-81"},
        "chapterRight":{"id":3,"slug":"Chuong-3-Lan-dau"}}}}</script></body></html>"""

    /** Chương trước/sau lấy từ `__NEXT_DATA__` khi trang không có thẻ liên kết. */
    @Test
    fun readsAdjacentChaptersFromNextData() {
        val article = ArticleExtractor.extract(page("Chuong-2-B-86"), "https://laca.example/chapter/Chuong-2-B-86")!!
        assertEquals("https://laca.example/chapter/Chuong-3-Lan-dau", article.links.next)
        assertEquals("https://laca.example/chapter/Chuong-1-A-81", article.links.previous)
        assertFalse(article.truncated)
        assertTrue(isReadableWebChapter(article))
    }

    /** Dữ liệu cũ của trang nạp đầu (đã chuyển trang phía client) không được dùng cho trang khác. */
    @Test
    fun ignoresStaleNextData() {
        val article = ArticleExtractor.extract(page("Chuong-1-A-81"), "https://laca.example/chapter/Chuong-2-B-86")!!
        assertNull(article.links.next)
        assertNull(article.links.previous)
    }

    /** Chương cuối không có chương sau; route có nhiều đoạn động hoặc JSON hỏng thì bỏ qua. */
    @Test
    fun handlesMissingOrUnusableData() {
        val last = page("Chuong-2-B-86").replace(""""chapterRight":{"id":3,"slug":"Chuong-3-Lan-dau"}""", """"chapterRight":null""")
        assertNull(ArticleExtractor.extract(last, "https://laca.example/chapter/Chuong-2-B-86")!!.links.next)
        val twoParams = page("Chuong-2-B-86").replace("/chapter/[slug]", "/[story]/[slug]")
        assertNull(ArticleExtractor.extract(twoParams, "https://laca.example/chapter/Chuong-2-B-86")!!.links.next)
        val broken = page("Chuong-2-B-86").replace("}}}}</script>", "</script>")
        assertNull(ArticleExtractor.extract(broken, "https://laca.example/chapter/Chuong-2-B-86")!!.links.next)
    }

    /** Trang kết quả chỉ có khung Next.js/SPA mới cần mở bằng WebView; trang dựng sẵn thì không. */
    @Test
    fun detectsClientRenderedSearchPages() {
        assertTrue(isClientRenderedPage("<div id=\"__next\"></div><script src=\"/_next/static/a.js\"></script>"))
        assertTrue(isClientRenderedPage("<div id='root'></div>"))
        assertFalse(isClientRenderedPage("<ul><li><a href='/truyen/a'>Tầm Tần Ký</a></li></ul>"))
    }

    /** Trang chỉ hiện phần đầu và đòi đăng nhập thì không được lưu thành chương. */
    @Test
    fun rejectsTeaserBehindLoginWall() {
        listOf(
            "<div class='login-box'><p>Đăng nhập để đọc tiếp toàn bộ chương.</p></div>",
            "<p>Vui lòng mua chương để đọc tiếp</p>",
            "<div>Bạn cần nạp xu để xem phần còn lại.</div>",
            "<p>Sign in to continue reading</p>"
        ).forEach { wall ->
            val article = ArticleExtractor.extract(page("Chuong-2-B-86", wall), "https://laca.example/chapter/Chuong-2-B-86")!!
            assertTrue(wall, article.truncated)
            assertFalse(wall, isReadableWebChapter(article))
        }
    }

    /** Lời nhắc bị ẩn, nằm trong `noscript`, hoặc câu bình thường nhắc tới đăng nhập không làm chương bị loại. */
    @Test
    fun keepsChaptersWithHiddenOrUnrelatedLoginText() {
        listOf(
            "<div hidden><p>Đăng nhập để đọc tiếp toàn bộ chương.</p></div>",
            "<div style='display: none'>Đăng nhập để đọc tiếp</div>",
            "<noscript>Đăng nhập để đọc tiếp</noscript>",
            "<p>Đăng nhập để bình luận</p>",
            "<p>Hắn đăng nhập vào hệ thống rồi đọc tiếp nhiệm vụ.</p>"
        ).forEach { extra ->
            val article = ArticleExtractor.extract(page("Chuong-2-B-86", extra), "https://laca.example/chapter/Chuong-2-B-86")!!
            assertFalse(extra, article.truncated)
        }
    }

    /** Crawler dừng với lý do riêng khi gặp chương bị cắt, không lưu chương nào; chương đầy đủ vẫn đi theo `__NEXT_DATA__`. */
    @Test
    fun crawlerStopsAtLoginWall() = runTest {
        val pages = mapOf(
            "https://laca.example/chapter/Chuong-2-B-86" to page("Chuong-2-B-86"),
            "https://laca.example/chapter/Chuong-3-Lan-dau" to page("Chuong-3-Lan-dau", "<p>Đăng nhập để đọc tiếp toàn bộ chương.</p>")
        )
        val saved = mutableListOf<String>()
        val result = WebNovelCrawler(fetch = { pages.getValue(it) }, politeDelayMs = 0)
            .crawl("https://laca.example/chapter/Chuong-2-B-86", 5) { saved += it.url }

        assertEquals(listOf("https://laca.example/chapter/Chuong-2-B-86"), saved)
        assertEquals(CrawlStopReason.LOGIN_REQUIRED, result.stoppedReason)
        assertEquals("https://laca.example/chapter/Chuong-3-Lan-dau", result.failedUrl)
    }
}
