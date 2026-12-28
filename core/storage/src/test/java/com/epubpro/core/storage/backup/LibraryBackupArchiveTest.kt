package com.epubpro.core.storage.backup

import android.content.Context
import android.net.Uri
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.BookVoiceCastStore
import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.core.storage.ConvertDictionaryStore
import com.epubpro.core.storage.EditedBookStore
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.InMemoryPreferences
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.core.storage.TtsPreferencesManager
import com.epubpro.core.storage.WebNovelSource
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.core.storage.sync.ChapterMark
import com.epubpro.core.storage.sync.ChapterMarkReader
import com.epubpro.core.storage.sync.SyncBooks
import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.database.entity.SyncBookKeyEntity
import com.epubpro.domain.model.AiRule
import com.epubpro.domain.model.AiRuleAction
import com.epubpro.domain.model.AiRuleScope
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.BookVoiceProfile
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.CharacterVoice
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.Highlight
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.IndexedChapter
import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.ReaderThemeMode
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.repository.AiRuleRepository
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookmarkRepository
import com.epubpro.domain.repository.ListeningPlaceRepository
import com.epubpro.domain.repository.ReadRangeRepository
import com.epubpro.domain.repository.SearchRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Kiểm tra ghi file sao lưu ở "máy cũ" rồi khôi phục vào "máy mới", và các trạng thái báo cho màn hình. */
class LibraryBackupArchiveTest {
    private val directory: File = Files.createTempDirectory("library-backup").toFile()

    /** Dữ liệu của một máy, giữ trong bộ nhớ, đủ cho [LibraryBackupArchive] chạy thật. */
    private inner class Device(private val name: String, private val freeBytes: Long = Long.MAX_VALUE) {
        val home = File(directory, name).apply { mkdirs() }
        val books = linkedMapOf<String, Book>()
        val progress = mutableMapOf<String, ReadingProgress>()
        val bookmarks = mutableMapOf<String, Bookmark>()
        val highlights = mutableMapOf<String, Highlight>()
        val rules = mutableMapOf<String, AiRule>()
        val indexed = mutableSetOf<String>()
        private val preferences = mutableMapOf<String, InMemoryPreferences>()
        private val context = mock<Context>().also { context ->
            whenever(context.filesDir).thenReturn(home)
            whenever(context.getSharedPreferences(any(), any())).doAnswer {
                preferences.getOrPut(it.getArgument(0)) { InMemoryPreferences() }
            }
        }
        val settings = ReaderPreferencesManager(context)
        val names = ConvertDictionaryStore(context)
        val sources = WebNovelSourceStore(context)
        val edited = EditedBookStore(context)
        val voices = BookVoiceCastStore(context)
        val profiles = BookVoiceProfileStore(context, TtsPreferencesManager(context))
        val listening = mutableMapOf<String, ListeningPlace>()
        val archive: LibraryBackupArchive

        /** Khóa nội dung theo mã sách, vì file trong test không phải EPUB thật. */
        val contentKeys = mutableMapOf<String, String>()
        val read = mutableMapOf<String, List<ReadChapter>>()

        /** Mã nội dung các chương theo mã sách; sách không có ở đây coi như không đọc được file. */
        val codes = mutableMapOf<String, List<String>>()

        init {
            val bookRepository = mock<BookRepository>()
            val bookmarkRepository = mock<BookmarkRepository>()
            val ruleRepository = mock<AiRuleRepository>()
            val search = mock<SearchRepository>()
            val engine = mock<EpubEngine>()
            val storage = mock<EpubStorageManager>()
            val listeningRepository = mock<ListeningPlaceRepository>()
            val readRepository = mock<ReadRangeRepository>()
            val syncDao = mock<LibrarySyncDao>()
            val markReader = mock<ChapterMarkReader>()
            whenever(storage.getBookFile(any())).doAnswer { File(it.getArgument<String>(0)) }
            whenever(search.readIndexedChapters(any(), any())).doAnswer { call ->
                flowOf(IndexedChapter(0, "Mở đầu ${call.getArgument<String>(0)}", ""))
            }
            runBlocking {
                whenever(syncDao.bookKeys()).doAnswer { contentKeys.map { SyncBookKeyEntity(it.key, it.value) } }
                whenever(markReader.read(any())).doAnswer { call ->
                    codes[call.getArgument<Book>(0).id]?.map { ChapterMark("", it) }
                }
                whenever(readRepository.get(any())).doAnswer { call ->
                    read[call.getArgument<String>(0)].orEmpty().associateBy { it.chapterIndex }
                }
                whenever(readRepository.mergeIn(any(), any())).doAnswer { call ->
                    read[call.getArgument(0)] = call.getArgument(1)
                    Unit
                }
                whenever(listeningRepository.observeAll()).doAnswer { flowOf(listening.values.toList()) }
                whenever(listeningRepository.get(any())).doAnswer { listening[it.getArgument(0)] }
                whenever(listeningRepository.save(any())).doAnswer { call ->
                    call.getArgument<ListeningPlace>(0).let { listening[it.bookId] = it }
                }
                whenever(bookRepository.getAllBooks()).doAnswer { flowOf(books.values.toList()) }
                whenever(bookRepository.getBookById(any())).doAnswer { books[it.getArgument(0)] }
                whenever(bookRepository.insertBook(any())).doAnswer { call ->
                    call.getArgument<Book>(0).let { books[it.id] = it }
                }
                whenever(bookRepository.getAllReadingProgress()).doAnswer { flowOf(progress.values.toList()) }
                whenever(bookRepository.getReadingProgressDirect(any())).doAnswer { progress[it.getArgument(0)] }
                whenever(bookRepository.saveReadingProgress(any())).doAnswer { call ->
                    call.getArgument<ReadingProgress>(0).let { progress[it.bookId] = it }
                }
                whenever(bookmarkRepository.getAllBookmarks()).doAnswer { flowOf(bookmarks.values.toList()) }
                whenever(bookmarkRepository.getAllHighlights()).doAnswer { flowOf(highlights.values.toList()) }
                whenever(bookmarkRepository.getBookmarksForBook(any())).doAnswer { call ->
                    flowOf(bookmarks.values.filter { it.bookId == call.getArgument(0) })
                }
                whenever(bookmarkRepository.getHighlightsForBook(any())).doAnswer { call ->
                    flowOf(highlights.values.filter { it.bookId == call.getArgument(0) })
                }
                whenever(bookmarkRepository.addBookmark(any())).doAnswer { call ->
                    call.getArgument<Bookmark>(0).let { bookmarks[it.id] = it }
                }
                whenever(bookmarkRepository.addHighlight(any())).doAnswer { call ->
                    call.getArgument<Highlight>(0).let { highlights[it.id] = it }
                }
                whenever(ruleRepository.getRulesForBook(any())).doAnswer { call ->
                    rules.values.filter { it.scope == AiRuleScope.GLOBAL || it.bookId == call.getArgument(0) }
                }
                whenever(ruleRepository.observeAllRules()).doAnswer { flowOf(rules.values.toList()) }
                whenever(ruleRepository.upsertRule(any())).doAnswer { call ->
                    call.getArgument<AiRule>(0).let { rules[it.id] = it }
                }
                whenever(engine.parseEpubMetadataStrict(any())).doAnswer { call ->
                    val file = call.getArgument<File>(0)
                    check(!file.readText().startsWith("HONG")) { "EPUB hỏng" }
                    val cover = File(home, "bia-trong-file.jpg").absolutePath.takeIf { file.readText().startsWith("CO BIA") }
                    book(file.name, chapters = 50).copy(filePath = file.absolutePath, coverPath = cover)
                }
                whenever(engine.indexBookContent(any(), any(), any())).doAnswer { indexed += it.getArgument<String>(1); Unit }
                whenever(storage.availableBytes()).thenReturn(freeBytes)
                whenever(storage.createRestoredBookFile(any(), any())).doAnswer { File(home, it.getArgument<String>(0)) }
                whenever(storage.saveCoverImage(any(), any())).doAnswer { call ->
                    File(home, "bia-${call.getArgument<String>(0)}.jpg")
                        .also { it.writeBytes(call.getArgument<InputStream>(1).readBytes()) }.absolutePath
                }
            }
            archive = LibraryBackupArchive(
                bookRepository, bookmarkRepository, ruleRepository, search, settings, names, sources, mock(), storage, engine,
                edited, voices, listeningRepository, profiles, readRepository,
                SyncBooks(bookRepository, sources, storage, syncDao), markReader
            )
        }

        /** Đặt một cuốn sách có file thật lên kệ. */
        fun addBook(id: String, content: String, title: String = "Sách $id"): Book {
            val file = File(home, id).apply { writeText(content) }
            return book(id, title = title).copy(filePath = file.absolutePath).also { books[id] = it }
        }

        /** Sao lưu máy này thành mảng byte. */
        fun backUp(includeFiles: Boolean = true): ByteArray = runBlocking {
            ByteArrayOutputStream().also { archive.write(it, includeFiles, 1_000L) { _, _ -> } }.toByteArray()
        }

        /** Khôi phục mảng byte vào máy này. */
        fun restore(
            bytes: ByteArray,
            includeSettings: Boolean = true,
            choices: Map<String, String> = emptyMap()
        ): LibraryRestoreResult = runBlocking {
            val backup = archive.readManifest(ByteArrayInputStream(bytes))
            archive.restore({ ByteArrayInputStream(bytes) }, backup, includeSettings, choices) { _, _ -> }
        }
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    /** Tên và bìa tự sửa sang máy mới vẫn được giữ, kể cả khi file sách có bìa riêng; sách chưa sửa dùng bìa trong file. */
    @Test
    fun editedDetailsSurviveTheMove() {
        val old = Device("cu")
        val cover = File(old.home, "bia-tu-chon.jpg").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        listOf("a.epub", "b.epub").forEach { id ->
            old.books[id] = old.addBook(id, "CO BIA $id", title = "Tên tự đặt").copy(coverPath = cover.absolutePath)
        }
        old.edited.mark("a.epub", names = true, cover = true)
        val fresh = Device("moi")

        fresh.restore(old.backUp())

        val restored = fresh.books.getValue("a.epub")
        assertEquals("Tên tự đặt", restored.title)
        assertArrayEquals(byteArrayOf(7, 8, 9), File(restored.coverPath!!).readBytes())
        assertTrue(fresh.edited.hasEditedNames("a.epub") && fresh.edited.hasEditedCover("a.epub"))
        assertTrue(fresh.books.getValue("b.epub").coverPath!!.endsWith("bia-trong-file.jpg"))
        assertFalse(fresh.edited.hasEditedNames("b.epub") || fresh.edited.hasEditedCover("b.epub"))
    }

    /** Đổi máy: sách, bìa, chỗ đọc, dấu trang, đoạn tô, quy tắc, bảng tên, nguồn web và cài đặt đều sang đủ. */
    @Test
    fun newDeviceGetsEverythingBack() = runBlocking {
        val old = Device("cu")
        val cover = File(old.home, "bia.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val story = old.addBook("a.epub", "nội dung sách A")
        old.books["a.epub"] = story.copy(coverPath = cover.absolutePath)
        old.addBook("b.epub", "nội dung sách B")
        old.progress["a.epub"] = progress("a.epub", chapter = 4, updatedAt = 500L)
        old.bookmarks["m1"] = bookmark("m1", "a.epub", 2)
        old.highlights["h1"] = highlight("h1", "b.epub", 3, note = "nhớ đoạn này")
        old.rules["g"] = AiRule("g", AiRuleScope.GLOBAL, null, "ta", AiRuleAction.entries.first(), "tôi", false, 1L)
        old.rules["r"] = AiRule("r", AiRuleScope.BOOK, "b.epub", "hắn", AiRuleAction.entries.first(), "anh", false, 1L)
        old.names.saveBookName("a.epub", "张三", "Trương Tam")
        old.names.setConvertEnabled("a.epub", true)
        old.sources.save("a.epub", WebNovelSource("https://x.vn/1", "https://x.vn/9", "agent"))
        val cast = listOf(CharacterVoice("Lâm Phong", listOf("Phong ca"), "vieneu:a"), CharacterVoice("Tô Nhi"))
        old.voices.write("a.epub", cast)
        old.settings.updateSettings { it.copy(fontSizeSp = 23f, themeMode = ReaderThemeMode.DARK) }
        old.settings.addOrUpdateFilterRule("quảng cáo")
        val fresh = Device("moi")

        val result = fresh.restore(old.backUp())

        assertEquals(LibraryRestoreResult(2, 0, 2, emptyList()), result)
        val restored = fresh.books.getValue("a.epub")
        assertEquals("nội dung sách A", File(restored.filePath).readText())
        assertTrue(restored.filePath.startsWith(fresh.home.absolutePath))
        assertArrayEquals(byteArrayOf(1, 2, 3), File(restored.coverPath!!).readBytes())
        assertEquals(20L, restored.lastReadAt)
        assertEquals(setOf("a.epub", "b.epub"), fresh.indexed)
        assertEquals(old.progress, fresh.progress)
        assertEquals(old.bookmarks, fresh.bookmarks)
        assertEquals(cast, fresh.voices.read("a.epub"))
        assertEquals(old.highlights, fresh.highlights)
        assertEquals(old.rules, fresh.rules)
        assertEquals(listOf("张三" to "Trương Tam"), fresh.names.bookNames("a.epub"))
        assertTrue(fresh.names.isConvertEnabled("a.epub"))
        assertEquals(WebNovelSource("https://x.vn/1", "https://x.vn/9", null), fresh.sources.get("a.epub"))
        assertEquals(old.settings.getSettings(), fresh.settings.getSettings())
        assertEquals(listOf("quảng cáo"), fresh.settings.getFilterPreferences().rules.map { it.pattern })
    }

    /** Chỗ nghe, giọng và cách phát âm riêng của sách theo sách sang máy mới, kể cả khi sách ở đó mang mã khác. */
    @Test
    fun listeningDataFollowsTheBook() {
        val old = Device("cu")
        old.addBook("a.epub", "A", title = "Tiên Nghịch")
        old.addBook("b.epub", "B", title = "Cầu Ma")
        old.listening["a.epub"] = listeningPlace("a.epub", 4, 500L)
        old.listening["online:n1"] = listeningPlace("online:n1", 9, 500L)
        val voice = BookVoiceProfile(speed = 1.5f, dialogueVoiceId = "")
        old.profiles.put("a.epub", voice)
        old.profiles.put("online:n1", voice)
        val own = ContentFilterRule(pattern = "Klein", replacement = "Clai", isSpeechOnly = true, bookId = "a.epub")
        val lost = own.copy(id = "x", pattern = "Cầu Ma", bookId = "b.epub")
        val shared = own.copy(id = "y", pattern = "HP", replacement = "hát pê", bookId = null)
        old.settings.saveFilterPreferences(ContentFilterPreferences(false, listOf(own, lost, shared), true))
        val fresh = Device("moi")
        fresh.addBook("nhap-lai.epub", "A", title = "tiên nghịch")
        val bytes = old.backUp(includeFiles = false)

        repeat(2) {
            fresh.restore(bytes)

            assertEquals(setOf("nhap-lai.epub", "online:n1"), fresh.listening.keys)
            assertEquals(BookPoint(4, 7, 0.5f), fresh.listening.getValue("nhap-lai.epub").point)
            assertEquals(mapOf("nhap-lai.epub" to voice, "online:n1" to voice), fresh.profiles.profiles.value)
            val filter = fresh.settings.getFilterPreferences()
            // Cách đọc riêng của sách không lấy lại được thì bỏ, không được biến thành cách đọc cho mọi sách.
            assertEquals(
                setOf("Klein" to "nhap-lai.epub", "HP" to null),
                filter.rules.map { it.pattern to it.bookId }.toSet()
            )
            assertEquals(2, filter.rules.size)
            assertTrue(filter.isPronunciationEnabled)
            assertFalse(filter.isFilterEnabled)
        }
    }

    /** Chỗ nghe mới hơn và giọng đã chọn trong máy được giữ; không chọn lấy cài đặt thì không đụng tới giọng. */
    @Test
    fun newerListeningPlaceAndChosenVoiceStay() {
        val device = Device("may")
        device.addBook("a.epub", "A")
        device.listening["a.epub"] = listeningPlace("a.epub", 4, 500L)
        device.profiles.put("a.epub", BookVoiceProfile(speed = 1.5f))
        val bytes = device.backUp()
        device.listening["a.epub"] = listeningPlace("a.epub", 8, 900L)
        device.profiles.put("a.epub", BookVoiceProfile(speed = 2f))

        device.restore(bytes)

        assertEquals(8, device.listening.getValue("a.epub").point.chapterIndex)
        assertEquals(2f, device.profiles.profiles.value.getValue("a.epub").speed)
        val fresh = Device("moi")
        fresh.restore(bytes, includeSettings = false)
        assertEquals(4, fresh.listening.getValue("a.epub").point.chapterIndex)
        assertTrue(fresh.profiles.profiles.value.isEmpty())
    }

    /** Khôi phục lại lần nữa không tạo sách hay dấu trang trùng, không kéo lùi chỗ đọc và không đè cài đặt khi không chọn. */
    @Test
    fun restoringAgainChangesNothing() {
        val device = Device("may")
        device.addBook("a.epub", "A")
        device.progress["a.epub"] = progress("a.epub", chapter = 4, updatedAt = 500L)
        device.bookmarks["m1"] = bookmark("m1", "a.epub", 2)
        val bytes = device.backUp()
        device.progress["a.epub"] = progress("a.epub", chapter = 8, updatedAt = 900L)
        device.settings.updateSettings { it.copy(fontSizeSp = 30f) }

        val result = device.restore(bytes, includeSettings = false)

        assertEquals(LibraryRestoreResult(0, 1, 0, emptyList()), result)
        assertEquals(8, device.progress.getValue("a.epub").chapterIndex)
        assertEquals(1, device.bookmarks.size)
        assertEquals(30f, device.settings.getSettings().fontSizeSp)
    }

    /** Bản sao lưu không kèm file: gộp vào sách nhập lại trùng tên, báo tên sách chưa có trên kệ. */
    @Test
    fun backupWithoutFilesMergesIntoReimportedBook() {
        val old = Device("cu")
        old.addBook("a.epub", "A", title = "Tiên Nghịch")
        old.addBook("b.epub", "B", title = "Cầu Ma")
        old.bookmarks["m1"] = bookmark("m1", "a.epub", 2)
        val fresh = Device("moi")
        fresh.addBook("nhap-lai.epub", "A", title = "tiên nghịch")

        val result = fresh.restore(old.backUp(includeFiles = false))

        assertEquals(LibraryRestoreResult(0, 1, 1, listOf("Cầu Ma")), result)
        assertEquals("nhap-lai.epub", fresh.bookmarks.values.single().bookId)
    }

    /** Hai bản trùng tên khác nội dung: dữ liệu về đúng bản, không lẫn sang bản kia. */
    @Test
    fun twoEditionsWithOneNameStayApart() {
        val old = Device("cu")
        old.addBook("a.epub", "A", title = "Tiên Nghịch")
        old.addBook("b.epub", "B", title = "Tiên Nghịch")
        old.contentKeys += mapOf("a.epub" to "ka", "b.epub" to "kb")
        old.bookmarks["ma"] = bookmark("ma", "a.epub", 1)
        old.bookmarks["mb"] = bookmark("mb", "b.epub", 2)
        val readB = listOf(ReadChapter(2, "Chương 3", listOf(ReadRange.WHOLE_CHAPTER)))
        old.read["b.epub"] = readB
        old.codes["b.epub"] = listOf("b0", "b1", "b2")
        val bytes = old.backUp(includeFiles = false)

        val fresh = Device("moi")
        fresh.addBook("moi-b.epub", "B", title = "Tiên Nghịch")
        fresh.contentKeys["moi-b.epub"] = "kb"
        fresh.codes["moi-b.epub"] = listOf("b0", "b1", "b2")
        val result = fresh.restore(bytes)

        assertEquals(1, result.matchedBooks)
        assertEquals(listOf(2), fresh.bookmarks.values.map { it.chapterIndex })
        assertEquals(readB, fresh.read["moi-b.epub"])
    }

    /** Sách trùng tên khác bản: chỉ gộp vào cuốn người dùng chọn, và không nhận phần đã đọc của bản khác. */
    @Test
    fun chosenEditionGetsNotesButNotReadRanges() {
        val old = Device("cu")
        old.addBook("a.epub", "A", title = "Tiên Nghịch")
        old.contentKeys["a.epub"] = "ka"
        old.bookmarks["m"] = bookmark("m", "a.epub", 1)
        old.read["a.epub"] = listOf(ReadChapter(0, "", listOf(ReadRange.WHOLE_CHAPTER)))
        val bytes = old.backUp()

        fun fresh(name: String) = Device(name).apply {
            addBook("khac.epub", "KHAC", title = "Tiên Nghịch")
            contentKeys["khac.epub"] = "kz"
        }
        val separate = fresh("rieng")
        separate.restore(bytes)
        assertEquals(setOf("khac.epub", "a.epub"), separate.books.keys)
        assertEquals("a.epub", separate.bookmarks.values.single().bookId)
        assertEquals(setOf("a.epub"), separate.read.keys)

        val merged = fresh("gop")
        merged.restore(bytes, choices = mapOf("a.epub" to "khac.epub"))
        assertEquals(setOf("khac.epub"), merged.books.keys)
        assertEquals("khac.epub", merged.bookmarks.values.single().bookId)
        assertTrue(merged.read.isEmpty())
    }

    /**
     * Cùng mã sách nhưng chương đã đổi chữ mà giữ tên và số thứ tự: chỉ nhận phần đã đọc của chương còn đúng nội dung.
     * Bản sao lưu cũ không ghi mã nội dung thì không nhận chương nào vào sách có sẵn.
     */
    @Test
    fun readRangesNeedTheSameChapterText() {
        val whole = listOf(ReadRange.WHOLE_CHAPTER)
        val device = Device("may")
        device.addBook("a.epub", "A")
        device.read["a.epub"] = listOf(ReadChapter(0, "Chương 1", whole), ReadChapter(1, "Chương 2", whole))
        val oldFormat = device.backUp()
        device.codes["a.epub"] = listOf("c0", "c1")
        val bytes = device.backUp()

        device.read.clear()
        device.codes["a.epub"] = listOf("c0", "c1-da-sua")
        device.restore(oldFormat)
        assertTrue(device.read.isEmpty())
        device.restore(bytes)
        assertEquals(listOf(0), device.read.getValue("a.epub").map { it.chapterIndex })

        device.read.clear()
        device.codes.clear()
        device.restore(bytes)
        assertTrue("Không đọc được file thì không xác minh được", device.read.isEmpty())

        // File lấy ra từ chính bản sao lưu thì phần đã đọc đi cùng, kể cả bản sao lưu cũ.
        listOf(oldFormat, bytes).forEachIndexed { index, backup ->
            val fresh = Device("moi$index")
            fresh.restore(backup)
            assertEquals(listOf(0, 1), fresh.read.getValue("a.epub").map { it.chapterIndex })
        }
    }

    /** Ghi chú sửa sau lần sao lưu không bị bản cũ đè theo mã; quy tắc AI đã sửa chữ gốc cũng vậy. */
    @Test
    fun editsMadeAfterTheBackupStay() {
        val device = Device("may")
        device.addBook("a.epub", "A")
        device.highlights["h"] = highlight("h", "a.epub", 3, note = "cũ")
        device.rules["g"] = AiRule("g", AiRuleScope.GLOBAL, null, "ta", AiRuleAction.entries.first(), "tôi", false, 1L)
        device.rules["r"] = AiRule("r", AiRuleScope.BOOK, "a.epub", "hắn", AiRuleAction.entries.first(), "anh", false, 1L)
        val bytes = device.backUp()
        val moved = device.highlights.getValue("h").copy(startCfi = "moi", endCfi = "moi2", note = "vừa sửa")
        device.highlights["h"] = moved
        device.rules.replaceAll { _, rule -> rule.copy(source = rule.source + " đây") }
        val rules = device.rules.toMap()

        device.restore(bytes)

        assertEquals(mapOf("h" to moved), device.highlights)
        assertEquals(rules, device.rules)
    }

    /** Quy tắc AI đổi phạm vi giữa một sách và mọi sách vẫn là quy tắc đó, không bị bản sao lưu đè theo mã. */
    @Test
    fun rulesMovedToAnotherScopeStay() {
        val device = Device("may")
        device.addBook("a.epub", "A")
        device.rules["g"] = AiRule("g", AiRuleScope.GLOBAL, null, "ta", AiRuleAction.entries.first(), "tôi", false, 1L)
        device.rules["r"] = AiRule("r", AiRuleScope.BOOK, "a.epub", "hắn", AiRuleAction.entries.first(), "anh", false, 1L)
        val bytes = device.backUp()
        device.rules["g"] = device.rules.getValue("g").copy(scope = AiRuleScope.BOOK, bookId = "a.epub", source = "ta đây")
        device.rules["r"] = device.rules.getValue("r").copy(scope = AiRuleScope.GLOBAL, bookId = null, replacement = "y")
        val rules = device.rules.toMap()

        repeat(2) { device.restore(bytes) }

        assertEquals(rules, device.rules)
    }

    /** Mã quy tắc đang thuộc về sách khác thì không bị đè; quy tắc trong bản sao lưu được thêm với mã mới. */
    @Test
    fun ruleOfAnotherBookIsNotReplaced() {
        val old = Device("cu")
        old.addBook("a.epub", "A")
        old.rules["r"] = AiRule("r", AiRuleScope.BOOK, "a.epub", "hắn", AiRuleAction.entries.first(), "anh", false, 1L)
        val fresh = Device("moi")
        val other = old.rules.getValue("r").copy(bookId = "b.epub", replacement = "y")
        fresh.rules["r"] = other

        fresh.restore(old.backUp())

        assertEquals(other, fresh.rules["r"])
        assertEquals("anh", fresh.rules.values.single { it.bookId == "a.epub" }.replacement)
    }

    /**
     * Quy tắc lọc và phát âm đã sửa mẫu hoặc đổi phạm vi sau lần sao lưu: đi hết vòng ghi ZIP, đọc lại, khôi phục mà
     * không thêm lại mẫu cũ. Bản sao lưu cũ không ghi mã vẫn đọc được.
     */
    @Test
    fun editedFilterRulesSurviveTheWholeRoundTrip() {
        val device = Device("may")
        device.addBook("a.epub", "A")
        device.listening["online:n1"] = listeningPlace("online:n1", 1, 500L)
        val filter = ContentFilterRule(id = "f", pattern = "quảng cáo")
        val own = ContentFilterRule(id = "p", pattern = "Klein", replacement = "Clai", isSpeechOnly = true, bookId = "a.epub")
        val widened = own.copy(id = "w", pattern = "HP")
        val online = own.copy(id = "o", pattern = "MP", bookId = "online:n1")
        device.settings.saveFilterPreferences(ContentFilterPreferences(true, listOf(filter, own, widened, online), true))
        val bytes = device.backUp()
        val edited = listOf(
            filter.copy(pattern = "quảng cáo mới"), own.copy(pattern = "Kleinn"),
            widened.copy(pattern = "HPP", bookId = null), online.copy(pattern = "MPP")
        )
        device.settings.saveFilterPreferences(ContentFilterPreferences(true, edited, true))

        repeat(2) { device.restore(bytes) }
        assertEquals(edited, device.settings.getFilterPreferences().rules)

        val fresh = Device("moi")
        fresh.restore(withoutRuleIds(bytes))
        val restored = fresh.settings.getFilterPreferences().rules
        assertEquals(setOf("quảng cáo", "Klein", "HP", "MP"), restored.map { it.pattern }.toSet())
        assertEquals(4, restored.map { it.id }.filter { it.isNotBlank() }.toSet().size)
        assertTrue("Bản cũ không có mã", restored.none { it.id in setOf("f", "p", "w", "o") })
    }

    /** Dựng lại file sao lưu như bản app cũ ghi: các quy tắc lọc và phát âm không có mã. */
    private fun withoutRuleIds(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { target ->
            ZipInputStream(ByteArrayInputStream(bytes)).use { source ->
                generateSequence { source.nextEntry }.forEach { entry ->
                    var content = source.readBytes()
                    if (entry.name == LibraryBackupArchive.MANIFEST_ENTRY) {
                        content = content.decodeToString().replace(Regex(""""id":"[fpwo]",?"""), "").encodeToByteArray()
                    }
                    target.putNextEntry(ZipEntry(entry.name))
                    target.write(content)
                    target.closeEntry()
                }
            }
        }
    }.toByteArray()

    /** Một file sách hỏng không chặn sách sau và không để lại file rác. */
    @Test
    fun brokenBookIsSkipped() {
        val old = Device("cu")
        old.addBook("a.epub", "HONG rồi", title = "Sách hỏng")
        old.addBook("b.epub", "B")
        val fresh = Device("moi")

        val result = fresh.restore(old.backUp())

        assertEquals(1, result.addedBooks)
        assertEquals(listOf("Sách hỏng"), result.skippedTitles)
        assertFalse(File(fresh.home, "a.epub").exists())
        assertEquals(setOf("b.epub"), fresh.books.keys)
    }

    /** File sao lưu bị cắt cụt: báo lỗi, giữ sách đã lấy xong, không để lại sách dở. */
    @Test
    fun truncatedBackupKeepsFinishedBooks() {
        val old = Device("cu")
        old.addBook("a.epub", "A".repeat(1_000))
        old.addBook("b.epub", (1..200_000).joinToString("") { (it % 10).toString() })
        val bytes = old.backUp()
        val fresh = Device("moi")

        assertThrows(IOException::class.java) { fresh.restore(bytes.copyOf(bytes.size / 2)) }

        assertEquals(setOf("a.epub"), fresh.books.keys)
        assertFalse(File(fresh.home, "b.epub").exists())
    }

    /** Thiếu chỗ trống thì dừng trước khi đụng tới thư viện. */
    @Test
    fun notEnoughSpaceChangesNothing() {
        val old = Device("cu")
        old.addBook("a.epub", "A")
        old.addBook("b.epub", "B")
        old.bookmarks["m1"] = bookmark("m1", "a.epub", 2)
        val small = Device("nho", freeBytes = 1_000L)
        small.addBook("a.epub", "A")

        assertThrows(NotEnoughSpaceException::class.java) { small.restore(old.backUp()) }

        assertEquals(setOf("a.epub"), small.books.keys)
        assertTrue(small.bookmarks.isEmpty())
    }

    /** File không phải bản sao lưu bị từ chối. */
    @Test
    fun foreignFilesAreRejected() {
        val device = Device("may")
        assertThrows(NotALibraryBackupException::class.java) {
            device.archive.readManifest(ByteArrayInputStream("chữ thường".toByteArray()))
        }
        assertThrows(NotALibraryBackupException::class.java) {
            device.archive.readManifest(ByteArrayInputStream(ByteArray(0)))
        }
    }

    /** Cài đặt sai kiểu hoặc quá lớn trong file sao lưu không làm hỏng cài đặt trong máy. */
    @Test
    fun importedSettingsAreChecked() {
        val settings = Device("may").settings
        settings.updateSettings { it.copy(fontSizeSp = 20f) }

        settings.importSettings(
            JSONObject().put("font_size_sp", 9000).put("margin_left_dp", "chữ").put("theme_mode", "KHONG_CO").put("la", 1)
        )

        assertEquals(72f, settings.getSettings().fontSizeSp)
        assertEquals(16, settings.getSettings().marginLeftDp)
        assertEquals(ReaderThemeMode.LIGHT, settings.getSettings().themeMode)
        assertFalse(settings.exportSettings()!!.has("la"))
    }

    /** Màn hình thấy đúng trạng thái: sao lưu xong, xem trước, khôi phục xong. */
    @Test
    fun managerReportsEachStep() {
        val old = Device("cu")
        old.addBook("a.epub", "A")
        old.bookmarks["m1"] = bookmark("m1", "a.epub", 2)
        val documents = MemoryDocuments()
        val uri = mock<Uri>()
        val saving = manager(old, documents)

        saving.save(uri, includeFiles = true)

        assertEquals(LibraryBackupState.Saved(1, 1), saving.finished())
        assertEquals(1_234L, saving.lastBackupAt.value)

        val restoring = manager(Device("moi"), documents)
        restoring.open(uri)
        assertEquals(
            LibraryBackupSummary(1_234L, 1, 1, 0, 0, 1, 0, hasSettings = false),
            (restoring.finished() as LibraryBackupState.ReadyToRestore).summary
        )
        restoring.restore(includeSettings = false)
        assertEquals(LibraryBackupState.Restored(LibraryRestoreResult(1, 0, 1, emptyList())), restoring.finished())
        restoring.dismiss()
        assertEquals(LibraryBackupState.Idle, restoring.state.value)
    }

    /** Nơi lưu nhận thiếu hoặc sai dữ liệu: báo lỗi thay vì báo đã sao lưu. */
    @Test
    fun damagedDocumentIsNotReportedAsSaved() {
        val device = Device("may")
        device.addBook("a.epub", "A".repeat(100_000))
        val failed = LibraryBackupState.Failed(LibraryBackupTask.SAVE, LibraryBackupError.CANNOT_WRITE)

        listOf<(ByteArray) -> ByteArray>(
            { it.copyOf(it.size / 2) },
            { bytes -> bytes.copyOf().also { it[bytes.size / 2] = 0 } }
        ).forEach { damage ->
            val documents = MemoryDocuments(damage = damage)
            val manager = manager(device, documents)
            manager.save(mock(), includeFiles = true)
            assertEquals(failed, manager.finished())
            assertNull(documents.content)
        }
    }

    /** Ghi lỗi giữa chừng: tài liệu dở bị xóa và không ghi nhận là đã sao lưu. */
    @Test
    fun failedSaveRemovesPartialDocument() {
        val device = Device("may")
        device.addBook("a.epub", "A".repeat(100_000))
        val documents = MemoryDocuments(maxBytes = 5_000)
        val manager = manager(device, documents)

        manager.save(mock(), includeFiles = true)

        assertEquals(
            LibraryBackupState.Failed(LibraryBackupTask.SAVE, LibraryBackupError.CANNOT_WRITE),
            manager.finished()
        )
        assertNull(documents.content)
        assertEquals(0L, manager.lastBackupAt.value)
    }

    /** Mở nhầm file: báo đúng lý do. */
    @Test
    fun openingForeignFileExplainsWhy() {
        val documents = MemoryDocuments().apply { content = "không phải".toByteArray() }
        val manager = manager(Device("may"), documents)

        manager.open(mock())

        assertEquals(
            LibraryBackupState.Failed(LibraryBackupTask.READ, LibraryBackupError.NOT_A_BACKUP),
            manager.finished()
        )
    }

    /**
     * Tạo chỗ nghe ở giữa đoạn 7.
     *
     * @param bookId Mã sách.
     * @param chapter Chương.
     * @param updatedAt Thời điểm lưu.
     * @return Chỗ nghe.
     */
    private fun listeningPlace(bookId: String, chapter: Int, updatedAt: Long) =
        ListeningPlace(bookId, BookPoint(chapter, 7, 0.5f), 0.25f, 50, updatedAt, BookPoint(chapter, 2))

    /** Chờ việc chạy nền xong rồi trả về trạng thái cuối. */
    private fun LibraryBackupManager.finished(): LibraryBackupState = runBlocking {
        withTimeout(10_000L) { state.first { it !is LibraryBackupState.Working } }
    }

    private fun manager(device: Device, documents: BackupDocuments) = LibraryBackupManager(
        archive = device.archive,
        preferences = InMemoryPreferences(),
        documents = documents,
        scope = CoroutineScope(Dispatchers.Unconfined),
        clockMs = { 1_234L }
    )

    /** Một tài liệu trong bộ nhớ thay cho nơi lưu người dùng chọn. */
    private class MemoryDocuments(
        private val maxBytes: Int = Int.MAX_VALUE,
        private val damage: (ByteArray) -> ByteArray = { it }
    ) : BackupDocuments {
        var content: ByteArray? = null

        override fun openOutput(uri: Uri): OutputStream = object : ByteArrayOutputStream() {
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                if (size() + length > maxBytes) throw IOException("Hết chỗ")
                super.write(bytes, offset, length)
                content = toByteArray()
            }
        }

        override fun openInput(uri: Uri): InputStream = ByteArrayInputStream(damage(content ?: throw IOException()))

        override fun delete(uri: Uri) {
            content = null
        }
    }
}
