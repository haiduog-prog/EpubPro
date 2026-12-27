package com.epubpro.core.webnovel

import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

/**
 * Metadata của EPUB được tạo từ truyện web.
 *
 * @property title Tên truyện.
 * @property author Tác giả, rỗng nếu không rõ.
 * @property language Mã ngôn ngữ BCP 47 (ví dụ `vi`, `zh`).
 * @property sourceUrl URL nguồn (ghi vào `dc:source`).
 * @property identifier ID xuất bản; mặc định là UUID ngẫu nhiên.
 */
data class EpubMetadata(
    val title: String,
    val author: String = "",
    val language: String = "vi",
    val sourceUrl: String? = null,
    val identifier: String = "urn:uuid:${UUID.randomUUID()}"
)

/**
 * Ghi EPUB 3 tối giản (kèm `toc.ncx` cho Reader cũ) từ danh sách chương văn bản thuần.
 *
 * File được ghi vào file tạm rồi đổi tên, nên không bao giờ để lại EPUB dở dang ở đường dẫn đích.
 */
object EpubWriter {

    /**
     * Ghi EPUB ra file.
     *
     * @param target File EPUB đích.
     * @param metadata Metadata xuất bản.
     * @param chapters Các chương theo thứ tự; phải có ít nhất một chương.
     * @return File đích đã ghi.
     * @throws IllegalArgumentException Nếu danh sách chương rỗng.
     * @throws java.io.IOException Nếu không ghi được file.
     */
    fun write(target: File, metadata: EpubMetadata, chapters: List<WebNovelChapter>): File {
        require(chapters.isNotEmpty()) { "EPUB phải có ít nhất một chương" }
        val parentDir = target.parentFile?.apply { mkdirs() }
        val temporary = File.createTempFile("${target.name}.", ".part", parentDir)
        try {
            writeArchive(temporary, metadata, chapters.map { it.title }) { zip ->
                chapters.forEachIndexed { index, chapter ->
                    zip.putText("OEBPS/${chapterPath(index)}", chapterXhtml(chapter, metadata.language))
                }
            }
            moveAtomically(temporary, target)
            return target
        } finally {
            temporary.delete()
        }
    }

    /**
     * Nối chương mới vào EPUB truyện web: chép nguyên từng byte các chương cũ rồi ghi thêm chương mới.
     *
     * Không đọc chương cũ thành văn bản rồi ghi lại, để nội dung cũ không đổi (giữ highlight, cache AI) và không
     * phải nạp cả truyện vào bộ nhớ.
     *
     * @param source EPUB hiện tại do [write] hoặc [append] tạo.
     * @param target File EPUB đích, khác [source].
     * @param metadata Metadata của bản mới.
     * @param newChapters Chương nối thêm theo thứ tự.
     * @return File đích đã ghi.
     * @throws IllegalStateException Nếu [source] không phải EPUB truyện web của ứng dụng.
     * @throws java.io.IOException Nếu không đọc/ghi được file.
     */
    fun append(source: File, target: File, metadata: EpubMetadata, newChapters: List<WebNovelChapter>): File {
        val parentDir = target.parentFile?.apply { mkdirs() }
        val temporary = File.createTempFile("${target.name}.", ".part", parentDir)
        try {
            ZipFile(source).use { old ->
                val entries = chapterEntries(old)
                check(entries.isNotEmpty()) { "EPUB không có chương truyện web" }
                val titles = readTitles(old, entries) + newChapters.map { it.title }
                writeArchive(temporary, metadata, titles) { zip ->
                    entries.forEachIndexed { index, entry ->
                        check(entry.size <= MAX_CHAPTER_BYTES) { "Chương EPUB vượt giới hạn dung lượng" }
                        zip.putNextEntry(ZipEntry("OEBPS/${chapterPath(index)}"))
                        old.getInputStream(entry).use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                    newChapters.forEachIndexed { index, chapter ->
                        zip.putText("OEBPS/${chapterPath(entries.size + index)}", chapterXhtml(chapter, metadata.language))
                    }
                }
            }
            moveAtomically(temporary, target)
            return target
        } finally {
            temporary.delete()
        }
    }

    /**
     * Thay nội dung một chương của EPUB truyện web, chép nguyên từng byte các chương còn lại.
     *
     * @param source EPUB hiện tại do [write], [append] hoặc hàm này tạo.
     * @param target File EPUB đích, khác [source].
     * @param metadata Metadata của bản mới.
     * @param index Vị trí chương cần thay, đếm từ 0.
     * @param chapter Nội dung mới.
     * @return File đích đã ghi.
     * @throws IllegalStateException Nếu [source] không phải EPUB truyện web hoặc không có chương [index].
     * @throws java.io.IOException Nếu không đọc/ghi được file.
     */
    fun replaceChapter(source: File, target: File, metadata: EpubMetadata, index: Int, chapter: WebNovelChapter): File {
        val parentDir = target.parentFile?.apply { mkdirs() }
        val temporary = File.createTempFile("${target.name}.", ".part", parentDir)
        try {
            ZipFile(source).use { old ->
                val entries = chapterEntries(old)
                check(index in entries.indices) { "EPUB không có chương cần thay" }
                val titles = readTitles(old, entries).toMutableList().also { it[index] = chapter.title }
                writeArchive(temporary, metadata, titles) { zip ->
                    entries.forEachIndexed { at, entry ->
                        if (at == index) {
                            zip.putText("OEBPS/${chapterPath(at)}", chapterXhtml(chapter, metadata.language))
                        } else {
                            check(entry.size <= MAX_CHAPTER_BYTES) { "Chương EPUB vượt giới hạn dung lượng" }
                            zip.putNextEntry(ZipEntry("OEBPS/${chapterPath(at)}"))
                            old.getInputStream(entry).use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                }
            }
            moveAtomically(temporary, target)
            return target
        } finally {
            temporary.delete()
        }
    }

    /**
     * Ghi khung EPUB quanh phần chương và đẩy dữ liệu xuống đĩa trước khi đóng, để file đổi tên xong không bị rỗng
     * khi máy tắt đột ngột.
     *
     * @param file File tạm.
     * @param metadata Metadata xuất bản.
     * @param titles Tiêu đề mọi chương theo thứ tự.
     * @param writeChapters Ghi các entry chương.
     */
    private fun writeArchive(file: File, metadata: EpubMetadata, titles: List<String>, writeChapters: (ZipOutputStream) -> Unit) {
        FileOutputStream(file).use { output ->
            ZipOutputStream(output.buffered()).run {
                writeMimetype(this)
                putText("META-INF/container.xml", containerXml())
                putText("OEBPS/style.css", STYLESHEET)
                writeChapters(this)
                putText("OEBPS/nav.xhtml", navXhtml(metadata, titles))
                putText("OEBPS/toc.ncx", tocNcx(metadata, titles))
                putText("OEBPS/content.opf", contentOpf(metadata, titles.size))
                finish()
                flush()
            }
            output.fd.sync()
        }
    }

    /**
     * Đọc tiêu đề các chương từ mục lục; mục lục thiếu thì đọc `h2` trong từng chương.
     *
     * @param zip EPUB đang mở.
     * @param entries Các entry chương theo thứ tự.
     * @return Tiêu đề, đúng một tiêu đề cho mỗi chương.
     */
    private fun readTitles(zip: ZipFile, entries: List<ZipEntry>): List<String> {
        val fromNav = zip.getEntry("OEBPS/nav.xhtml")?.let { entry ->
            val bytes = zip.getInputStream(entry).use { readBounded(it, MAX_CHAPTER_BYTES) }
            Jsoup.parse(bytes.toString(Charsets.UTF_8), "", Parser.xmlParser()).select("nav a").map { it.text() }
        }.orEmpty()
        if (fromNav.size == entries.size) return fromNav
        return entries.map { entry ->
            val bytes = zip.getInputStream(entry).use { readBounded(it, MAX_CHAPTER_BYTES) }
            Jsoup.parse(bytes.toString(Charsets.UTF_8), "", Parser.xmlParser()).selectFirst("h2")?.text().orEmpty()
        }
    }

    /**
     * Đọc ngôn ngữ đã ghi trong EPUB.
     *
     * @param source File EPUB do ứng dụng tạo.
     * @return Mã ngôn ngữ, hoặc null nếu không đọc được.
     */
    fun readLanguage(source: File): String? = runCatching {
        ZipFile(source).use { zip ->
            val entry = zip.getEntry("OEBPS/content.opf") ?: return@use null
            val bytes = zip.getInputStream(entry).use { readBounded(it, MAX_CHAPTER_BYTES) }
            Jsoup.parse(bytes.toString(Charsets.UTF_8), "", Parser.xmlParser())
                .getElementsByTag("dc:language").firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() }
        }
    }.getOrNull()

    /**
     * Đọc URL nguồn của từng chương, chỉ nạp phần đầu mỗi chương.
     *
     * @param source File EPUB do ứng dụng tạo.
     * @return URL theo thứ tự chương, null với chương chưa lưu URL.
     * @throws IllegalStateException Nếu không phải EPUB truyện web.
     * @throws java.io.IOException Nếu không đọc được file.
     */
    fun readChapterUrls(source: File): List<String?> = ZipFile(source).use { zip ->
        val entries = chapterEntries(zip)
        check(entries.isNotEmpty()) { "EPUB không có chương truyện web" }
        entries.map { entry ->
            sourceUrlPattern.find(readHead(zip, entry))?.groupValues?.get(1)
                ?.let { Parser.unescapeEntities(it, true) }?.takeIf { it.isNotBlank() }
        }
    }

    /**
     * Đọc phần đầu của một chương, đủ chứa `<head>`.
     *
     * @param zip EPUB đang mở.
     * @param entry Entry chương.
     * @return Văn bản phần đầu.
     */
    private fun readHead(zip: ZipFile, entry: ZipEntry): String = zip.getInputStream(entry).use { input ->
        val buffer = ByteArray(HEAD_BYTES)
        var size = 0
        while (size < buffer.size) {
            val read = input.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
        String(buffer, 0, size, Charsets.UTF_8)
    }

    /**
     * Đọc URL nguồn (`dc:source`) của EPUB truyện web do [write] tạo ra.
     *
     * Dùng để tìm lại trang truyện gốc (ví dụ lấy ảnh bìa) cho các truyện đã lưu trước khi có nguồn riêng.
     * Chỉ nhận EPUB đúng cấu trúc của [write] (có chương `OEBPS/text/chapter_*.xhtml`), để EPUB người dùng
     * tự nhập có `dc:source` (sách thương mại, Gutenberg...) không bị app tự gửi request tới site ghi trong sách.
     *
     * @param source File EPUB.
     * @return URL http(s) nguồn, hoặc `null` nếu file không đọc được, không phải EPUB truyện web của app
     *         hoặc không có `dc:source` hợp lệ.
     */
    fun readSourceUrl(source: File): String? = runCatching {
        ZipFile(source).use { zip ->
            val isWebNovelEpub = zip.entries().asSequence()
                .any { it.name.startsWith(CHAPTER_DIRECTORY) && it.name.endsWith(".xhtml") }
            if (!isWebNovelEpub) return@use null
            val entry = zip.getEntry("OEBPS/content.opf") ?: return@use null
            if (entry.size > MAX_CHAPTER_BYTES) return@use null
            val bytes = zip.getInputStream(entry).use { input -> readBounded(input, MAX_CHAPTER_BYTES) }
            Jsoup.parse(bytes.toString(Charsets.UTF_8), "", Parser.xmlParser())
                .getElementsByTag("dc:source")
                .firstOrNull()
                ?.text()
                ?.trim()
                ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        }
    }.getOrNull()

    /**
     * Tìm vị trí chương theo URL nguồn đã ghi trong EPUB truyện web, không nạp nội dung các chương vào bộ nhớ.
     *
     * @param source File EPUB do [write] tạo.
     * @param url URL chương cần tìm.
     * @return Chỉ số chương 0-based, hoặc -1 nếu không có hoặc file không đọc được.
     */
    fun findChapterIndex(source: File, url: String): Int = runCatching {
        val key = WebNovelUrls.chapterKey(url)
        readChapterUrls(source).indexOfFirst { it != null && WebNovelUrls.chapterKey(it) == key }
    }.getOrDefault(-1)

    /**
     * Liệt kê các file chương theo đúng thứ tự đọc.
     *
     * @param zip EPUB đang mở.
     * @return Các entry chương.
     */
    private fun chapterEntries(zip: ZipFile): List<ZipEntry> = zip.entries().asSequence()
        .filter { it.name.startsWith(CHAPTER_DIRECTORY) && it.name.endsWith(".xhtml") }
        .sortedWith(compareBy({ it.name.length }, { it.name }))
        .toList()

    /**
     * Đọc lại các chương từ EPUB do chính [write] tạo ra, để nối thêm chương mới rồi ghi lại.
     *
     * Chỉ dùng cho EPUB truyện web của ứng dụng (cấu trúc `OEBPS/text/chapter_XXXX.xhtml` với `<h2>` + `<p>`).
     *
     * @param source File EPUB đã tạo.
     * @return Các chương theo thứ tự.
     * @throws IllegalStateException Nếu file không có chương đúng cấu trúc hoặc vượt giới hạn kích thước an toàn.
     */
    fun readChapters(source: File): List<WebNovelChapter> = ZipFile(source).use { zip ->
        val entries = chapterEntries(zip)
        check(entries.isNotEmpty()) { "EPUB không có chương truyện web" }
        var totalBytesRead = 0L
        entries.map { entry ->
            check(entry.size <= MAX_CHAPTER_BYTES) { "Chương EPUB vượt giới hạn dung lượng" }
            val bytes = zip.getInputStream(entry).use { input ->
                readBounded(input, MAX_CHAPTER_BYTES)
            }
            totalBytesRead += bytes.size
            check(totalBytesRead <= MAX_TOTAL_CHAPTERS_BYTES) { "Tổng dung lượng các chương EPUB vượt giới hạn" }
            val document = Jsoup.parse(bytes.toString(Charsets.UTF_8), "", Parser.xmlParser())
            WebNovelChapter(
                title = document.selectFirst("h2")?.text().orEmpty(),
                paragraphs = document.select("p").map { it.text() },
                sourceUrl = document.selectFirst("meta[name=epubpro-source-url]")?.attr("content")?.takeIf { it.isNotBlank() }
            )
        }
    }

    /**
     * Di chuyển file tạm đè lên file đích một cách nguyên tử, tự động fallback nếu hệ thống file không hỗ trợ `ATOMIC_MOVE`.
     *
     * @param temporary File tạm đã ghi xong.
     * @param target File đích cần thay thế.
     * @throws java.io.IOException Nếu không thể di chuyển file.
     */
    private fun moveAtomically(temporary: File, target: File) {
        try {
            java.nio.file.Files.move(
                temporary.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(
                temporary.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    /**
     * Đọc luồng dữ liệu với giới hạn số byte tối đa để chống zip bomb / OOM.
     *
     * @param input Luồng dữ liệu đầu vào.
     * @param maxBytes Số byte tối đa cho phép đọc.
     * @return Mảng byte đã đọc.
     * @throws IllegalStateException Nếu dữ liệu vượt quá [maxBytes].
     */
    private fun readBounded(input: java.io.InputStream, maxBytes: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            check(total <= maxBytes) { "Chương EPUB vượt giới hạn dung lượng" }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    /**
     * Ghi entry `mimetype` không nén, đứng đầu archive theo chuẩn OCF.
     *
     * @param zip Luồng ZIP đích.
     */
    private fun writeMimetype(zip: ZipOutputStream) {
        val bytes = "application/epub+zip".toByteArray(Charsets.US_ASCII)
        val entry = ZipEntry("mimetype").apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            crc = CRC32().apply { update(bytes) }.value
        }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    /**
     * Ghi một entry văn bản UTF-8.
     *
     * @receiver Luồng ZIP đích.
     * @param name Đường dẫn entry.
     * @param content Nội dung.
     */
    private fun ZipOutputStream.putText(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    /**
     * Đường dẫn tương đối (từ OEBPS) của file chương.
     *
     * @param index Chỉ số chương 0-based.
     * @return Đường dẫn dạng `text/chapter_0001.xhtml`.
     */
    private fun chapterPath(index: Int): String = "text/chapter_%04d.xhtml".format(Locale.US, index + 1)

    private const val CHAPTER_DIRECTORY = "OEBPS/text/chapter_"
    private val sourceUrlPattern = Regex("<meta name=\"epubpro-source-url\" content=\"([^\"]*)\"")
    private const val HEAD_BYTES = 16 * 1024
    private const val MAX_CHAPTER_BYTES = 10L * 1024L * 1024L
    private const val MAX_TOTAL_CHAPTERS_BYTES = 100L * 1024L * 1024L

    /** @return Nội dung `META-INF/container.xml`. */
    private fun containerXml(): String = """
        <?xml version="1.0" encoding="UTF-8"?>
        <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
          <rootfiles>
            <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
          </rootfiles>
        </container>
    """.trimIndent()

    /**
     * Tạo XHTML cho một chương.
     *
     * @param chapter Chương cần ghi.
     * @param language Mã ngôn ngữ.
     * @return Tài liệu XHTML.
     */
    private fun chapterXhtml(chapter: WebNovelChapter, language: String): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<!DOCTYPE html>\n")
        append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"${escape(language)}\" lang=\"${escape(language)}\">\n")
        append("<head><title>${escape(chapter.title)}</title><link rel=\"stylesheet\" type=\"text/css\" href=\"../style.css\"/>")
        chapter.sourceUrl?.let { append("<meta name=\"epubpro-source-url\" content=\"${escape(it)}\"/>") }
        append("</head>\n")
        append("<body>\n<h2>${escape(chapter.title)}</h2>\n")
        chapter.paragraphs.forEach { append("<p>").append(escape(it)).append("</p>\n") }
        append("</body>\n</html>\n")
    }

    /**
     * Tạo tài liệu điều hướng EPUB 3.
     *
     * @param metadata Metadata xuất bản.
     * @param titles Tiêu đề các chương theo thứ tự.
     * @return Nội dung `nav.xhtml`.
     */
    private fun navXhtml(metadata: EpubMetadata, titles: List<String>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n")
        append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">\n")
        append("<head><title>${escape(metadata.title)}</title></head>\n<body>\n")
        append("<nav epub:type=\"toc\" id=\"toc\"><ol>\n")
        titles.forEachIndexed { index, title ->
            append("<li><a href=\"${chapterPath(index)}\">${escape(title)}</a></li>\n")
        }
        append("</ol></nav>\n</body>\n</html>\n")
    }

    /**
     * Tạo mục lục NCX cho Reader chỉ hỗ trợ EPUB 2.
     *
     * @param metadata Metadata xuất bản.
     * @param titles Tiêu đề các chương theo thứ tự.
     * @return Nội dung `toc.ncx`.
     */
    private fun tocNcx(metadata: EpubMetadata, titles: List<String>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n")
        append("<head><meta name=\"dtb:uid\" content=\"${escape(metadata.identifier)}\"/></head>\n")
        append("<docTitle><text>${escape(metadata.title)}</text></docTitle>\n<navMap>\n")
        titles.forEachIndexed { index, title ->
            append("<navPoint id=\"nav${index + 1}\" playOrder=\"${index + 1}\">")
            append("<navLabel><text>${escape(title)}</text></navLabel>")
            append("<content src=\"${chapterPath(index)}\"/></navPoint>\n")
        }
        append("</navMap>\n</ncx>\n")
    }

    /**
     * Tạo package document.
     *
     * @param metadata Metadata xuất bản.
     * @param chapterCount Số chương.
     * @return Nội dung `content.opf`.
     */
    private fun contentOpf(metadata: EpubMetadata, chapterCount: Int): String = buildString {
        val modified = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"bookid\">\n")
        append("<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n")
        append("<dc:identifier id=\"bookid\">${escape(metadata.identifier)}</dc:identifier>\n")
        append("<dc:title>${escape(metadata.title)}</dc:title>\n")
        if (metadata.author.isNotBlank()) append("<dc:creator>${escape(metadata.author)}</dc:creator>\n")
        append("<dc:language>${escape(metadata.language)}</dc:language>\n")
        metadata.sourceUrl?.let { append("<dc:source>${escape(it)}</dc:source>\n") }
        append("<meta property=\"dcterms:modified\">$modified</meta>\n")
        append("</metadata>\n<manifest>\n")
        append("<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n")
        append("<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n")
        append("<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>\n")
        repeat(chapterCount) { index ->
            append("<item id=\"c${index + 1}\" href=\"${chapterPath(index)}\" media-type=\"application/xhtml+xml\"/>\n")
        }
        append("</manifest>\n<spine toc=\"ncx\">\n")
        repeat(chapterCount) { index -> append("<itemref idref=\"c${index + 1}\"/>\n") }
        append("</spine>\n</package>\n")
    }

    /**
     * Escape ký tự đặc biệt XML và loại ký tự điều khiển không hợp lệ trong XML 1.0.
     *
     * @param value Chuỗi gốc.
     * @return Chuỗi an toàn cho XML.
     */
    internal fun escape(value: String): String = buildString(value.length) {
        value.forEach { char ->
            when {
                char == '&' -> append("&amp;")
                char == '<' -> append("&lt;")
                char == '>' -> append("&gt;")
                char == '"' -> append("&quot;")
                char == '\'' -> append("&apos;")
                char < ' ' && char != '\t' && char != '\n' && char != '\r' -> Unit
                char == '￾' || char == '￿' -> Unit
                else -> append(char)
            }
        }
    }

    private const val STYLESHEET = "h2 { text-align: center; margin: 1em 0; }\np { margin: 0 0 0.8em 0; text-indent: 1.5em; }\n"
}
