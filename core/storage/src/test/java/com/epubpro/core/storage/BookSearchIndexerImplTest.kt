package com.epubpro.core.storage

import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookSourceFormat
import com.epubpro.domain.model.SearchIndexProgress
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.SearchRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

/** Kiểm thử lập nốt dữ liệu tìm kiếm. */
class BookSearchIndexerImplTest {
    private val progress = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val search = mock<SearchRepository>()

    /**
     * Tạo kho sách chỉ có một cuốn.
     *
     * @param format Định dạng của cuốn sách.
     * @return Kho sách giả.
     */
    private fun booksOf(format: BookSourceFormat): BookRepository {
        val book = Book("a", "A", "", null, "a.epub", addedAt = 0, lastReadAt = 0, totalChapters = 10, sourceFormat = format)
        return mock { onBlocking { getBookById("a") } doReturn book }
    }

    @Test
    fun waitsForTheWorkerThenFillsTheRest() = runBlocking {
        progress.value = mapOf("a" to 4)
        val engine = mock<EpubEngine> {
            on { indexingProgress } doReturn progress
            onBlocking { completeIndex(any(), any(), any(), any()) } doReturn true
        }
        val result = async { BookSearchIndexerImpl(booksOf(BookSourceFormat.EPUB), search, engine).fillGaps("a").toList() }
        withTimeout(5_000) { progress.subscriptionCount.first { it == 2 } }
        verify(engine, never()).completeIndex(any(), any(), any(), any())
        progress.value = emptyMap()

        assertEquals(listOf(SearchIndexProgress(4, 10)), withTimeout(5_000) { result.await() })
        verify(engine).completeIndex(any(), any(), any(), any())
        Unit
    }

    @Test
    fun keepsIndexingAfterTheScreenIsClosed() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val mayFinish = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val engine = mock<EpubEngine> {
            on { indexingProgress } doReturn progress
            onBlocking { completeIndex(any(), any(), any(), any()) } doSuspendableAnswer {
                started.complete(Unit)
                mayFinish.await()
                finished.complete(Unit)
                true
            }
        }
        val screen = launch { BookSearchIndexerImpl(booksOf(BookSourceFormat.EPUB), search, engine).fillGaps("a").toList() }
        withTimeout(5_000) { started.await() }
        screen.cancelAndJoin()
        mayFinish.complete(Unit)

        withTimeout(5_000) { finished.await() }
    }

    @Test
    fun ignoresComicsAndMissingBooks() = runBlocking {
        val engine = mock<EpubEngine> { on { indexingProgress } doReturn progress }

        val indexer = BookSearchIndexerImpl(booksOf(BookSourceFormat.CBZ), search, engine)

        assertEquals(emptyList<SearchIndexProgress>(), indexer.fillGaps("a").toList())
        assertEquals(emptyList<SearchIndexProgress>(), indexer.fillGaps("khong-co").toList())
        verify(engine, never()).completeIndex(any(), any(), any(), any())
        Unit
    }
}
