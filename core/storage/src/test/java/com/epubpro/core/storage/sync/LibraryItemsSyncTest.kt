package com.epubpro.core.storage.sync

import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.database.entity.SyncItemEntity
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.Highlight
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookmarkRepository
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

/** Hai máy có cùng truyện nhưng ID sách khác nhau: dấu trang, ghi chú, quy tắc, chỗ đọc và danh sách kệ. */
class LibraryItemsSyncTest {
    private val s25 = Phone("s25", "a1")
    private val ultra = Phone("ultra", "b1")

    @Test
    fun `a bookmark lands in the same book of the other phone and only once`() = runTest {
        s25.marks.addBookmark(Bookmark("x", "a1", 2, "Chương 2", "epubpro:paragraph:5", 10))
        ultra.marks.addBookmark(Bookmark("y", "b1", 2, "Chương 2", "epubpro:paragraph:5", 20))
        val (id, value) = s25.bookmarks.read().values.entries.single()

        assertEquals("Hai máy tự tạo cùng dấu trang vẫn là một mục", setOf(id), ultra.bookmarks.read().values.keys)
        ultra.bookmarks.apply(id, value, "S25+")
        assertEquals(listOf("y"), ultra.marks.bookmarks.value.map { it.id })
        assertEquals(10L, ultra.marks.bookmarks.value.single().createdAt)

        ultra.bookmarks.apply(id, null, "S25+")
        assertTrue(ultra.marks.bookmarks.value.isEmpty())
    }

    @Test
    fun `marks wait until this phone has the book and the chapter`() = runTest {
        s25.marks.addBookmark(Bookmark("x", "a1", 8, "Chương 8", "epubpro:paragraph:0", 10))
        val id = s25.bookmarks.read().values.keys.single()

        ultra.shelf.value = listOf(book("b1", chapters = 5))
        assertFalse("Chưa có chương đó", ultra.bookmarks.read().covers(id))
        ultra.shelf.value = listOf(book("b1", chapters = 9))
        assertTrue(ultra.bookmarks.read().covers(id))
        ultra.shelf.value = emptyList()
        assertFalse("Xóa sách không phải là xóa dấu trang", ultra.bookmarks.read().covers(id))
    }

    @Test
    fun `notes edited on both phones are both kept`() = runTest {
        s25.marks.addHighlight(highlight("x", "a1", note = "gốc"))
        val (id, base) = s25.highlights.read().values.entries.single()
        ultra.highlights.apply(id, base, "S25+")
        s25.marks.addHighlight(highlight("x", "a1", note = "ý ở S25"))
        val local = ultra.marks.highlights.value.single()
        ultra.marks.addHighlight(local.copy(note = "ý ở Ultra"))

        val outcome = ultra.highlights.merge(
            id, base, ultra.highlights.read().values[id], s25.highlights.read().values[id], "S25+"
        ) as MergeResult.Merged
        val note = outcome.value!!["note"].asString
        assertTrue(note, "ý ở Ultra" in note && "ý ở S25" in note && "S25+" in note)
    }

    @Test
    fun `an edited note survives a deletion on the other phone`() = runTest {
        s25.marks.addHighlight(highlight("x", "a1", note = "gốc"))
        val (id, base) = s25.highlights.read().values.entries.single()
        s25.marks.addHighlight(highlight("x", "a1", note = "sửa"))
        assertEquals(MergeResult.KeepLocal, s25.highlights.merge(id, base, s25.highlights.read().values[id], null, ""))
    }

    @Test
    fun `rules keep their book and a different pattern is a different rule`() = runTest {
        s25.filter.value = ContentFilterPreferences(
            rules = listOf(
                ContentFilterRule(pattern = "NPC", replacement = "en pi xi", isSpeechOnly = true, bookId = "a1"),
                ContentFilterRule(pattern = "quảng cáo")
            )
        )
        val sent = s25.rules.read().values
        assertEquals(2, sent.size)
        sent.forEach { (id, value) -> ultra.rules.apply(id, value, "S25+") }
        sent.forEach { (id, value) -> ultra.rules.apply(id, value, "S25+") }

        assertEquals(listOf("b1", null), ultra.filter.value.rules.map { it.bookId })
        assertEquals("Hai máy đọc ra cùng nội dung", sent, ultra.rules.read().values)
        ultra.filter.value = ultra.filter.value.copy(rules = ultra.filter.value.rules.map { it.copy(pattern = "NPC trưởng") })
        assertTrue(ultra.rules.read().values.keys.none { it in sent.keys })
    }

    @Test
    fun `a broken pattern from the other phone is ignored`() = runTest {
        val value = JsonParser.parseString("""{"pattern":"(","regex":true,"enabled":true}""").asJsonObject
        ultra.rules.apply("all/-/0", value, "S25+")
        assertTrue(ultra.filter.value.rules.isEmpty())
    }

    @Test
    fun `opening a book without reading on does not beat real reading elsewhere`() = runTest {
        ultra.reading.value = listOf(place("b1", 3, 5, at = 100))
        val base = ultra.places.read().values.getValue(KEY)
        val opened = json("""{"place":"epubpro:paragraph:5@0.2","chapter":3,"at":900}""")
        val readOn = json("""{"place":"epubpro:paragraph:1","chapter":7,"at":500}""")

        assertEquals(MergeResult.TakeRemote, ultra.places.merge(KEY, base, opened, readOn, ""))
        assertEquals(MergeResult.KeepLocal, ultra.places.merge(KEY, base, readOn, opened, ""))
    }

    @Test
    fun `a place read elsewhere is saved here and announced`() = runTest {
        ultra.places.apply(KEY, json("""{"place":"epubpro:paragraph:1","chapter":7,"page":2,"percent":0.7,"at":500}"""), "")
        assertEquals("b1" to 7, ultra.reading.value.single().let { it.bookId to it.chapterIndex })

        ultra.places.apply(KEY, json("""{"place":"epubpro:paragraph:1","chapter":70,"at":600}"""), "")
        assertEquals("Chương máy này chưa có thì giữ nguyên", 7, ultra.reading.value.single().chapterIndex)
    }

    @Test
    fun `server novels keep using the reading api they share with the web`() = runTest {
        s25.shelf.value = listOf(book("a1").copy(onlineNovelId = "n1"))
        s25.reading.value = listOf(place("a1", 3, 5, at = 100))
        assertTrue(s25.places.read().values.isEmpty())
        assertFalse(s25.places.read().covers("novel:n1"))
    }

    @Test
    fun `the shelf of another phone lists only what is missing here`() = runTest {
        s25.shelf.value = listOf(book("a1"), book("a2").copy(title = "Truyện máy chủ", onlineNovelId = "n1"))
        val rows = s25.shelfKind.read().values.map { (id, value) ->
            SyncItemEntity("me", "shelf", id, 1, value.toString(), isApplied = false, deviceName = "S25+")
        }
        ultra.rows.value = rows
        val missing = ultra.shelfKind.observeElsewhere("me").first().single()

        assertEquals("Truyện máy chủ", missing.title)
        assertEquals("n1", missing.onlineNovelId)
        assertEquals(listOf("S25+"), missing.deviceNames)
        assertTrue("Mục của máy kia không thuộc máy này", rows.none { ultra.shelfKind.read().covers(it.itemId) })
    }

    @Test
    fun `reading another copy of the same book does not swap which copy speaks for it`() {
        val first = book("a1").copy(addedAt = 1, lastReadAt = 5)
        val second = book("a2").copy(addedAt = 2, lastReadAt = 9)
        val keys = mapOf("a1" to KEY, "a2" to KEY)
        assertEquals(listOf("a1", "a2"), SyncShelf(keys, listOf(second, first)).bookIdsOf(KEY))
    }

    @Test
    fun `joining notes does not repeat text`() {
        assertEquals("một hai", HighlightSyncKind.joinNotes("một", "một hai", "S25+"))
        assertEquals("một hai", HighlightSyncKind.joinNotes("một hai", "hai", "S25+"))
        assertNotEquals("một", HighlightSyncKind.joinNotes("một", "ba", ""))
        assertNull(HighlightSyncKind.joinNotes("a", "b", "").lines().firstOrNull { it == "null" })
    }

    /** Một máy với kệ và dữ liệu trong bộ nhớ. */
    private class Phone(name: String, bookId: String) {
        val shelf = MutableStateFlow(listOf(book(bookId)))
        val reading = MutableStateFlow(emptyList<ReadingProgress>())
        val filter = MutableStateFlow(ContentFilterPreferences())
        val rows = MutableStateFlow(emptyList<SyncItemEntity>())
        val marks = FakeMarks()
        private val repository = mock<BookRepository> {
            on { getAllBooks() } doReturn shelf
            on { getAllReadingProgress() } doReturn reading
            onBlocking { saveReadingProgress(any()) } doAnswer { reading.value = listOf(it.getArgument(0)) }
        }
        private val web = mock<WebNovelSourceStore> {
            on { get(any()) } doAnswer { call ->
                if (call.getArgument<String>(0).endsWith("1")) {
                    com.epubpro.core.storage.WebNovelSource("https://a.vn/truyen", "https://a.vn/truyen/c1", null)
                } else null
            }
        }
        private val dao = mock<LibrarySyncDao> {
            onBlocking { bookKeys() } doReturn emptyList()
            on { observeItems(any(), any()) } doReturn rows
        }
        private val preferences = mock<ReaderPreferencesManager> {
            on { getFilterPreferences() } doAnswer { filter.value }
            on { updateFilterPreferences(any()) } doAnswer {
                filter.value = it.getArgument<(ContentFilterPreferences) -> ContentFilterPreferences>(0)(filter.value)
            }
        }
        private val device = mock<SyncDevice> { on { id } doReturn name }
        private val books = SyncBooks(repository, web, mock<EpubStorageManager>(), dao)
        val bookmarks = BookmarkSyncKind(books, marks)
        val highlights = HighlightSyncKind(books, marks)
        val rules = FilterRuleSyncKind(books, preferences)
        val places = ReadingPlaceSyncKind(books, repository)
        val shelfKind = ShelfSyncKind(books, repository, web, dao, device)
    }

    /** Kho dấu trang trong bộ nhớ, trùng ID thì thay như Room. */
    private class FakeMarks : BookmarkRepository {
        val bookmarks = MutableStateFlow(emptyList<Bookmark>())
        val highlights = MutableStateFlow(emptyList<Highlight>())
        override fun getBookmarksForBook(bookId: String) = bookmarks.map { all -> all.filter { it.bookId == bookId } }
        override fun getAllBookmarks() = bookmarks
        override suspend fun addBookmark(bookmark: Bookmark) {
            bookmarks.value = bookmarks.value.filterNot { it.id == bookmark.id } + bookmark
        }
        override suspend fun deleteBookmark(id: String) {
            bookmarks.value = bookmarks.value.filterNot { it.id == id }
        }
        override fun getHighlightsForBook(bookId: String) = highlights.map { all -> all.filter { it.bookId == bookId } }
        override fun getAllHighlights() = highlights
        override suspend fun addHighlight(highlight: Highlight) {
            highlights.value = highlights.value.filterNot { it.id == highlight.id } + highlight
        }
        override suspend fun deleteHighlight(id: String) {
            highlights.value = highlights.value.filterNot { it.id == id }
        }
    }

    private companion object {
        val KEY = "web:" + SyncBooks.sha256(com.epubpro.core.webnovel.WebNovelUrls.chapterKey("https://a.vn/truyen"))

        fun json(text: String) = JsonParser.parseString(text).asJsonObject

        fun book(id: String, chapters: Int = 10) =
            Book(id, "Sách $id", "", null, "/$id.epub", addedAt = 1, lastReadAt = 0, totalChapters = chapters)

        fun highlight(id: String, bookId: String, note: String?) = Highlight(
            id, bookId, 2, "epubpro:paragraph:5@0.1", "epubpro:paragraph:5@0.4", "chữ", "#FFEB3B", note, 10
        )

        fun place(bookId: String, chapter: Int, paragraph: Int, at: Long) = ReadingProgress(
            bookId, "epubpro:paragraph:$paragraph@0.1", chapter, 1, 0.3f, 10, at
        )
    }
}
