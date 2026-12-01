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
        if (chapterDao.countPending(bookId) > 0) appendLocked(bookId, emptyList(), null)
        return books.getBookById(bookId)
    }

    /**
     * Gộp các chương còn chờ của mọi sách, dùng khi mở app sau lần tiến trình bị dừng giữa chừng.
     * Sách đang có tác vụ tải được bỏ qua vì tác vụ đó tự gộp.
     */
    suspend fun publishLeftovers() {
        chapterDao.getBooksWithPending().forEach { bookId ->
            val lock = downloadLock(bookId)
            if (!lock.tryLock()) return@forEach
            try {
                publish(bookId)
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
        sources.purgeRetiredFiles(bookId, book.filePath, ::deleteRetiredFile)
        val source = sources.get(bookId) ?: throw WebNovelBookRemovedException()
        val pending = chapterDao.getPending(bookId)
        val oldFile = File(book.filePath)
        val existing = EpubWriter.readChapters(oldFile)
        val knownUrls = existing.mapNotNullTo(mutableSetOf()) { it.sourceUrl?.let(WebNovelUrls::withoutFragment) }
        val fresh = (pending.map { it.toChapter() } + extra)
            .filter { chapter -> chapter.sourceUrl?.let { knownUrls.add(WebNovelUrls.withoutFragment(it)) } ?: true }
        if (fresh.isNotEmpty()) {
            val identifier = ZipFile(oldFile).use { EpubPackageStructureParser.readPublicationIdentifier(it) }
                ?: error("EPUB truyện web thiếu ID xuất bản")
            val output = storage.createConvertedEpubFile()
            discardUnusedFileOnFailure(output, bookId) {
                EpubWriter.write(
                    output,
                    EpubMetadata(
                        title = book.title,
                        author = book.author.takeUnless { it == UNKNOWN_AUTHOR }.orEmpty(),
                        language = WebNovelLanguage.guess(existing.first().paragraphs),
                        sourceUrl = source.startUrl,
                        identifier = identifier
                    ),
                    existing + fresh
                )
                val parsed = engine.parseEpubMetadataStrict(output)
                sources.prepareReplacement(
                    bookId,
                    output.absolutePath,
                    source.copy(
                        lastChapterUrl = fresh.last().sourceUrl ?: source.lastChapterUrl,
                        userAgent = userAgent ?: source.userAgent
                    )
                )
                // Không xóa ngay vì Reader có thể còn đọc bản cũ; dọn ở lần nối sau hoặc khi xóa sách.
                sources.retireFile(bookId, oldFile.absolutePath)
                replacement.replace(
                    parsed, bookId, identifier,
                    keepAiCache = true, expectedFilePath = oldFile.absolutePath, keepExistingCover = true
                )
                sources.reconcileReplacement(bookId, output.absolutePath)
            }
        }
        pending.lastOrNull()?.let { chapterDao.deleteUpTo(bookId, it.id) }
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
        runCatching { EpubWriter.readChapters(File(book.filePath)).mapNotNullTo(mutableSetOf()) { it.sourceUrl } }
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

    private companion object {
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
