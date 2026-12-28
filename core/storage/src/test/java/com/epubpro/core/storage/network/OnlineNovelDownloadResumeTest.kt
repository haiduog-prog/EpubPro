package com.epubpro.core.storage.network

import android.content.Context
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.domain.model.DownloadState
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import retrofit2.Response
import java.io.IOException
import java.io.InputStream

/** Kiểm thử tải tiếp EPUB: chỉ nối phần còn lại khi file trên server vẫn là phiên bản đã tải dở. */
class OnlineNovelDownloadResumeTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val requestedRanges = mutableListOf<String?>()
    private var serverContent = "AAAABBBB"
    private var serverETag: String? = "\"v1\""
    private var failAfterBytes: Int? = null

    private val storage by lazy {
        EpubStorageManager(mock<Context>().also { whenever(it.filesDir).thenReturn(folder.root) })
    }
    private val repository by lazy {
        val api = mock<OnlineNovelApiService>()
        runBlocking {
            whenever(api.downloadEpub(any(), anyOrNull())).doSuspendableAnswer { serve(it.getArgument(1)) }
        }
        OnlineNovelRepositoryImpl(
            mock<Context>().also { whenever(it.getString(any())).thenReturn("lỗi") }, api, mock(), storage, mock(), mock()
        )
    }

    /**
     * Giả lập server hỗ trợ `Range`.
     *
     * @param range Header `Range` nhận được, null khi tải từ đầu.
     * @return Phản hồi 200 hoặc 206 với nội dung hiện tại của server.
     */
    private fun serve(range: String?): Response<ResponseBody> {
        requestedRanges += range
        val offset = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
        val bytes = serverContent.substring(offset).toByteArray()
        val raw = okhttp3.Response.Builder()
            .request(Request.Builder().url("https://example.com/a.epub").build())
            .protocol(Protocol.HTTP_1_1)
            .code(if (range == null) 200 else 206)
            .message("OK")
        serverETag?.let { raw.header("ETag", it) }
        if (range != null) {
            raw.header("Content-Range", "bytes $offset-${serverContent.length - 1}/${serverContent.length}")
        }
        val limit = failAfterBytes
        val body = if (limit == null) bytes.toResponseBody() else mock<ResponseBody>().also {
            whenever(it.contentLength()).thenReturn(bytes.size.toLong())
            whenever(it.byteStream()).thenReturn(BrokenStream(bytes.copyOf(limit)))
        }
        return Response.success(body, raw.build())
    }

    /** Luồng trả hết [data] rồi báo mất mạng. */
    private class BrokenStream(private val data: ByteArray) : InputStream() {
        private var position = 0
        override fun read(): Int = if (position < data.size) data[position++].toInt() else throw IOException("mất mạng")
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= data.size) throw IOException("mất mạng")
            val count = minOf(length, data.size - position)
            data.copyInto(buffer, offset, position, position + count)
            position += count
            return count
        }
    }

    /**
     * Chạy một lần tải.
     *
     * @return Trạng thái cuối cùng.
     */
    private fun download(): DownloadState = runBlocking { repository.downloadEpub("n1", "a.epub", null).toList().last() }

    /** Nội dung file tải tạm hiện tại. */
    private fun partial(): String = storage.getOnlineDownloadFiles("n1").temporary.readText()

    @Test
    fun resumesWhenServerFileIsUnchanged() {
        failAfterBytes = 4
        assertTrue(download() is DownloadState.Error)
        failAfterBytes = null

        assertTrue(download() is DownloadState.Success)

        assertEquals("AAAABBBB", partial())
        assertEquals(listOf(null, "bytes=4-"), requestedRanges)
    }

    @Test
    fun restartsWhenServerFileChangedBetweenAttempts() {
        failAfterBytes = 4
        download()
        failAfterBytes = null
        serverContent = "XXXXYYYY"
        serverETag = "\"v2\""

        assertTrue(download() is DownloadState.Success)

        assertEquals("XXXXYYYY", partial())
        assertEquals(listOf(null, "bytes=4-", null), requestedRanges)
    }

    @Test
    fun detectsChangedSizeWhenServerSendsNoETag() {
        serverETag = null
        failAfterBytes = 4
        download()
        failAfterBytes = null
        serverContent = "XXXXYYYYZZ"

        assertTrue(download() is DownloadState.Success)

        assertEquals("XXXXYYYYZZ", partial())
    }

    /** Server chưa có file mới thì báo đúng lý do: đang dựng, hoặc cần dựng lại. */
    @Test
    fun explainsWhyServerHasNoFreshEpub() {
        fun messageFor(errorBody: String): String {
            val api = mock<OnlineNovelApiService>()
            runBlocking {
                whenever(api.downloadEpub(any(), anyOrNull())).thenReturn(Response.error(409, errorBody.toResponseBody()))
            }
            val context = mock<Context>()
            whenever(context.getString(R.string.online_download_error_building)).thenReturn("đang dựng")
            whenever(context.getString(R.string.online_download_error_outdated)).thenReturn("cần dựng lại")
            val state = runBlocking {
                OnlineNovelRepositoryImpl(context, api, mock(), storage, mock(), mock()).downloadEpub("n2", "a.epub", null).toList().last()
            }
            return (state as DownloadState.Error).message
        }

        assertEquals("đang dựng", messageFor("""{"detail":{"message":"...","job_id":"j1"}}"""))
        assertEquals("cần dựng lại", messageFor("""{"detail":{"message":"...","job_id":null}}"""))
        assertEquals("cần dựng lại", messageFor("<html>"))
    }

    @Test
    fun resumesPartialFileLeftByOlderAppVersion() {
        storage.getOnlineDownloadFiles("n1").temporary.writeText("AAAA")

        assertTrue(download() is DownloadState.Success)

        assertEquals("AAAABBBB", partial())
        assertEquals(listOf<String?>("bytes=4-"), requestedRanges)
    }
}
