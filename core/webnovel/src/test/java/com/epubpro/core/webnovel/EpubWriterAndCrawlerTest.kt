package com.epubpro.core.webnovel

import com.epubpro.core.reader.engine.EpubPackageStructureParser
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử EPUB sinh ra đọc được bằng parser của app và crawler đi theo link chương sau. */
class EpubWriterAndCrawlerTest {
    private val paragraph = "Nội dung chương đủ dài để vượt qua ngưỡng tối thiểu của bộ bóc tách văn bản. "

    /** EPUB có mimetype đứng đầu, parser của Reader đọc đúng tiêu đề, tác giả và thứ tự chương. */
    @Test
    fun writtenEpubIsParsedByReaderParser() {
        val target = Files.createTempFile("webnovel", ".epub").toFile()
        try {
            EpubWriter.write(
                target,
                EpubMetadata(title = "Truyện <Thử>", author = "Tác giả & Co"),
                listOf(
                    WebNovelChapter("Chương 1", listOf("Một", "Hai")),
                    WebNovelChapter("Chương 2", listOf("Ba"))
                )
            )
            ZipFile(target).use { zip ->
                assertEquals("mimetype", zip.entries().nextElement().name)
                val parsed = EpubPackageStructureParser.parseStructure(zip)
                assertEquals("Truyện <Thử>", parsed.title)
                assertEquals("Tác giả & Co", parsed.author)
                assertEquals(2, parsed.orderedEntries.size)
                assertTrue(parsed.orderedEntries.first().name.endsWith("chapter_0001.xhtml"))
            }
        } finally {
            target.delete()
            File(target.parentFile, "${target.name}.part").delete()
        }
    }

    /** Đọc lại chương từ EPUB do EpubWriter tạo để nối thêm chương mới, kể cả ký tự cần escape. */
    @Test
    fun readChaptersRoundTrip() {
        val target = Files.createTempFile("webnovel", ".epub").toFile()
        val chapters = listOf(
            WebNovelChapter("Chương 1 <mở đầu>", listOf("Một & hai", "Ba"), "https://example.com/1?a=1&b=2"),
            WebNovelChapter("Chương 2", listOf("Bốn"))
        )
        try {
            EpubWriter.write(target, EpubMetadata(title = "T", identifier = "urn:uuid:fixed"), chapters)

            assertEquals(chapters, EpubWriter.readChapters(target))
        } finally {
            target.delete()
        }
    }

    /** Kết quả crawl ghi URL chương cuối; tìm chương kế tiếp từ URL đó cho lần tải thêm. */
    @Test
    fun crawlerReportsLastChapterAndFindsNext() = runTest {
        val pages = mapOf(
            "https://a.com/1" to page("https://a.com/2"),
            "https://a.com/2" to page("https://a.com/3"),
            "https://a.com/3" to page("https://a.com/4")
        )
        val crawler = WebNovelCrawler(fetch = { url -> pages.getValue(url) }, politeDelayMs = 1L)

        val result = crawler.crawl("https://a.com/1", maxChapters = 2)

        assertEquals("https://a.com/2", result.lastChapterUrl)
        assertEquals("https://a.com/3", crawler.findNextChapterUrl("https://a.com/2"))
    }

    /** Lỗi truy cập chương cuối phải được báo lỗi thay vì coi là hết chương. */
    @Test
    fun findNextReportsFetchFailure() = runTest {
        val crawler = WebNovelCrawler(fetch = { throw WebFetchException(403, "forbidden") }, maxRetries = 0)
        try {
            crawler.findNextChapterUrl("https://a.com/1")
            throw AssertionError("Expected WebFetchException")
        } catch (_: WebFetchException) {
            // Lỗi mạng được phân biệt với trường hợp không có chương kế tiếp.
        }
    }

    /** Giữ chương đã tải và báo lý do lỗi khi chương kế tiếp không truy cập được. */
    @Test
    fun crawlKeepsCompletedChapterWhenNextFetchFails() = runTest {
        val crawler = WebNovelCrawler(fetch = { url ->
            if (url.endsWith("/1")) page("https://a.com/2") else throw WebFetchException(403, "forbidden")
        }, politeDelayMs = 1L, maxRetries = 0)
        val result = crawler.crawl("https://a.com/1", 10)
        assertEquals(1, result.chapterCount)
        assertEquals("https://a.com/1", result.lastChapterUrl)
        assertEquals(CrawlStopReason.FETCH_FAILED, result.stoppedReason)
        assertEquals("https://a.com/2", result.failedUrl)
    }

    /** Crawler dừng khi gặp vòng lặp và thử lại sau lỗi 429. */
    @Test
    fun crawlerFollowsNextLinksAndRetriesRateLimit() = runTest {
        var rateLimited = false
        val pages = mapOf(
            "https://a.com/1" to page("https://a.com/2"),
            "https://a.com/2" to page("https://a.com/3"),
            "https://a.com/3" to page("https://a.com/1")
        )
        val crawler = WebNovelCrawler(
            fetch = { url ->
                if (url == "https://a.com/2" && !rateLimited) {
                    rateLimited = true
                    throw WebFetchException(429, "rate limited")
                }
                pages.getValue(url)
            },
            politeDelayMs = 1L
        )

        val result = crawler.crawl("https://a.com/1", maxChapters = 10)

        assertEquals(3, result.chapterCount)
        assertEquals(CrawlStopReason.LOOP_DETECTED, result.stoppedReason)
    }

    /** Crawler dừng đúng giới hạn số chương. */
    @Test
    fun crawlerStopsAtLimit() = runTest {
        val crawler = WebNovelCrawler(fetch = { url -> page(url + "x") }, politeDelayMs = 1L)

        val result = crawler.crawl("https://a.com/start", maxChapters = 2)

        assertEquals(2, result.chapterCount)
        assertEquals(CrawlStopReason.LIMIT_REACHED, result.stoppedReason)
    }

    /** Mỗi chương được giao ngay cho callback trước khi tải trang kế tiếp. */
    @Test
    fun crawlerDeliversChapterBeforeFetchingNext() = runTest {
        val events = mutableListOf<String>()
        val crawler = WebNovelCrawler(fetch = { url ->
            events += "fetch $url"
            page(if (url.endsWith("/1")) "https://a.com/2" else "https://a.com/3")
        }, politeDelayMs = 1L)

        crawler.crawl("https://a.com/1", maxChapters = 2) { events += "save ${it.url}" }

        assertEquals(
            listOf("fetch https://a.com/1", "save https://a.com/1", "fetch https://a.com/2", "save https://a.com/2"),
            events
        )
    }

    /** Nút "chương sau" ở chương cuối trỏ về trang giới thiệu không tạo thêm chương. */
    @Test
    fun crawlerStopsWhenNextLinkIsNovelLanding() = runTest {
        val links = (1..6).joinToString("") { "<a href='/doc/$it.html'>Chương $it</a>" }
        val pages = mapOf(
            "https://a.com/doc/6.html" to page("https://a.com/gioi-thieu"),
            "https://a.com/gioi-thieu" to
                "<html><head><title>Truyện hay</title></head><body><div class='content'>$paragraph<br>$paragraph<br>$paragraph</div>$links</body></html>",
            "https://a.com/truyen/chuong-9" to page("https://a.com/truyen/")
        )
        val crawler = WebNovelCrawler(fetch = { pages.getValue(it) }, politeDelayMs = 1L)

        val byContent = crawler.crawl("https://a.com/doc/6.html", 10)
        val byPath = crawler.crawl("https://a.com/truyen/chuong-9", 10)

        assertEquals(1, byContent.chapterCount)
        assertEquals(CrawlStopReason.NO_NEXT_LINK, byContent.stoppedReason)
        assertEquals(1, byPath.chapterCount)
        assertEquals(CrawlStopReason.NO_NEXT_LINK, byPath.stoppedReason)
    }

    /** Trang chương có danh sách chương mới bên lề vẫn được coi là chương. */
    @Test
    fun chapterPageWithSidebarListIsNotLanding() {
        val links = (90..99).joinToString("") { "<a href='/truyen/chuong-$it'>Chương $it</a>" }
        val html = "<html><head><title>Truyện hay - Chương 5</title></head><body>$links</body></html>"
        assertEquals(false, NovelLandingDetector.isLandingPage(html, "https://a.com/doc/x", "Truyện hay"))
    }

    /** Các phần của một chương bị chia trang được ghép lại, kể cả khi trang có sẵn nút sang chương mới. */
    @Test
    fun crawlerMergesChapterParts() = runTest {
        fun part(text: String, links: String) =
            "<html><body><div class='content'>${(1..4).joinToString("<br>") { "$text đoạn $it $paragraph" }}</div>$links</body></html>"
        val pages = mapOf(
            "https://a.com/b/1.html" to part("A", "<a href='/b/2.html'>下一章</a><a href='/b/1_2.html'>下一页</a>"),
            "https://a.com/b/1_2.html" to part("B", "<a href='/b/2.html'>下一章</a>"),
            "https://a.com/b/2.html" to part("C", "")
        )
        val saved = mutableListOf<WebArticle>()
        val crawler = WebNovelCrawler(fetch = { pages.getValue(it) }, politeDelayMs = 1L)

        val result = crawler.crawl("https://a.com/b/1.html", 10) { saved += it }

        assertEquals(2, result.chapterCount)
        assertEquals(listOf("https://a.com/b/1.html", "https://a.com/b/2.html"), saved.map { it.url })
        assertEquals(8, saved[0].paragraphs.size)
        assertEquals("https://a.com/b/2.html", crawler.findNextChapterUrl("https://a.com/b/1.html"))
    }

    /** Phân trang bình luận (`page=2`) lặp lại nội dung nên không được ghép hay lưu thành chương. */
    @Test
    fun commentPaginationIsNotAChapter() = runTest {
        val crawler = WebNovelCrawler(fetch = { page("https://a.com/c/5?page=2") }, politeDelayMs = 1L)

        val result = crawler.crawl("https://a.com/c/5", 10)

        assertEquals(1, result.chapterCount)
        assertEquals(CrawlStopReason.NO_NEXT_LINK, result.stoppedReason)
    }

    /** Khi tải nối, gặp lại chương đã có thì dừng thay vì tải lại cả truyện. */
    @Test
    fun crawlerStopsAtKnownChapter() = runTest {
        val crawler = WebNovelCrawler(fetch = { page("https://a.com/2") }, politeDelayMs = 1L)
        val result = crawler.crawl("https://a.com/1", 10, knownUrls = setOf("https://a.com/1"))
        assertEquals(0, result.chapterCount)
        assertEquals(CrawlStopReason.LOOP_DETECTED, result.stoppedReason)
    }

    /** Chữ bị mã hóa thành ký hiệu tượng hình không được lưu thành chương. */
    @Test
    fun unreadableChapterIsReported() = runTest {
        val glyphs = String(Character.toChars(0x13000)).repeat(400)
        val crawler = WebNovelCrawler(fetch = { "<html><body><div class='content'>$glyphs</div></body></html>" })
        val result = crawler.crawl("https://a.com/1", 10)
        assertEquals(0, result.chapterCount)
        assertEquals(CrawlStopReason.EXTRACTION_FAILED, result.stoppedReason)
    }

    /** Tìm đúng vị trí chương theo URL nguồn, không nhầm URL có cùng tiền tố. */
    @Test
    fun findChapterIndexMatchesExactUrl() {
        val target = Files.createTempFile("webnovel", ".epub").toFile()
        try {
            EpubWriter.write(target, EpubMetadata(title = "T"), listOf("1", "10", "2?a=1&b=2").map {
                WebNovelChapter("C", listOf("x"), "https://a.com/$it")
            })
            assertEquals(1, EpubWriter.findChapterIndex(target, "https://a.com/10#top"))
            assertEquals(2, EpubWriter.findChapterIndex(target, "https://a.com/2?a=1&b=2"))
            assertEquals(-1, EpubWriter.findChapterIndex(target, "https://a.com/3"))
        } finally {
            target.delete()
        }
    }

    /** Liên kết chương giữa `www.` và tên miền gốc vẫn thuộc cùng site. */
    @Test
    fun nextLinkAcceptsWwwVariant() {
        val article = ArticleExtractor.extract(page("https://www.a.com/2"), "https://a.com/1")
        assertEquals("https://www.a.com/2", article?.links?.next)
    }

    /** Site dùng mỗi `<div>` một đoạn văn vẫn bóc được đủ nội dung, không lẫn khối bên ngoài. */
    @Test
    fun extractsParagraphDivs() {
        val body = (1..6).joinToString("") { "<div>Đoạn $it $paragraph</div>" }
        val article = ArticleExtractor.extract(
            "<html><body><div id='wrap'><div>Giới thiệu ngắn</div><div id='doc'>$body</div></div></body></html>",
            "https://a.com/1"
        )
        assertEquals(6, article?.paragraphs?.size)
    }

    /** Trang báo quá tải: chỉ thử lại một lần rồi báo để nghỉ lâu. */
    @Test
    fun crawlerStopsEarlyWhenRateLimited() = runTest {
        var calls = 0
        val crawler = WebNovelCrawler(fetch = { calls++; throw WebFetchException(429, "busy") }, politeDelayMs = 1L)
        val result = crawler.crawl("https://a.com/1", 10)
        assertEquals(2, calls)
        assertTrue(result.isRateLimited)
    }

    /** Trang xác minh, trang VIP và trang lạ giữa truyện không được lưu thành chương; chương ngắn thật vẫn được lưu. */
    @Test
    fun blockAndStrayPagesAreNotChapters() = runTest {
        val long = "<div class='content'>$paragraph<br>$paragraph<br>$paragraph</div>"
        val blocked = listOf(
            "<html><head><title>Just a moment...</title></head><body>$long</body></html>",
            "<html><head><title>Chương 2</title></head><body>$long<div class='content'>Vui lòng đăng nhập để đọc chương này. $paragraph $paragraph $paragraph $paragraph</div></body></html>",
            "<html><head><title>Example</title></head><body>$long</body></html>"
        )
        blocked.forEach { html ->
            val crawler = WebNovelCrawler(fetch = { if (it.endsWith("/1")) page("https://a.com/x") else html }, politeDelayMs = 1L)
            val result = crawler.crawl("https://a.com/1", 5)
            assertEquals(html, 1, result.chapterCount)
            assertEquals(html, CrawlStopReason.EXTRACTION_FAILED, result.stoppedReason)
            assertEquals("https://a.com/x", result.failedUrl)
        }
        val lastChapter = "<html><head><title>Chương 2</title></head><body>$long</body></html>"
        val crawler = WebNovelCrawler(fetch = { if (it.endsWith("/1")) page("https://a.com/x") else lastChapter }, politeDelayMs = 1L)
        assertEquals(2, crawler.crawl("https://a.com/1", 5).chapterCount)
    }

    /** Thông báo ngắn của tác giả giữa hai chương được bỏ qua; chương ngắn có số (có thể bị khóa) thì dừng lại. */
    @Test
    fun skipsAuthorNotesButNotShortChapters() = runTest {
        fun short(title: String) = "<html><head><title>$title</title></head><body><h1>$title</h1><div>Cầu nguyệt phiếu.</div>" +
            "<a rel='prev' href='https://a.com/1'>Chương trước</a><a rel='next' href='https://a.com/3'>Chương sau</a></body></html>"
        suspend fun crawl(title: String) = WebNovelCrawler(fetch = { url ->
            when {
                url.endsWith("/1") -> page("https://a.com/thong-bao")
                url.endsWith("/3") -> page("https://a.com/4")
                else -> short(title)
            }
        }, politeDelayMs = 1L).crawl("https://a.com/1", 2)

        val note = crawl("Xin nghỉ một ngày")
        val locked = crawl("Chương 2: Bị khóa")

        assertEquals(2, note.chapterCount)
        assertEquals("https://a.com/3", note.lastChapterUrl)
        assertEquals(1, locked.chapterCount)
        assertEquals(CrawlStopReason.EXTRACTION_FAILED, locked.stoppedReason)
    }

    /** Ghép phần bỏ dòng nhắc chuyển trang và tiêu đề lặp, giữ nguyên nội dung hai bên. */
    @Test
    fun partNoticesAndRepeatedTitlesAreRemoved() = runTest {
        fun part(lines: List<String>, links: String) = "<html><head><title>第1章 开始</title></head><body><h1>第1章 开始</h1>" +
            "<div class='content'>${lines.joinToString("<br>")}</div>$links</body></html>"
        val body = List(4) { "Câu $it $paragraph" }
        val pages = mapOf(
            "https://a.com/1.html" to part(body.map { "A $it" } + "(本章未完，请点击下一页继续阅读)", "<a href='/1_2.html'>下一页</a>"),
            "https://a.com/1_2.html" to part(listOf("第1章 开始 (2/2)") + body.map { "B $it" }, "")
        )
        val saved = mutableListOf<WebArticle>()
        WebNovelCrawler(fetch = { pages.getValue(it) }, politeDelayMs = 1L).crawl("https://a.com/1.html", 5) { saved += it }
        assertEquals((body.map { "A $it" } + body.map { "B $it" }).map { it.trim() }, saved.single().paragraphs)
    }

    /** Site trả lại đúng chương trước ở URL khác thì dừng, không lưu lặp. */
    @Test
    fun repeatedContentStopsCrawl() = runTest {
        val crawler = WebNovelCrawler(fetch = { page("https://a.com/next-${it.length}", unique = "giống nhau") }, politeDelayMs = 1L)
        val result = crawler.crawl("https://a.com/chuong-1", 10)
        assertEquals(1, result.chapterCount)
        assertEquals(CrawlStopReason.LOOP_DETECTED, result.stoppedReason)
    }

    /** Giải mã đúng HTML GBK khi header `Content-Type` bọc `charset="gbk"` trong dấu ngoặc kép hoặc có khoảng trắng. */
    @Test
    fun htmlCharsetDecoderHandlesQuotedAndSpacedCharsetInHeader() {
        val text = "第一章 开始"
        val gbkBytes = text.toByteArray(java.nio.charset.Charset.forName("GBK"))
        assertEquals(text, HtmlCharsetDecoder.decode(gbkBytes, "text/html; charset=\"gbk\""))
        assertEquals(text, HtmlCharsetDecoder.decode(gbkBytes, "text/html; charset = 'gb2312'"))
    }

    /**
     * Tạo HTML chương giả có liên kết chương sau.
     *
     * @param next URL chương sau.
     * @param unique Phần nội dung riêng của trang.
     * @return HTML trang.
     */
    private fun page(next: String, unique: String = next): String =
        "<html><body><div class='content'>$paragraph<br>$paragraph<br>$paragraph $unique</div>" +
            "<a href='$next'>Chương sau</a></body></html>"
}
