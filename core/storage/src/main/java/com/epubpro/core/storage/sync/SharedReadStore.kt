package com.epubpro.core.storage.sync

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Nhớ sách nào đang dùng chung phần đã đọc, và phần của máy khác chưa ghép được vì nội dung chương khác nhau.
 *
 * Phần chưa ghép phải được giữ: gửi mục đi mà thiếu nó là xóa mất phần của máy kia. Khi sách trên máy này được cập
 * nhật thành đúng bản đó thì nó được ghép vào.
 *
 * @param root Thư mục lưu.
 */
@Singleton
class SharedReadStore internal constructor(private val root: File) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(File(context.filesDir, "shared_read_history"))

    private val _changes = MutableStateFlow(0)

    /** Tăng mỗi khi lựa chọn đổi hoặc vừa nhận phần đã đọc từ máy khác. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /**
     * Đọc lựa chọn của mọi sách.
     *
     * @return Lựa chọn theo khóa sách; sách chưa từng chọn thì không có mặt.
     * @throws IOException Khi không đọc được file.
     */
    @Synchronized
    fun choices(): Map<String, Boolean> = read(File(root, CHOICES_FILE)).let { json ->
        json.keySet().associateWith { json.flag(it) }
    }

    /**
     * Ghi lựa chọn của một sách.
     *
     * @param key Khóa sách.
     * @param isShared `true` khi dùng chung.
     * @throws IOException Khi không ghi được.
     */
    @Synchronized
    fun choose(key: String, isShared: Boolean) {
        val file = File(root, CHOICES_FILE)
        write(file, read(file).apply { addProperty(key, isShared) })
        notifyChanged()
    }

    /**
     * Đọc phần chưa ghép được của một sách.
     *
     * @param key Khóa sách.
     * @return Nội dung theo số thứ tự nhóm chương; rỗng khi không có.
     * @throws IOException Khi không đọc được file.
     */
    @Synchronized
    internal fun unmatched(key: String): Map<Int, JsonObject> = read(fileOf(key)).entrySet().mapNotNull { (part, value) ->
        part.toIntOrNull()?.let { number -> (value as? JsonObject)?.let { number to it } }
    }.toMap()

    /**
     * Ghi đè phần chưa ghép được của một nhóm chương.
     *
     * @param key Khóa sách.
     * @param part Số thứ tự nhóm chương.
     * @param value Phần chưa ghép, rỗng khi không còn.
     * @throws IOException Khi không ghi được.
     */
    @Synchronized
    internal fun saveUnmatched(key: String, part: Int, value: JsonObject) {
        val file = fileOf(key)
        val all = read(file)
        val before = all.get(part.toString())
        if (value.size() == 0) all.remove(part.toString()) else all.add(part.toString(), value)
        when {
            before == all.get(part.toString()) -> return
            all.size() == 0 -> file.delete()
            else -> write(file, all)
        }
    }

    /** Báo cho nơi đang hiện phần đã đọc là vừa có thay đổi. */
    internal fun notifyChanged() = _changes.update { it + 1 }

    private fun fileOf(key: String) = File(root, SyncBooks.sha256(key) + ".json")

    /**
     * Đọc một file JSON.
     *
     * @param file File.
     * @return Nội dung; rỗng khi chưa có file hoặc file hỏng.
     * @throws IOException Khi file có mà không đọc được.
     */
    private fun read(file: File): JsonObject = try {
        if (file.isFile) JsonParser.parseString(file.readText()) as? JsonObject ?: JsonObject() else JsonObject()
    } catch (_: JsonParseException) {
        JsonObject()
    }

    /**
     * Ghi trọn file rồi mới thay file cũ.
     *
     * @param file File đích.
     * @param value Nội dung.
     * @throws IOException Khi không ghi được.
     */
    private fun write(file: File, value: JsonObject) {
        root.mkdirs()
        val temporary = File(file.path + ".tmp")
        temporary.writeText(value.toString())
        if (!temporary.renameTo(file)) {
            // Windows không cho đổi tên đè lên file đang có.
            file.delete()
            if (!temporary.renameTo(file)) throw IOException("Không thay được ${file.name}")
        }
    }

    private companion object {
        const val CHOICES_FILE = "choices.json"
    }
}
