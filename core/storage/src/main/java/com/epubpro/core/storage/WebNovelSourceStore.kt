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
 * Nguồn web của một cuốn truyện đã lưu từ trình duyệt.
 *
 * @property startUrl URL chương bắt đầu khi lưu lần đầu (dùng để nhận ra truyện đã lưu).
 * @property lastChapterUrl URL chương cuối đã tải; "tải thêm chương" sẽ đi tiếp từ đây.
 * @property userAgent User-Agent của WebView lúc lưu, để cookie chống bot (Cloudflare) còn hiệu lực.
 */
data class WebNovelSource(
    val startUrl: String,
    val lastChapterUrl: String,
    val userAgent: String?
)

/**
 * Sách mà một tác vụ tải đang ghi vào, để tác vụ chạy lại tiếp tục đúng sách.
 *
 * @property bookId ID sách.
 * @property baseChapters Số chương của sách lúc tác vụ bắt đầu.
 * @property created true khi sách đã được lưu vào thư viện.
 */
data class WebNovelJob(val bookId: String, val baseChapters: Int, val created: Boolean)

/**
 * Lưu nguồn web theo từng sách để mở lại truyện đã lưu và tải thêm chương mới.
 */
@Singleton
class WebNovelSourceStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("web_novel_sources", Context.MODE_PRIVATE)

    /**
     * Đọc nguồn web của sách.
     *
     * @param bookId ID sách.
     * @return Nguồn web, hoặc null nếu sách không phải truyện lưu từ web.
     */
    fun get(bookId: String): WebNovelSource? =
        prefs.getString(sourceKey(bookId), null)?.let(::decode)

    /**
     * Ghi nguồn web của sách.
     *
     * @param bookId ID sách.
     * @param source Nguồn web.
     */
    fun save(bookId: String, source: WebNovelSource) {
        prefs.edit().putString(sourceKey(bookId), encode(source)).apply()
    }

    /**
     * Ghi URL chương kế tiếp của chương vừa lưu, để lần sau không phải mở lại chương cũ.
     *
     * @param bookId ID sách.
     * @param chapterUrl URL chương vừa lưu.
     * @param nextUrl URL chương kế, null nếu trang chưa có.
     */
    fun saveNextUrl(bookId: String, chapterUrl: String, nextUrl: String?) {
        val editor = prefs.edit()
        if (nextUrl == null) editor.remove(nextKey(bookId))
        else editor.putString(nextKey(bookId), JSONObject().put("after", chapterUrl).put("next", nextUrl).toString())
        editor.apply()
    }

    /**
     * Đọc URL chương kế tiếp đã biết.
     *
     * @param bookId ID sách.
     * @param chapterUrl URL chương cuối đã lưu.
     * @return URL chương kế, hoặc null nếu chưa biết hoặc thuộc chương khác.
     */
    fun getNextUrl(bookId: String, chapterUrl: String): String? = prefs.getString(nextKey(bookId), null)?.let { json ->
        runCatching {
            val obj = JSONObject(json)
            // So bằng khóa chương để URL ở tên miền cũ của site đã đổi địa chỉ vẫn khớp.
            obj.getString("next").takeIf { WebNovelUrls.chapterKey(obj.getString("after")) == WebNovelUrls.chapterKey(chapterUrl) }
        }.getOrNull()
    }

    /**
     * Ghi sách mà tác vụ tải đang dùng.
     *
     * @param workId ID tác vụ WorkManager.
     * @param job Thông tin tác vụ.
     */
    fun saveJob(workId: String, job: WebNovelJob) {
        val json = JSONObject().put("book", job.bookId).put("base", job.baseChapters).put("created", job.created)
        prefs.edit().putString(jobKey(workId), json.toString()).apply()
    }

    /**
     * Đọc sách mà tác vụ tải đã dùng ở lần chạy trước.
     *
     * @param workId ID tác vụ WorkManager.
     * @return Thông tin tác vụ, hoặc null nếu là lần chạy đầu.
     */
    fun getJob(workId: String): WebNovelJob? = prefs.getString(jobKey(workId), null)?.let { json ->
        runCatching {
            val obj = JSONObject(json)
            WebNovelJob(obj.getString("book"), obj.getInt("base"), obj.getBoolean("created"))
        }.getOrNull()
    }

    /**
     * Xóa thông tin tác vụ đã kết thúc.
     *
     * @param workId ID tác vụ WorkManager.
     */
    fun removeJob(workId: String) {
        prefs.edit().remove(jobKey(workId)).apply()
    }

    /**
     * Ghi mốc phục hồi trước khi database chuyển sang EPUB mới.
     *
     * @param bookId ID sách.
     * @param filePath Đường dẫn EPUB mới.
     * @param source Nguồn tương ứng với EPUB mới.
     * @throws IllegalStateException Khi không ghi được mốc phục hồi.
     */
    fun prepareReplacement(bookId: String, filePath: String, source: WebNovelSource) {
        val pending = JSONObject().put("path", filePath).put("source", encode(source)).toString()
        check(prefs.edit().putString("pending_$bookId", pending).commit())
    }

    /**
     * Lấy file của lần thay dở dang (tiến trình bị dừng trước khi database chuyển sang file đó) để dọn, rồi quên nó.
     *
     * @param bookId ID sách.
     * @param currentPath Đường dẫn EPUB database đang tham chiếu.
     * @return Đường dẫn file dở dang, hoặc null nếu không có.
     */
    fun takeAbandonedReplacement(bookId: String, currentPath: String): String? {
        val pendingKey = "pending_$bookId"
        val path = prefs.getString(pendingKey, null)
            ?.let { runCatching { JSONObject(it).getString("path") }.getOrNull() } ?: return null
        if (path == currentPath) return null
        prefs.edit().remove(pendingKey).apply()
        return path
    }

    /**
     * Phục hồi mốc chương khi database đã trỏ tới EPUB mới.
     *
     * @param bookId ID sách.
     * @param filePath Đường dẫn EPUB đang được database tham chiếu.
     * @throws IllegalStateException Khi không lưu được mốc đã phục hồi.
     */
    fun reconcileReplacement(bookId: String, filePath: String) {
        val pendingKey = "pending_$bookId"
        val pending = prefs.getString(pendingKey, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        if (pending.optString("path") != filePath) return
        check(prefs.edit().putString(sourceKey(bookId), pending.getString("source")).remove(pendingKey).commit())
    }

    /**
     * Ghi nhận file EPUB sắp bị thay (nối thêm chương truyện web hoặc nhập đè sách trong máy), để xóa ở lần dọn sau.
     * Gọi trước khi database chuyển sang file mới; nếu thay file thất bại, file vẫn là bản đang dùng
     * nên [purgeRetiredFiles] sẽ bỏ qua nó.
     *
     * @param bookId ID sách.
     * @param filePath Đường dẫn EPUB cũ.
     * @throws IllegalStateException Khi không ghi được danh sách file cần dọn.
     */
    fun retireFile(bookId: String, filePath: String) {
        val paths = retiredFiles(bookId) + filePath
        check(prefs.edit().putString(retiredKey(bookId), JSONArray(paths.toList()).toString()).commit())
    }

    /**
     * Kiểm tra sách còn bản EPUB cũ chờ dọn hay không.
     *
     * @param bookId ID sách.
     * @return true nếu còn ít nhất một file đã ghi nhận.
     */
    fun hasRetiredFiles(bookId: String): Boolean = retiredFiles(bookId).isNotEmpty()

    /**
     * Xóa các file EPUB cũ đã ghi nhận của sách, trừ file sách đang dùng. Gọi ở thời điểm Reader/TTS
     * đã chuyển sang file mới (lần nối chương kế tiếp, hoặc khi xóa sách).
     *
     * @param bookId ID sách.
     * @param currentPath Đường dẫn EPUB database đang tham chiếu; null khi sách đã bị xóa.
     * @param keepLatest Số bản mới nhất được giữ lại, vì Reader có thể đang đọc dở bản vừa bị thay.
     * @param delete Xóa một file cùng cache của nó; trả về true nếu file không còn tồn tại.
     */
    fun purgeRetiredFiles(bookId: String, currentPath: String?, keepLatest: Int = 0, delete: (String) -> Boolean) {
        val retired = retiredFiles(bookId)
        if (retired.isEmpty()) return
        val kept = retired.filter { it != currentPath }.takeLast(keepLatest).toSet()
        val remaining = retired.filter { it == currentPath || it in kept || !delete(it) }
        val editor = prefs.edit()
        if (remaining.isEmpty()) editor.remove(retiredKey(bookId))
        else editor.putString(retiredKey(bookId), JSONArray(remaining).toString())
        editor.apply()
    }

    /**
     * Đọc danh sách file EPUB cũ đang chờ dọn của sách.
     *
     * @param bookId ID sách.
     * @return Tập đường dẫn, rỗng nếu không có hoặc dữ liệu hỏng.
     */
    private fun retiredFiles(bookId: String): Set<String> {
        val json = prefs.getString(retiredKey(bookId), null) ?: return emptySet()
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptySet()
        return (0 until array.length()).mapNotNullTo(LinkedHashSet()) { array.optString(it).takeIf(String::isNotBlank) }
    }

    /**
     * Tìm sách đã lưu bắt đầu từ URL này.
     *
     * @param startUrl URL chương bắt đầu.
     * @return ID sách, hoặc null nếu chưa lưu.
     */
    fun findBookByStartUrl(startUrl: String): String? {
        val normalized = WebNovelUrls.chapterKey(startUrl)
        return prefs.all.entries.firstOrNull { (key, value) ->
            key.startsWith(KEY_PREFIX) && (value as? String)?.let(::decode)?.startUrl?.let(WebNovelUrls::chapterKey) == normalized
        }?.key?.removePrefix(KEY_PREFIX)
    }

    /**
     * Chuyển nguồn web của mọi sách từ tên miền cũ sang tên miền mới khi site đổi địa chỉ.
     *
     * @param fromHost Tên miền cũ.
     * @param toHost Tên miền mới.
     * @return Số sách đã chuyển.
     */
    @Synchronized
    fun replaceHost(fromHost: String, toHost: String): Int {
        fun move(url: String) = WebNovelUrls.replaceHost(url, fromHost, toHost)
        val editor = prefs.edit()
        var moved = 0
        prefs.all.forEach { (key, value) ->
            val json = value as? String ?: return@forEach
            when {
                key.startsWith(KEY_PREFIX) -> decode(json)?.let { source ->
                    val updated = source.copy(startUrl = move(source.startUrl), lastChapterUrl = move(source.lastChapterUrl))
                    if (updated != source) {
                        editor.putString(key, encode(updated))
                        moved++
                    }
                }
                key.startsWith("next_") -> runCatching { JSONObject(json) }.getOrNull()?.let { obj ->
                    editor.putString(key, obj.put("after", move(obj.optString("after"))).put("next", move(obj.optString("next"))).toString())
                }
                key.startsWith("pending_") -> runCatching { JSONObject(json) }.getOrNull()?.let { obj ->
                    decode(obj.optString("source"))?.let { source ->
                        val updated = source.copy(startUrl = move(source.startUrl), lastChapterUrl = move(source.lastChapterUrl))
                        editor.putString(key, obj.put("source", encode(updated)).toString())
                    }
                }
            }
        }
        editor.apply()
        return moved
    }

    /**
     * Xóa nguồn web khi sách bị xóa khỏi thư viện.
     *
     * @param bookId ID sách.
     */
    fun clear(bookId: String) {
        prefs.edit().remove(sourceKey(bookId)).remove("pending_$bookId").remove(retiredKey(bookId)).remove(nextKey(bookId)).apply()
    }

    /**
     * Mã hóa nguồn thành JSON.
     *
     * @param source Nguồn web.
     * @return Chuỗi JSON.
     */
    private fun encode(source: WebNovelSource): String = JSONObject()
        .put("start", source.startUrl)
        .put("last", source.lastChapterUrl)
        .put("ua", source.userAgent ?: JSONObject.NULL)
        .toString()

    /**
     * Giải mã JSON thành nguồn web.
     *
     * @param json Chuỗi JSON.
     * @return Nguồn web, hoặc null nếu dữ liệu hỏng.
     */
    private fun decode(json: String): WebNovelSource? = runCatching {
        val obj = JSONObject(json)
        WebNovelSource(
            startUrl = obj.getString("start"),
            lastChapterUrl = obj.getString("last"),
            userAgent = obj.optString("ua").takeIf { it.isNotBlank() && !obj.isNull("ua") }
        )
    }.getOrNull()

    /**
     * Khóa lưu trữ của sách.
     *
     * @param bookId ID sách.
     * @return Khóa SharedPreferences.
     */
    private fun sourceKey(bookId: String): String = KEY_PREFIX + bookId

    /**
     * Khóa danh sách file EPUB cũ chờ dọn của sách.
     *
     * @param bookId ID sách.
     * @return Khóa SharedPreferences.
     */
    private fun retiredKey(bookId: String): String = "retired_$bookId"

    /**
     * Khóa URL chương kế tiếp của sách.
     *
     * @param bookId ID sách.
     * @return Khóa SharedPreferences.
     */
    private fun nextKey(bookId: String): String = "next_$bookId"

    /**
     * Khóa thông tin tác vụ tải.
     *
     * @param workId ID tác vụ.
     * @return Khóa SharedPreferences.
     */
    private fun jobKey(workId: String): String = "job_$workId"

    private companion object {
        const val KEY_PREFIX = "source_"
    }
}
