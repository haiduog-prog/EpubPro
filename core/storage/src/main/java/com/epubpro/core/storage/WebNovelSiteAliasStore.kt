package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.core.webnovel.WebNovelUrls
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * Ghi nhớ các site truyện đã đổi tên miền (tên miền cũ → tên miền hiện tại).
 *
 * Chương đã lưu trong EPUB vẫn mang URL tên miền cũ; thay vì sửa từng file, bảng này được cài vào [WebNovelUrls] để
 * so trùng chương coi hai tên miền là một và để mọi lần tải trang tự dùng tên miền mới.
 */
@Singleton
class WebNovelSiteAliasStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("web_novel_site_aliases", Context.MODE_PRIVATE)

    /** Nạp bảng đã lưu vào [WebNovelUrls]; gọi một lần khi khởi động ứng dụng, trước khi tải trang nào. */
    fun install() = WebNovelUrls.setHostAliases(read())

    /**
     * Ghi nhận site chuyển từ [fromHost] sang [toHost]. Các tên miền cũ hơn cũng trỏ sang tên miền mới; đổi ngược về
     * một tên miền cũ thì bỏ ánh xạ của chính tên miền đó để không tạo vòng.
     *
     * @param fromHost Tên miền đang dùng.
     * @param toHost Tên miền mới.
     */
    @Synchronized
    fun rename(fromHost: String, toHost: String) {
        val from = normalize(fromHost)
        val to = normalize(toHost)
        if (from == to) return
        val aliases = read().mapValues { (_, current) -> if (current == from) to else current }.toMutableMap()
        aliases[from] = to
        aliases.remove(to)
        val cleaned = aliases.filter { (old, current) -> old != current }
        prefs.edit().putString(KEY_ALIASES, JSONObject(cleaned).toString()).apply()
        WebNovelUrls.setHostAliases(cleaned)
    }

    /**
     * Đọc bảng tên miền đã đổi.
     *
     * @return Tên miền cũ → tên miền hiện tại; rỗng nếu chưa có hoặc dữ liệu hỏng.
     */
    private fun read(): Map<String, String> {
        val json = prefs.getString(KEY_ALIASES, null) ?: return emptyMap()
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return emptyMap()
        return obj.keys().asSequence().associateWith { obj.optString(it) }.filterValues { it.isNotBlank() }
    }

    /**
     * Chuẩn hóa tên miền: chữ thường, bỏ `www.`.
     *
     * @param host Tên miền.
     * @return Tên miền đã chuẩn hóa.
     */
    private fun normalize(host: String): String = host.trim().lowercase().removePrefix("www.")

    private companion object {
        const val KEY_ALIASES = "aliases"
    }
}
