package com.epubpro.core.storage.network

import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.ServerPreferencesManager
import com.epubpro.domain.model.OnlineNovelKind
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

class OnlineLibraryNetworkTest {
    /** Kiểm tra ba loại truyện và tránh gắn nhãn sai khi máy chủ cũ thiếu dữ liệu. */
    @Test
    fun mapsKnownKindsAndSkipsMissingOrUnknownKinds() = runTest {
        val api = mock<OnlineNovelApiService>()
        val kinds = listOf("translated", "convert", "AI-Convert", "ai_convert", null, "unknown")
        whenever(api.getNovels()).thenReturn(kinds.mapIndexed { index, kind ->
            NovelSummaryDto(index.toString(), "A", author = "", kind = kind)
        })
        val repository = OnlineNovelRepositoryImpl(mock(), api, mock(), mock(), mock(), mock())
        assertEquals(
            listOf(OnlineNovelKind.TRANSLATED, OnlineNovelKind.CONVERT, OnlineNovelKind.AI_CONVERT,
                OnlineNovelKind.AI_CONVERT, null, null),
            repository.getNovels().getOrThrow().map { it.kind }
        )
    }

    /** Server trả thẳng chương vừa dịch; thân phản hồi lạ phải thành lỗi, không được coi là đã dịch. */
    @Test
    fun translateReadsChapterReturnedByServer() = runTest {
        val api = mock<OnlineNovelApiService>()
        val repository = OnlineNovelRepositoryImpl(mock(), api, mock(), mock(), mock(), mock())
        fun reply(json: String) = com.google.gson.Gson().fromJson(json, ChapterSummaryDto::class.java)

        whenever(api.translateChapter("n", 3, "k", "gemini", "m")).thenReturn(
            reply("""{"chapter_index":3,"chapter_id":"ch_0003","chapter_title":"Hồi ba","status":"completed","word_count":900}""")
        )
        val chapter = repository.translateChapter("n", 3, "k", "gemini", "m").getOrThrow()
        assertEquals("Hồi ba", chapter.chapterTitle)
        assertEquals(true, chapter.isTranslated)

        whenever(api.translateChapter("n", 3, "k", "gemini", "m")).thenReturn(reply("""{"translated_text":"..."}"""))
        assertEquals(true, repository.translateChapter("n", 3, "k", "gemini", "m").isFailure)
    }

    /**
     * Kiểm tra lỗi HTTP có hướng xử lý riêng, kể cả khi làm mới danh sách đang hiển thị.
     */
    @Test
    fun libraryHttpFailuresAreDistinctFromOfflineErrors() {
        val cases = mapOf(
            401 to R.string.online_library_login_required,
            403 to R.string.online_library_access_denied,
            404 to R.string.online_library_not_found,
            503 to R.string.online_library_server_unavailable
        )
        cases.forEach { (code, expected) ->
            val error = HttpException(Response.error<Unit>(code, "".toResponseBody()))
            assertEquals(expected, onlineLibraryLoadErrorRes(error, hasContent = false))
            assertEquals(expected, onlineLibraryLoadErrorRes(error, hasContent = true))
        }
        assertEquals(R.string.online_library_load_failed, onlineLibraryLoadErrorRes(IOException(), false))
        assertEquals(R.string.online_library_refresh_failed, onlineLibraryLoadErrorRes(IOException(), true))
    }

    /** Mở truyện hoặc chương lỗi thì báo theo lý do, không bao giờ dùng câu lỗi thô của thư viện mạng. */
    @Test
    fun novelRequestFailuresMapToReadableMessages() {
        val fallback = R.string.online_chapter_load_error
        val cases = mapOf(
            401 to R.string.online_download_error_session_expired,
            403 to R.string.online_library_access_denied,
            404 to R.string.online_novel_not_found,
            429 to R.string.online_novel_server_unavailable,
            502 to R.string.online_novel_server_unavailable,
            400 to fallback
        )
        cases.forEach { (code, expected) ->
            val error = HttpException(Response.error<Unit>(code, "".toResponseBody()))
            assertEquals(expected, onlineNovelErrorRes(error, fallback))
        }
        assertEquals(R.string.online_download_error_timeout, onlineNovelErrorRes(java.net.SocketTimeoutException(), fallback))
        assertEquals(R.string.online_download_error_network, onlineNovelErrorRes(IOException("Unable to resolve host"), fallback))
        assertEquals(fallback, onlineNovelErrorRes(IllegalStateException("raw"), fallback))
    }

    /**
     * Kiểm tra URL ảnh bìa riêng của Reader dùng máy chủ hiện tại và giữ tham số phiên bản.
     */
    @Test
    fun readerCoversUseServerOriginForListAndDetail() = runTest {
        val api = mock<OnlineNovelApiService>()
        val server = mock<ServerPreferencesManager>()
        whenever(server.getBaseUrl()).thenReturn("https://reader.example/api/v1/")
        whenever(server.getServerOrigin("https://reader.example/api/v1/")).thenReturn("https://reader.example")
        val path = "/api/v1/reader/books/gdrive-test/cover?v=99"
        val external = "https://covers.example/book.jpg"
        whenever(api.getNovels()).thenReturn(
            listOf(
                NovelSummaryDto("gdrive-test", "A", author = "", coverUrl = path),
                NovelSummaryDto("other", "B", author = "", coverUrl = external)
            )
        )
        whenever(api.getNovelDetail("gdrive-test")).thenReturn(
            NovelDetailDto("gdrive-test", "A", author = "", coverUrl = path)
        )
        val repository = OnlineNovelRepositoryImpl(mock(), api, mock(), mock(), server, mock())
        val novels = repository.getNovels().getOrThrow()
        assertEquals("https://reader.example$path", novels.first().coverUrl)
        assertEquals(external, novels.last().coverUrl)
        assertEquals(novels.first().coverUrl, repository.getNovelDetail("gdrive-test").getOrThrow().coverUrl)
    }
}
