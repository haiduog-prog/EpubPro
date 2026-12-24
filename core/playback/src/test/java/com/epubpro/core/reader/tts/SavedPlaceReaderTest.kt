package com.epubpro.core.reader.tts

import com.epubpro.core.reader.engine.EpubChapterHeader
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.ConvertDictionaryStore
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookSourceFormat
import com.epubpro.domain.model.Bookmark
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock

class SavedPlaceReaderTest {

    private val engine = mock<EpubEngine> {
        onBlocking { extractChapterHeaders(any()) } doReturn listOf(
            EpubChapterHeader(0, "Chương 1", "c1.xhtml"),
            EpubChapterHeader(1, "Chương 2", "c2.xhtml")
        )
        onBlocking { loadChapterHtml(any(), eq("c1.xhtml")) } doThrow IllegalStateException("Hỏng")
        onBlocking { loadChapterHtml(any(), eq("c2.xhtml")) } doReturn
            "<html><body><p>Một hai ba bốn</p><p>Năm sáu</p></body></html>"
    }
    private val reader = SavedPlaceReader(engine, mock<ConvertDictionaryStore>())
    private val book = Book("a", "Sách A", "Tác giả", coverPath = null, filePath = "a.epub", addedAt = 0L, lastReadAt = 0L)

    /** Tạo dấu trang tại [locator] của chương [chapterIndex]. */
    private fun bookmark(id: String, chapterIndex: Int, locator: String) =
        Bookmark(id, "a", chapterIndex, "Chương", locator, 0L)

    /** Hai dấu trong cùng chương phải có câu trích khác nhau; chương hỏng không chặn các chương còn lại. */
    @Test
    fun `each bookmark gets the text at its place`() = runBlocking {
        val excerpts = reader.excerpts(
            book,
            listOf(
                bookmark("hong", 0, "epubpro:paragraph:0"),
                bookmark("dau", 1, "epubpro:paragraph:0"),
                bookmark("sau", 1, "epubpro:paragraph:1"),
                bookmark("ngoai-sach", 9, "epubpro:paragraph:0")
            )
        ).toList()

        assertEquals(listOf(mapOf("dau" to "Một hai ba bốn Năm sáu", "sau" to "Năm sáu")), excerpts)
        assertEquals(listOf("Chương 1", "Chương 2"), reader.chapterTitles(book))
    }

    @Test
    fun `comics have no text to show`() = runBlocking {
        val comic = book.copy(sourceFormat = BookSourceFormat.CBZ)

        assertEquals(emptyList<Map<String, String>>(), reader.excerpts(comic, listOf(bookmark("a", 1, ""))).toList())
        assertEquals(emptyList<String>(), reader.chapterTitles(comic))
    }

    /** Dấu trang và đoạn tô màu hiện theo thứ tự trong sách, không theo lúc lưu. */
    @Test
    fun `saved places follow the order of the book`() {
        val places = listOf(
            2 to "epubpro:paragraph:3",
            1 to "epubpro:paragraph:12",
            1 to "epubpro:paragraph:4@0.6",
            1 to "epubpro:paragraph:4@0.2"
        )

        assertEquals(
            listOf(places[3], places[2], places[1], places[0]),
            places.sortedByPlace({ it.first }, { it.second })
        )
    }

    @Test
    fun `malformed locator has no position`() {
        listOf("", "epubpro:paragraph:", "epubpro:paragraph:-1", "epubpro:paragraph:2@NaN", "comic:page:3").forEach {
            assertNull(EpubParagraphPosition.fromLocator(it))
        }
        assertEquals(EpubParagraphPosition(4, 0.5f), EpubParagraphPosition.fromLocator("epubpro:paragraph:4@0.5"))
    }
}
