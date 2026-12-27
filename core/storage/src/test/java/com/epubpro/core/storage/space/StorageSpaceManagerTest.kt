package com.epubpro.core.storage.space

import android.content.Context
import com.epubpro.core.storage.ComicTranslationStore
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.bookbible.InMemorySharedPreferences
import com.epubpro.domain.model.Book
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.io.File

/** Kiểm tra đo và dọn dung lượng không đụng tới sách, dữ liệu cá nhân và file đang dùng. */
class StorageSpaceManagerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val now = 1_900_000_000_000L
    private val old = now - 10 * 24 * 60 * 60_000L
    private var isBusy = false
    private val library = ArrayList<Book>()
    private lateinit var manager: StorageSpaceManager

    private val caches = object : ManagedCaches {
        override suspend fun clearImages() {
            File(folder.root, "cache/image_cache").deleteRecursively()
        }

        override suspend fun clearWeb() {
            File(folder.root, "cache/WebView").deleteRecursively()
        }
    }

    @Before
    fun setUp() {
        val context: Context = mock {
            on { getSharedPreferences(any(), any()) } doReturn InMemorySharedPreferences()
        }
        val transfers = object : TransferActivity(context) {
            override suspend fun isBusy() = this@StorageSpaceManagerTest.isBusy
        }
        manager = StorageSpaceManager(context, folder.root, { library }, transfers, { now })
    }

    /** Tạo một file có kích thước và lần sửa cho trước. */
    private fun file(path: String, bytes: Int, modifiedAt: Long = old): File = File(folder.root, path).apply {
        parentFile!!.mkdirs()
        writeBytes(ByteArray(bytes))
        setLastModified(modifiedAt)
    }

    /** Thêm một sách kèm file sách. */
    private fun book(id: String, bytes: Int, lastReadAt: Long): Book =
        Book(id, "Sách $id", "", null, file("files/books/$id.epub", bytes).path, 0L, lastReadAt).also { library += it }

    @Test
    fun `measuring sorts every file into one group`() = runBlocking {
        book("a", 100, old)
        file("files/covers/a.jpg", 5)
        file("files/books/online_x.epub.part", 7)
        file("files/books/online_x.epub.part.version", 1)
        file("files/vieneu-nano/model.onnx", 40)
        file("files/vieneu-nano-notes/x", 3)
        file("no_backup/vietocr/v1/encoder.onnx", 30)
        file("cache/updates/epubpro-16.apk", 20)
        file("cache/image_cache/1", 11)
        file("databases/epubpro.db", 9)

        val report = manager.measure()

        assertEquals(
            mapOf(
                StorageGroup.BOOKS to 105L,
                StorageGroup.TRANSFERS to 8L,
                StorageGroup.VOICE_NANO to 40L,
                StorageGroup.OCR_MODEL to 30L,
                StorageGroup.UPDATE to 20L,
                StorageGroup.CACHE to 11L,
                StorageGroup.OTHER to 12L
            ),
            report.groups
        )
        assertEquals(226L, report.totalBytes)
    }

    @Test
    fun `each book counts its own rewritten chapters and cache`() = runBlocking {
        book("small", 10, old)
        book("big", 100, old)
        file("files/ai_chapters/${EpubStorageManager.aiFolderName("small")}/chapter_1.html", 200)
        file("files/comic_translations/${ComicTranslationStore.folderName("big")}/0.json", 6)

        assertEquals(
            listOf(BookStorage("small", "Sách small", 10, 200, 0), BookStorage("big", "Sách big", 100, 0, 6)),
            manager.measure().books
        )
    }

    @Test
    fun `cleaning reports what it freed and keeps everything that cannot come back`() = runBlocking {
        book("a", 100, old)
        val kept = listOf(
            file("files/ai_chapters/x/chapter_1.html", 10),
            file("files/voice_cast/a.json", 10),
            file("files/convert/names.txt", 10),
            file("files/books/online_x.epub.part", 10),
            file("files/tts_models/vi/model.onnx", 10),
            file("cache/updates/epubpro-16.apk", 10),
            file("cache/ebook_downloads/1/a.epub", 10),
            file("files/something_new/data", 10),
            file("cache/epubpro.db.lck", 0),
            file("cache/WebView/Default/2", 2),
            file("files/reader_snapshots/open/meta.json", 10, modifiedAt = now - 60_000),
            file("cache/fresh.tmp", 10, modifiedAt = now - 60 * 60_000)
        )
        val removed = listOf(
            file("cache/image_cache/1", 1),
            file("files/comic_translations/x/0.json", 4),
            file("files/epub_structure_cache/k.json", 8),
            file("cache/old.tmp", 16)
        )
        assertEquals(29L, manager.measure().clearableBytes)

        assertEquals(29L, manager.clearCache(caches))

        assertTrue(kept.all { it.isFile } && File(library.single().filePath).isFile)
        assertTrue(removed.none { it.exists() })
        assertTrue("Kho giữ sẵn thư mục gốc", File(folder.root, "files/epub_structure_cache").isDirectory)
        assertEquals(0L, manager.clearCache(caches))
    }

    @Test
    fun `web pages are cleaned once they take real space`() = runBlocking {
        val page = file("cache/WebView/Default/2", 5_000_000)
        assertEquals(5_000_000L, manager.clearCache(caches))
        assertFalse(page.exists())
    }

    @Test
    fun `trimming drops the least recently used first and stops at the limit`() = runBlocking {
        book("recent", 1, now - 60 * 60_000)
        val recent = file("files/comic_translations/${ComicTranslationStore.folderName("recent")}/0.json", 50, old - 9)
        val oldest = file("files/comic_translations/gone/0.json", 50, old - 5)
        val older = file("files/reader_snapshots/s/meta.json", 50, old)
        manager.cacheLimitBytes = 200
        assertEquals(0L, manager.trimCache())
        manager.cacheLimitBytes = 110

        assertEquals(50L, manager.trimCache())

        assertFalse(oldest.exists())
        assertTrue(older.exists() && recent.exists())
        manager.cacheLimitBytes = 0
        assertEquals(0L, manager.trimCache())
    }

    @Test
    fun `chosen groups are removed only when nothing needs them`() {
        val part = file("files/books/online_x.epub.part", 10)
        val apk = file("cache/updates/epubpro-16.apk", 20)
        isBusy = true
        assertThrows(StorageInUseException::class.java) { runBlocking { manager.remove(StorageGroup.TRANSFERS) } }
        assertTrue(part.isFile)
        assertEquals(20L, runBlocking { manager.remove(StorageGroup.UPDATE) })
        assertFalse(apk.exists())
        isBusy = false
        assertEquals(10L, runBlocking { manager.remove(StorageGroup.TRANSFERS) })
        listOf(StorageGroup.BOOKS, StorageGroup.OTHER, StorageGroup.AI_CHAPTERS, StorageGroup.VOICE_NANO).forEach {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { manager.remove(it) } }
        }
    }
}
