package com.epubpro.core.storage

import android.content.Context
import com.epubpro.domain.model.ListeningMark
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/** Lưu các chỗ đã nghe tới, mỗi sách một file nhỏ trong bộ nhớ trong của app. */
@Singleton
class ListeningHistoryStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    /** Một hàng đợi duy nhất để các lần ghi và xóa chạy đúng thứ tự gọi. */
    private val queue = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + queue)
    private val mutex = Mutex()
    private val _changes = MutableStateFlow(0)

    /** Tăng mỗi khi có mốc được ghi ở máy này. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /**
     * Ghi thêm một mốc ở nền, bỏ các mốc cũ nhất khi đã quá nhiều.
     *
     * @param bookId ID sách đang nghe.
     * @param mark Chỗ vừa nghe tới.
     * @return Việc ghi, cho `true` khi mốc đã nằm trong file. Ghi hỏng không ném lỗi vì không được làm dừng giọng đọc.
     */
    fun record(bookId: String, mark: ListeningMark): Deferred<Boolean> = scope.async {
        val isSaved = mutex.withLock {
            // Hai mốc ghi sát nhau có thể tới lượt ngược thứ tự.
            val marks = (readFile(bookId) + mark).sortedBy { it.recordedAt }.takeLast(MAX_MARKS)
            try {
                writeFile(bookId, marks)
                true
            } catch (_: IOException) {
                false
            }
        }
        if (isSaved) _changes.update { it + 1 }
        isSaved
    }

    /**
     * Thêm các mốc nghe ở máy khác, bỏ các mốc cũ nhất khi đã quá nhiều.
     *
     * @param bookId ID sách.
     * @param added Các mốc cần thêm; mốc trùng giờ với mốc đang có thì bỏ qua.
     * @throws java.io.IOException Khi không ghi được file.
     */
    suspend fun addAll(bookId: String, added: List<ListeningMark>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readFile(bookId)
            val merged = (current + added).distinctBy { it.recordedAt }.sortedBy { it.recordedAt }.takeLast(MAX_MARKS)
            if (merged != current) writeFile(bookId, merged)
        }
    }

    /**
     * Đọc các mốc của sách.
     *
     * @param bookId ID sách.
     * @return Các mốc theo giờ nghe, cũ trước mới sau.
     */
    suspend fun read(bookId: String): List<ListeningMark> = withContext(Dispatchers.IO) {
        mutex.withLock { readFile(bookId) }
    }

    /**
     * Xóa lịch sử nghe khi sách bị xóa.
     *
     * @param bookId ID sách.
     */
    suspend fun clear(bookId: String) = withContext(queue) {
        mutex.withLock { fileOf(bookId).delete() }
        Unit
    }

    /**
     * Đọc và giải mã file của sách.
     *
     * @param bookId ID sách.
     * @return Các mốc; rỗng khi chưa có hoặc file hỏng.
     */
    private fun readFile(bookId: String): List<ListeningMark> = runCatching {
        val items = JSONArray(fileOf(bookId).readText())
        List(items.length()) { items.getJSONObject(it) }.map {
            ListeningMark(
                recordedAt = it.getLong("at"),
                chapterIndex = it.getInt("chapter"),
                paragraphIndex = it.getInt("paragraph"),
                fraction = it.getDouble("fraction").toFloat(),
                text = it.getString("text")
            )
        }
    }.getOrDefault(emptyList())

    /**
     * Ghi qua file tạm rồi đổi tên, để bị tắt giữa chừng không làm mất lịch sử cũ.
     *
     * @param bookId ID sách.
     * @param marks Toàn bộ mốc cần giữ.
     */
    private fun writeFile(bookId: String, marks: List<ListeningMark>) {
        val items = JSONArray()
        marks.forEach {
            items.put(
                JSONObject()
                    .put("at", it.recordedAt)
                    .put("chapter", it.chapterIndex)
                    .put("paragraph", it.paragraphIndex)
                    .put("fraction", it.fraction.toDouble())
                    .put("text", it.text)
            )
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
     * File lịch sử của sách; ID được mã hóa vì có thể chứa ký tự không dùng được trong tên file.
     *
     * @param bookId ID sách.
     * @return Đường dẫn file.
     */
    private fun fileOf(bookId: String): File =
        File(File(context.filesDir, "listening_history"), URLEncoder.encode(bookId, "UTF-8") + ".json")

    private companion object {
        /** Mỗi mốc cách nhau 5 phút nên đủ cho khoảng 10 giờ nghe gần nhất. */
        const val MAX_MARKS = 120
    }
}
