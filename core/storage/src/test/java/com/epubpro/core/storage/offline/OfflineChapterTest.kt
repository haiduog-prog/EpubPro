package com.epubpro.core.storage.offline

import com.epubpro.core.storage.network.ChapterContentDto
import com.epubpro.core.storage.network.ChapterSummaryDto
import com.epubpro.core.storage.network.NovelDetailDto
import com.epubpro.core.storage.network.OnlineNovelApiService
import com.epubpro.core.storage.network.OnlineNovelRepositoryImpl
import com.epubpro.domain.model.ListeningPace
import com.epubpro.domain.repository.OfflineAmount
import com.epubpro.domain.repository.OfflineChapters
import com.epubpro.domain.repository.OfflineListening
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

/** Kiểm thử giữ sẵn chương: tải đúng khoảng, dùng được khi mất mạng và không che lỗi thật của máy chủ. */
class OfflineChapterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var owner = "a"
    private var failure: Exception? = null
    private var isStuck = false
    private var wordCount = 10
    private var text = "v1"
    private val untranslated = mutableSetOf<Int>()
    private val requested = mutableListOf<Int>()
    private var detailRequests = 0
    private var onChapter: (Int) -> Unit = {}
    private var onDetail: () -> Unit = {}
    private var onOwnerRead: () -> Unit = {}

    private val store by lazy { OfflineChapterStore(folder.root, Gson()) { owner.also { onOwnerRead() } } }
    private val api = mock<OnlineNovelApiService>()
    private val repository by lazy { OnlineNovelRepositoryImpl(mock(), api, mock(), mock(), mock(), store) }
    private val downloader by lazy { OfflineChapterDownloader(store, repository) }

    @Before
    fun setUp() = runBlocking<Unit> {
        whenever(api.getNovelDetail(any())).doSuspendableAnswer {
            detailRequests++
            onDetail()
            answerOrFail()
            detail(it.getArgument(0))
        }
        whenever(api.getChapterContent(any(), any(), any())).doSuspendableAnswer {
            val chapter = it.getArgument<Int>(1)
            requested += chapter
            onChapter(chapter)
            answerOrFail()
            if (chapter in untranslated) throw httpError(404)
            Gson().fromJson(
                """{"novel_id":"n","chapter_index":$chapter,"version":"${it.getArgument<String>(2)}","content":"$text-$chapter"}""",
                ChapterContentDto::class.java
            )
        }
    }

    private suspend fun answerOrFail() {
        if (isStuck) awaitCancellation()
        failure?.let { throw it }
    }

    private fun httpError(code: Int) = HttpException(Response.error<Any>(code, "".toResponseBody()))

    private fun detail(novelId: String): NovelDetailDto = Gson().fromJson(
        """{"novel_id":"$novelId","title":"T","author":"A","total_chapters":30}""", NovelDetailDto::class.java
    ).copy(chapters = (1..30).map { ChapterSummaryDto(it, "C$it", "completed", wordCount) })

    private fun keep(count: Int, reading: Int? = null, listening: Int? = null, refreshAt: Long = 0L) =
        store.updateKept("n") { KeptNovel("n", count, reading, listening, refreshAt) }

    @Test
    fun keepsChapterBeingReadAndNextOnes() = runBlocking {
        keep(5, reading = 3)
        assertEquals(OfflineFillResult.DONE, downloader.fill("n"))
        assertEquals((3..8).toList(), store.savedChapters("n"))

        // Đọc tới: chỉ tải thêm phần còn thiếu, xóa chương đã qua từ lâu, giữ hai chương vừa qua.
        requested.clear()
        keep(5, reading = 7)
        downloader.fill("n")
        assertEquals((9..12).toList(), requested)
        assertEquals((5..12).toList(), store.savedChapters("n"))
        assertEquals("Mục lục còn mới thì không hỏi lại", 1, detailRequests)
    }

    @Test
    fun keepsReadingAndListeningPlacesSeparately() = runBlocking {
        keep(2, reading = 3, listening = 20)
        downloader.fill("n")
        assertEquals(listOf(3, 4, 5, 20, 21, 22), store.savedChapters("n"))
        assertEquals("Chỗ đang nghe tải trước", 20, requested.first())
        assertEquals(listOf(3..5, 20..22), OfflineChapters(OfflineAmount.Chapters(2), store.savedChapters("n")).savedRanges)
    }

    @Test
    fun stopsAtLastChapterAndAtFirstUntranslatedOne() = runBlocking {
        keep(5, reading = 28)
        downloader.fill("n")
        assertEquals(listOf(28, 29, 30), store.savedChapters("n"))

        untranslated += 12
        keep(5, reading = 10)
        assertEquals(OfflineFillResult.DONE, downloader.fill("n"))
        assertEquals(listOf(10, 11), store.savedChapters("n"))
    }

    @Test
    fun savedChaptersAreUsedOnlyWhenServerIsUnreachable() = runBlocking {
        keep(2, reading = 1)
        downloader.fill("n")

        failure = IOException("mất mạng")
        assertEquals("v1-2", repository.getChapterContent("n", 2).getOrThrow().content)
        assertEquals(30, repository.getNovelDetail("n").getOrThrow().totalChapters)
        assertTrue("Chưa giữ thì vẫn báo lỗi", repository.getChapterContent("n", 9).isFailure)
        assertTrue("Bản gốc không dùng bản dịch thay", repository.getChapterContent("n", 2, "original").isFailure)

        failure = httpError(503)
        assertEquals("v1-2", repository.getChapterContent("n", 2).getOrThrow().content)
        failure = httpError(403)
        assertTrue("Mất quyền xem thì phải báo", repository.getChapterContent("n", 2).isFailure)
    }

    @Test
    fun weakSignalDoesNotBlockSavedChapter() = runTest {
        keep(1, reading = 1)
        downloader.fill("n")
        isStuck = true
        assertEquals("v1-1", repository.getChapterContent("n", 1).getOrThrow().content)
    }

    @Test
    fun editedChaptersReplaceSavedOnes() = runBlocking {
        keep(1, reading = 1)
        downloader.fill("n")

        // Đọc online thấy bản mới thì bản giữ sẵn đổi theo.
        text = "v2"
        assertEquals("v2-1", repository.getChapterContent("n", 1).getOrThrow().content)
        assertEquals("v2-1", store.chapter("n", 1)?.content)
        assertEquals("v1-2", store.chapter("n", 2)?.content)

        // Người dùng yêu cầu kiểm tra lại thì chương có số chữ khác được tải lại.
        wordCount = 11
        keep(1, reading = 1, refreshAt = System.currentTimeMillis() + 1_000L)
        downloader.fill("n")
        assertEquals("v2-2", store.chapter("n", 2)?.content)
    }

    @Test
    fun askingAgainFetchesEditsThatKeepTheWordCount() = runBlocking {
        keep(1, reading = 1)
        downloader.fill("n")
        val future = System.currentTimeMillis() + 60_000L

        // Bản dịch được sửa mà vẫn đúng số chữ cũ.
        text = "v2"
        requested.clear()
        downloader.fill("n")
        assertTrue("Chưa ai yêu cầu thì không tải lại", requested.isEmpty())
        failure = null
        keep(1, reading = 1, refreshAt = future)
        assertEquals(OfflineFillResult.DONE, downloader.fill("n"))
        assertEquals(listOf("v2-1", "v2-2"), listOf(1, 2).map { store.chapter("n", it)?.content })

        // Máy chủ tạm không còn bản đọc thì không làm mất bản đang có.
        untranslated += 2
        assertEquals(OfflineFillResult.DONE, downloader.fill("n"))
        assertEquals("v2-2", store.chapter("n", 2)?.content)
    }

    @Test
    fun aReplacedRunDeletesNothing() = runBlocking {
        keep(3, reading = 1)
        downloader.fill("n")
        val old = store.kept("n")!!

        // Người đọc nhảy xa; lượt tải cũ kết thúc sau khi lượt mới đã có chương.
        keep(3, reading = 20)
        (20..23).forEach { store.saveChapter("n", it, SavedChapter(wordCount, "x")) }
        store.dropPassedChapters(old, "a", listOf(1..4))
        assertEquals((1..4) + (20..23), store.savedChapters("n"))

        // Đổi tài khoản thì mốc cũ cũng không dùng cho kho của người khác.
        val current = store.kept("n")!!
        store.dropPassedChapters(current, "b", listOf(1..4))
        assertEquals((1..4) + (20..23), store.savedChapters("n"))
        store.dropPassedChapters(current, "a", listOf(20..23))
        assertEquals((20..23).toList(), store.savedChapters("n"))
    }

    @Test
    fun aCancelledRunStopsEvenWhenEverythingIsAlreadySaved() = runBlocking {
        keep(3, reading = 1)
        downloader.fill("n")
        keep(3, reading = 1, refreshAt = 0L)
        (20..23).forEach { chapter ->
            store.updateKept("n") { it?.copy(listeningChapter = 20) }
            store.saveChapter("n", chapter, SavedChapter(wordCount, "x"))
        }
        keep(3, reading = 1)
        var error: Throwable? = null
        val job = launch {
            coroutineContext[Job]!!.cancel()
            error = runCatching { downloader.fill("n") }.exceptionOrNull()
        }
        job.join()
        assertTrue("$error", error is CancellationException)
        assertEquals((1..4) + (20..23), store.savedChapters("n"))
    }

    @Test
    fun chaptersFetchedForOneAccountNeverReachAnother() = runBlocking {
        owner = "b"
        keep(2, reading = 1)
        owner = "a"
        keep(2, reading = 1)
        onChapter = { if (it == 2) owner = "b" }
        assertEquals(OfflineFillResult.DONE, downloader.fill("n"))
        assertTrue("Kho của người mới không nhận gì", store.savedChapters("n").isEmpty())
        owner = "a"
        assertEquals(listOf(1), store.savedChapters("n"))
    }

    /** Đổi tài khoản đúng lúc đang chờ thông tin truyện, người mới cũng giữ truyện đó: không lưu vào kho của ai. */
    @Test
    fun detailFetchedForOneAccountNeverReachesAnother() = runBlocking {
        owner = "b"
        keep(2, reading = 1)
        owner = "a"
        keep(2, reading = 1)
        onDetail = { owner = "b" }

        assertEquals(OfflineFillResult.DONE, downloader.fill("n"))
        assertNull(store.detail("n", "b"))
        assertNull(store.detail("n", "a"))
        assertTrue(requested.isEmpty())

        // Mở màn chi tiết truyện cũng đi qua kho này.
        owner = "a"
        onDetail = {}
        downloader.fill("n")
        val savedAt = store.detail("n", "a")
        wordCount = 99
        onDetail = { owner = "b" }
        repository.getNovelDetail("n").getOrThrow()
        assertNull(store.detail("n", "b"))
        assertEquals(savedAt, store.detail("n", "a"))
    }

    /** Đổi tài khoản giữa lúc đang xóa chương đã qua: chỉ xóa trong kho của người bắt đầu lượt tải. */
    @Test
    fun cleaningNeverTouchesTheNextAccount() = runBlocking {
        listOf("b", "a").forEach { account ->
            owner = account
            keep(3, reading = 1)
            downloader.fill("n")
        }
        val kept = store.kept("n")!!
        var reads = 0
        // Đổi ngay sau lần kiểm tra chủ đầu tiên của lượt dọn.
        onOwnerRead = { if (++reads == 1) owner = "b" }
        store.dropPassedChapters(kept, "a", listOf(20..23))
        onOwnerRead = {}

        assertEquals("b", owner)
        assertEquals((1..4).toList(), store.savedChapters("n", "b"))
        assertTrue(store.savedChapters("n", "a").isEmpty())
    }

    @Test
    fun retriesWhenUnreachableAndKeepsWhatItHas() = runBlocking {
        failure = IOException("mất mạng")
        keep(2, reading = 1)
        assertEquals(OfflineFillResult.RETRY, downloader.fill("n"))
        failure = httpError(403)
        assertEquals(OfflineFillResult.FAILED, downloader.fill("n"))
        failure = null
        downloader.fill("n")
        failure = IOException("mất mạng")
        keep(2, reading = 3)
        assertEquals(OfflineFillResult.RETRY, downloader.fill("n"))
        assertEquals(listOf(1, 2, 3), store.savedChapters("n"))
    }

    @Test
    fun accountsAreSeparateAndTurningOffDeletesEverything() = runBlocking {
        keep(1, reading = 1)
        downloader.fill("n")
        assertEquals(listOf("n"), store.novels().map { it.novelId })

        owner = "b"
        assertNull(store.kept("n"))
        assertNull(store.chapter("n", 1))
        assertTrue(store.novels().isEmpty())

        owner = "a"
        store.remove("n")
        assertNull(store.kept("n"))
        assertTrue(folder.root.walkTopDown().none { it.isFile })
        // Lượt tải còn dở không được tạo lại dữ liệu vừa xóa.
        store.saveChapter("n", 1, SavedChapter(1, "x"))
        assertTrue(folder.root.walkTopDown().none { it.isFile })
    }

    @Test
    fun brokenFileIsTreatedAsMissing() = runBlocking {
        keep(1, reading = 1)
        downloader.fill("n")
        folder.root.walkTopDown().single { it.name == "1.chapter" }.writeText("{hỏng")
        assertNull(store.chapter("n", 1))
        requested.clear()
        downloader.fill("n")
        assertEquals(listOf(1), requested)
    }

    /** Mỗi chương nghe được khoảng 6 phút ở tốc độ 1.0. */
    private fun useLongChapters() {
        text = "a".repeat(7_500)
    }

    private fun keepTime(minutes: Int, reading: Int, listening: Int? = null) =
        store.updateKept("n") { KeptNovel("n", 0, reading, listening, minutes = minutes) }

    @Test
    fun downloadsUntilThereIsEnoughToListenTo() = runBlocking {
        useLongChapters()
        keepTime(30, reading = 3)
        assertEquals(OfflineFillResult.DONE, downloader.fill("n"))
        val saved = store.savedChapters("n")
        assertEquals("Chương đang nghe không tính vào giờ cần giữ", (3..8).toList(), saved)
        val afterCurrent = store.offlineListening("n", 4, 0, ListeningPace()).durationMs
        assertTrue(afterCurrent >= 30 * 60_000L)

        // Nghe nhanh gấp đôi thì cần gấp đôi số chương; chậm lại thì bỏ phần dư.
        downloader.fill("n", ListeningPace(2f))
        assertEquals((3..13).toList(), store.savedChapters("n"))
        downloader.fill("n")
        assertEquals((3..8).toList(), store.savedChapters("n"))

        requested.clear()
        keepTime(30, reading = 3, listening = 20)
        downloader.fill("n")
        assertEquals((20..25).toList(), requested)
        assertEquals((3..8) + (20..25), store.savedChapters("n"))
    }

    @Test
    fun timeModeStopsAtUntranslatedChapterAndAtTheEnd() = runBlocking {
        useLongChapters()
        untranslated += 5
        keepTime(300, reading = 3)
        assertEquals(OfflineFillResult.DONE, downloader.fill("n"))
        assertEquals(listOf(3, 4), store.savedChapters("n"))
        keepTime(300, reading = 28)
        downloader.fill("n")
        assertEquals(listOf(28, 29, 30), store.savedChapters("n"))
    }

    @Test
    fun listeningTimeEndsAtTheFirstMissingChapter() = runBlocking {
        useLongChapters()
        keep(6, reading = 3)
        downloader.fill("n")
        val pace = ListeningPace()
        val whole = store.offlineListening("n", 3, 0, pace)
        assertEquals(9, whole.untilChapter)
        assertTrue("Chỉ còn phần sau đoạn đang nghe", store.offlineListening("n", 3, 1, pace).durationMs < whole.durationMs)

        folder.root.walkTopDown().single { it.name == "6.chapter" }.delete()
        val cut = store.offlineListening("n", 3, 0, pace)
        assertEquals(5, cut.untilChapter)
        assertEquals(whole.durationMs * 3 / 7.0, cut.durationMs.toDouble(), 5.0)

        folder.root.walkTopDown().single { it.name == "3.chapter" }.delete()
        assertEquals(OfflineListening(3, 2, 0L), store.offlineListening("n", 3, 0, pace))
    }
}
