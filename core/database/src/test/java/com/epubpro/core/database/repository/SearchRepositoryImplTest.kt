package com.epubpro.core.database.repository

import com.epubpro.core.database.dao.IndexedChapterRow
import com.epubpro.core.database.dao.IndexedChapterText
import com.epubpro.core.database.dao.SearchDao
import com.epubpro.core.database.entity.BookSearchEntity
import com.epubpro.domain.model.IndexedChapter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRepositoryImplTest {

    /** Chỉ mục giả giữ chương theo thứ tự ghi, `rowId` là thứ tự đó. */
    private class FakeSearchDao(private val rows: List<Triple<String, String, String>>) : SearchDao {
        var readCount = 0

        override suspend fun getIndexedChapters(bookId: String) =
            rows.mapIndexed { rowId, (index, _, _) -> IndexedChapterRow(rowId.toLong(), index) }

        override suspend fun getChapterTexts(rowIds: List<Long>, start: Int, length: Int): List<IndexedChapterText> {
            readCount++
            return rowIds.reversed().map { rowId ->
                val (_, title, text) = rows[rowId.toInt()]
                IndexedChapterText(rowId, title, text.drop(start - 1).take(length))
            }
        }

        override suspend fun insertSearchIndex(indices: List<BookSearchEntity>) = Unit

        override suspend fun moveIndex(stagedBookId: String, bookId: String) = Unit

        override suspend fun clearIndexForBook(bookId: String) = Unit
    }

    @Test
    fun `finds every match in chapter order with highlight range`() = runBlocking {
        val dao = FakeSearchDao(
            listOf(
                Triple("10", "Chương 11", "Kiếm khí ngút trời."),
                Triple("2", "Chương 3", "Rút kiếm. Tra kiếm vào vỏ."),
                Triple("2", "Chương 3", "Rút kiếm. Tra kiếm vào vỏ.")
            )
        )

        val result = SearchRepositoryImpl(dao).searchInBook("book", "KIẾM").last()

        assertTrue(result.isFinished)
        assertEquals(listOf(2, 2, 10), result.matches.map { it.chapterIndex })
        result.matches.forEach { match ->
            assertEquals(
                "kiếm",
                match.snippet.substring(match.matchStart, match.matchStart + match.matchLength).lowercase()
            )
        }
    }

    @Test
    fun `reports a book without index separately from no match`() = runBlocking {
        val withoutIndex = SearchRepositoryImpl(FakeSearchDao(emptyList())).searchInBook("book", "kiếm").last()
        val withoutMatch = SearchRepositoryImpl(FakeSearchDao(listOf(Triple("0", "Một", "Bình yên"))))
            .searchInBook("book", "kiếm").last()

        assertFalse(withoutIndex.isIndexed)
        assertTrue(withoutMatch.isIndexed)
        assertTrue(withoutMatch.matches.isEmpty())
    }

    @Test
    fun `too short query does not read the index`() = runBlocking {
        val dao = FakeSearchDao(listOf(Triple("0", "Một", "a b c")))

        assertTrue(SearchRepositoryImpl(dao).searchInBook("book", " a ").last().isFinished)
        assertEquals(0, dao.readCount)
    }

    @Test
    fun `emits early results and stops at the limit`() = runBlocking {
        val dao = FakeSearchDao(List(100) { Triple(it.toString(), "Chương $it", "kiếm ".repeat(10)) })

        val emissions = SearchRepositoryImpl(dao).searchInBook("book", "kiếm").toList()

        assertEquals(200, emissions.first().matches.size)
        assertFalse(emissions.first().isFinished)
        assertEquals(300, emissions.last().matches.size)
        assertTrue(emissions.last().reachedLimit)
        assertEquals(2, dao.readCount)
    }

    @Test
    fun `reads indexed chapters of a range once each in story order`() = runBlocking {
        val dao = FakeSearchDao(
            listOf(
                Triple("10", "Mười", "j"),
                Triple("2", "Hai", "b"),
                Triple("0", "Không", "a"),
                Triple("2", "Hai", "b"),
                Triple("3", "Ba", "c")
            )
        )

        val chapters = SearchRepositoryImpl(dao).readIndexedChapters("book", 1..9).toList()

        assertEquals(listOf(IndexedChapter(2, "Hai", "b"), IndexedChapter(3, "Ba", "c")), chapters)
    }

    @Test
    fun `taking the first chapter does not read later batches`() = runBlocking {
        val dao = FakeSearchDao(List(100) { Triple(it.toString(), "Chương $it", "chữ $it") })

        val chapter = SearchRepositoryImpl(dao).readIndexedChapters("book", 0..99).first()

        assertEquals(0, chapter.index)
        assertEquals(1, dao.readCount)
    }

    @Test
    fun `reads a very long chapter completely`() = runBlocking {
        val text = "abc ".repeat(200_000) + "hết"
        val dao = FakeSearchDao(listOf(Triple("0", "Cả truyện", text)))

        val chapter = SearchRepositoryImpl(dao).readIndexedChapters("book", 0..0).toList().single()

        assertEquals(text, chapter.text)
    }

    @Test
    fun `finds text beyond the first part of a very long chapter`() = runBlocking {
        val dao = FakeSearchDao(listOf(Triple("0", "Cả truyện", "abc ".repeat(150_000) + "Hàn Băng kiếm")))

        val match = SearchRepositoryImpl(dao).searchInBook("book", "han bang").last().matches.single()

        assertTrue(match.snippet.endsWith("Hàn Băng kiếm"))
    }
}
