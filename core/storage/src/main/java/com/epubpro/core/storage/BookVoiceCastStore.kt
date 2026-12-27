package com.epubpro.core.storage

import android.content.Context
import com.epubpro.domain.model.CharacterVoice
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/** Lưu nhân vật và giọng đã gán, mỗi sách một file JSON nhỏ trong bộ nhớ trong của app. */
@Singleton
class BookVoiceCastStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val mutex = Mutex()
    private val _changes = MutableStateFlow(0L)

    /** Đổi giá trị mỗi khi bảng của một sách bất kỳ được ghi hoặc xóa. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    /**
     * Đọc bảng nhân vật của sách.
     *
     * @param bookId ID sách.
     * @return Các nhân vật theo thứ tự đã lưu; rỗng khi chưa có, file hỏng hoặc tạm thời không đọc được.
     */
    suspend fun read(bookId: String): List<CharacterVoice> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                readFile(bookId)
            } catch (_: IOException) {
                emptyList()
            }
        }
    }

    /**
     * Đọc bảng nhân vật của mọi sách.
     *
     * @return Bảng theo ID sách; `null` khi có file mà không đọc được, để không nhầm với sách chưa có nhân vật.
     */
    suspend fun readAll(): Map<String, List<CharacterVoice>?> = withContext(Dispatchers.IO) {
        mutex.withLock {
            folder().listFiles().orEmpty().filter { it.name.endsWith(EXTENSION) }.associate { file ->
                URLDecoder.decode(file.name.removeSuffix(EXTENSION), "UTF-8") to try {
                    decode(JSONArray(file.readText()))
                } catch (_: IOException) {
                    null
                } catch (_: JSONException) {
                    null
                }
            }
        }
    }

    /**
     * Ghi đè bảng nhân vật của sách.
     *
     * @param bookId ID sách.
     * @param cast Toàn bộ nhân vật cần giữ.
     * @throws IOException Khi không ghi được file.
     */
    suspend fun write(bookId: String, cast: List<CharacterVoice>) {
        update(bookId) { cast }
    }

    /**
     * Sửa bảng nhân vật trong một lần giữ khóa, để hai lần sửa liền nhau không đè mất nhau.
     *
     * @param bookId ID sách.
     * @param transform Nhận bảng đang lưu và trả bảng mới.
     * @throws IOException Khi không đọc hoặc không ghi được file; bảng đang lưu được giữ nguyên.
     */
    suspend fun update(bookId: String, transform: (List<CharacterVoice>) -> List<CharacterVoice>) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                writeFile(bookId, transform(readFile(bookId)))
                // Báo ngay trong khóa: người gọi có thể bị hủy trước khi withContext trả về.
                _changes.update { it + 1 }
            }
        }
    }

    /**
     * Xóa bảng nhân vật khi sách bị xóa.
     *
     * @param bookId ID sách.
     */
    suspend fun clear(bookId: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                fileOf(bookId).delete()
                _changes.update { it + 1 }
            }
        }
    }

    /**
     * Theo dõi bảng nhân vật của sách.
     *
     * @param bookId ID sách.
     * @return Bảng hiện tại, rồi mỗi lần bảng đổi.
     */
    fun observe(bookId: String): Flow<List<CharacterVoice>> = changes.map { read(bookId) }.distinctUntilChanged()

    /**
     * Đọc và giải mã file của sách.
     *
     * @param bookId ID sách.
     * @return Các nhân vật; rỗng khi chưa có hoặc file hỏng. Mục hỏng thì chỉ bỏ mục đó.
     * @throws IOException Khi có file nhưng không đọc được, để không ghi đè bảng rỗng lên bảng cũ.
     */
    private fun readFile(bookId: String): List<CharacterVoice> {
        val file = fileOf(bookId)
        if (!file.exists()) return emptyList()
        val text = file.readText()
        val items = try {
            JSONArray(text)
        } catch (_: JSONException) {
            return emptyList()
        }
        return decode(items)
    }

    /**
     * Giải mã các nhân vật.
     *
     * @param items Nội dung file.
     * @return Các nhân vật; mục hỏng bị bỏ qua.
     */
    private fun decode(items: JSONArray): List<CharacterVoice> =
        (0 until items.length()).mapNotNull { index ->
            try {
                val item = items.getJSONObject(index)
                val aliases = item.getJSONArray("aliases")
                CharacterVoice(
                    name = item.getString("name"),
                    aliases = List(aliases.length()) { aliases.getString(it) },
                    voiceId = if (item.has("voice")) item.getString("voice") else null
                )
            } catch (_: JSONException) {
                null
            }
        }

    /**
     * Ghi qua file tạm rồi đổi tên, để bị tắt giữa chừng không làm mất bảng cũ.
     *
     * @param bookId ID sách.
     * @param cast Toàn bộ nhân vật cần giữ.
     * @throws IOException Khi không ghi được file.
     */
    private fun writeFile(bookId: String, cast: List<CharacterVoice>) {
        val items = JSONArray()
        cast.forEach {
            items.put(
                JSONObject()
                    .put("name", it.name)
                    .put("aliases", JSONArray(it.aliases))
                    .putOpt("voice", it.voiceId)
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
     * File của sách; ID được mã hóa vì có thể chứa ký tự không dùng được trong tên file.
     *
     * @param bookId ID sách.
     * @return Đường dẫn file.
     */
    private fun fileOf(bookId: String): File =
        File(folder(), URLEncoder.encode(bookId, "UTF-8") + EXTENSION)

    /**
     * Thư mục chứa bảng của mọi sách.
     *
     * @return Thư mục, có thể chưa tồn tại.
     */
    private fun folder(): File = File(context.filesDir, "voice_cast")

    private companion object {
        const val EXTENSION = ".json"
    }
}
