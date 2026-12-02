package com.epubpro.core.storage.worker

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.epubpro.core.webnovel.WebFetchException
import com.epubpro.core.webnovel.WebNovelUrls
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * Mở một trang bằng WebView không hiển thị và lấy HTML sau khi JavaScript đã chạy, cho các trang không trả nội dung
 * khi gọi trực tiếp. Dùng cookie của trình duyệt tích hợp, mỗi lần một trang, đúng lúc người đọc cần.
 *
 * Không tương tác với trang và không xử lý màn hình xác minh: trang đòi xác minh sẽ không có nội dung chương và
 * caller phải mở trình duyệt để người dùng tự xác minh.
 */
@Singleton
class WebViewPageLoader @Inject constructor(
    @ApplicationContext private val context: Context
) {
    /**
     * Nạp trang và chờ tới khi nội dung đạt yêu cầu hoặc hết thời gian.
     *
     * @param url URL http(s).
     * @param isReady Kiểm tra HTML đã đủ nội dung cần lấy; chạy trên luồng nền.
     * @return HTML cuối cùng lấy được, kể cả khi chưa đạt yêu cầu.
     * @throws WebFetchException Nếu URL không hợp lệ, thiết bị không có WebView hoặc trang không nạp được.
     */
    suspend fun load(url: String, isReady: (html: String) -> Boolean): String = withContext(Dispatchers.Main) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) throw WebFetchException(400, "Invalid URL")
        val state = PageState()
        val webView = try {
            createWebView(state)
        } catch (error: Exception) {
            throw WebFetchException(null, "WebView unavailable: ${error.javaClass.simpleName}")
        }
        try {
            webView.loadUrl(WebNovelUrls.withCurrentHost(url))
            var html = ""
            var readyPolls = 0
            repeat(MAX_POLLS) {
                delay(POLL_INTERVAL_MS)
                if (state.rendererGone) throw WebFetchException(null, "Renderer gone")
                html = readHtml(webView)
                if (html.isNotBlank() && withContext(Dispatchers.Default) { isReady(html) }) {
                    // Chờ thêm một nhịp để nút chương sau kịp hiện.
                    if (++readyPolls >= READY_POLLS) return@withContext html
                }
            }
            html.ifBlank { throw WebFetchException(null, "Empty page") }
        } finally {
            webView.stopLoading()
            webView.destroy()
        }
    }

    /**
     * Đọc HTML hiện tại của trang.
     *
     * @param webView WebView đang nạp.
     * @return HTML, rỗng nếu chưa có.
     */
    private suspend fun readHtml(webView: WebView): String = suspendCancellableCoroutine { continuation ->
        webView.evaluateJavascript("document.documentElement ? document.documentElement.outerHTML : ''") { encoded ->
            // Kết quả là chuỗi JSON; bọc trong mảng để giải mã escape.
            val html = runCatching { JSONArray("[$encoded]").optString(0) }.getOrNull().orEmpty()
            if (continuation.isActive) continuation.resume(html)
        }
    }

    /**
     * Tạo WebView cô lập: không bridge, không truy cập file, không tải ảnh, chỉ điều hướng http(s).
     *
     * @param state Trạng thái trang để báo tiến trình hiển thị bị dừng.
     * @return WebView.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(state: PageState): WebView = WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkImage = true
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url?.scheme?.lowercase()
                return scheme != "http" && scheme != "https"
            }

            /** Trả về true để chỉ dừng lần nạp này, không dừng cả ứng dụng. */
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                state.rendererGone = true
                return true
            }
        }
        // WebView không gắn vào giao diện vẫn cần kích thước để trang dàn bố cục.
        measure(
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY)
        )
        layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
    }

    /** Trạng thái một lần nạp trang; chỉ dùng trên luồng giao diện. */
    private class PageState {
        var rendererGone = false
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1_000L
        const val MAX_POLLS = 20
        const val READY_POLLS = 2
        const val VIEWPORT_WIDTH = 1080
        const val VIEWPORT_HEIGHT = 1920
    }
}
