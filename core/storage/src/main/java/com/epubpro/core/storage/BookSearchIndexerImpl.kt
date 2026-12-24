package com.epubpro.core.storage

import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.SearchIndexProgress
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookSearchIndexer
import com.epubpro.domain.repository.SearchRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lập nốt dữ liệu tìm kiếm khi người đọc cần tới. Chạy trong scope riêng để rời màn tìm kiếm không làm dở việc.
 *
 * @param books Kho sách.
 * @param search Kho dữ liệu tìm kiếm.
 * @param engine Bộ đọc EPUB, đồng thời biết sách nào đang được Worker đánh chỉ mục.
 */
@Singleton
class BookSearchIndexerImpl @Inject constructor(
    private val books: BookRepository,
    private val search: SearchRepository,
    private val engine: EpubEngine
) : BookSearchIndexer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Mỗi lần chỉ lập cho một sách, và hai màn cùng chờ một sách thì không lập hai lần. */
    private val mutex = Mutex()

    override fun fillGaps(bookId: String): Flow<SearchIndexProgress> = channelFlow {
        val book = books.getBookById(bookId)?.takeUnless { it.sourceFormat.isComic } ?: return@channelFlow
        val watcher = launch {
            engine.indexingProgress
                .mapNotNull { it[bookId] }
                .distinctUntilChanged()
                .collect { send(SearchIndexProgress(it, book.totalChapters)) }
        }
        scope.async { mutex.withLock { fillGaps(book) } }.await()
        watcher.cancel()
    }

    /**
     * Chờ Worker đang lập cho sách này (nếu có) rồi lập phần còn thiếu.
     *
     * @param book Sách cần dữ liệu tìm kiếm.
     */
    private suspend fun fillGaps(book: Book) {
        engine.indexingProgress.first { book.id !in it }
        engine.completeIndex(File(book.filePath), book.id, book.totalChapters, search)
        // Sách bị xóa trong lúc lập thì không để lại dữ liệu mồ côi.
        if (books.getBookById(book.id) == null) search.clearIndexForBook(book.id)
    }
}
