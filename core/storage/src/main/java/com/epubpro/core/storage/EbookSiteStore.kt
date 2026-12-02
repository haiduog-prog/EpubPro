package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.core.webnovel.WebNovelUrls
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Các trang ebook người dùng muốn tìm. Việc tìm diễn ra trên Google trong trình duyệt tích hợp, giới hạn theo tên miền,
 * nên không cần trang có ô tìm kiếm riêng.
 */
@Singleton
class EbookSiteStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("ebook_sites", Context.MODE_PRIVATE)
    private val _hosts = MutableStateFlow(read())

    /** Tên miền các trang ebook. */
    val hosts: StateFlow<List<String>> = _hosts.asStateFlow()

    /**
     * Kiểm tra URL thuộc trang ebook đã có.
     *
     * @param url URL trang.
     * @return true nếu đã có trong danh sách.
     */
    fun contains(url: String): Boolean = WebNovelUrls.siteOf(url) in _hosts.value

    /**
     * Thêm trang ebook.
     *
     * @param address Địa chỉ hoặc tên miền.
     * @return false nếu địa chỉ không hợp lệ.
     */
    @Synchronized
    fun add(address: String): Boolean {
        val text = address.trim().let { if ("://" in it) it else "https://$it" }
        val host = WebNovelUrls.siteOf(text)?.takeIf { HOST_PATTERN.matches(it) } ?: return false
        if (host !in _hosts.value) save(_hosts.value + host)
        return true
    }

    /**
     * Xóa trang ebook.
     *
     * @param host Tên miền.
     */
    @Synchronized
    fun remove(host: String) = save(_hosts.value - host)

    /**
     * Ghép từ khóa với bộ lọc tên miền của Google.
     *
     * @param query Từ khóa.
     * @return Câu truy vấn, hoặc null nếu chưa có trang nào hoặc từ khóa rỗng.
     */
    fun googleQuery(query: String): String? {
        val hosts = _hosts.value
        if (hosts.isEmpty() || query.isBlank()) return null
        val filter = hosts.joinToString(" OR ") { "site:$it" }
        return query.trim() + " " + if (hosts.size == 1) filter else "($filter)"
    }

    /**
     * Ghi danh sách.
     *
     * @param hosts Danh sách mới.
     */
    private fun save(hosts: List<String>) {
        _hosts.value = hosts
        prefs.edit().putString(KEY_HOSTS, hosts.joinToString("\n")).apply()
    }

    /**
     * Đọc danh sách; lần đầu dùng trang mặc định.
     *
     * @return Tên miền.
     */
    private fun read(): List<String> =
        prefs.getString(KEY_HOSTS, null)?.lines()?.filter { it.isNotBlank() } ?: DEFAULT_HOSTS

    private companion object {
        const val KEY_HOSTS = "hosts"
        val HOST_PATTERN = Regex("[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)+")
        val DEFAULT_HOSTS = listOf("dtv-ebook.com.vn")
    }
}
