package com.epubpro.core.webnovel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử dò ô tìm kiếm, đọc kết quả tìm kiếm và tìm chương đầu trên trang giới thiệu. */
class WebNovelSearchTest {

    /** Form GET cùng site được chuyển thành mẫu URL, giữ trường ẩn và mã hóa từ khóa. */
    @Test
    fun detectsSearchForm() {
        val html = "<form><input type='email' name='email'></form>" +
            "<form action='/tim-kiem/' role='search'><input type='hidden' name='loai' value='a b'><input name='tukhoa' type='search'></form>"
        val template = WebSearchForm.detect(html, "https://a.com/")
        assertEquals("https://a.com/tim-kiem/?tukhoa={q}&loai=a+b", template)
        assertEquals(
            "https://a.com/tim-kiem/?tukhoa=%C4%91%E1%BA%A5u+ph%C3%A1&loai=a+b",
            WebSearchForm.buildUrl(template!!, " đấu phá ")
        )
    }

    /** Form POST, form site khác và form không phải tìm kiếm bị bỏ qua. */
    @Test
    fun ignoresOtherForms() {
        listOf(
            "<form method='post' action='/search'><input name='q'></form>",
            "<form action='https://google.com/search'><input name='q'></form>",
            "<form action='/dang-ky'><input name='ten'></form>"
        ).forEach { assertNull(WebSearchForm.detect(it, "https://a.com/")) }
    }

    /** Kết quả có đánh dấu Book lấy được tên, tác giả, bìa tải chậm; link chương và menu không lẫn vào. */
    @Test
    fun parsesMarkedResults() {
        val html = """
            <nav><a href="/the-loai/tien-hiep/">Đấu phá</a></nav>
            <div class="row" itemscope itemtype="https://schema.org/Book">
              <div data-image="https://img.com/1.jpg"></div>
              <h3 itemprop="name"><a itemprop="url" href="/dau-pha-hau-truyen/">Đấu Phá Hậu Truyện</a></h3>
              <span class="author">Thiên Tàm Thổ Đậu</span>
              <a href="/dau-pha-hau-truyen/chuong-9/">Chương 9</a>
            </div>
            <div class="row" itemscope itemtype="https://schema.org/Book">
              <h3 itemprop="name"><a href="/dau-pha/">Đấu Phá</a></h3>
            </div>
        """
        val results = WebNovelSearchParser.parse(html, "https://a.com/tim-kiem/?tukhoa=x", "dau pha")
        assertEquals(
            listOf(
                WebNovelSearchResult("Đấu Phá", "https://a.com/dau-pha/"),
                WebNovelSearchResult(
                    "Đấu Phá Hậu Truyện", "https://a.com/dau-pha-hau-truyen/", "Thiên Tàm Thổ Đậu", "https://img.com/1.jpg"
                )
            ),
            results
        )
    }

    /** Trang không đánh dấu: chỉ nhận liên kết khớp đủ từ khóa, không phân biệt dấu. */
    @Test
    fun parsesPlainResults() {
        val html = """
            <ul>
              <li><a href="/truyen/1" title="Phàm Nhân Tu Tiên Full đọc online"><img src="/1.jpg"></a><a href="/truyen/1">Phàm Nhân Tu Tiên</a><a href="/tac-gia/vong-ngu">Vong Ngữ</a></li>
              <li><a href="/truyen/2">Truyện đề cử khác</a></li>
              <li><a href="/truyen/1/chuong-3">Phàm Nhân Tu Tiên - Chương 3</a></li>
              <li><a href="https://khac.com/x">Phàm nhân tu tiên</a></li>
              <li><a href="/search?q=pham+nhan">Kết quả: phàm nhân</a></li>
            </ul>
        """
        val results = WebNovelSearchParser.parse(html, "https://a.com/search?q=pham+nhan", "pham nhan")
        assertEquals(listOf(WebNovelSearchResult("Phàm Nhân Tu Tiên", "https://a.com/truyen/1", "Vong Ngữ", "https://a.com/1.jpg")), results)
    }

    /** Thẻ truyện gói cả bìa, tên, tác giả trong một liên kết. */
    @Test
    fun parsesCardLinks() {
        val html = """<a href="/truyen/vo-dao/" class="story-list-item"><img src="/b.jpg">
            <div><h3 class="story-list-title">Võ Đạo</h3><div class="story-list-author">✍️ Điền Lệ</div><div>📚 448 chương</div></div></a>"""
        val results = WebNovelSearchParser.parse(html, "https://a.com/?s=vo+dao", "vo dao")
        assertEquals(listOf(WebNovelSearchResult("Võ Đạo", "https://a.com/truyen/vo-dao/", "Điền Lệ", "https://a.com/b.jpg")), results)
    }

    /** Chương nằm ở thư mục gốc, nút "Đọc từ đầu" có biểu tượng phía trước. */
    @Test
    fun findsStartLinkWithIcon() {
        val landing = NovelLandingDetector.detect(
            "<html><head><title>Võ Đạo</title></head><body><a href='/chuong-1-mo-dau/'>📖 Đọc Từ Đầu</a>" +
                "<a href='/chuong-1-mo-dau/'>Chương 1: Mở đầu</a><a href='/chuong-2-x/'>Chương 2: X</a></body></html>",
            "https://a.com/truyen/vo-dao/"
        )
        assertEquals("https://a.com/chuong-1-mo-dau/", landing?.firstChapter?.url)
    }

    /** Tên truyện lấy từ JSON-LD, không nhầm tên site. */
    @Test
    fun readsSeriesNameFromJsonLd() {
        val text = (1..8).joinToString("") { "<p>Đoạn $it nội dung chương đủ dài để vượt ngưỡng bóc tách văn bản.</p>" }
        fun page(ld: String) = "<html><head><title>Chương 2: Quá Giang Long - Kho Truyện</title><meta property='og:site_name' content='Kho Truyện'>" +
            "$ld</head><body><h1>Chương 2: Quá Giang Long</h1><div class='entry-content'>$text</div></body></html>"
        val ld = "<script type='application/ld+json'>{\"@type\":\"Chapter\",\"author\":{\"name\":\"A\"},\"isPartOf\":{\"@type\":[\"Book\",\"CreativeWorkSeries\"],\"@id\":\"x\",\"name\":\"V\\u00f5 Đạo\"}}</script>"
        assertEquals("Võ Đạo", ArticleExtractor.extract(page(ld), "https://a.com/2")?.novelTitle)
        assertNull(ArticleExtractor.extract(page(""), "https://a.com/2")?.novelTitle)
    }

    /** Tên chữ Hán khớp theo chuỗi con. */
    @Test
    fun matchesChineseTitle() {
        val results = WebNovelSearchParser.parse("<li><a href='/b/1/'>斗破苍穹之无上</a></li>", "https://a.com/s?q=x", "斗破苍穹")
        assertEquals(1, results.size)
    }

    /** Trang giới thiệu: nhận nút "Đọc từ đầu" và chương 1 nằm ngoài thư mục truyện nhưng cùng slug. */
    @Test
    fun findsFirstChapterOnLanding() {
        val readButton = NovelLandingDetector.detect(
            "<html><head><meta property='og:type' content='book'></head><body><a href='/doc/99'>Đọc từ đầu</a></body></html>",
            "https://a.com/truyen/abc"
        )
        assertEquals("https://a.com/doc/99", readButton?.firstChapter?.url)

        val bySlug = NovelLandingDetector.detect(
            "<html><head><title>Truyện ABC</title></head><body>" +
                "<a href='/doc/abc/chuong-1'>Chương 1: Mở đầu</a><a href='/doc/abc/chuong-2'>Chương 2</a>" +
                "<a href='/doc/khac/chuong-1'>Chương 1</a></body></html>",
            "https://a.com/truyen/abc.html"
        )
        assertEquals("https://a.com/doc/abc/chuong-1", bySlug?.firstChapter?.url)
        assertTrue(bySlug!!.chapters.size == 3)
    }
}
