package com.epubpro.core.storage

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Một gợi ý lọc người đọc đã bỏ qua.
 *
 * @property pattern Mẫu đã gợi ý.
 * @property isRegex `true` nếu mẫu là Regex.
 * @property isReading `true` nếu là gợi ý cách đọc, `false` là gợi ý dòng rác.
 */
data class DismissedSuggestion(val pattern: String, val isRegex: Boolean, val isReading: Boolean = false)

/** Lưu các gợi ý đã bỏ qua, mỗi sách một file JSON nhỏ trong bộ nhớ trong của app. */
@Singleton
class DismissedSuggestionStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val mutex = Mutex()

    /**
     * Đọc các gợi ý đã bỏ qua của sách.
     *
     * @param bookId ID sách.
     * @return Theo thứ tự đã bỏ qua; rỗng khi chưa có, file hỏng hoặc tạm thời không đọc được.
     */
    suspend fun read(bookId: String): List<DismissedSuggestion> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                readFile(bookId)
            } catch (_: IOException) {
                emptyList()
            }
        }
    }

    /**
     * Ghi thêm các gợi ý vừa bỏ qua, không lặp lại cái đã có.
     *
     * @param bookId ID sách.
     * @param suggestions Gợi ý vừa bỏ qua.
     * @throws IOException Khi không đọc hoặc không ghi được file; danh sách đang lưu được giữ nguyên.
     */
    suspend fun add(bookId: String, suggestions: List<DismissedSuggestion>) {
        withContext(Dispatchers.IO) {
            mutex.withLock { writeFile(bookId, (readFile(bookId) + suggestions).distinct()) }
        }
    }

    /**
     * Xóa danh sách khi sách bị xóa.
     *
     * @param bookId ID sách.
     */
    suspend fun clear(bookId: String) {
        withContext(Dispatchers.IO) { mutex.withLock { fileOf(bookId).delete() } }
    }

    /**
     * Đọc và giải mã file của sách.
     *
     * @param bookId ID sách.
     * @return Các gợi ý; rỗng khi chưa có hoặc file hỏng. Mục hỏng thì chỉ bỏ mục đó.
     * @throws IOException Khi có file nhưng không đọc được, để không ghi đè lên danh sách cũ.
     */
    private fun readFile(bookId: String): List<DismissedSuggestion> {
        val file = fileOf(bookId)
        if (!file.exists()) return emptyList()
        val text = file.readText()
        val items = try {
            JSONArray(text)
        } catch (_: JSONException) {
            return emptyList()
        }
        return (0 until items.length()).mapNotNull { index ->
            try {
                items.getJSONObject(index).let {
                    DismissedSuggestion(it.getString("pattern"), it.getBoolean("regex"), it.optBoolean("reading", false))
                }
            } catch (_: JSONException) {
                null
            }
        }
    }

    /**
     * Ghi qua file tạm rồi đổi tên, để bị tắt giữa chừng không làm mất danh sách cũ.
     *
     * @param bookId ID sách.
     * @param suggestions Toàn bộ gợi ý cần giữ.
     * @throws IOException Khi không ghi được file.
     */
    private fun writeFile(bookId: String, suggestions: List<DismissedSuggestion>) {
        val items = JSONArray()
        suggestions.forEach {
            items.put(JSONObject().put("pattern", it.pattern).put("regex", it.isRegex).put("reading", it.isReading))
        }
        val target = fileOf(bookId)
        target.parentFile?.mkdirs()
        val temp = File(target.path + ".tmp")
        temp.writeText(items.toString())
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    /**
     * File của sách; ID được mã hóa vì có thể chứa ký tự không dùng được trong tên file.
     *
     * @param bookId ID sách.
     * @return Đường dẫn file.
     */
    private fun fileOf(bookId: String): File =
        File(File(context.filesDir, "dismissed_suggestions"), URLEncoder.encode(bookId, "UTF-8") + ".json")
}
