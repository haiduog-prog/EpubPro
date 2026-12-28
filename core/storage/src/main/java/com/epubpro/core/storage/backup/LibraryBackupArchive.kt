package com.epubpro.core.storage.backup

import android.util.Log
import com.epubpro.core.comic.ComicArchive
import com.epubpro.core.comic.ComicPageDecoder
import com.epubpro.core.comic.ComicReadLimits
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.reader.engine.EpubReadLimits
import com.epubpro.core.storage.BookVoiceCastStore
import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.core.storage.ConvertDictionaryStore
import com.epubpro.core.storage.EditedBookStore
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.core.storage.WebNovelLibrary
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.core.storage.sync.ChapterMarkReader
import com.epubpro.core.storage.sync.SyncBooks
import com.epubpro.domain.model.AiRuleScope
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookVoiceProfile
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.repository.AiRuleRepository
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookmarkRepository
import com.epubpro.domain.repository.ListeningPlaceRepository
import com.epubpro.domain.repository.ReadRangeRepository
import com.epubpro.domain.repository.SearchRepository
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext

/** Máy không đủ chỗ trống để lấy lại các file sách trong bản sao lưu. */
internal class NotEnoughSpaceException(val neededBytes: Long) : IOException("Not enough space: $neededBytes bytes needed")

/**
 * Ghi và đọc file sao lưu thư viện: một file ZIP gồm [MANIFEST_ENTRY] đứng đầu, sau đó là ảnh bìa và file của từng sách.
 *
 * Khôi phục luôn là gộp: không xóa sách, không ghi đè chỗ đọc mới hơn đang có trong máy, và chạy lại nhiều lần không
 * tạo bản trùng.
 */
@Singleton
class LibraryBackupArchive @Inject constructor(
    private val books: BookRepository,
    private val bookmarks: BookmarkRepository,
    private val aiRules: AiRuleRepository,
    private val search: SearchRepository,
    private val readerPreferences: ReaderPreferencesManager,
    private val convertDictionaries: ConvertDictionaryStore,
    private val webSources: WebNovelSourceStore,
    private val webLibrary: WebNovelLibrary,
    private val storage: EpubStorageManager,
    private val engine: EpubEngine,
    private val editedBooks: EditedBookStore,
    private val voiceCasts: BookVoiceCastStore,
    private val listeningPlaces: ListeningPlaceRepository,
    private val voiceProfiles: BookVoiceProfileStore,
    private val readRanges: ReadRangeRepository,
    private val syncBooks: SyncBooks,
    private val chapterMarks: ChapterMarkReader
) {
    /**
     * Tính dung lượng các file sách đang có trong máy, để người dùng biết trước file sao lưu nặng cỡ nào.
     *
     * @return Tổng số byte.
     */
    internal suspend fun bookFilesSize(): Long = books.getAllBooks().first().sumOf { File(it.filePath).length() }

    /**
     * Ghi cả thư viện vào [output].
     *
     * @param output Luồng đích; luôn được đóng.
     * @param includeFiles `true` để kèm file sách và ảnh bìa.
     * @param createdAt Thời điểm sao lưu (mili-giây).
     * @param onProgress Nhận số sách đã ghi và tổng số sách.
     * @return Nội dung đã ghi.
     * @throws IOException Khi không ghi được [output] hoặc không đọc được file sách.
     */
    internal suspend fun write(
        output: OutputStream,
        includeFiles: Boolean,
        createdAt: Long,
        onProgress: (done: Int, total: Int) -> Unit
    ): LibraryBackup = ZipOutputStream(output.buffered()).use { zip ->
        publishPendingWebChapters()
        val backup = collect(includeFiles, createdAt)
        zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
        zip.write(LibraryBackupCodec.encode(backup).toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        backup.books.forEachIndexed { index, item ->
            onProgress(index, backup.books.size)
            // Đọc lại đường dẫn vì truyện web có thể vừa được nối chương sang file mới.
            val current = books.getBookById(item.book.id)
            item.coverEntry?.let { entry -> current?.coverPath?.let { zip.addFile(entry, File(it)) } }
            item.fileEntry?.let { entry -> current?.let { zip.addFile(entry, File(it.filePath)) } }
        }
        onProgress(backup.books.size, backup.books.size)
        backup
    }

    /**
     * Đọc lại toàn bộ file vừa sao lưu, để không báo xong khi file hỏng hoặc nơi lưu nhận thiếu dữ liệu.
     *
     * @param input Luồng của file sao lưu; luôn được đóng.
     * @param backup Nội dung đã ghi.
     * @throws IOException Khi có phần đọc không được, sai mã kiểm tra hoặc bị thiếu.
     */
    internal suspend fun verify(input: InputStream, backup: LibraryBackup) {
        val missing = backup.books.flatMapTo(mutableSetOf(MANIFEST_ENTRY)) { listOfNotNull(it.coverEntry, it.fileEntry) }
        ZipInputStream(input.buffered()).use { zip ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val entry = zip.nextEntry ?: break
                // ZipInputStream so mã kiểm tra khi đọc hết từng phần.
                while (zip.read(buffer) >= 0) currentCoroutineContext().ensureActive()
                missing -= entry.name
            }
        }
        if (missing.isNotEmpty()) throw IOException("Backup is missing ${missing.size} entries")
    }

    /**
     * Đọc phần mô tả của bản sao lưu mà không lấy file sách nào.
     *
     * @param input Luồng của file sao lưu; luôn được đóng.
     * @return Nội dung bản sao lưu.
     * @throws NotALibraryBackupException Khi file không phải bản sao lưu hoặc đã hỏng.
     * @throws NewerLibraryBackupException Khi bản sao lưu do phiên bản ứng dụng mới hơn tạo ra.
     * @throws IOException Khi không đọc được file.
     */
    internal fun readManifest(input: InputStream): LibraryBackup = try {
        ZipInputStream(input.buffered()).use { zip ->
            generateSequence { zip.nextEntry }.firstOrNull { it.name == MANIFEST_ENTRY }
                ?: throw NotALibraryBackupException()
            LibraryBackupCodec.decode(zip.readBounded(MAX_MANIFEST_BYTES).toString(Charsets.UTF_8))
        }
    } catch (error: ZipException) {
        throw NotALibraryBackupException(error)
    } catch (error: EOFException) {
        throw NotALibraryBackupException(error)
    }

    /**
     * Tìm những sách của bản sao lưu đã có sẵn trên kệ.
     *
     * @param backup Nội dung bản sao lưu.
     * @return Kết quả ghép, gồm cả những sách phải hỏi người dùng.
     */
    internal suspend fun findOnShelf(backup: LibraryBackup): ShelfMatch =
        matchBackupToShelf(backup.books, books.getAllBooks().first(), syncBooks.shelf().keyByBookId)

    /**
     * Đọc tên vài chương đầu của một cuốn sách từ dữ liệu tìm kiếm.
     *
     * @param bookId Mã sách trên kệ.
     * @return Các tên không trống; rỗng khi sách chưa có dữ liệu tìm kiếm hoặc là truyện tranh.
     */
    internal suspend fun firstChapters(bookId: String): List<String> =
        search.readIndexedChapters(bookId, 0 until TITLE_SAMPLE_CHAPTERS).map { it.title.trim() }.toList()
            .filter { it.isNotEmpty() }

    /**
     * Gộp bản sao lưu vào thư viện.
     *
     * @param openInput Mở lại file sao lưu từ đầu.
     * @param backup Nội dung đã đọc bằng [readManifest].
     * @param includeSettings `true` để dùng lại cài đặt đọc và quy tắc lọc.
     * @param choices Sách trên kệ người dùng đã chọn cho các sách không chắc, theo mã sách trong bản sao lưu; sách
     *   không được chọn thì lấy lại thành sách riêng, hoặc bỏ qua khi không kèm file.
     * @param onProgress Nhận số file sách đã lấy lại và tổng số file cần lấy.
     * @return Kết quả khôi phục.
     * @throws NotEnoughSpaceException Khi máy không đủ chỗ cho các file sách; lúc này chưa có gì thay đổi.
     * @throws IOException Khi không đọc được file sao lưu; các sách đã lấy lại trước đó vẫn được giữ.
     */
    internal suspend fun restore(
        openInput: () -> InputStream,
        backup: LibraryBackup,
        includeSettings: Boolean,
        choices: Map<String, String> = emptyMap(),
        onProgress: (done: Int, total: Int) -> Unit
    ): LibraryRestoreResult {
        val match = findOnShelf(backup)
        val chosen = match.unsure.mapNotNull { (id, candidates) ->
            candidates.firstOrNull { it.id == choices[id] }?.let { id to it }
        }
        val onShelf = match.same + match.named + chosen
        val missing = backup.books.filter { it.book.id !in onShelf }
        val toExtract = missing.filter { it.fileEntry != null }.associateBy { it.fileEntry.orEmpty() }
        val neededBytes = toExtract.values.sumOf { it.fileSize }
        if (toExtract.isNotEmpty() && neededBytes + SPACE_MARGIN_BYTES > storage.availableBytes()) {
            throw NotEnoughSpaceException(neededBytes)
        }

        var restoredPlaces = 0
        val settings = backup.contentFilter.takeIf { includeSettings }
        backup.books.forEach { item ->
            onShelf[item.book.id]?.let {
                restoredPlaces += mergeReadingData(item, it, false, settings)
                if (item.book.id in match.same) restoreReadChapters(item, it, isFileFromBackup = false)
            }
        }
        // Quy tắc còn đó nhưng đã sửa chữ gốc hoặc đổi thành riêng một sách: giữ bản đang có thay vì để bản sao lưu đè.
        val ruleIds = aiRules.observeAllRules().first().mapTo(HashSet()) { it.id }
        backup.globalRules.filterNot { rule ->
            aiRules.getRulesForBook("").any { it.scope == AiRuleScope.GLOBAL && it.source == rule.source }
        }.filterNot { it.id in ruleIds }.forEach { aiRules.upsertRule(it) }
        if (includeSettings) mergeSettings(backup)
        backup.onlineListening.forEach { item ->
            newerListeningPlace(item.place, listeningPlaces.get(item.bookId), item.bookId, totalChapters = 0)
                ?.let { listeningPlaces.save(it) }
            if (includeSettings) {
                restoreVoice(item.bookId, item.voice)
                mergePronunciations(item.pronunciations, item.bookId, backup.contentFilter.isPronunciationEnabled)
            }
        }

        val added = mutableSetOf<String>()
        if (toExtract.isNotEmpty()) {
            onProgress(0, toExtract.size)
            extractBooks(openInput, toExtract) { item, book ->
                restoredPlaces += mergeReadingData(item, book, true, settings)
                restoreReadChapters(item, book, isFileFromBackup = true)
                added += item.book.id
                onProgress(added.size, toExtract.size)
            }
        }
        return LibraryRestoreResult(
            addedBooks = added.size,
            matchedBooks = onShelf.size,
            restoredPlaces = restoredPlaces,
            skippedTitles = missing.filterNot { it.book.id in added }.map { it.book.title }
        )
    }

    /** Gộp các chương truyện web đang chờ vào EPUB, để file sách trong bản sao lưu có đủ chương. */
    private suspend fun publishPendingWebChapters() {
        books.getAllBooks().first().filter { webSources.get(it.id) != null }.forEach { book ->
            try {
                webLibrary.publish(book.id)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Không gộp được thì vẫn sao lưu phần đã có trong EPUB; chương chờ còn nguyên trong máy này.
            }
        }
    }

    /**
     * Gom dữ liệu của cả thư viện.
     *
     * @param includeFiles `true` nếu bản sao lưu sẽ kèm file sách.
     * @param createdAt Thời điểm sao lưu.
     * @return Nội dung bản sao lưu.
     */
    private suspend fun collect(includeFiles: Boolean, createdAt: Long): LibraryBackup {
        val progress = books.getAllReadingProgress().first().associateBy { it.bookId }
        val bookmarksByBook = bookmarks.getAllBookmarks().first().groupBy { it.bookId }
        val highlightsByBook = bookmarks.getAllHighlights().first().groupBy { it.bookId }
        val places = listeningPlaces.observeAll().first().associateBy { it.bookId }
        val voices = voiceProfiles.profiles.value
        val filter = readerPreferences.getFilterPreferences()
        val pronunciations = filter.rules.filter { it.bookId != null }.groupBy({ it.bookId }, { it.copy(bookId = null) })
        val keys = syncBooks.shelf().keyByBookId
        val items = books.getAllBooks().first().mapIndexed { index, book ->
            val file = File(book.filePath).takeIf { includeFiles && it.isFile }
            val read = readRanges.get(book.id).values.toList()
            val marks = if (read.isEmpty()) null else chapterMarks.read(book)
            val cover = book.coverPath?.let(::File)?.takeIf { includeFiles && it.isFile && it.length() <= MAX_COVER_BYTES }
            BackedUpBook(
                book = book.copy(filePath = "", coverPath = book.coverPath?.takeIf(LibraryBackupCodec::isWebCover)),
                fileEntry = file?.let { "books/$index.${if (book.sourceFormat.isComic) "cbz" else "epub"}" },
                fileSize = file?.length() ?: 0L,
                coverEntry = cover?.let { "covers/$index.jpg" },
                progress = progress[book.id],
                bookmarks = bookmarksByBook[book.id].orEmpty(),
                highlights = highlightsByBook[book.id].orEmpty(),
                rules = aiRules.getRulesForBook(book.id).filter { it.scope == AiRuleScope.BOOK },
                convertNames = convertDictionaries.bookNames(book.id),
                isConvertEnabled = convertDictionaries.isConvertEnabled(book.id),
                webSource = webSources.get(book.id),
                hasEditedNames = editedBooks.hasEditedNames(book.id),
                hasEditedCover = editedBooks.hasEditedCover(book.id),
                voiceCast = voiceCasts.read(book.id),
                listening = places[book.id],
                voice = voices[book.id],
                pronunciations = pronunciations[book.id].orEmpty(),
                contentKey = keys[book.id],
                firstChapters = firstChapters(book.id),
                readChapters = read,
                chapterCodes = read.mapNotNull { chapter ->
                    marks?.getOrNull(chapter.chapterIndex)?.let { chapter.chapterIndex to it.code }
                }.toMap()
            )
        }
        return LibraryBackup(
            createdAt = createdAt,
            books = items,
            globalRules = aiRules.getRulesForBook("").filter { it.scope == AiRuleScope.GLOBAL },
            readerSettings = readerPreferences.exportSettings(),
            contentFilter = filter.copy(rules = filter.rules.filter { it.bookId == null }),
            onlineListening = (places.keys + voices.keys + pronunciations.keys.filterNotNull()).filter { OnlineBookId.novelIdOrNull(it) != null }.sorted()
                .map { OnlineListening(it, places[it], voices[it], pronunciations[it].orEmpty()) }
        )
    }

    /**
     * Lấy lại từng file sách. Sách hỏng bị bỏ qua để không chặn các sách còn lại.
     *
     * @param openInput Mở file sao lưu từ đầu.
     * @param toExtract Sách cần lấy theo tên entry.
     * @param onRestored Gọi khi sách vừa vào thư viện, trước khi có thể bị dừng.
     * @throws IOException Khi file sao lưu hỏng giữa chừng hoặc máy hết chỗ trống.
     */
    private suspend fun extractBooks(
        openInput: () -> InputStream,
        toExtract: Map<String, BackedUpBook>,
        onRestored: suspend (BackedUpBook, Book) -> Unit
    ) {
        val remaining = toExtract.toMutableMap()
        val byCover = toExtract.values.filter { it.coverEntry != null }.associateBy { it.coverEntry }
        val covers = mutableMapOf<String, ByteArray>()
        ZipInputStream(openInput().buffered()).use { zip ->
            while (remaining.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val entry = zip.nextEntry ?: break
                byCover[entry.name]?.let { covers[it.book.id] = zip.readBounded(MAX_COVER_BYTES) }
                val item = remaining.remove(entry.name) ?: continue
                val file = storage.createRestoredBookFile(item.book.id, item.book.sourceFormat.isComic)
                var isCommitted = false
                try {
                    // Lỗi đọc file sao lưu hoặc hết chỗ trống thì dừng hẳn: các sách sau cũng sẽ lỗi.
                    zip.copyTo(file, maxFileBytes(item.book))
                    val book = openRestoredBook(item, file, covers.remove(item.book.id)) ?: continue
                    withContext(NonCancellable) {
                        books.insertBook(book)
                        isCommitted = true
                        editedBooks.mark(book.id, names = item.hasEditedNames, cover = item.hasEditedCover)
                        onRestored(item, book)
                    }
                } finally {
                    if (!isCommitted) {
                        file.delete()
                        withContext(NonCancellable) { runCatching { search.clearIndexForBook(item.book.id) } }
                    }
                }
            }
        }
    }

    /** Giới hạn dung lượng file sách, giống lúc nhập sách từ máy. */
    private fun maxFileBytes(book: Book): Long =
        if (book.sourceFormat.isComic) ComicReadLimits.MAX_ARCHIVE_BYTES else EpubReadLimits.MAX_EPUB_FILE_SIZE

    /**
     * Kiểm tra file vừa lấy ra và chuẩn bị bản ghi sách, gồm ảnh bìa và chỉ mục tìm kiếm.
     *
     * @param item Sách trong bản sao lưu.
     * @param file File vừa lấy ra.
     * @param cover Ảnh bìa trong bản sao lưu, dùng khi file sách không có bìa hoặc người dùng đã tự chọn bìa.
     * @return Bản ghi sách, hoặc `null` nếu file hỏng.
     */
    private suspend fun openRestoredBook(item: BackedUpBook, file: File, cover: ByteArray?): Book? = try {
        val id = item.book.id
        val (chapters, coverInFile) = if (item.book.sourceFormat.isComic) {
            ComicArchive.open(file).use { comic ->
                val firstPage = if (cover == null) comic.readPageBytes(0) else null
                comic.pageCount to firstPage?.let {
                    runCatching { ComicPageDecoder.writeCover(it, storage.comicCoverFile(file)) }.getOrNull()
                }
            }
        } else {
            val parsed = engine.parseEpubMetadataStrict(file)
            search.clearIndexForBook(id)
            engine.indexBookContent(file, id, search)
            parsed.totalChapters to parsed.coverPath
        }
        val savedCover = cover?.takeIf { coverInFile == null || item.hasEditedCover }
            ?.let { runCatching { storage.saveCoverImage(id, it.inputStream()) }.getOrNull() }
        if (savedCover != null) storage.deleteCoverFile(coverInFile)
        item.book.copy(
            filePath = file.absolutePath,
            totalChapters = chapters,
            coverPath = savedCover ?: coverInFile ?: item.book.coverPath
        )
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    /**
     * Gộp chỗ đọc, dấu trang, đoạn tô màu và dữ liệu riêng của một cuốn sách vào sách trên kệ.
     *
     * @param item Sách trong bản sao lưu.
     * @param target Sách trên kệ.
     * @param isNewBook `true` nếu sách vừa được lấy lại từ bản sao lưu.
     * @param settings Cấu hình lọc trong bản sao lưu khi lấy lại cả giọng đọc và cách phát âm riêng của sách; `null`
     *   nếu người dùng không chọn lấy cài đặt.
     * @return Số dấu trang và đoạn tô màu đã thêm.
     */
    private suspend fun mergeReadingData(
        item: BackedUpBook,
        target: Book,
        isNewBook: Boolean,
        settings: ContentFilterPreferences?
    ): Int {
        val merge = planPlaceMerge(
            item = item,
            target = target,
            currentProgress = books.getReadingProgressDirect(target.id),
            currentBookmarks = bookmarks.getBookmarksForBook(target.id).first(),
            currentHighlights = bookmarks.getHighlightsForBook(target.id).first()
        )
        if (isNewBook) {
            item.webSource?.let { webSources.save(target.id, it) }
            if (item.isConvertEnabled) convertDictionaries.setConvertEnabled(target.id, true)
        }
        if (item.convertNames.isNotEmpty()) convertDictionaries.addMissingBookNames(target.id, item.convertNames)
        val rulesById = if (item.rules.isEmpty()) emptyMap() else aiRules.observeAllRules().first().associateBy { it.id }
        val knownRules = rulesById.values.filter { it.scope == AiRuleScope.BOOK && it.bookId == target.id }
            .mapTo(mutableSetOf()) { it.source }
        item.rules.filterNot { rule ->
            // Quy tắc đã sửa chữ gốc hoặc đổi thành dùng cho mọi sách vẫn là quy tắc đó.
            rulesById[rule.id]?.let { it.scope == AiRuleScope.GLOBAL || it.bookId == target.id } == true
        }.filter { knownRules.add(it.source) }.forEach { rule ->
            // Mã đang thuộc về một sách khác thì phải đổi, vì ghi trùng mã là đè mất quy tắc kia.
            aiRules.upsertRule(
                rule.copy(id = if (rule.id in rulesById) UUID.randomUUID().toString() else rule.id, bookId = target.id)
            )
        }
        merge.bookmarks.forEach { bookmarks.addBookmark(it) }
        merge.highlights.forEach { bookmarks.addHighlight(it) }
        merge.progress?.let { books.saveReadingProgress(it) }
        newerListeningPlace(item.listening, listeningPlaces.get(target.id), target.id, target.totalChapters)
            ?.let { listeningPlaces.save(it) }
        if (settings != null) {
            restoreVoice(target.id, item.voice)
            mergePronunciations(item.pronunciations, target.id, settings.isPronunciationEnabled)
        }
        if (item.voiceCast.isNotEmpty()) {
            try {
                voiceCasts.update(target.id) { mergeVoiceCast(it, item.voiceCast) }
            } catch (error: IOException) {
                // Bảng giọng gán lại được, đừng vì nó mà bỏ dở việc khôi phục các sách sau.
                Log.w("LibraryBackup", "Failed to restore the voice cast", error)
            }
        }
        return merge.bookmarks.size + merge.highlights.size
    }

    /**
     * Thêm phần đã đọc trong bản sao lưu, chỉ cho những chương chắc chắn cùng nội dung: áp nhầm bản thì phần hỏi đáp sẽ
     * lấy cả chữ người dùng chưa đọc. Trùng mã sách hay trùng truyện chưa đủ, vì chương có thể đã được sửa hoặc tải lại
     * mà giữ nguyên tên và số thứ tự.
     *
     * @param item Sách trong bản sao lưu.
     * @param target Sách trên kệ.
     * @param isFileFromBackup `true` khi file sách vừa được lấy ra từ chính bản sao lưu này. Khi đó chương chưa ghi mã
     *   nội dung (bản sao lưu cũ) vẫn được nhận; với sách có sẵn trên kệ thì bị bỏ vì không kiểm tra được.
     */
    private suspend fun restoreReadChapters(item: BackedUpBook, target: Book, isFileFromBackup: Boolean) {
        if (item.readChapters.isEmpty()) return
        val chapterCount = target.totalChapters.takeIf { it > 0 } ?: Int.MAX_VALUE
        val marks = chapterMarks.read(target)
        val chapters = item.readChapters.filter { chapter ->
            val saved = item.chapterCodes[chapter.chapterIndex]
            val current = marks?.getOrNull(chapter.chapterIndex)?.code
            chapter.chapterIndex < chapterCount &&
                if (saved != null && current != null) saved == current else isFileFromBackup
        }
        if (chapters.isNotEmpty()) readRanges.mergeIn(target.id, chapters)
    }

    /**
     * Lấy lại giọng riêng của sách nếu máy này chưa chọn giọng riêng cho sách đó.
     *
     * @param bookId Mã sách ở máy này.
     * @param voice Giọng trong bản sao lưu.
     */
    private fun restoreVoice(bookId: String, voice: BookVoiceProfile?) {
        if (voice != null && bookId !in voiceProfiles.profiles.value) voiceProfiles.put(bookId, voice)
    }

    /**
     * Thêm các cách phát âm riêng của sách còn thiếu.
     *
     * @param pronunciations Cách phát âm trong bản sao lưu.
     * @param targetId Mã sách ở máy này.
     * @param isEnabled Công tắc từ điển phát âm trong bản sao lưu.
     */
    private fun mergePronunciations(pronunciations: List<ContentFilterRule>, targetId: String, isEnabled: Boolean) {
        if (pronunciations.isEmpty()) return
        val rules = pronunciations.map { it.copy(bookId = targetId) }
        readerPreferences.updateFilterPreferences { mergeFilters(it, ContentFilterPreferences(false, rules, isEnabled)) }
    }

    /** Dùng lại cài đặt đọc và thêm các quy tắc lọc chưa có. */
    private fun mergeSettings(backup: LibraryBackup) {
        backup.readerSettings?.let(readerPreferences::importSettings)
        if (backup.contentFilter.rules.isNotEmpty()) {
            readerPreferences.updateFilterPreferences { mergeFilters(it, backup.contentFilter) }
        }
    }

    /**
     * Ghi một file vào ZIP, không nén vì EPUB, CBZ và JPEG đã nén sẵn. Phải dùng [ZipEntry.STORED] chứ không hạ mức nén
     * giữa chừng: `ZipOutputStream.setLevel` sau khi đã ghi một entry làm hỏng entry kế tiếp trên Android.
     *
     * @param entryName Tên trong ZIP.
     * @param file File cần ghi.
     * @throws IOException Khi không đọc, ghi được hoặc file bị đổi trong lúc ghi.
     */
    private suspend fun ZipOutputStream.addFile(entryName: String, file: File) {
        val checksum = CRC32()
        val size = file.inputStream().use { it.forEachChunk { buffer, count -> checksum.update(buffer, 0, count) } }
        putNextEntry(
            ZipEntry(entryName).apply {
                method = ZipEntry.STORED
                this.size = size
                compressedSize = size
                crc = checksum.value
            }
        )
        file.inputStream().use { it.forEachChunk { buffer, count -> write(buffer, 0, count) } }
        closeEntry()
    }

    /**
     * Đọc luồng theo từng khối; dừng được giữa chừng khi người dùng hủy.
     *
     * @param onChunk Nhận bộ đệm và số byte hợp lệ trong đó.
     * @return Tổng số byte đã đọc.
     */
    private suspend inline fun InputStream.forEachChunk(onChunk: (ByteArray, Int) -> Unit): Long {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = read(buffer)
            if (read < 0) return total
            onChunk(buffer, read)
            total += read
        }
    }

    /**
     * Ghi entry hiện tại ra file.
     *
     * @param target File đích.
     * @param maxBytes Dung lượng tối đa; vượt quá thì dừng để file sao lưu hỏng không làm đầy máy.
     * @throws IOException Khi không đọc, ghi được hoặc vượt [maxBytes].
     */
    private suspend fun ZipInputStream.copyTo(target: File, maxBytes: Long) {
        target.outputStream().use { output ->
            var total = 0L
            forEachChunk { buffer, count ->
                total += count
                if (total > maxBytes) throw IOException("Backup entry exceeds $maxBytes bytes")
                output.write(buffer, 0, count)
            }
            output.fd.sync()
        }
    }

    /**
     * Đọc hết entry hiện tại vào bộ nhớ.
     *
     * @param maxBytes Dung lượng tối đa.
     * @return Nội dung entry.
     * @throws NotALibraryBackupException Khi vượt [maxBytes].
     */
    private fun ZipInputStream.readBounded(maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            val read = read(buffer)
            if (read < 0) return output.toByteArray()
            if (output.size() + read > maxBytes) throw NotALibraryBackupException()
            output.write(buffer, 0, read)
        }
    }

    internal companion object {
        const val MANIFEST_ENTRY = "library.json"
        private const val TITLE_SAMPLE_CHAPTERS = 3
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private const val MAX_MANIFEST_BYTES = 64 * 1024 * 1024
        private const val MAX_COVER_BYTES = 10 * 1024 * 1024
        private const val SPACE_MARGIN_BYTES = 50L * 1024 * 1024
    }
}

/**
 * Kết quả khôi phục.
 *
 * @property addedBooks Số sách được lấy lại từ file.
 * @property matchedBooks Số sách đã có sẵn trên kệ và được gộp dữ liệu đọc.
 * @property restoredPlaces Số dấu trang và đoạn tô màu được thêm.
 * @property skippedTitles Tên các sách không lấy lại được vì bản sao lưu không kèm file hoặc file hỏng.
 */
data class LibraryRestoreResult(
    val addedBooks: Int,
    val matchedBooks: Int,
    val restoredPlaces: Int,
    val skippedTitles: List<String>
)
