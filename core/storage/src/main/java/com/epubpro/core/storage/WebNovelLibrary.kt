package com.epubpro.core.storage

import com.epubpro.core.database.dao.WebNovelChapterDao
import com.epubpro.core.database.entity.WebNovelChapterEntity
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.reader.engine.EpubPackageStructureParser
import com.epubpro.core.storage.worker.LocalBookReplacement
import com.epubpro.core.storage.worker.WebNovelCoverBackfillScheduler
import com.epubpro.core.webnovel.EpubMetadata
import com.epubpro.core.webnovel.EpubWriter
import com.epubpro.core.webnovel.WebArticle
import com.epubpro.core.webnovel.WebNovelChapter
import com.epubpro.core.webnovel.WebNovelLanguage
import com.epubpro.core.webnovel.WebNovelUrls
import com.epubpro.domain.model.Book
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.SearchRepository
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Sách đã bị xóa khỏi thư viện trong lúc đang tải chương. */
class WebNovelBookRemovedException : IllegalStateException("Web novel book was removed")

/**
 * Vị trí một chương web đã có trong thư viện.
 *
 * @property bookId ID sách.
 * @property chapterIndex Chỉ số chương 0-based; null khi URL là điểm bắt đầu của sách nên mở theo tiến độ đã lưu.
 */
data class SavedWebChapter(val bookId: String, val chapterIndex: Int?)

/**
 * Lưu truyện web vào thư viện theo hai bước: ghi từng chương vào database ngay khi tải xong ([stage]), rồi gộp
 * theo đợt vào file EPUB của sách ([publish]).
 *
 * Ghi lại toàn bộ EPUB sau mỗi chương sẽ tốn thời gian tăng theo bình phương số chương, nên EPUB được cập nhật
 * theo đợt còn database giữ các chương chưa gộp, không mất khi tác vụ bị hủy hoặc tiến trình bị dừng.
 * Khóa [WebNovelMutationLock] chỉ giữ trong lúc ghi file/database, không giữ khi chờ mạng.
 */
@Singleton
class WebNovelLibrary @Inject constructor(
    private val books: BookRepository,
    private val sources: WebNovelSourceStore,
    private val storage: EpubStorageManager,
    private val engine: EpubEngine,
    private val search: SearchRepository,
    private val replacement: LocalBookReplacement,
    private val chapterDao: WebNovelChapterDao,
    private val coverBackfillScheduler: WebNovelCoverBackfillScheduler
) {
    private val downloadLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * Khóa bảo đảm mỗi sách chỉ có một tác vụ tải chương chạy tại một thời điểm.
     *
     * @param bookId ID sách.
     * @return Khóa dùng chung cho sách đó.
     */
    fun downloadLock(bookId: String): Mutex = downloadLocks.getOrPut(bookId) { Mutex() }

    /**
     * Tạo sách mới từ chương đầu tiên.
     *
     * @param output File EPUB đích; tên file là ID sách.
     * @param article Chương đầu tiên.
     * @param titleOverride Tên sách người dùng nhập, null để lấy từ trang.
     * @param userAgent User-Agent của WebView cho lần tải tiếp.
     * @return Sách đã lưu vào thư viện.
     * @throws Exception Khi không ghi được file hoặc database.
     */
    suspend fun createBook(output: File, article: WebArticle, titleOverride: String?, userAgent: String?): Book =
        withContext(Dispatchers.IO) {
            WebNovelMutationLock.mutex.withLock { createBookLocked(output, article, titleOverride, userAgent) }
        }

    /**
     * Phần thân của [createBook], dùng khi caller đã giữ [WebNovelMutationLock].
     *
     * @param output File EPUB đích.
     * @param article Chương đầu tiên.
     * @param titleOverride Tên sách người dùng nhập.
     * @param userAgent User-Agent của WebView.
     * @return Sách đã lưu.
     * @throws Exception Khi không ghi được file hoặc database.
     */
    internal suspend fun createBookLocked(output: File, article: WebArticle, titleOverride: String?, userAgent: String?): Book =
        discardUnusedFileOnFailure(output, output.name) {
            EpubWriter.write(
                output,
                EpubMetadata(
                    title = titleOverride ?: article.novelTitle ?: article.title,
                    author = article.author.orEmpty(),
                    language = WebNovelLanguage.guess(article.paragraphs),
                    sourceUrl = article.url
                ),
                listOf(article.toChapter())
            )
            val book = engine.parseEpubMetadataStrict(output)
            sources.save(book.id, WebNovelSource(article.url, article.url, userAgent))
            sources.saveNextUrl(book.id, article.url, article.links.next)
            books.insertBook(book)
            engine.indexBookContent(output, book.id, search)
            // Lấy bìa từ trang truyện gốc ở nền, không giữ khóa trong lúc chờ mạng.
            runCatching { coverBackfillScheduler.enqueue(afterNewBook = true) }
            book
        }

    /**
     * Ghi ngay một chương vừa tải vào database. Chương quá lớn cho một dòng SQLite được gộp thẳng vào EPUB.
     *
     * @param bookId ID sách.
     * @param article Chương vừa tải.
     * @return Số chương đang chờ gộp.
     * @throws WebNovelBookRemovedException Khi sách đã bị xóa khỏi thư viện.
     */
    suspend fun stage(bookId: String, article: WebArticle): Int = withContext(Dispatchers.IO) {
        if (books.getBookById(bookId) == null) throw WebNovelBookRemovedException()
        val content = article.paragraphs.joinToString(PARAGRAPH_SEPARATOR)
        if (content.length > MAX_ROW_CHARS) {
            WebNovelMutationLock.mutex.withLock { appendLocked(bookId, listOf(article.toChapter()), null) }
            sources.saveNextUrl(bookId, article.url, article.links.next)
            return@withContext 0
        }
        try {
            chapterDao.insert(
                WebNovelChapterEntity(bookId = bookId, title = article.title, content = content, sourceUrl = article.url)
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Sách bị xóa giữa lúc kiểm tra và ghi: khóa ngoại từ chối bản ghi.
            if (books.getBookById(bookId) == null) throw WebNovelBookRemovedException()
            throw error
        }
        sources.saveNextUrl(bookId, article.url, article.links.next)
        chapterDao.countPending(bookId)
    }

    /**
     * Gộp các chương đang chờ vào EPUB của sách, giữ nguyên ID, tiến độ, bookmark, highlight và cache AI.
     *
     * @param bookId ID sách.
     * @return Sách sau khi gộp, hoặc null nếu sách không còn trong thư viện.
     * @throws Exception Khi không đọc/ghi được EPUB; các chương đang chờ vẫn được giữ trong database.
     */
    suspend fun publish(bookId: String): Book? = withContext(Dispatchers.IO) {
        WebNovelMutationLock.mutex.withLock { publishLocked(bookId) }
    }

    /**
     * Phần thân của [publish], dùng khi caller đã giữ [WebNovelMutationLock].
     *
     * @param bookId ID sách.
     * @return Sách sau khi gộp, hoặc null nếu sách không còn.
     * @throws Exception Khi không đọc/ghi được EPUB.
     */
    internal suspend fun publishLocked(bookId: String): Book? {
        // Lần thay trước có thể bị dừng ngay sau khi database đổi file: cập nhật mốc chương cuối kể cả khi không còn
        // chương chờ, nếu không lần tải tiếp sẽ bắt đầu từ chương đã có.
        books.getBookById(bookId)?.let { sources.reconcileReplacement(bookId, it.filePath) }
        if (chapterDao.countPending(bookId) > 0) appendLocked(bookId, emptyList(), null)
        return books.getBookById(bookId)
    }

    /**
     * Dọn dẹp khi mở app: gộp các chương còn chờ sau lần tiến trình bị dừng giữa chừng và xóa mọi bản EPUB cũ, vì lúc
     * này chưa có Reader/TTS nào đọc dở bản cũ. Sách đang có tác vụ tải được bỏ qua vì tác vụ đó tự lo.
     * Sách trong máy từng bị nhập đè cũng được dọn bản cũ ở đây.
     */
    suspend fun publishLeftovers() {
        books.getAllBooks().first().filter { sources.get(it.id) != null || sources.hasRetiredFiles(it.id) }.map { it.id }.forEach { bookId ->
            val lock = downloadLock(bookId)
            if (!lock.tryLock()) return@forEach
            try {
                WebNovelMutationLock.mutex.withLock {
                    val book = publishLocked(bookId) ?: return@withLock
                    sources.purgeRetiredFiles(bookId, book.filePath, delete = ::deleteRetiredFile)
                    sources.takeAbandonedReplacement(bookId, book.filePath)?.let(::deleteAbandonedFile)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Chương vẫn nằm trong database; lần tải thêm hoặc lần mở app sau sẽ thử lại.
            } finally {
                lock.unlock()
            }
        }
    }

    /**
     * Nối các chương đang chờ và [extra] vào EPUB của sách, bỏ chương đã có theo URL nguồn.
     *
     * @param bookId ID sách.
     * @param extra Chương bổ sung sau các chương đang chờ.
     * @param userAgent User-Agent mới của WebView, null để giữ giá trị cũ.
     * @throws WebNovelBookRemovedException Khi sách hoặc nguồn web của sách không còn.
     * @throws Exception Khi không đọc/ghi được EPUB.
     */
    internal suspend fun appendLocked(bookId: String, extra: List<WebNovelChapter>, userAgent: String?) {
        val book = books.getBookById(bookId) ?: throw WebNovelBookRemovedException()
        sources.reconcileReplacement(bookId, book.filePath)
        // Reader/TTS đã chuyển sang bản hiện tại từ lần nối trước: dọn các bản cũ còn sót.
        sources.purgeRetiredFiles(bookId, book.filePath, KEPT_RETIRED_FILES, ::deleteRetiredFile)
        sources.takeAbandonedReplacement(bookId, book.filePath)?.let(::deleteAbandonedFile)
        val source = sources.get(bookId) ?: throw WebNovelBookRemovedException()
        val pending = chapterDao.getPending(bookId)
        val oldFile = File(book.filePath)
        val existingUrls = EpubWriter.readChapterUrls(oldFile)
        val knownKeys = existingUrls.mapNotNullTo(mutableSetOf()) { it?.let(WebNovelUrls::chapterKey) }
        // Chương cũ chưa lưu URL vẫn nhận ra được chương cuối nhờ mốc nguồn.
        knownKeys += WebNovelUrls.chapterKey(source.lastChapterUrl)
        val fresh = (pending.map { it.toChapter() } + extra)
            .filter { chapter -> chapter.sourceUrl?.let { knownKeys.add(WebNovelUrls.chapterKey(it)) } ?: true }
        if (fresh.isNotEmpty()) {
            val identifier = ZipFile(oldFile).use { EpubPackageStructureParser.readPublicationIdentifier(it) }
                ?: error("EPUB truyện web thiếu ID xuất bản")
            val output = storage.createConvertedEpubFile()
            discardUnusedFileOnFailure(output, bookId) {
                // Ghi mốc trước khi tạo file để file dở dang được dọn nếu tiến trình bị dừng giữa chừng.
                sources.prepareReplacement(
                    bookId,
                    output.absolutePath,
                    source.copy(
                        lastChapterUrl = fresh.last().sourceUrl ?: source.lastChapterUrl,
                        userAgent = userAgent ?: source.userAgent
                    )
                )
                EpubWriter.append(
                    oldFile,
                    output,
                    EpubMetadata(
                        title = book.title,
                        author = book.author.takeUnless { it == UNKNOWN_AUTHOR }.orEmpty(),
                        language = EpubWriter.readLanguage(oldFile) ?: WebNovelLanguage.guess(fresh.first().paragraphs),
                        sourceUrl = source.startUrl,
                        identifier = identifier
                    ),
                    fresh
                )
                val parsed = engine.parseEpubMetadataStrict(output)
                val expectedChapters = existingUrls.size + fresh.size
                check(parsed.totalChapters == expectedChapters) { "EPUB sau khi nối thiếu chương" }
                // Không xóa ngay vì Reader có thể còn đọc bản cũ; dọn ở lần nối sau hoặc khi xóa sách.
                sources.retireFile(bookId, oldFile.absolutePath)
                replacement.replace(
                    parsed, bookId, identifier,
                    keepAiCache = true, expectedFilePath = oldFile.absolutePath, keepExistingCover = true,
                    indexFromChapter = existingUrls.size
                )
                sources.reconcileReplacement(bookId, output.absolutePath)
            }
        }
        pending.lastOrNull()?.let { chapterDao.deleteUpTo(bookId, it.id) }
    }

    /**
     * Thay một chương bằng bản tải lại mà người đọc đã xem và đồng ý. Bản EPUB cũ được giữ tới lần dọn sau, nên Reader
     * và giọng đọc đang mở không bị mất file.
     *
     * @param bookId ID sách.
     * @param chapterIndex Vị trí chương, đếm từ 0.
     * @param chapter Nội dung mới, phải lấy từ đúng địa chỉ của chương đó.
     * @return Sách sau khi thay.
     * @throws WebNovelBookRemovedException Khi sách hoặc nguồn web của sách không còn.
     * @throws Exception Khi không đọc/ghi được EPUB; sách giữ nguyên bản cũ.
     */
    suspend fun replaceChapter(bookId: String, chapterIndex: Int, chapter: ReloadedChapterText): Book = withContext(Dispatchers.IO) {
        val article = chapter.article
        WebNovelMutationLock.mutex.withLock {
            val book = publishLocked(bookId) ?: throw WebNovelBookRemovedException()
            val source = sources.get(bookId) ?: throw WebNovelBookRemovedException()
            val oldFile = File(book.filePath)
            val urls = EpubWriter.readChapterUrls(oldFile)
            val url = urls.getOrNull(chapterIndex) ?: error("Chương không có địa chỉ nguồn")
            check(WebNovelUrls.chapterKey(url) == WebNovelUrls.chapterKey(article.url)) { "Nội dung không thuộc chương này" }
            val identifier = ZipFile(oldFile).use { EpubPackageStructureParser.readPublicationIdentifier(it) }
                ?: error("EPUB truyện web thiếu ID xuất bản")
            val output = storage.createConvertedEpubFile()
            discardUnusedFileOnFailure(output, bookId) {
                sources.prepareReplacement(bookId, output.absolutePath, source)
                EpubWriter.replaceChapter(
                    oldFile,
                    output,
                    EpubMetadata(
                        title = book.title,
                        author = book.author.takeUnless { it == UNKNOWN_AUTHOR }.orEmpty(),
                        language = EpubWriter.readLanguage(oldFile) ?: WebNovelLanguage.guess(article.paragraphs),
                        sourceUrl = source.startUrl,
                        identifier = identifier
                    ),
                    chapterIndex,
                    // Giữ địa chỉ cũ để lần tải tiếp vẫn nhận ra chương này.
                    article.toChapter().copy(sourceUrl = url)
                )
                val parsed = engine.parseEpubMetadataStrict(output)
                check(parsed.totalChapters == urls.size) { "EPUB sau khi thay thiếu chương" }
                sources.retireFile(bookId, oldFile.absolutePath)
                // Bản AI đã lưu tự hết hiệu lực vì được đối chiếu với chữ gốc của chương.
                val replaced = replacement.replace(
                    parsed, bookId, identifier,
                    keepAiCache = true, expectedFilePath = oldFile.absolutePath, keepExistingCover = true
                )
                sources.reconcileReplacement(bookId, output.absolutePath)
                replaced
            }
        }
    }

    /**
     * Tìm chương web đã có trong thư viện để mở lại thay vì tạo sách trùng.
     *
     * @param url URL chương.
     * @return Vị trí chương, hoặc null nếu chưa lưu.
     */
    suspend fun findSavedChapter(url: String): SavedWebChapter? = withContext(Dispatchers.IO) {
        sources.findBookByStartUrl(url)?.takeIf { books.getBookById(it) != null }
            ?.let { return@withContext SavedWebChapter(it, null) }
        // Chương vừa tải nền nhưng chưa tới đợt gộp: gộp ngay để mở được.
        chapterDao.findBookByPendingUrl(WebNovelUrls.withoutFragment(url))?.let { publish(it) }
        for (book in booksFromSameSite(url)) {
            val index = EpubWriter.findChapterIndex(File(book.filePath), url)
            if (index >= 0) return@withContext SavedWebChapter(book.id, index)
        }
        null
    }

    /**
     * Lọc sách truyện web có nguồn cùng site với URL, để không phải mở mọi EPUB trong thư viện.
     *
     * @param url URL trang đang xem.
     * @return Các sách cùng site.
     */
    internal suspend fun booksFromSameSite(url: String): List<Book> {
        val site = WebNovelUrls.siteOf(url) ?: return emptyList()
        return books.getAllBooks().first().filter { book ->
            val source = sources.get(book.id) ?: return@filter false
            WebNovelUrls.siteOf(source.lastChapterUrl) == site || WebNovelUrls.siteOf(source.startUrl) == site
        }
    }

    /**
     * URL các chương đã có trong EPUB của sách, để tác vụ tải nối không tải lại.
     *
     * @param book Sách truyện web.
     * @return Tập URL; rỗng nếu EPUB cũ chưa lưu URL hoặc không đọc được.
     */
    suspend fun knownChapterUrls(book: Book): Set<String> = withContext(Dispatchers.IO) {
        runCatching { EpubWriter.readChapterUrls(File(book.filePath)).filterNotNullTo(mutableSetOf()) }
            .getOrDefault(emptySet())
    }

    /**
     * Chạy [block] ghi EPUB mới; nếu thất bại hoặc bị hủy thì xóa file và chỉ mục tạm khi database chưa trỏ tới
     * file đó, nên không bao giờ để lại sách trỏ tới file đã xóa.
     *
     * @param output File EPUB mới.
     * @param bookId ID sách sẽ dùng file này.
     * @param block Thao tác ghi và cập nhật database.
     * @return Kết quả của [block].
     */
    private suspend fun <T> discardUnusedFileOnFailure(output: File, bookId: String, block: suspend () -> T): T =
        try {
            block()
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                if (books.getBookById(bookId)?.filePath != output.absolutePath) {
                    output.delete()
                    sources.takeAbandonedReplacement(bookId, books.getBookById(bookId)?.filePath.orEmpty())
                    runCatching { search.clearIndexForBook(output.name) }
                    if (output.name == bookId) sources.clear(bookId)
                }
            }
            throw error
        }

    /**
     * Xóa một bản EPUB cũ đã bị thay bằng bản nối thêm chương, kèm cache cấu trúc theo đường dẫn đó.
     *
     * @param filePath Đường dẫn EPUB cũ.
     * @return true nếu file không còn tồn tại.
     */
    private fun deleteRetiredFile(filePath: String): Boolean {
        engine.deleteBookCache(filePath)
        storage.deleteBookFile(filePath)
        return !File(filePath).exists()
    }

    /**
     * Xóa file EPUB của lần nối dở dang cùng file tạm `.part` của nó.
     *
     * @param filePath Đường dẫn EPUB chưa được database tham chiếu.
     */
    private fun deleteAbandonedFile(filePath: String) {
        deleteRetiredFile(filePath)
        val file = File(filePath)
        file.parentFile?.listFiles { _, name -> name.startsWith("${file.name}.") && name.endsWith(".part") }
            ?.forEach { it.delete() }
    }

    private companion object {
        /** Số bản EPUB cũ giữ lại trong lúc gộp liên tục, để Reader/TTS đang đọc dở không mất file. */
        const val KEPT_RETIRED_FILES = 2
        const val PARAGRAPH_SEPARATOR = "\n"
        const val UNKNOWN_AUTHOR = "Unknown Author"

        /** CursorWindow của Android giới hạn khoảng 2 MB mỗi dòng; mỗi ký tự UTF-8 chiếm tối đa 3 byte. */
        const val MAX_ROW_CHARS = 500_000
    }

    /**
     * Chuyển nội dung bóc tách thành chương EPUB.
     *
     * @receiver Nội dung đã bóc tách.
     * @return Chương kèm URL nguồn.
     */
    private fun WebArticle.toChapter() = WebNovelChapter(title, paragraphs, url)

    /**
     * Chuyển bản ghi đang chờ thành chương EPUB.
     *
     * @receiver Bản ghi trong database.
     * @return Chương kèm URL nguồn.
     */
    private fun WebNovelChapterEntity.toChapter() =
        WebNovelChapter(title, content.split(PARAGRAPH_SEPARATOR), sourceUrl)
}

/**
 * Số chương chờ tối thiểu trước khi ghi lại EPUB: sách càng dài đợt gộp càng lớn để tổng chi phí ghi không tăng
 * theo bình phương số chương, nhưng người đọc vẫn thấy chương mới đều đặn.
 *
 * @param publishedChapters Số chương đã có trong EPUB.
 * @return Ngưỡng gộp.
 */
internal fun publishBatchSize(publishedChapters: Int): Int = (publishedChapters / 4).coerceIn(3, 100)
