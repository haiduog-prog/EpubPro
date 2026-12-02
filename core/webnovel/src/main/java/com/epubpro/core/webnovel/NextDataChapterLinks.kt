package com.epubpro.core.webnovel

import java.net.URI
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document

/**
 * Đọc chương trước/sau từ dữ liệu trang của site dựng bằng Next.js (`<script id="__NEXT_DATA__">`).
 *
 * Các site này thường vẽ nút chuyển chương bằng `<button>` nên không có liên kết để dò. URL chương được dựng lại từ
 * route của trang (ví dụ `/chapter/[slug]`) và `slug` của chương kề. Dữ liệu chỉ được dùng khi slug của trang khớp
 * URL đang mở: sau khi chuyển trang phía client, `__NEXT_DATA__` vẫn là của trang nạp đầu tiên.
 */
internal object NextDataChapterLinks {
    private val nextKeys = listOf("chapterRight", "nextChapter", "next_chapter", "chapterNext")
    private val previousKeys = listOf("chapterLeft", "prevChapter", "previousChapter", "prev_chapter", "chapterPrev")
    private val dynamicSegment = Regex("\\[([A-Za-z_][A-Za-z0-9_]*)]")

    /**
     * Tìm URL chương trước và sau trong dữ liệu Next.js của trang.
     *
     * @param document Tài liệu HTML của trang chương.
     * @param pageUri URI trang hiện tại.
     * @return Cặp (chương sau, chương trước) dạng URL tuyệt đối; null từng phần khi không có, hoặc null nếu trang
     *         không có dữ liệu Next.js dùng được.
     */
    fun find(document: Document, pageUri: URI): Pair<String?, String?>? {
        val json = document.selectFirst("script#__NEXT_DATA__")?.data()?.takeIf { it.isNotBlank() } ?: return null
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val route = root.optString("page")
        val param = dynamicSegment.findAll(route).singleOrNull()?.groupValues?.get(1) ?: return null
        val props = root.optJSONObject("props")?.optJSONObject("pageProps") ?: return null
        val current = root.optJSONObject("query")?.text(param) ?: props.text(param) ?: return null
        val currentPath = pathOf(route, param, current) ?: return null
        if (currentPath != pageUri.path?.trimEnd('/')) return null

        fun link(keys: List<String>): String? = keys.firstNotNullOfOrNull { key -> slugOf(props.opt(key)) }
            ?.let { slug -> pathOf(route, param, slug) }
            ?.let { path -> URI(pageUri.scheme, pageUri.authority, path, null, null).toASCIIString() }
        return link(nextKeys) to link(previousKeys)
    }

    /**
     * Dựng đường dẫn chương từ route Next.js.
     *
     * @param route Route có đúng một đoạn động.
     * @param param Tên đoạn động.
     * @param value Giá trị thay vào.
     * @return Đường dẫn đã giải mã, không có `/` cuối; null nếu giá trị chứa `/`.
     */
    private fun pathOf(route: String, param: String, value: String): String? =
        value.takeIf { '/' !in it }?.let { route.replace("[$param]", it).trimEnd('/') }

    /**
     * Lấy slug của chương kề, chấp nhận object `{slug}` hoặc mảng một phần tử.
     *
     * @param value Giá trị trong `pageProps`.
     * @return Slug, hoặc null nếu không có.
     */
    private fun slugOf(value: Any?): String? = when (value) {
        is JSONObject -> value.text("slug")
        is JSONArray -> slugOf(value.opt(0))
        else -> null
    }

    /**
     * Đọc trường chuỗi khác rỗng.
     *
     * @receiver Đối tượng JSON.
     * @param name Tên trường.
     * @return Chuỗi, hoặc null nếu thiếu, rỗng hoặc là `null`.
     */
    private fun JSONObject.text(name: String): String? =
        if (isNull(name)) null else optString(name).trim().takeIf { it.isNotEmpty() }
}
