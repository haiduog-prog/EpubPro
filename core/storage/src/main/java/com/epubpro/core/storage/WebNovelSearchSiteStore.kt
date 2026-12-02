package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.core.webnovel.WebNovelUrls
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONArray
import org.json.JSONObject

/**
 * Trang web dùng để tìm truyện.
 *
 * @property baseUrl URL trang chủ.
 * @property template Mẫu URL tìm kiếm, null nếu chưa dò được ô tìm kiếm.
 * @property enabled Có được dùng khi tìm không.
 */
data class WebSearchSite(
    val baseUrl: String,
    val template: String? = null,
    val enabled: Boolean = true
) {
    /** Tên miền đã bỏ `www.`, dùng làm tên hiển thị và khóa định danh. */
    val host: String get() = WebNovelUrls.siteOf(baseUrl).orEmpty()
}

/**
 * Lưu danh sách trang web tìm truyện người dùng chọn.
 */
@Singleton
class WebNovelSearchSiteStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("web_novel_search_sites", Context.MODE_PRIVATE)

    /**
     * Đọc danh sách trang; lần đầu trả về các trang mặc định.
     *
     * @return Các trang theo thứ tự hiển thị.
     */
    @Synchronized
    fun getSites(): List<WebSearchSite> {
        val json = prefs.getString(KEY_SITES, null) ?: return DEFAULT_SITES
        val saved = runCatching {
            val array = JSONArray(json)
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                WebSearchSite(
                    baseUrl = item.getString("base"),
                    template = item.optString("template").takeIf { it.isNotBlank() },
                    enabled = item.optBoolean("enabled", true)
                )
            }
        }.getOrDefault(DEFAULT_SITES)
        // Nguồn mặc định thêm ở bản cập nhật sau cũng hiện với người dùng cũ, trừ nguồn họ đã xóa.
        val excluded = saved.mapTo(mutableSetOf()) { it.host } + removedHosts()
        return saved + DEFAULT_SITES.filter { it.host !in excluded }
    }

    /**
     * Thêm trang mới hoặc cập nhật trang cùng tên miền.
     *
     * @param site Trang cần ghi.
     */
    @Synchronized
    fun put(site: WebSearchSite) {
        val sites = getSites()
        save(if (sites.any { it.host == site.host }) sites.map { if (it.host == site.host) site else it } else sites + site)
    }

    /**
     * Chuyển trang sang tên miền mới khi site đổi địa chỉ; giữ vị trí và trạng thái bật/tắt.
     *
     * @param fromHost Tên miền cũ.
     * @param toHost Tên miền mới.
     */
    @Synchronized
    fun replaceHost(fromHost: String, toHost: String) {
        val moved = getSites().map { site ->
            site.copy(
                baseUrl = WebNovelUrls.replaceHost(site.baseUrl, fromHost, toHost),
                template = site.template?.let { WebNovelUrls.replaceHost(it, fromHost, toHost) }
            )
        }
        save(moved.distinctBy { it.host })
    }

    /**
     * Xóa một trang khỏi danh sách và không tự thêm lại từ các truyện đã lưu.
     *
     * @param host Tên miền.
     */
    @Synchronized
    fun remove(host: String) {
        prefs.edit().putStringSet(KEY_REMOVED, removedHosts() + host).apply()
        save(getSites().filterNot { it.host == host })
    }

    /**
     * Thêm các trang mà người dùng đã lưu truyện, trừ trang đã bị xóa khỏi danh sách.
     *
     * @param urls URL chương của các truyện đã lưu.
     */
    @Synchronized
    fun addFromSavedNovels(urls: List<String>) {
        val sites = getSites()
        val excluded = sites.mapTo(mutableSetOf()) { it.host } + removedHosts()
        val added = urls.mapNotNull(::homeOf).map { WebSearchSite(it) }.distinctBy { it.host }
            .filter { it.host.isNotEmpty() && it.host !in excluded }
        if (added.isNotEmpty()) save(sites + added)
    }

    /**
     * Rút gọn URL về trang chủ.
     *
     * @param url URL bất kỳ; thiếu scheme thì dùng `https`.
     * @return URL trang chủ, hoặc null nếu không hợp lệ.
     */
    fun homeOf(url: String): String? {
        val text = url.trim().let { if ("://" in it) it else "https://$it" }
        val uri = runCatching { java.net.URI(text) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return null
        val host = uri.host?.takeIf { '.' in it } ?: return null
        return "$scheme://${host.lowercase()}/"
    }

    /**
     * Tên miền người dùng đã xóa.
     *
     * @return Tập tên miền.
     */
    private fun removedHosts(): Set<String> = prefs.getStringSet(KEY_REMOVED, null).orEmpty()

    /**
     * Ghi danh sách trang.
     *
     * @param sites Danh sách mới.
     */
    private fun save(sites: List<WebSearchSite>) {
        val array = JSONArray()
        sites.forEach { site ->
            array.put(JSONObject().put("base", site.baseUrl).put("template", site.template.orEmpty()).put("enabled", site.enabled))
        }
        prefs.edit().putString(KEY_SITES, array.toString()).apply()
    }

    private companion object {
        const val KEY_SITES = "sites"
        const val KEY_REMOVED = "removed_hosts"
        val DEFAULT_SITES = listOf(
            WebSearchSite("https://truyenfull.io.vn/", "https://truyenfull.io.vn/tim-kiem/?tukhoa={q}"),
            WebSearchSite("https://khotruyenchu.fun/", "https://khotruyenchu.fun/?s={q}"),
            WebSearchSite("https://truyendich.space/", "https://truyendich.space/api/novels/search?q={q}&page=1&size=24"),
            WebSearchSite("https://metruyenchu.com.vn/", "https://metruyenchu.com.vn/search?q={q}"),
            // Kết quả do JavaScript vẽ; đọc bằng WebView khi trang trả khung rỗng.
            WebSearchSite("https://lacatruyen.email/", "https://lacatruyen.email/search?s={q}")
        )
    }
}
