package com.epubpro.core.webnovel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Kiểm thử tìm liên kết ebook trên trang sách và xác định tên file tải về. */
class EbookLinkDetectorTest {
    /** Trang có nhiều định dạng trên kho lưu file: EPUB đứng đầu, nhãn thẻ và PDF/MP3 bị bỏ qua. */
    @Test
    fun detectsFormatsOnFileHosts() {
        val html = """<h1>Đế Bá</h1><a href="/tag/epub.html">epub</a>
            <a href="https://drive.google.com/file/d/AAA/view?usp=sharing">AZW3 </a>
            <a href="https://drive.google.com/uc?export=download&id=BBB">EPUB </a>
            <a href="https://drive.google.com/open?id=CCC">PRC</a>
            <a href="https://drive.google.com/open?id=DDD">PDF</a><a href="https://drive.google.com/open?id=EEE">MP3</a>"""
        assertEquals(
            EbookPage(
                "Đế Bá",
                listOf(
                    EbookLink(EbookFormat.EPUB, "https://drive.google.com/uc?export=download&id=BBB"),
                    EbookLink(EbookFormat.AZW3, "https://drive.google.com/uc?export=download&id=AAA"),
                    EbookLink(EbookFormat.PRC, "https://drive.google.com/uc?export=download&id=CCC")
                )
            ),
            EbookLinkDetector.detect(html, "https://dtv.vn/de-ba_1.html")
        )
    }

    /** Liên kết trỏ thẳng tới file được nhận theo phần mở rộng. */
    @Test
    fun detectsDirectFiles() {
        val page = EbookLinkDetector.detect("<title>Sách - Site</title><a href='/files/a.epub?x=1'>Tải về</a>", "https://a.com/b")
        assertEquals(listOf(EbookLink(EbookFormat.EPUB, "https://a.com/files/a.epub?x=1")), page?.links)
        assertEquals("Sách", page?.title)
    }

    /** File chữ đứng sau các định dạng ebook; file kỹ thuật của website không được nhận. */
    @Test
    fun detectsTextNovelsButNotTechnicalFiles() {
        val html = """<h1>Đế Bá</h1><a href="/robots.txt">robots</a><a href="/files/De%20Ba.txt">TXT</a>
            <a href="/files/de-ba.epub">EPUB</a>"""
        assertEquals(
            listOf(
                EbookLink(EbookFormat.EPUB, "https://a.com/files/de-ba.epub"),
                EbookLink(EbookFormat.TXT, "https://a.com/files/De%20Ba.txt")
            ),
            EbookLinkDetector.detect(html, "https://a.com/de-ba")?.links
        )
        assertEquals("De Ba", EbookLinkDetector.textFilePage("https://a.com/files/De%20Ba.txt?v=2")?.title)
        listOf("https://a.com/robots.txt", "https://a.com/LICENSE.txt", "https://a.com/de-ba", "https://a.com/a.epub")
            .forEach { assertNull(it, EbookLinkDetector.textFilePage(it)) }
        assertEquals("De Ba.txt", EbookFileName.resolve("https://x/y", "attachment; filename=\"De Ba\"", "text/plain; charset=utf-8"))
    }

    /** Trang không có link tải, hoặc link Drive không ghi định dạng, thì không gợi ý. */
    @Test
    fun ignoresUnrelatedLinks() {
        listOf(
            "<a href='/the-loai/epub'>EPUB</a><a href='https://blog.com/cach-doc-epub'>Cách đọc EPUB</a>",
            "<a href='https://drive.google.com/open?id=1'>Tài liệu</a>",
            "<a href='javascript:void(0)'>EPUB</a>"
        ).forEach { assertNull(it, EbookLinkDetector.detect(it, "https://a.com/")) }
    }

    /** Tên file lấy theo thứ tự header mở rộng, header thường, URL; ký tự nguy hiểm bị thay. */
    @Test
    fun resolvesFileName() {
        assertEquals("Đế Bá.epub", EbookFileName.resolve("https://x/y", "attachment; filename=\"x.epub\"; filename*=UTF-8''%C4%90%E1%BA%BF%20B%C3%A1.epub", null))
        assertEquals("De Ba.epub", EbookFileName.resolve("https://x/y", "attachment; filename=\"De Ba.epub\"", "application/octet-stream"))
        assertEquals("a b.azw3", EbookFileName.resolve("https://x/a%20b.azw3?k=1", null, null))
        assertEquals(".._.._etc_x.epub".trim('.'), EbookFileName.resolve("https://x/", "attachment; filename=\"../../etc/x.epub\"", null))
        assertEquals("download.epub", EbookFileName.resolve("https://x/download?id=1", null, "application/epub+zip"))
        val latin = String("Đế.epub".toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        assertEquals("Đế.epub", EbookFileName.resolve("https://x/", "attachment; filename=\"$latin\"", null))
    }

    /** File không phải ebook bị từ chối; tên quá dài được cắt mà vẫn giữ phần mở rộng. */
    @Test
    fun rejectsOtherFilesAndShortensNames() {
        assertNull(EbookFileName.resolve("https://x/app.apk", null, "application/vnd.android.package-archive"))
        assertNull(EbookFileName.resolve("https://x/a.pdf", null, "application/pdf"))
        assertNull(EbookFileName.resolve("https://x/a.epub.exe", null, null))
        val long = EbookFileName.resolve("https://x/${"a".repeat(400)}.epub", null, null)!!
        assertEquals(125, long.length)
        assertEquals("epub", long.substringAfterLast('.'))
    }
}
