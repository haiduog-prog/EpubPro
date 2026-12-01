package com.epubpro.core.storage.worker

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * Lấy cookie của WebView (ví dụ sau khi vượt màn hình xác minh) theo đúng từng URL được gọi.
 *
 * OkHttp hỏi lại jar ở mỗi lần redirect, nên cookie của một site không bị gửi sang host khác như khi gắn header
 * `Cookie` thủ công; [CookieManager] cũng tự loại cookie `Secure` với URL http.
 */
internal object WebViewCookieJar : CookieJar {
    /**
     * Cookie của WebView áp dụng cho URL.
     *
     * @param url URL sắp gọi.
     * @return Danh sách cookie, rỗng nếu không có hoặc thiết bị không có WebView.
     */
    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        parseCookieHeader(runCatching { CookieManager.getInstance().getCookie(url.toString()) }.getOrNull(), url.host)

    /**
     * Không ghi cookie: phiên của site do WebView quản lý.
     *
     * @param url URL đã gọi.
     * @param cookies Cookie máy chủ trả về.
     */
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
}

/**
 * Tách chuỗi cookie dạng `a=1; b=2` thành các cookie gắn với một host.
 *
 * @param header Chuỗi cookie, có thể null.
 * @param host Host của request.
 * @return Các cookie hợp lệ.
 */
internal fun parseCookieHeader(header: String?, host: String): List<Cookie> =
    header.orEmpty().split(';').mapNotNull { part ->
        val name = part.substringBefore('=', "").trim()
        if (name.isEmpty()) return@mapNotNull null
        runCatching {
            Cookie.Builder().name(name).value(part.substringAfter('=').trim()).hostOnlyDomain(host).build()
        }.getOrNull()
    }
