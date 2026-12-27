package com.epubpro.core.webnovel

import com.epubpro.core.reader.engine.EpubPackageStructureParser
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử nối chương vào EPUB truyện web: giữ nguyên chương cũ, đúng thứ tự, không giới hạn độ dài truyện. */
class EpubMergeTest {
    private val directory: File = Files.createTempDirectory("epub-merge").toFile()

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    /** Chương cũ phải giữ nguyên từng byte sau khi nối thêm chương. */
    @Test
    fun oldChapterBytesSurviveAppend() {
        val tricky = listOf("Chữ​ có ZWSP và gạch­nối mềm", "Emoji 😀 & <thẻ> \"nháy\" 'đơn'", "  ", "Dòng tách", "a  b")
        val first = File(directory, "a.epub")
        EpubWriter.write(first, EpubMetadata(title = "T", identifier = "urn:uuid:x"), listOf(WebNovelChapter("C1", tricky, "https://a.com/1")))
        val second = File(directory, "b.epub")
        EpubWriter.append(
            first, second, EpubMetadata(title = "T", identifier = "urn:uuid:x"), listOf(WebNovelChapter("C2", listOf("x"), "https://a.com/2"))
        )
        fun bytes(file: File) = ZipFile(file).use { zip -> zip.getInputStream(zip.getEntry("OEBPS/text/chapter_0001.xhtml")).readBytes().toString(Charsets.UTF_8) }
        assertEquals(bytes(first), bytes(second))
    }

    /** Thay một chương thì chỉ chương đó đổi; tên trong mục lục, địa chỉ và ID xuất bản vẫn đúng. */
    @Test
    fun replaceChapterKeepsTheOthers() {
        val metadata = EpubMetadata(title = "T", identifier = "urn:uuid:x")
        val first = File(directory, "a.epub")
        EpubWriter.write(first, metadata, (1..12).map { chapter(it) })
        val second = File(directory, "b.epub")
        EpubWriter.replaceChapter(first, second, metadata, 4, WebNovelChapter("Chương 5 (sửa)", listOf("Mới"), "https://a.com/5"))
        val before = EpubWriter.readChapters(first)
        val after = EpubWriter.readChapters(second)
        assertEquals(before.filterIndexed { index, _ -> index != 4 }, after.filterIndexed { index, _ -> index != 4 })
        assertEquals(WebNovelChapter("Chương 5 (sửa)", listOf("Mới"), "https://a.com/5"), after[4])
        ZipFile(second).use { zip ->
            val parsed = EpubPackageStructureParser.parseStructure(zip)
            assertEquals("Chương 5 (sửa)", parsed.chapterTitles[parsed.orderedEntries[4].name])
            assertEquals("urn:uuid:x", EpubPackageStructureParser.readPublicationIdentifier(zip))
        }
    }

    /** Truyện rất dài (trên 100 MB chữ) vẫn phải nối được. */
    @Test
    fun hugeNovelCanStillBeAppended() {
        val big = List(200) { "Nội dung đoạn văn số $it " + "chữ ".repeat(600) }
        val first = File(directory, "big.epub")
        EpubWriter.write(first, EpubMetadata(title = "T"), List(240) { WebNovelChapter("C$it", big, "https://a.com/$it") })
        val second = File(directory, "big2.epub")
        EpubWriter.append(first, second, EpubMetadata(title = "T"), listOf(WebNovelChapter("Cuối", listOf("x"), "https://a.com/last")))
        assertEquals(241, EpubWriter.readChapterUrls(second).size)
        assertEquals("https://a.com/last", EpubWriter.readChapterUrls(second).last())
    }

    /** Nối nhiều đợt: thứ tự, tiêu đề, mục lục, spine và ID xuất bản đều đúng với parser của Reader. */
    @Test
    fun manyAppendsKeepOrderTitlesAndSpine() {
        var current = File(directory, "0.epub")
        val metadata = EpubMetadata(title = "Truyện <A> & B", author = "Tác giả", language = "zh", identifier = "urn:uuid:fixed")
        EpubWriter.write(current, metadata, listOf(chapter(1)))
        var next = 2
        listOf(3, 3, 1, 40, 7, 100, 1100).forEachIndexed { round, size ->
            val target = File(directory, "${round + 1}.epub")
            EpubWriter.append(current, target, metadata, List(size) { chapter(next + it) })
            next += size
            current = target
        }
        val total = next - 1
        assertEquals((1..total).map { "https://a.com/$it?x=1&y=2" }, EpubWriter.readChapterUrls(current))
        assertEquals("zh", EpubWriter.readLanguage(current))
        ZipFile(current).use { zip ->
            assertEquals("mimetype", zip.entries().nextElement().name)
            val parsed = EpubPackageStructureParser.parseStructure(zip)
            assertEquals("Truyện <A> & B", parsed.title)
            assertEquals(total, parsed.orderedEntries.size)
            parsed.orderedEntries.forEachIndexed { index, entry ->
                assertEquals("OEBPS/text/chapter_%04d.xhtml".format(index + 1), entry.name)
                assertEquals("Chương ${index + 1} <\"&'>", parsed.chapterTitles[entry.name])
            }
            assertEquals("urn:uuid:fixed", EpubPackageStructureParser.readPublicationIdentifier(zip))
        }
        assertEquals(listOf("Nội dung 1234 & <b>"), EpubWriter.readChapters(current)[1233].paragraphs)
    }

    /** File nguồn không phải truyện web bị từ chối và không để lại file tạm. */
    @Test
    fun appendRejectsForeignEpub() {
        val foreign = File(directory, "x.epub")
        java.util.zip.ZipOutputStream(foreign.outputStream()).use { it.putNextEntry(java.util.zip.ZipEntry("a.txt")); it.closeEntry() }
        val target = File(directory, "y.epub")
        runCatching { EpubWriter.append(foreign, target, EpubMetadata(title = "T"), listOf(chapter(1))) }
        assertEquals(listOf("x.epub"), directory.list()!!.toList())
    }

    /** Cùng một chương dẫn bằng nhiều dạng URL chỉ tính một lần; query khác nhau là chương khác. */
    @Test
    fun chapterKeyUnifiesUrlVariants() {
        val same = listOf("http://a.com/b/1", "https://www.A.com/b/1/", "https://a.com/b/1#top")
        assertEquals(1, same.map(WebNovelUrls::chapterKey).toSet().size)
        assertEquals(2, listOf("https://a.com/b?id=1", "https://a.com/b?id=2").map(WebNovelUrls::chapterKey).toSet().size)
        assertEquals(2, listOf("https://a.com/B/1", "https://a.com/b/1").map(WebNovelUrls::chapterKey).toSet().size)
    }

    /**
     * Chương giả có ký tự cần escape.
     *
     * @param number Số chương.
     * @return Chương.
     */
    private fun chapter(number: Int) =
        WebNovelChapter("Chương $number <\"&'>", listOf("Nội dung $number & <b>"), "https://a.com/$number?x=1&y=2")
}
