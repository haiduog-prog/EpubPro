package com.epubpro.core.storage

import android.content.Context
import com.epubpro.core.database.dao.WebNovelChapterDao
import com.epubpro.core.database.entity.WebNovelChapterEntity
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.worker.LocalBookReplacement
import com.epubpro.core.webnovel.ChapterLinks
import com.epubpro.core.webnovel.EpubWriter
import com.epubpro.core.webnovel.WebArticle
import com.epubpro.core.webnovel.WebNovelChapter
import com.epubpro.domain.model.Book
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.SearchRepository
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * Chạy ngẫu nhiên tải/gộp chương xen kẽ hủy, lỗi ghi và tiến trình bị dừng ở nhiều điểm, rồi kiểm tra bất biến:
 * sách luôn trỏ tới file đọc được, không mất/lặp/lộn chương, chương cũ không đổi byte và không để lại file rác.
 */
class WebNovelMergeStressTest {
    private val directory: File = Files.createTempDirectory("webnovel-stress").toFile()

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    /** Nhiều kịch bản với hạt giống cố định để lỗi luôn tái hiện được. */
    @Test
    fun randomInterruptionsNeverLoseOrDuplicateChapters() {
        repeat(40) { seed -> Scenario(Random(seed), File(directory, "s$seed").apply { mkdirs() }, seed).run() }
    }

    /** Điểm gây sự cố trong lúc thay EPUB. */
    private enum class Fault { NONE, PARSE_FAILS, CANCEL_BEFORE_SWITCH, CANCEL_AFTER_SWITCH, KILL_BEFORE_SWITCH, KILL_AFTER_SWITCH, KILL_WHILE_WRITING }

    /** Tiến trình bị dừng: mọi mã dọn dẹp phía sau cũng không chạy được. */
    private class ProcessKilled : Error("killed")

    /**
     * Một kịch bản với bộ nhớ, file và database giả tồn tại qua các lần "khởi động lại".
     *
     * @property random Nguồn ngẫu nhiên.
     * @property books Thư mục sách.
     * @property seed Hạt giống, để báo lỗi.
     */
    private class Scenario(private val random: Random, private val books: File, private val seed: Int) {
        private val preferences = InMemoryPreferences()
        private val sources = WebNovelSourceStore(
            mock<Context>().also { whenever(it.getSharedPreferences(any(), any())).thenReturn(preferences) }
        )
        private val rows = mutableListOf<WebNovelChapterEntity>()
        private var nextRowId = 0L
        private val stored = mutableMapOf<String, Book>()
        private var fileNumber = 0
        private var fault = Fault.NONE
        private var killed = false

        /** Dừng mọi thao tác sau khi tiến trình "chết". */
        private fun checkAlive() {
            if (killed) throw ProcessKilled()
        }

        private val dao = object : WebNovelChapterDao {
            override suspend fun insert(chapter: WebNovelChapterEntity): Long {
                checkAlive()
                if (rows.any { it.bookId == chapter.bookId && it.sourceUrl == chapter.sourceUrl }) return -1L
                rows += chapter.copy(id = ++nextRowId)
                return nextRowId
            }

            override suspend fun getPending(bookId: String) = rows.filter { it.bookId == bookId }.also { checkAlive() }
            override suspend fun countPending(bookId: String) = rows.count { it.bookId == bookId }.also { checkAlive() }
            override suspend fun findBookByPendingUrl(sourceUrl: String) = rows.firstOrNull { it.sourceUrl == sourceUrl }?.bookId
            override suspend fun deleteUpTo(bookId: String, lastId: Long) {
                checkAlive()
                rows.removeAll { it.bookId == bookId && it.id <= lastId }
            }
        }

        /** Tạo thư viện mới trên cùng dữ liệu, như khi mở lại ứng dụng. */
        private fun restart(): WebNovelLibrary = runBlocking {
            killed = false
            fault = Fault.NONE
            val repository = mock<BookRepository>()
            whenever(repository.getBookById(any())).doAnswer { checkAlive(); stored[it.getArgument(0)] }
            whenever(repository.insertBook(any())).doAnswer { call -> call.getArgument<Book>(0).let { stored[it.id] = it } }
            whenever(repository.getAllBooks()).doAnswer { flowOf(stored.values.toList()) }
            val storage = mock<EpubStorageManager>()
            whenever(storage.createConvertedEpubFile()).doAnswer { File(books, "f${fileNumber++}.epub") }
            whenever(storage.deleteBookFile(any())).doAnswer { checkAlive(); File(it.getArgument<String>(0)).delete(); Unit }
            val engine = mock<EpubEngine>()
            whenever(engine.parseEpubMetadataStrict(any())).doAnswer { call ->
                if (fault == Fault.PARSE_FAILS) throw IOException("parse")
                if (fault == Fault.KILL_WHILE_WRITING) {
                    killed = true
                    throw ProcessKilled()
                }
                parse(call.getArgument(0))
            }
            val replacement = mock<LocalBookReplacement>()
            whenever(replacement.replace(any(), any(), any(), any(), anyOrNull(), any(), any())).doAnswer { call ->
                if (fault == Fault.CANCEL_BEFORE_SWITCH) throw CancellationException()
                if (fault == Fault.KILL_BEFORE_SWITCH) {
                    killed = true
                    throw ProcessKilled()
                }
                val book = call.getArgument<Book>(0).copy(id = call.getArgument(1))
                assertEquals("chỉ lập chỉ mục chương mới", stored.getValue(book.id).totalChapters, call.getArgument<Int>(6))
                stored[book.id] = book
                if (fault == Fault.CANCEL_AFTER_SWITCH) throw CancellationException()
                if (fault == Fault.KILL_AFTER_SWITCH) {
                    killed = true
                    throw ProcessKilled()
                }
                book
            }
            WebNovelLibrary(repository, sources, storage, engine, mock<SearchRepository>(), replacement, dao, mock())
        }

        /** Chạy kịch bản và kiểm tra bất biến sau từng bước. */
        fun run() = runBlocking {
            var library = restart()
            val bookId = library.createBook(File(books, "book.epub"), article(1), "T", "UA").id
            var downloaded = 1
            repeat(60) { step ->
                val snapshot = chapterBytes(bookId)
                try {
                    when (random.nextInt(10)) {
                        in 0..5 -> {
                            downloaded++
                            library.stage(bookId, article(downloaded))
                        }
                        // Tải lại chương đã có, kể cả bằng dạng URL khác.
                        6 -> library.stage(bookId, article(random.nextInt(1, downloaded + 1), variant = random.nextBoolean()))
                        // Lưu chương đang xem trong trình duyệt: gộp phần chờ rồi nối thẳng, không qua hàng chờ.
                        7 -> {
                            library.publish(bookId)
                            downloaded++
                            fault = listOf(Fault.NONE, Fault.KILL_AFTER_SWITCH).random(random)
                            library.appendLocked(bookId, listOf(article(downloaded).let { WebNovelChapter(it.title, it.paragraphs, it.url) }), null)
                        }
                        else -> {
                            fault = if (random.nextInt(100) < 55) Fault.entries.random(random) else Fault.NONE
                            library.publish(bookId)
                        }
                    }
                } catch (_: ProcessKilled) {
                    library = restart()
                    library.publish(bookId)
                    assertEquals(
                        "mốc chương cuối seed=$seed step=$step",
                        EpubWriter.readChapterUrls(File(stored.getValue(bookId).filePath)).last(), sources.get(bookId)?.lastChapterUrl
                    )
                } catch (_: CancellationException) {
                } catch (_: IOException) {
                }
                fault = Fault.NONE
                assertReadable(bookId, snapshot, "seed=$seed step=$step")
                if (random.nextInt(12) == 0) library = restart().also { it.publishLeftovers() }
            }
            library = restart()
            library.publish(bookId)
            val urls = EpubWriter.readChapterUrls(File(stored.getValue(bookId).filePath))
            assertEquals("seed=$seed", (1..downloaded).map { "https://a.com/c/$it" }, urls)
            assertEquals("seed=$seed", "https://a.com/c/$downloaded", sources.get(bookId)?.lastChapterUrl)
            assertEquals("seed=$seed", 0, rows.size)
            // Một lượt nối nữa để dọn file dở dang, rồi chỉ còn bản hiện tại và tối đa ba bản cũ chờ dọn.
            library.stage(bookId, article(downloaded + 1))
            library.publish(bookId)
            val leftovers = books.list()!!.toList()
            assertTrue("seed=$seed file tạm: $leftovers", leftovers.none { it.endsWith(".part") })
            assertTrue("seed=$seed còn ${leftovers.size} file: $leftovers", leftovers.size <= 4)
            restart().publishLeftovers()
            assertEquals("seed=$seed", listOf(File(stored.getValue(bookId).filePath).name), books.list()!!.toList())
        }

        /**
         * Sách luôn đọc được, chương cũ giữ nguyên byte.
         *
         * @param bookId ID sách.
         * @param before Nội dung các chương trước bước vừa chạy.
         * @param message Thông tin khi sai.
         */
        private fun assertReadable(bookId: String, before: List<ByteArray>, message: String) {
            val file = File(stored.getValue(bookId).filePath)
            assertTrue(message, file.isFile)
            val after = chapterBytes(bookId)
            assertTrue(message, after.size >= before.size)
            before.forEachIndexed { index, bytes -> assertArrayEquals("$message chương $index", bytes, after[index]) }
        }

        /**
         * Byte từng chương của sách hiện tại.
         *
         * @param bookId ID sách.
         * @return Nội dung theo thứ tự.
         */
        private fun chapterBytes(bookId: String): List<ByteArray> = ZipFile(stored.getValue(bookId).filePath).use { zip ->
            zip.entries().asSequence().filter { it.name.contains("/text/") }.sortedBy { it.name }
                .map { zip.getInputStream(it).readBytes() }.toList()
        }

        /**
         * Đọc EPUB thành sách.
         *
         * @param file File EPUB.
         * @return Sách.
         */
        private fun parse(file: File) = Book(
            id = file.name, title = "T", author = "", coverPath = null, filePath = file.absolutePath,
            addedAt = 0L, lastReadAt = 0L, totalChapters = EpubWriter.readChapterUrls(file).size
        )

        /**
         * Chương giả.
         *
         * @param number Số chương.
         * @param variant true để dùng dạng URL khác của cùng chương.
         * @return Nội dung bóc tách.
         */
        private fun article(number: Int, variant: Boolean = false) = WebArticle(
            url = if (variant) "http://www.a.com/c/$number/" else "https://a.com/c/$number",
            title = "Chương $number", novelTitle = "T",
            paragraphs = listOf("Nội​ dung  $number", "Đoạn hai"), links = ChapterLinks()
        )
    }
}
