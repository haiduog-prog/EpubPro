package com.epubpro.core.reader.engine

import android.content.Context
import com.epubpro.domain.model.BookSearchProgress
import com.epubpro.domain.model.IndexedChapter
import com.epubpro.domain.repository.SearchRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/** Kiểm thử đánh chỉ mục tìm kiếm cho truyện dài vượt ngưỡng 50 triệu ký tự cũ. */
class EpubEngineLongBookIndexTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /** Truyện khoảng 63 triệu ký tự phải được đánh chỉ mục đủ mọi chương, không dừng giữa chừng. */
    @Test
    fun indexesEveryChapterOfVeryLongBook() = runBlocking {
        val chapterCount = 700
        val file = writeLongEpub(tempFolder.newFile("long.epub"), chapterCount, charsPerChapter = 90_000)
        val context = mock(Context::class.java)
        `when`(context.filesDir).thenReturn(Files.createTempDirectory("epub_long_index").toFile())
        val search = CountingSearchRepository()

        EpubEngine(context).indexBookContent(file, "book", search)

        assertEquals((0 until chapterCount).toList(), search.indexed)
    }

    /** Tiếp tục từ giữa sách: không lập lại chương trước, đúng thứ tự, và điểm dừng báo ra luôn tăng tới chương cuối. */
    @Test
    fun resumesFromGivenChapterInOrder() = runBlocking {
        val file = writeLongEpub(tempFolder.newFile("resume.epub"), chapterCount = 105, charsPerChapter = 200)
        val context = mock(Context::class.java)
        `when`(context.filesDir).thenReturn(Files.createTempDirectory("epub_resume_index").toFile())
        val search = CountingSearchRepository()
        val checkpoints = mutableListOf<Int>()

        EpubEngine(context).indexBookContentResumable(file, "book", search, startChapterIndex = 7) { checkpoints += it }

        assertEquals((7 until 105).toList(), search.indexed)
        assertEquals(checkpoints.sorted().distinct(), checkpoints)
        assertEquals(104, checkpoints.last())
        assertEquals("Chương 8", search.titles.first())
    }

    /** Sách bị ngắt giữa chừng được làm nốt từ chỗ dở; thiếu lỗ chỗ thì làm lại; đã đủ thì không ghi gì. */
    @Test
    fun completesInterruptedIndexWithoutDuplicates() = runBlocking {
        val file = writeLongEpub(tempFolder.newFile("gaps.epub"), chapterCount = 60, charsPerChapter = 50)
        val context = mock(Context::class.java)
        `when`(context.filesDir).thenReturn(Files.createTempDirectory("epub_gaps").toFile())
        val engine = EpubEngine(context)
        val all = (0 until 60).toList()

        for (existing in listOf(emptyList(), (0 until 40).toList(), listOf(0, 1, 5))) {
            val search = CountingSearchRepository().apply { indexed += existing }
            assertTrue(engine.completeIndex(file, "book", 60, search))
            assertEquals(all, search.indexed)
            search.titles.clear()
            assertTrue(engine.completeIndex(file, "book", 60, search))
            assertEquals(emptyList<String>(), search.titles)
        }
        assertEquals(emptyMap<String, Int>(), engine.indexingProgress.value)
        assertFalse(engine.completeIndex(File(tempFolder.root, "mat.epub"), "book", 60, CountingSearchRepository()))
    }

    /** Mục lục ghi đường dẫn khác chữ hoa hoặc thiếu thư mục cha vẫn lấy đúng tên chương. */
    @Test
    fun matchesTitlesWhenContentsPathsDiffer() = runBlocking {
        val file = tempFolder.newFile("toc.epub")
        val nav = """<html><body><nav epub:type="toc"><ol><li><a href="/text/A.XHTML">Tên A</a></li><li><a href="/b.xhtml">Tên B</a></li></ol></nav></body></html>"""
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            mapOf(
                "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""",
                "OEBPS/content.opf" to """<package><manifest><item id="n" href="nav.xhtml" properties="nav"/><item id="a" href="text/a.xhtml"/><item id="b" href="text/b.xhtml"/><item id="c" href="text/c.xhtml"/></manifest><spine><itemref idref="a"/><itemref idref="b"/><itemref idref="c"/></spine></package>""",
                "OEBPS/nav.xhtml" to nav,
                "OEBPS/text/a.xhtml" to "<html><body>a</body></html>",
                "OEBPS/text/b.xhtml" to "<html><body>b</body></html>",
                "OEBPS/text/c.xhtml" to "<html><head><title>Tên C</title></head><body>c</body></html>"
            ).forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
            }
        }
        val context = mock(Context::class.java)
        `when`(context.filesDir).thenReturn(Files.createTempDirectory("epub_toc").toFile())

        assertEquals(listOf("Tên A", "Tên B", "Tên C"), EpubEngine(context).extractChapterHeaders(file).map { it.title })
    }

    /**
     * Ghi EPUB tối giản theo luồng để không giữ toàn bộ nội dung trong RAM khi chạy test.
     *
     * @param target Tệp đích.
     * @param chapterCount Số chương.
     * @param charsPerChapter Số ký tự mỗi chương; nội dung ngẫu nhiên để tỷ lệ nén không vượt ngưỡng an toàn.
     * @return Tệp EPUB đã ghi.
     */
    private fun writeLongEpub(target: File, chapterCount: Int, charsPerChapter: Int): File {
        val random = Random(7)
        val letters = "abcdeghiklmnopqrstuvxy "
        ZipOutputStream(FileOutputStream(target)).use { zip ->
            zip.putNextEntry(ZipEntry("META-INF/container.xml"))
            zip.write(
                """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
                    .toByteArray()
            )
            zip.putNextEntry(ZipEntry("OEBPS/content.opf"))
            val manifest = (1..chapterCount).joinToString("") { """<item id="c$it" href="c$it.xhtml" media-type="application/xhtml+xml"/>""" }
            val spine = (1..chapterCount).joinToString("") { """<itemref idref="c$it"/>""" }
            zip.write(
                """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Dài</dc:title></metadata><manifest>$manifest</manifest><spine>$spine</spine></package>"""
                    .toByteArray()
            )
            val body = StringBuilder(charsPerChapter)
            for (index in 1..chapterCount) {
                body.setLength(0)
                repeat(charsPerChapter) { body.append(letters[random.nextInt(letters.length)]) }
                zip.putNextEntry(ZipEntry("OEBPS/c$index.xhtml"))
                zip.write("<html><head><title>Chương $index</title></head><body><p>$body</p></body></html>".toByteArray())
            }
        }
        return target
    }

    /** Repository giả chỉ ghi lại chỉ số chương được đánh chỉ mục, bỏ nội dung để tiết kiệm RAM. */
    private class CountingSearchRepository : SearchRepository {
        val indexed = mutableListOf<Int>()
        val titles = mutableListOf<String>()

        override fun searchInBook(bookId: String, query: String): Flow<BookSearchProgress> = emptyFlow()

        override fun readIndexedChapters(bookId: String, chapters: IntRange): Flow<IndexedChapter> = emptyFlow()

        override suspend fun getIndexedChapterIndices(bookId: String): Set<Int> = indexed.toSet()

        override suspend fun clearIndexForBook(bookId: String) = indexed.clear()

        override suspend fun indexBookContent(bookId: String, chapters: List<Pair<Int, Pair<String, String>>>) {
            chapters.forEach { indexed += it.first; titles += it.second.first }
        }
    }
}
