package com.epubpro.core.storage

import com.epubpro.core.webnovel.EpubWriter
import com.epubpro.core.webnovel.WebArticle
import com.epubpro.core.webnovel.WebNovelChapter
import com.epubpro.core.webnovel.isReadableWebChapter
import com.epubpro.domain.model.Book
import com.epubpro.domain.repository.BookRepository
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Kết quả lưu chương đọc được từ WebView. */
sealed interface VisibleChapterResult {
    /** Chương đã có hoặc đã được lưu vào sách, kèm vị trí chính xác. */
    data class Saved(val bookId: String, val chapterIndex: Int, val alreadyExists: Boolean) : VisibleChapterResult
    /** Không xác định được sách duy nhất; cần người dùng chọn. */
    data class ChooseBook(val books: List<Book>) : VisibleChapterResult
    /** Chương không liền sau chương cuối sách đã chọn. */
    data object NotAdjacent : VisibleChapterResult
    /** Trang chưa có nội dung hợp lệ. */
    data object NotReady : VisibleChapterResult
}

/** Lưu chương người dùng đang xem, bảo toàn sách và tiến độ khi bổ sung chương mới. */
@Singleton
class VisibleWebChapterSaver @Inject constructor(
    private val books: BookRepository,
    private val sources: WebNovelSourceStore,
    private val storage: EpubStorageManager,
    private val library: WebNovelLibrary
) {
    /**
     * Lưu hoặc nhận diện chương đang hiển thị; không nối chương nhảy cóc.
     *
     * @param article Nội dung đã đọc từ WebView.
     * @param userAgent User-Agent của WebView cho lần tải tiếp.
     * @param selectedBookId ID sách người dùng chọn, hoặc null để tự nhận diện.
     * @param createNew true nếu người dùng chọn tạo sách riêng.
     * @return Kết quả lưu hoặc yêu cầu chọn sách.
     * @throws Exception Khi không thể đọc, ghi hoặc cập nhật EPUB.
     */
    suspend fun save(article: WebArticle, userAgent: String?, selectedBookId: String? = null, createNew: Boolean = false): VisibleChapterResult =
        withContext(Dispatchers.IO) {
            WebNovelMutationLock.mutex.withLock {
                if (!isReadableWebChapter(article)) return@withLock VisibleChapterResult.NotReady
                val candidates = books.getAllBooks().first().filter { sources.get(it.id) != null }
                // Chỉ mở EPUB cùng site hoặc sách người dùng chọn; thư viện lớn không phải đọc lại toàn bộ.
                val inspected = if (selectedBookId != null) candidates.filter { it.id == selectedBookId }
                else library.booksFromSameSite(article.url)
                val identified = mutableListOf<Pair<Book, Int>>()
                val adjacent = mutableListOf<Book>()
                for (candidate in if (createNew) emptyList() else inspected) {
                    // Gộp chương đang chờ trước để nhận ra chương vừa tải nền.
                    val book = try {
                        library.publishLocked(candidate.id)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    sources.reconcileReplacement(book.id, book.filePath)
                    val source = sources.get(book.id) ?: continue
                    val chapters = runCatching { readForMatching(File(book.filePath)) }.getOrNull() ?: continue
                    val index = findVisibleChapterIndex(article, source, chapters)
                    if (index >= 0) identified += book to index
                    else if (article.links.previous?.substringBefore('#') == source.lastChapterUrl.substringBefore('#') ||
                        sources.getNextUrl(book.id, source.lastChapterUrl)?.substringBefore('#') == article.url.substringBefore('#')
                    ) adjacent += book
                }
                if (!createNew && identified.size > 1) return@withLock VisibleChapterResult.ChooseBook(identified.map { it.first })
                if (!createNew && identified.size == 1) return@withLock VisibleChapterResult.Saved(identified[0].first.id, identified[0].second, true)
                if (!createNew && adjacent.size > 1) return@withLock VisibleChapterResult.ChooseBook(adjacent)
                val target = if (createNew) null else adjacent.firstOrNull()
                if (!createNew && selectedBookId != null && target == null) return@withLock VisibleChapterResult.NotAdjacent
                if (!createNew && target == null && candidates.isNotEmpty()) return@withLock VisibleChapterResult.ChooseBook(candidates)
                if (target == null) {
                    val book = library.createBookLocked(storage.createConvertedEpubFile(), article, titleOverride = null, userAgent)
                    VisibleChapterResult.Saved(book.id, 0, false)
                } else {
                    library.appendLocked(target.id, listOf(WebNovelChapter(article.title, article.paragraphs, article.url)), userAgent)
                    sources.saveNextUrl(target.id, article.url, article.links.next)
                    val total = checkNotNull(books.getBookById(target.id)).totalChapters
                    VisibleChapterResult.Saved(target.id, (total - 1).coerceAtLeast(0), false)
                }
            }
        }

    /**
     * Đọc các chương để so trùng; chỉ nạp nội dung khi có chương cũ chưa lưu URL.
     *
     * @param file EPUB của sách.
     * @return Các chương theo thứ tự, nội dung rỗng nếu so được bằng URL.
     * @throws Exception Khi không đọc được EPUB.
     */
    private fun readForMatching(file: File): List<WebNovelChapter> {
        val urls = EpubWriter.readChapterUrls(file)
        return if (urls.all { it != null }) urls.map { WebNovelChapter("", emptyList(), it) } else EpubWriter.readChapters(file)
    }
}
