package com.epubpro.core.storage.sync

import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.database.entity.ListeningOfferEntity
import com.epubpro.core.reader.engine.EpubChapterHeader
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.TtsPlaybackSnapshot
import com.epubpro.core.storage.TtsPlaybackSnapshotStore
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.ListeningPlaceRepository
import com.epubpro.domain.repository.OpenListeningSession
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Đổi chỗ nghe giữa sách đã tải (có chương bìa) và phiên nghe online, giữa sách riêng trên hai máy. */
class ListeningSyncKindTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val saved = mutableMapOf<String, ListeningPlace>()
    private var openBookId: String? = null
    private var shelf = listOf<Book>()
    private val dao = mock<LibrarySyncDao> { onBlocking { bookKeys() } doReturn emptyList() }
    private val snapshots = mock<TtsPlaybackSnapshotStore>()
    private lateinit var kind: ListeningSyncKind

    @Before
    fun setUp() {
        val storage = mock<EpubStorageManager> { on { getBookFile(any()) } doAnswer { File(it.getArgument<String>(0)) } }
        val places = mock<ListeningPlaceRepository> {
            on { observeAll() } doAnswer { flowOf(saved.values.toList()) }
            onBlocking { get(any()) } doAnswer { saved[it.getArgument(0)] }
            onBlocking { save(any()) } doAnswer {
                val place = it.getArgument<ListeningPlace>(0)
                saved[place.bookId] = place
            }
        }
        val engine = mock<EpubEngine> {
            onBlocking { extractChapterHeaders(any()) } doReturn listOf(
                EpubChapterHeader(0, "Bìa", "cover.xhtml", countsAsServerChapter = false),
                EpubChapterHeader(1, "Chương 1", "c1.xhtml"),
                EpubChapterHeader(2, "Chương 2", "c2.xhtml"),
                EpubChapterHeader(3, "Chương 3", "c3.xhtml")
            )
        }
        val session = mock<OpenListeningSession> { on { bookId() } doAnswer { openBookId } }
        val books = mock<BookRepository> { on { getAllBooks() } doAnswer { flowOf(shelf) } }
        kind = ListeningSyncKind(
            SyncBooks(books, mock<WebNovelSourceStore>(), storage, dao), places, dao, engine, storage, snapshots, session
        )
    }

    @Test
    fun `a downloaded novel is written with server chapter numbers and its sentence`() = runTest {
        shelf = listOf(bookOnShelf("b1", novelId = "n1"))
        saved["b1"] = place("b1", BookPoint(2, 7, 0.5f, "cau"))

        val value = kind.read().values.getValue("novel:n1")
        assertEquals(2, value["chapter"].asInt)
        assertEquals("cau", value["sentence"].asString)
        assertEquals("file", value["form"].asString)
    }

    @Test
    fun `a place heard online lands on the right chapter of the downloaded book`() = runTest {
        shelf = listOf(bookOnShelf("b1", novelId = "n1"))
        val online = json("""{"chapter":3,"paragraph":40,"fraction":0.5,"sentence":"cau","form":"web","at":100}""")

        assertTrue(kind.apply("novel:n1", online, "Ultra"))
        assertEquals("Đoạn của bản online không dùng được cho file", BookPoint(3, 0, 0f, "cau"), saved["b1"]?.point)
        assertEquals(BookPoint(2, 40, 0.5f, "cau"), saved[OnlineBookId.of("n1")]?.point)
    }

    @Test
    fun `reading back what was applied gives the same place`() = runTest {
        shelf = listOf(bookOnShelf("b1", novelId = "n1"))
        kind.apply("novel:n1", json("""{"chapter":2,"paragraph":4,"fraction":0.25,"form":"file","at":100}"""), "Ultra")

        val value = kind.read().values.getValue("novel:n1")
        assertEquals(2, value["chapter"].asInt)
        assertEquals(4, value["paragraph"].asInt)
    }

    @Test
    fun `an open listening session is offered the place instead of being moved`() = runTest {
        shelf = listOf(bookOnShelf("b1", novelId = "n1"))
        saved["b1"] = place("b1", BookPoint(1, 2))
        openBookId = "b1"

        assertFalse(kind.apply("novel:n1", json("""{"chapter":3,"paragraph":4,"form":"file","at":100}"""), "Ultra"))
        assertEquals(BookPoint(1, 2), saved["b1"]?.point)
        val offers = argumentCaptor<List<ListeningOfferEntity>>()
        verify(dao).saveOffers(offers.capture())
        assertEquals("b1" to "Ultra", offers.firstValue.single().let { it.bookId to it.deviceName })
        assertEquals(3, offers.firstValue.single().chapterIndex)
    }

    @Test
    fun `no offer for a place next to the current one`() = runTest {
        shelf = listOf(bookOnShelf("b1", novelId = "n1"))
        saved["b1"] = place("b1", BookPoint(3, 2))
        openBookId = "b1"

        kind.apply("novel:n1", json("""{"chapter":3,"paragraph":4,"form":"file","at":100}"""), "Ultra")
        verify(dao, never()).saveOffers(any())
    }

    @Test
    fun `media buttons follow the received place`() = runTest {
        shelf = listOf(bookOnShelf("b1", novelId = "n1"))
        val old = TtsPlaybackSnapshot("b1", 1, 0, 0, preferAiContent = false, timelinePositionMs = 0L)
        org.mockito.kotlin.whenever(snapshots.getSnapshot()).thenReturn(old)

        kind.apply("novel:n1", json("""{"chapter":3,"paragraph":4,"form":"file","at":100}"""), "Ultra")
        verify(snapshots).saveSnapshot(old.copy(isReadingPlace = true))
    }

    @Test
    fun `first meeting follows the newest listening and later clashes ask`() = runTest {
        shelf = listOf(bookOnShelf("b1", novelId = "n1"))
        val here = json("""{"chapter":1,"paragraph":0,"form":"file","at":200}""")
        val there = json("""{"chapter":3,"paragraph":0,"form":"file","at":100}""")

        assertEquals(MergeResult.KeepLocal, kind.merge("novel:n1", null, here, there, "Ultra"))
        assertEquals(MergeResult.TakeRemote, kind.merge("novel:n1", null, there, here, "Ultra"))
        assertEquals(MergeResult.WaitForUser, kind.merge("novel:n1", json("""{"chapter":2}"""), here, there, "Ultra"))
    }

    @Test
    fun `the same file on two phones shares a key and other files do not`() = runTest {
        val text = mapOf("OEBPS/c1.xhtml" to "Một", "OEBPS/content.opf" to "ngày 1")
        val sameText = mapOf("OEBPS/content.opf" to "ngày 2", "OEBPS/c1.xhtml" to "Một")
        val otherText = mapOf("OEBPS/c1.xhtml" to "Hai", "OEBPS/content.opf" to "ngày 1")

        val key = SyncBooks.contentFingerprint(zip("a", text))
        assertEquals("Ngày tạo trong thông tin sách không tính", key, SyncBooks.contentFingerprint(zip("b", sameText)))
        assertNotEquals(key, SyncBooks.contentFingerprint(zip("c", otherText)))
    }

    @Test
    fun `a private book follows its own chapter order`() = runTest {
        shelf = listOf(bookOnShelf("b1", novelId = null))
        saved["b1"] = place("b1", BookPoint(1, 2))

        val (key, value) = kind.read().values.entries.single().toPair()
        assertTrue(key.startsWith("epub:"))
        assertEquals(2, value["chapter"].asInt)
    }

    /**
     * Tạo sách trên kệ kèm file ZIP thật.
     *
     * @param id ID sách.
     * @param novelId Mã truyện trên máy chủ.
     * @return Sách.
     */
    private fun bookOnShelf(id: String, novelId: String?) = Book(
        id = id, title = id, author = "", coverPath = null, addedAt = 0L, lastReadAt = 0L, onlineNovelId = novelId,
        filePath = zip(id, mapOf("c1.xhtml" to "Nội dung")).path
    )

    /**
     * Tạo file ZIP.
     *
     * @param name Tên file.
     * @param entries Nội dung theo tên mục.
     * @return File đã ghi.
     */
    private fun zip(name: String, entries: Map<String, String>): File = folder.newFile("$name.epub").also { file ->
        ZipOutputStream(file.outputStream()).use { out ->
            entries.forEach { (entry, text) ->
                out.putNextEntry(ZipEntry(entry))
                out.write(text.toByteArray())
                out.closeEntry()
            }
        }
    }

    /**
     * Tạo chỗ nghe.
     *
     * @param bookId ID sách.
     * @param point Chỗ nghe.
     * @return Chỗ nghe dở.
     */
    private fun place(bookId: String, point: BookPoint) = ListeningPlace(bookId, point, 0.5f, 4, updatedAt = 50L)

    /**
     * Đọc JSON trong test.
     *
     * @param text Chuỗi JSON.
     * @return Nội dung.
     */
    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject
}
