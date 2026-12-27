package com.epubpro.core.reader.bridge

import android.util.Log
import android.webkit.JavascriptInterface

class ReaderJsBridge(
    private val onCfiChangedListener: (cfi: String, loadGeneration: Int) -> Unit,
    private val onPageTappedListener: () -> Unit,
    private val onPageChangedListener: (
        currentPage: Int,
        totalPages: Int,
        firstVisibleChunkIndex: Int,
        loadGeneration: Int
    ) -> Unit = { _, _, _, _ -> },
    private val onNextChapterListener: () -> Unit = {},
    private val onPreviousChapterListener: () -> Unit = {},
    private val onNextChapterPrefetchListener: () -> Unit = {},
    private val onPreviousChapterPrefetchListener: () -> Unit = {},
    private val onAdjacentChapterCommittedListener: (direction: Int) -> Unit = {},
    private val onReaderLayoutReadyListener: (loadGeneration: Int) -> Unit = {},
    private val onHighlightTappedListener: (highlightId: String) -> Unit = {},
    private val onLinkTappedListener: (href: String) -> Unit = {},
    private val onAutoScrollFinishedListener: () -> Unit = {}
) {
    /**
     * Báo người đọc vừa chạm vào một liên kết `<a href="...">` trong trang sách.
     *
     * @param href Giá trị thuộc tính `href` thô của liên kết.
     */
    @JavascriptInterface
    fun onLinkTapped(href: String) {
        onLinkTappedListener(href)
    }

    /**
     * Báo người đọc vừa chạm vào một đoạn đã tô.
     *
     * @param highlightId ID đoạn đã tô.
     */
    @JavascriptInterface
    fun onHighlightTapped(highlightId: String) {
        onHighlightTappedListener(highlightId)
    }

    /**
     * Nhận vị trí đọc hiện tại từ trang.
     *
     * @param cfi Locator của đoạn đầu trang.
     * @param loadGeneration Mã document đang báo, để bỏ báo cáo của trang đã bị thay.
     */
    @JavascriptInterface
    fun onCfiChanged(cfi: String, loadGeneration: Int) {
        onCfiChangedListener(cfi, loadGeneration)
    }

    /** Báo tự cuộn đã đi hết chương cuối và không còn chương sau. */
    @JavascriptInterface
    fun onAutoScrollFinished() {
        onAutoScrollFinishedListener()
    }

    @JavascriptInterface
    fun onPageTapped() {
        onPageTappedListener()
    }

    /**
     * Nhận số trang và đoạn đầu trang từ trang đang hiển thị.
     *
     * @param currentPage Trang hiện tại, tính từ 1.
     * @param totalPages Tổng số trang của chương.
     * @param firstVisibleChunkIndex Chỉ số đoạn đầu trang.
     * @param loadGeneration Mã document đang báo, để bỏ báo cáo của trang đã bị thay.
     */
    @JavascriptInterface
    fun onPageChanged(currentPage: Int, totalPages: Int, firstVisibleChunkIndex: Int, loadGeneration: Int) {
        onPageChangedListener(currentPage, totalPages, firstVisibleChunkIndex, loadGeneration)
    }

    @JavascriptInterface
    fun onNextChapterRequested() {
        onNextChapterListener()
    }

    @JavascriptInterface
    fun onPreviousChapterRequested() {
        onPreviousChapterListener()
    }

    /**
     * Báo trước rằng người dùng đã commit gesture sang chương kế tiếp để chuẩn bị cache.
     */
    @JavascriptInterface
    fun onNextChapterPrefetchRequested() {
        onNextChapterPrefetchListener()
    }

    /**
     * Báo trước rằng người dùng đã commit gesture về chương trước để chuẩn bị cache.
     */
    @JavascriptInterface
    fun onPreviousChapterPrefetchRequested() {
        onPreviousChapterPrefetchListener()
    }

    /**
     * Báo cho Android rằng nội dung chương kề đã được thay trực tiếp trong DOM hiện tại.
     *
     * @param direction Hướng chuyển chương: 1 là chương kế tiếp, -1 là chương trước đó.
     */
    @JavascriptInterface
    fun onAdjacentChapterCommitted(direction: Int) {
        onAdjacentChapterCommittedListener(direction)
    }

    @JavascriptInterface
    fun onReaderLayoutReady(loadGeneration: Int) {
        onReaderLayoutReadyListener(loadGeneration)
    }

    @JavascriptInterface
    fun onDebugLog(tag: String, message: String) {
        Log.d("EpubPro_JS_$tag", message)
    }
}
