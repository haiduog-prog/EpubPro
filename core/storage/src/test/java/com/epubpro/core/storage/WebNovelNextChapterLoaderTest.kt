package com.epubpro.core.storage

import android.content.Context
import com.epubpro.core.storage.worker.WebViewPageLoader
import com.epubpro.core.webnovel.WebFetchException
import com.epubpro.domain.model.Book
import com.epubpro.domain.repository.BookRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** Kiểm tra lấy chương kế tiếp cho người đọc ở chương cuối, nhất là khi trang không cho gọi ngầm. */
class WebNovelNextChapterLoaderTest {
    private val context = mock<Context>().also {
        whenever(it.getSharedPreferences(any(), any())).doAnswer { call ->
            preferences.getOrPut(call.getArgument(0)) { InMemoryPreferences() }
        }
    }
    private val preferences = mutableMapOf<String, InMemoryPreferences>()
    private val sources by lazy { WebNovelSourceStore(context) }
    private val paceStore by lazy { WebNovelSitePaceStore(context) }
    private val library = mock<WebNovelLibrary>()
    private val pageLoader = mock<WebViewPageLoader>()
    private val books = mock<BookRepository>()
    private val lock = Mutex()
    private var totalChapters = 5
    private var staged = 0

    private val loader by lazy {
        runBlocking {
            whenever(books.getBookById(any())).doAnswer { book() }
            whenever(library.downloadLock(any())).thenReturn(lock)
            whenever(library.knownChapterUrls(any())).thenReturn(emptySet())
            whenever(library.publish(any())).doAnswer {
                totalChapters += staged
                staged = 0
                book()
            }
            whenever(library.stage(any(), any())).doAnswer { ++staged }
        }
        sources.save(BOOK_ID, WebNovelSource("https://a.com/1", "https://a.com/5", "UA"))
        sources.saveNextUrl(BOOK_ID, "https://a.com/5", "https://a.com/6")
        paceStore.markNeedsBrowser("https://a.com/")
        WebNovelNextChapterLoader(context, books, sources, library, paceStore, pageLoader)
    }

    /** Chương đã tải nhưng chưa gộp được dùng ngay, không gọi trang nguồn. */
    @Test
    fun usesPendingChapterFirst() = runBlocking {
        staged = 2
        assertEquals(NextWebChapter.Added, loader.load(BOOK_ID, 5))
        verify(pageLoader, never()).load(any(), any())
        Unit
    }

    /** Tác vụ nền đang tải cùng sách: chờ chương của tác vụ đó, không gọi trang lần nữa. */
    @Test
    fun waitsForRunningDownload() = runBlocking {
        loader
        lock.lock()
        val result = async { loader.load(BOOK_ID, 5) }
        delay(200)
        staged = 1
        assertEquals(NextWebChapter.Added, result.await())
        verify(pageLoader, never()).load(any(), any())
        Unit
    }

    /** Trang không cho gọi ngầm: lấy đúng một chương bằng trình duyệt ẩn rồi nhả khóa. */
    @Test
    fun loadsOneChapterWithBrowserEngine() = runBlocking {
        whenever(pageLoader.load(any(), any())).thenReturn(chapterPage())
        assertEquals(NextWebChapter.Added, loader.load(BOOK_ID, 5))
        assertEquals(6, totalChapters)
        assertFalse(lock.isLocked)
    }

    /** Trang xác minh không có nội dung chương: trả URL để người dùng tự mở. */
    @Test
    fun asksUserWhenPageIsNotReadable() = runBlocking {
        whenever(pageLoader.load(any(), any())).thenReturn("<html><body>Just a moment...</body></html>")
        assertEquals(NextWebChapter.NeedsBrowser("https://a.com/6"), loader.load(BOOK_ID, 5))
        assertEquals(5, totalChapters)
        assertFalse(lock.isLocked)
    }

    /** WebView không nạp được trang cũng chuyển cho người dùng, không ném lỗi. */
    @Test
    fun browserFailureAsksUser() = runBlocking {
        whenever(pageLoader.load(any(), any())).doAnswer { throw WebFetchException(null, "x") }
        assertEquals(NextWebChapter.NeedsBrowser("https://a.com/6"), loader.load(BOOK_ID, 5))
    }

    /** URL chương kế chỉ dùng khi đúng chương cuối và bị xóa cùng nguồn. */
    @Test
    fun nextUrlBelongsToLastChapter() {
        sources.saveNextUrl("b", "https://a.com/1", "https://a.com/2")
        assertEquals("https://a.com/2", sources.getNextUrl("b", "https://a.com/1#x"))
        assertNull(sources.getNextUrl("b", "https://a.com/9"))
        sources.clear("b")
        assertNull(sources.getNextUrl("b", "https://a.com/1"))
    }

    /** Nhịp tải chậm lại khi bị hạn chế, hồi phục dần và tách theo site. */
    @Test
    fun paceAdaptsPerSite() {
        val url = "https://www.a.com/x"
        assertFalse(paceStore.isStrict(url))
        paceStore.onRateLimited(url)
        assertTrue(paceStore.isStrict("https://a.com/y"))
        assertFalse(paceStore.isStrict("https://b.com/"))
        repeat(20) { paceStore.onSuccess(url) }
        assertEquals(800L, paceStore.delayMs(url))
        repeat(9) { paceStore.onRateLimited(url) }
        assertEquals(10_000L, paceStore.delayMs(url))
    }

    /** Ghi nhớ trang cần trình duyệt chỉ có hiệu lực một ngày. */
    @Test
    fun browserRequirementExpires() {
        paceStore.markNeedsBrowser("https://a.com/", now = 1_000L)
        assertTrue(paceStore.needsBrowser("https://a.com/z", now = 2_000L))
        assertFalse(paceStore.needsBrowser("https://a.com/z", now = 1_000L + 25L * 3600_000L))
    }

    /**
     * Sách giả với số chương hiện tại.
     *
     * @return Sách.
     */
    private fun book() = Book(
        id = BOOK_ID, title = "T", author = "", coverPath = null, filePath = "/b.epub",
        addedAt = 0L, lastReadAt = 0L, totalChapters = totalChapters
    )

    /**
     * HTML một chương đọc được.
     *
     * @return HTML.
     */
    private fun chapterPage(): String {
        val text = (1..10).joinToString("<br>") { "Đoạn $it nội dung chương đủ dài để vượt qua ngưỡng bóc tách văn bản." }
        return "<html><head><title>Chương 6</title></head><body><div class='content'>$text</div><a href='/7'>Chương sau</a></body></html>"
    }

    private companion object {
        const val BOOK_ID = "b.epub"
    }
}
