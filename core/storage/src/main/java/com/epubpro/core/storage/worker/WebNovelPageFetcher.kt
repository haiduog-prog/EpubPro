package com.epubpro.core.storage.worker

import com.epubpro.core.webnovel.HtmlCharsetDecoder
import com.epubpro.core.webnovel.WebFetchException
import com.epubpro.core.webnovel.WebNovelUrls
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

private const val MAX_PAGE_BYTES = 5L * 1024L * 1024L
private const val INVALID_URL_STATUS = 400

/**
 * Tải HTML của một URL bằng HTTP client an toàn dùng chung, giới hạn dung lượng và giải mã đúng charset.
 *
 * @param url URL cần tải.
 * @param userAgent User-Agent của request.
 * @return HTML.
 * @throws WebFetchException Khi mạng lỗi, mã HTTP không thành công hoặc trang quá lớn.
 */
internal suspend fun fetchWebNovelPage(url: String, userAgent: String): String = withContext(Dispatchers.IO) {
    // URL lấy từ trang lạ có thể hợp lệ với java.net.URI nhưng bị OkHttp từ chối.
    val httpUrl = WebNovelUrls.withCurrentHost(url).toHttpUrlOrNull() ?: throw WebFetchException(INVALID_URL_STATUS, "Invalid URL")
    val request = Request.Builder()
        .url(httpUrl)
        .header("User-Agent", userAgent)
        .header("Accept", "text/html,application/xhtml+xml")
        .header("Accept-Language", "vi,en;q=0.8,zh;q=0.6")
        .build()
    try {
        WebNovelDownloadWorker.httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val retryAfterMs = response.header("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(0L, 3600L)?.times(1000L)
                throw WebFetchException(response.code, "HTTP ${response.code}", retryAfterMs)
            }
            val body = response.body ?: throw WebFetchException(response.code, "Empty body")
            if (body.contentLength() > MAX_PAGE_BYTES) throw WebFetchException(response.code, "Page too large")
            val bytes = body.source().use { source ->
                source.request(MAX_PAGE_BYTES + 1)
                if (source.buffer.size > MAX_PAGE_BYTES) throw WebFetchException(response.code, "Page too large")
                source.buffer.readByteArray()
            }
            HtmlCharsetDecoder.decode(bytes, response.header("Content-Type"))
        }
    } catch (error: IOException) {
        if (error is WebFetchException) throw error
        // Địa chỉ bị chặn là lỗi vĩnh viễn: dùng mã 403 để crawler không thử lại.
        if (error.message == WebNovelDownloadWorker.BLOCKED_MESSAGE) throw WebFetchException(WebNovelDownloadWorker.BLOCKED_STATUS, WebNovelDownloadWorker.BLOCKED_MESSAGE)
        throw WebFetchException(null, error.javaClass.simpleName)
    }
}
