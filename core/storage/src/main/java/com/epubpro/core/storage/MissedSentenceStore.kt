package com.epubpro.core.storage

import android.content.Context
import android.util.Log
import com.epubpro.domain.model.MissedSentence
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

/** Lưu các câu bị bỏ qua vì giọng đọc lỗi, mỗi sách một file nhỏ trong bộ nhớ trong của app. */
@Singleton
class MissedSentenceStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    /** Một hàng đợi duy nhất: ghi sót rồi bỏ ngay câu đó thì phải chạy đúng thứ tự gọi, riêng [mutex] không bảo đảm. */
    private val queue = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + queue)
    private val mutex = Mutex()
    private val changes = MutableStateFlow(0)

    /**
     * Theo dõi các câu chưa nghe được của một sách.
     *
     * @param bookId ID sách, hoặc ID của phiên nghe truyện online.
     * @return Các câu theo thứ tự trong sách.
     */
    fun observe(bookId: String): Flow<List<MissedSentence>> =
        changes.map { mutex.withLock { readFile(bookId) } }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /**
     * Ghi thêm một câu ở nền; câu đã có thì không ghi lần nữa.
     *
     * @param bookId ID sách đang nghe.
     * @param sentence Câu vừa bị bỏ qua.
     * @return Việc ghi, để chờ khi cần.
     */
    fun add(bookId: String, sentence: MissedSentence): Job = edit(bookId) { current ->
        val others = current.filterNot { it.isAt(sentence.chapterIndex, sentence.paragraphIndex, sentence.fraction) }
        (others + sentence).sortedBy { it.recordedAt }.takeLast(MAX_SENTENCES)
            .sortedWith(compareBy({ it.chapterIndex }, { it.paragraphIndex }, { it.fraction }))
    }

    /**
     * Bỏ một câu vì đã nghe được, dù là nghe bù hay nghe lại chương.
     *
     * @param bookId ID sách.
     * @param chapterIndex Chương của câu.
     * @param paragraphIndex Đoạn của câu.
     * @param fraction Câu bắt đầu ở phần nào của đoạn.
     * @return Việc ghi, để chờ khi cần.
     */
    fun remove(bookId: String, chapterIndex: Int, paragraphIndex: Int, fraction: Float): Job =
        edit(bookId) { current -> current.filterNot { it.isAt(chapterIndex, paragraphIndex, fraction) } }

    /**
     * Xóa mọi câu của một sách.
     *
     * @param bookId ID sách.
     */
    suspend fun clear(bookId: String) = withContext(queue) {
        mutex.withLock { fileOf(bookId).delete() }
        changes.update { it + 1 }
    }

    /**
     * Sửa danh sách của một sách ở nền, theo đúng thứ tự gọi. Danh sách này chỉ là phần phụ trợ nên ghi hỏng thì không làm dừng giọng đọc.
     *
     * @param bookId ID sách.
     * @param change Tính danh sách mới.
     * @return Việc ghi.
     */
    private fun edit(bookId: String, change: (List<MissedSentence>) -> List<MissedSentence>): Job = scope.launch {
        try {
            mutex.withLock {
                val current = readFile(bookId)
                val changed = change(current)
                if (changed == current) return@launch
                writeFile(bookId, changed)
            }
            changes.update { it + 1 }
        } catch (error: IOException) {
            Log.w("MissedSentenceStore", "Không ghi được câu cần nghe bù", error)
        }
    }

    /**
     * Đọc file của sách.
     *
     * @param bookId ID sách.
     * @return Các câu; rỗng khi chưa có hoặc file hỏng.
     */
    private fun readFile(bookId: String): List<MissedSentence> {
        val file = fileOf(bookId)
        if (!file.isFile) return emptyList()
        return try {
            val items = JSONArray(file.readText())
            List(items.length()) { items.getJSONObject(it) }.map {
                MissedSentence(
                    recordedAt = it.getLong("at"),
                    chapterIndex = it.getInt("chapter"),
                    chapterTitle = it.getString("title"),
                    paragraphIndex = it.getInt("paragraph"),
                    fraction = it.getDouble("fraction").toFloat(),
                    text = it.getString("text")
                )
            }
        } catch (_: IOException) {
            emptyList()
        } catch (_: JSONException) {
            emptyList()
        }
    }

    /**
     * Ghi qua file tạm rồi đổi tên, để bị tắt giữa chừng không làm mất danh sách cũ; hết câu thì xóa file.
     *
     * @param bookId ID sách.
     * @param sentences Toàn bộ câu cần giữ.
     * @throws IOException Khi không ghi được.
     */
    private fun writeFile(bookId: String, sentences: List<MissedSentence>) {
        val target = fileOf(bookId)
        if (sentences.isEmpty()) {
            target.delete()
            return
        }
        val items = JSONArray()
        sentences.forEach {
            items.put(
                JSONObject()
                    .put("at", it.recordedAt)
                    .put("chapter", it.chapterIndex)
                    .put("title", it.chapterTitle)
                    .put("paragraph", it.paragraphIndex)
                    .put("fraction", it.fraction.toDouble())
                    .put("text", it.text)
            )
        }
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
        File(File(context.filesDir, "missed_sentences"), URLEncoder.encode(bookId, "UTF-8") + ".json")

    private companion object {
        const val MAX_SENTENCES = 200
    }
}
