package com.epubpro.core.storage.sync

import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.storage.InMemoryPreferences
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.ReadRangeRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.io.File

/** Hai máy chạy bộ đồng bộ thật với máy chủ giả: phần đã đọc chỉ sang máy kia khi sách được bật và chương cùng nội dung. */
class ReadRangeSyncTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = LibrarySyncEngineTest.FakeServer()
    private val s25 by lazy { Phone("s25", "a1", folder.newFolder()) }
    private val ultra by lazy { Phone("ultra", "b1", folder.newFolder()) }

    @Test
    fun `nothing leaves the phone until the book is shared`() = runTest {
        s25.read(1, ReadRange.WHOLE_CHAPTER)
        s25.sync()
        assertTrue(server.values.isEmpty())
    }

    @Test
    fun `sharing on one phone joins what both phones read`() = runTest {
        s25.read(1, ReadRange.WHOLE_CHAPTER)
        s25.read(8, ReadRange(0.0, 12.333333))
        ultra.read(8, ReadRange(12.333333, 20.0))
        ultra.read(60, ReadRange(3.5, 4.0))
        s25.store.choose(KEY, true)
        settle()

        assertEquals(true, ultra.store.choices()[KEY])
        listOf(s25, ultra).forEach { phone ->
            assertTrue(phone.chapter(1)!!.isWhole)
            assertTrue(phone.chapter(8)!!.covers(0.0, 20.0))
            assertEquals(listOf(ReadRange(3.5, 4.0)), phone.chapter(60)!!.ranges)
            assertNull("Chương bỏ qua vẫn là chưa đọc", phone.chapter(5))
        }
        val sent = server.pushCount
        settle()
        assertEquals("Đã khớp thì không gửi nữa", sent, server.pushCount)
        assertFalse("Không gửi chữ hay tên chương", server.values.values.any { "Chương" in it.toString() })
    }

    @Test
    fun `a chapter with other text is kept aside and never counted as read`() = runTest {
        ultra.marks[3] = ChapterMark("Chương 3", "khac")
        s25.read(3, ReadRange(0.0, 9.0))
        s25.read(4, ReadRange.WHOLE_CHAPTER)
        s25.store.choose(KEY, true)
        settle()

        assertNull(ultra.chapter(3))
        assertTrue(ultra.chapter(4)!!.isWhole)
        assertEquals(1, ultra.kind.unmatchedCount(KEY, "b1"))

        // Máy này đọc tiếp cùng nhóm chương: phần của máy kia không bị ghi đè.
        ultra.read(5, ReadRange.WHOLE_CHAPTER)
        settle()
        assertTrue("c3" in server.valueOf("$KEY/0").toString())

        // Cập nhật sách thành đúng bản đó thì ghép được.
        ultra.marks[3] = ChapterMark("Chương 3", "c3")
        settle()
        assertEquals(listOf(ReadRange(0.0, 9.0)), ultra.chapter(3)!!.ranges)
        assertEquals(0, ultra.kind.unmatchedCount(KEY, "b1"))
    }

    @Test
    fun `removing one of two copies keeps what only that copy had on the server`() = runTest {
        s25.addSecondCopy("a2") { ChapterMark("Chương $it", "khac$it") }
        s25.read(1, ReadRange.WHOLE_CHAPTER)
        s25.read(2, ReadRange(0.0, 7.0), "a2")
        s25.store.choose(KEY, true)
        s25.sync()
        assertTrue("khac2" in server.valueOf("$KEY/0").toString())

        s25.removeSecondCopy()
        // Đọc thêm nên nhóm phải gửi lại dù không có xung đột.
        s25.read(3, ReadRange.WHOLE_CHAPTER)
        settle()

        val sent = server.valueOf("$KEY/0").toString()
        assertTrue(sent, "khac2" in sent && "c1" in sent && "c3" in sent)
        val count = server.pushCount
        settle()
        assertEquals("Phần chỉ có trên máy chủ không làm máy gửi mãi", count, server.pushCount)

        // Máy mới có đúng bản đã xóa vẫn lấy lại được phần từng đọc.
        ultra.marks[2] = ChapterMark("Chương 2", "khac2")
        settle()
        assertEquals(listOf(ReadRange(0.0, 7.0)), ultra.chapter(2)!!.ranges)
    }

    @Test
    fun `chapters this phone does not have yet wait for the book to grow`() = runTest {
        val all = ultra.marks.toList()
        ultra.marks.subList(60, ultra.marks.size).clear()
        s25.read(100, ReadRange.WHOLE_CHAPTER)
        s25.store.choose(KEY, true)
        settle()
        assertNull(ultra.chapter(100))
        assertEquals(1, ultra.kind.unmatchedCount(KEY, "b1"))

        ultra.marks.clear()
        ultra.marks.addAll(all)
        settle()
        assertTrue(ultra.chapter(100)!!.isWhole)
    }

    @Test
    fun `an offline phone does not turn sharing back on`() = runTest {
        s25.store.choose(KEY, true)
        settle()
        s25.store.choose(KEY, false)
        s25.sync()
        // Máy kia chưa có mạng, vẫn tưởng đang bật và đọc thêm.
        ultra.read(2, ReadRange.WHOLE_CHAPTER)
        settle()

        assertEquals(false, ultra.store.choices()[KEY])
        assertEquals(false, s25.store.choices()[KEY])
        assertNull(s25.chapter(2))
    }

    @Test
    fun `turning sharing on again merges instead of overwriting`() = runTest {
        s25.read(1, ReadRange.WHOLE_CHAPTER)
        s25.store.choose(KEY, true)
        settle()
        s25.store.choose(KEY, false)
        settle()
        s25.read(2, ReadRange.WHOLE_CHAPTER)
        ultra.read(3, ReadRange.WHOLE_CHAPTER)
        ultra.store.choose(KEY, true)
        settle()

        listOf(s25, ultra).forEach { phone -> (1..3).forEach { assertTrue("$it", phone.chapter(it)!!.isWhole) } }
    }

    @Test
    fun `an unreadable book is not mistaken for an unread one`() = runTest {
        s25.read(1, ReadRange.WHOLE_CHAPTER)
        s25.store.choose(KEY, true)
        settle()
        ultra.isUnreadable = true
        ultra.read(2, ReadRange.WHOLE_CHAPTER)
        settle()
        assertFalse(ultra.kind.read().covers("$KEY/0"))
        ultra.isUnreadable = false
        settle()
        assertTrue(s25.chapter(2)!!.isWhole)
        assertTrue(ultra.chapter(1)!!.isWhole)
    }

    @Test
    fun `ranges are written the same way every time and bad ones are dropped`() {
        val text = ReadRangeSyncKind.encode(listOf(ReadRange(5.12345678, 7.0), ReadRange(0.0, 5.1234), ReadRange(9.0, 1e9)))
        assertEquals("0:7;9:", text)
        assertEquals(text, ReadRangeSyncKind.encode(ReadRangeSyncKind.decode(text)))
        assertTrue(ReadRangeSyncKind.decode("NaN:3;4:2;-1:5;a:b;;1:Infinity").isEmpty())
    }

    @Test
    fun `a crowded item stays under the server limit`() = runTest {
        repeat(ReadRangeSyncKind.CHAPTERS_PER_ITEM) { chapter ->
            repeat(40) { s25.read(chapter, ReadRange(it * 10 + 0.1234, it * 10 + 5.6789)) }
        }
        s25.store.choose(KEY, true)
        val size = s25.kind.read().values.getValue("$KEY/0").toString().toByteArray().size
        assertTrue("$size", size < 64 * 1024)
    }

    /** Cho hai máy đồng bộ qua lại tới khi không còn gì mới. */
    private suspend fun settle() = repeat(3) {
        s25.sync()
        ultra.sync()
    }

    /** Một máy có một sách 120 chương. */
    private inner class Phone(name: String, private val bookId: String, root: File) {
        val marks = MutableList(120) { ChapterMark("Chương $it", "c$it") }
        var isUnreadable = false
        val store = SharedReadStore(root)
        private val ranges = FakeRanges()
        private val book = Book(bookId, "Sách", "", null, "/$bookId.epub", 1, 0, 120, onlineNovelId = "n1")
        private val onShelf = MutableStateFlow(listOf(book))
        private var secondMarks: List<ChapterMark> = emptyList()
        private val repository = mock<BookRepository> { on { getAllBooks() } doReturn onShelf }
        private val keys = mock<LibrarySyncDao> { onBlocking { bookKeys() } doReturn emptyList() }
        private val books = SyncBooks(repository, mock<WebNovelSourceStore>(), mock<EpubStorageManager>(), keys)
        private val reader = mock<ChapterMarkReader> {
            onBlocking { read(any()) } doAnswer {
                when {
                    isUnreadable -> null
                    it.getArgument<Book>(0).id == bookId -> marks.toList()
                    else -> secondMarks
                }
            }
        }
        val kind = ReadRangeSyncKind(books, ranges, reader, store)
        private val engine = LibrarySyncEngine(
            dao = LibrarySyncEngineTest.FakeDao(),
            api = LibrarySyncEngineTest.FakeApi(name, server),
            kinds = listOf(ReadShareSyncKind(books, store), kind),
            cursors = object : SyncCursorStore {
                private var saved = 0L
                override fun cursorOf(ownerId: String) = saved
                override fun saveCursor(ownerId: String, cursor: Long) {
                    saved = cursor
                }
            },
            refused = object : RefusedItemStore {
                override fun refusedOf(ownerId: String) = emptySet<RefusedItem>()
                override fun saveRefused(ownerId: String, items: Set<RefusedItem>) = error("Không được có mục bị từ chối")
            },
            doubts = DoubtfulItemPreferences(InMemoryPreferences()),
            deviceId = name,
            deviceName = name,
            onKindSkipped = { kind, error -> throw AssertionError(kind, error) }
        )

        suspend fun sync() = engine.sync("toi")
        suspend fun chapter(index: Int): ReadChapter? = ranges.get(bookId)[index]
        suspend fun read(index: Int, range: ReadRange, copyId: String = bookId) =
            ranges.add(copyId, index, "Chương $index", range)

        /** Thêm bản thứ hai của cùng cuốn sách, nội dung chương theo [mark]. */
        fun addSecondCopy(id: String, mark: (Int) -> ChapterMark) {
            secondMarks = List(120, mark)
            onShelf.value = listOf(book, book.copy(id = id, filePath = "/$id.epub"))
        }

        /** Xóa bản thứ hai khỏi kệ. */
        fun removeSecondCopy() {
            onShelf.value = listOf(book)
        }
    }

    /** Phần đã đọc trong bộ nhớ, gộp như bản Room. */
    private class FakeRanges : ReadRangeRepository {
        private val rows = HashMap<String, Map<Int, ReadChapter>>()
        override suspend fun get(bookId: String) = rows[bookId].orEmpty()
        override suspend fun add(bookId: String, chapterIndex: Int, chapterTitle: String, range: ReadRange) =
            mergeIn(bookId, listOf(ReadChapter(chapterIndex, chapterTitle, listOf(range))))
        override suspend fun markWhole(bookId: String, chapterTitles: Map<Int, String>) = error("không dùng")
        override suspend fun replace(bookId: String, chapters: List<ReadChapter>) = error("không dùng")
        override suspend fun mergeIn(bookId: String, chapters: List<ReadChapter>) {
            val all = get(bookId).toMutableMap()
            chapters.forEach { added ->
                val old = all[added.chapterIndex]
                (if (old == null) added else old.joinedWith(added))?.let { all[added.chapterIndex] = it }
            }
            rows[bookId] = all
        }
    }

    private companion object {
        const val KEY = "novel:n1"
    }
}
