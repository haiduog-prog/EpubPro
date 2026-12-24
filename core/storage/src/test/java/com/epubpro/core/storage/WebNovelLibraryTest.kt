package com.epubpro.core.storage

import android.content.Context
import com.epubpro.core.database.dao.WebNovelChapterDao
import com.epubpro.core.database.entity.WebNovelChapterEntity
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.worker.LocalBookReplacement
import com.epubpro.core.storage.worker.parseCookieHeader
import com.epubpro.core.webnovel.ChapterLinks
import com.epubpro.core.webnovel.EpubWriter
import com.epubpro.core.webnovel.WebArticle
import com.epubpro.domain.model.Book
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.SearchRepository
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Kiểm tra lưu từng chương truyện web, gộp vào EPUB và an toàn dữ liệu khi bị hủy hoặc lỗi. */
class WebNovelLibraryTest {
    private val directory: File = Files.createTempDirectory("webnovel-library").toFile()
    private val sources = WebNovelSourceStore(
        mock<Context>().also { whenever(it.getSharedPreferences(any(), any())).thenReturn(InMemoryPreferences()) }
    )
    private val stored = mutableMapOf<String, Book>()
    private val outputs = mutableListOf<File>()
    private val dao = FakeChapterDao()
    private val replacement = mock<LocalBookReplacement>()
    private val engine = mock<EpubEngine>()

    private val library = runBlocking {
        val books = mock<BookRepository>()
        whenever(books.getBookById(any())).doAnswer { stored[it.getArgument(0)] }
        whenever(books.insertBook(any())).doAnswer { call ->
            call.getArgument<Book>(0).let { stored[it.id] = it }
        }
        whenever(books.getAllBooks()).doAnswer { flowOf(stored.values.toList()) }
        val storage = mock<EpubStorageManager>()
        whenever(storage.createConvertedEpubFile()).doAnswer {
            File(directory, "out${outputs.size}.epub").also { outputs += it }
        }
        whenever(storage.deleteBookFile(any())).doAnswer { File(it.getArgument<String>(0)).delete(); Unit }
        whenever(engine.parseEpubMetadataStrict(any())).doAnswer { call -> parse(call.getArgument(0)) }
        whenever(replacement.replace(any(), any(), any(), any(), anyOrNull(), any(), any())).doAnswer { call ->
            val parsed = call.getArgument<Book>(0)
            parsed.copy(id = call.getArgument(1)).also { stored[it.id] = it }
        }
        WebNovelLibrary(books, sources, storage, engine, mock<SearchRepository>(), replacement, dao, mock())
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    /** Mở app sau khi nhập đè sách trong máy: bản EPUB cũ bị xóa, bản đang dùng còn nguyên. */
    @Test
    fun leftoverCleanupRemovesReplacedLocalBookFile() = runBlocking {
        val old = File(directory, "old.epub").apply { writeText("old") }
        val current = File(directory, "current.epub").apply { writeText("new") }
        stored["local"] = Book(
            id = "local", title = "Sách", author = "A", coverPath = null, filePath = current.absolutePath, addedAt = 0L, lastReadAt = 0L
        )
        sources.retireFile("local", old.absolutePath)
        sources.retireFile("local", current.absolutePath)

        library.publishLeftovers()

        assertFalse(old.exists())
        assertTrue(current.isFile)
    }

    /** Chương được ghi vào database ngay, chỉ xuất hiện trong EPUB sau khi gộp và không bị lặp. */
    @Test
    fun stagedChaptersArePublishedInOrderWithoutDuplicates() = runBlocking {
        val book = createBook()
        assertEquals(1, library.stage(book.id, article(2)))
        assertEquals(1, library.stage(book.id, article(2)))
        // Chương 1 đã có trong EPUB (ví dụ người dùng lưu tay trong lúc tải).
        library.stage(book.id, article(1))
        assertEquals(3, library.stage(book.id, article(3)))

        val published = library.publish(book.id)!!

        val chapters = EpubWriter.readChapters(File(published.filePath))
        assertEquals(listOf(1, 2, 3).map { "https://a.com/$it" }, chapters.map { it.sourceUrl })
        assertEquals(article(3).paragraphs, chapters.last().paragraphs)
        assertEquals("https://a.com/3", sources.get(book.id)?.lastChapterUrl)
        assertEquals(0, dao.countPending(book.id))
    }

    /** Bị hủy khi đang thay EPUB: sách vẫn trỏ file cũ còn tồn tại, chương chờ không mất, file tạm bị xóa. */
    @Test
    fun cancelledPublishKeepsOldFileAndPendingChapters() = runBlocking {
        val book = createBook()
        library.stage(book.id, article(2))
        whenever(replacement.replace(any(), any(), any(), any(), anyOrNull(), any(), any())).doAnswer { throw CancellationException() }

        runCatching { library.publish(book.id) }

        assertTrue(File(stored.getValue(book.id).filePath).isFile)
        assertFalse(outputs.last().exists())
        assertEquals(1, dao.countPending(book.id))
        assertEquals("https://a.com/1", sources.get(book.id)?.lastChapterUrl)
    }

    /** Bị hủy sau khi sách đã vào thư viện (lúc lập chỉ mục) không được xóa file EPUB của sách. */
    @Test
    fun cancelledIndexingKeepsBookFile() = runBlocking {
        whenever(engine.indexBookContent(any(), any(), any())).doAnswer { throw CancellationException() }
        val output = File(directory, "new.epub")

        runCatching { library.createBook(output, article(1), null, null) }

        assertEquals(output.absolutePath, stored.getValue("new.epub").filePath)
        assertTrue(output.isFile)
        assertEquals("https://a.com/1", sources.get("new.epub")?.startUrl)
    }

    /** Lỗi trước khi sách vào thư viện: không để lại file hay nguồn web mồ côi. */
    @Test
    fun failedCreateLeavesNothingBehind() = runBlocking {
        whenever(engine.parseEpubMetadataStrict(any())).doAnswer { error("bad epub") }
        val output = File(directory, "new.epub")

        runCatching { library.createBook(output, article(1), null, null) }

        assertFalse(output.exists())
        assertNull(sources.get("new.epub"))
    }

    /** Sách bị xóa trong lúc tải thì dừng, không ghi chương mồ côi. */
    @Test(expected = WebNovelBookRemovedException::class)
    fun stageFailsWhenBookWasRemoved() {
        runBlocking { library.stage("missing", article(1)) }
    }

    /** Mở URL của chương giữa truyện tìm đúng sách và vị trí, kể cả chương chưa tới đợt gộp. */
    @Test
    fun findSavedChapterCoversPublishedAndPendingChapters() = runBlocking {
        val book = createBook()
        library.stage(book.id, article(2))

        assertEquals(SavedWebChapter(book.id, null), library.findSavedChapter("https://a.com/1"))
        assertEquals(SavedWebChapter(book.id, 1), library.findSavedChapter("https://a.com/2#top"))
        assertNull(library.findSavedChapter("https://a.com/9"))
    }

    /** Thông tin tác vụ được giữ để chạy lại và xóa khi kết thúc. */
    @Test
    fun jobRoundTrip() {
        val job = WebNovelJob("book", 7, created = true)
        sources.saveJob("work", job)
        assertEquals(job, sources.getJob("work"))
        sources.removeJob("work")
        assertNull(sources.getJob("work"))
    }

    /** Đợt gộp lớn dần theo độ dài truyện nhưng có chặn trên. */
    @Test
    fun publishBatchGrowsWithBook() {
        assertEquals(listOf(3, 25, 100), listOf(1, 100, 2000).map(::publishBatchSize))
    }

    /** Cookie WebView được gắn đúng host, giữ nguyên dấu `=` trong giá trị. */
    @Test
    fun cookiesAreHostOnly() {
        val cookies = parseCookieHeader("cf=abc=1; sid=2; ; bad", "a.com")
        assertEquals(listOf("cf" to "abc=1", "sid" to "2"), cookies.map { it.name to it.value })
        assertTrue(cookies.all { it.hostOnly && it.domain == "a.com" })
        assertTrue(parseCookieHeader(null, "a.com").isEmpty())
    }

    /** Cài đặt tải tiếp được lưu lại, giá trị không hợp lệ bị bỏ qua. */
    @Test
    fun preferencesPersist() {
        val context = mock<Context>()
        val prefs = InMemoryPreferences()
        whenever(context.getSharedPreferences(any(), any())).thenReturn(prefs)
        WebNovelPreferencesStore(context).run {
            assertEquals(WebNovelPreferences(), preferences.value)
            setMode(WebNovelContinueMode.ALL)
            setBatchSize(50)
            setBatchSize(7)
        }
        assertEquals(
            WebNovelPreferences(WebNovelContinueMode.ALL, 50),
            WebNovelPreferencesStore(context).preferences.value
        )
    }

    /**
     * Tạo sách một chương.
     *
     * @return Sách đã lưu.
     */
    private suspend fun createBook(): Book = library.createBook(File(directory, "book.epub"), article(1), "Truyện", "UA")

    /**
     * Đọc EPUB thành sách giống engine thật ở các trường cần kiểm tra.
     *
     * @param file File EPUB.
     * @return Sách.
     */
    private fun parse(file: File) = Book(
        id = file.name,
        title = "Truyện",
        author = "Unknown Author",
        coverPath = null,
        filePath = file.absolutePath,
        addedAt = 0L,
        lastReadAt = 0L,
        totalChapters = EpubWriter.readChapters(file).size
    )

    /**
     * Tạo chương giả.
     *
     * @param number Số chương.
     * @return Nội dung bóc tách.
     */
    private fun article(number: Int) = WebArticle(
        url = "https://a.com/$number",
        title = "Chương $number",
        novelTitle = "Truyện",
        paragraphs = listOf("Đoạn một của chương $number", "Đoạn hai"),
        links = ChapterLinks()
    )
}

/** DAO trong bộ nhớ theo đúng ràng buộc duy nhất (sách, URL) của bảng thật. */
private class FakeChapterDao : WebNovelChapterDao {
    private val rows = mutableListOf<WebNovelChapterEntity>()

    override suspend fun insert(chapter: WebNovelChapterEntity): Long {
        if (rows.any { it.bookId == chapter.bookId && it.sourceUrl == chapter.sourceUrl }) return -1L
        val id = (rows.maxOfOrNull { it.id } ?: 0L) + 1L
        rows += chapter.copy(id = id)
        return id
    }

    override suspend fun getPending(bookId: String) = rows.filter { it.bookId == bookId }.sortedBy { it.id }
    override suspend fun countPending(bookId: String) = rows.count { it.bookId == bookId }
    override suspend fun findBookByPendingUrl(sourceUrl: String) = rows.firstOrNull { it.sourceUrl == sourceUrl }?.bookId
    override suspend fun deleteUpTo(bookId: String, lastId: Long) {
        rows.removeAll { it.bookId == bookId && it.id <= lastId }
    }
}
