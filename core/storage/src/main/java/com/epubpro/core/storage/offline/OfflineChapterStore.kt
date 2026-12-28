package com.epubpro.core.storage.offline

import android.content.Context
import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.ServerPreferencesManager
import com.epubpro.core.storage.sync.SyncBooks
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.OnlineNovelDetail
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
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
 * Lựa chọn giữ sẵn của một truyện.
 *
 * @property novelId Mã truyện.
 * @property count Số chương kế tiếp cần giữ.
 * @property readingChapter Chương đang đọc, `null` khi chưa đọc.
 * @property listeningChapter Chương đang nghe, `null` khi chưa nghe.
 * @property refreshRequestedAt Lúc người dùng yêu cầu kiểm tra lại với máy chủ (mili-giây).
 */
internal data class KeptNovel(
    @SerializedName("novel_id") val novelId: String,
    @SerializedName("count") val count: Int,
    @SerializedName("reading") val readingChapter: Int? = null,
    @SerializedName("listening") val listeningChapter: Int? = null,
    @SerializedName("refresh_at") val refreshRequestedAt: Long = 0L
) {
    /** Các chương cần tải: chương đang đọc, đang nghe và [count] chương sau mỗi chỗ. */
    val wantedChapters: List<IntRange>
        get() = listOfNotNull(listeningChapter, readingChapter).distinct().map { it..it + count }

    /**
     * Cho biết một chương đã tải có nên giữ lại không.
     *
     * @param chapter Số chương.
     * @return `true` khi còn trong khoảng cần giữ, tính cả vài chương vừa qua để quay lại nghe.
     */
    fun keeps(chapter: Int): Boolean = wantedChapters.any { chapter in it.first - KEPT_BEHIND..it.last }

    private companion object {
        const val KEPT_BEHIND = 2
    }
}

/**
 * Một chương đã tải.
 *
 * @property wordCount Số chữ máy chủ báo lúc tải, để biết chương có được sửa không.
 * @property content Chữ của chương.
 */
internal data class SavedChapter(
    @SerializedName("words") val wordCount: Int,
    @SerializedName("content") val content: String
)

/**
 * Kho các chương giữ sẵn, mỗi tài khoản trên mỗi máy chủ một thư mục riêng. Thư mục không vào bản sao lưu của Android.
 *
 * @param root Thư mục gốc.
 * @param gson Bộ đọc ghi JSON.
 * @param owner Cho biết tài khoản và máy chủ đang dùng.
 */
@Singleton
class OfflineChapterStore internal constructor(
    private val root: File,
    private val gson: Gson,
    private val owner: () -> String
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        gson: Gson,
        auth: AuthPreferencesManager,
        server: ServerPreferencesManager
    ) : this(
        File(context.noBackupFilesDir, FOLDER),
        gson,
        { (auth.authStateFlow.value as? AuthState.Authenticated)?.user?.id.orEmpty() + "|" + server.getServerOrigin() }
    )

    private val _changes = MutableStateFlow(0)

    /** Tăng mỗi khi có gì đó trong kho thay đổi. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /**
     * Đọc lựa chọn giữ sẵn.
     *
     * @param novelId Mã truyện.
     * @return Lựa chọn, `null` khi truyện không bật giữ sẵn.
     */
    internal fun kept(novelId: String): KeptNovel? = read(File(folder(novelId), KEPT_FILE), KeptNovel::class.java)

    /**
     * Sửa lựa chọn giữ sẵn.
     *
     * @param novelId Mã truyện.
     * @param change Tính lựa chọn mới từ lựa chọn đang có; trả về `null` thì không ghi.
     * @return Lựa chọn sau khi sửa.
     */
    @Synchronized
    internal fun updateKept(novelId: String, change: (KeptNovel?) -> KeptNovel?): KeptNovel? {
        val before = kept(novelId)
        val after = change(before) ?: return before
        if (after != before) write(File(folder(novelId), KEPT_FILE), after)
        return after
    }

    /**
     * Đọc thông tin truyện đã lưu.
     *
     * @param novelId Mã truyện.
     * @return Thông tin truyện, `null` khi chưa lưu.
     */
    internal fun detail(novelId: String): OnlineNovelDetail? =
        read(File(folder(novelId), DETAIL_FILE), OnlineNovelDetail::class.java)

    /**
     * Cho biết thông tin truyện được lưu lúc nào.
     *
     * @param novelId Mã truyện.
     * @return Mili-giây, `0` khi chưa lưu.
     */
    internal fun detailSavedAt(novelId: String): Long = File(folder(novelId), DETAIL_FILE).lastModified()

    /**
     * Lưu thông tin truyện nếu truyện đang bật giữ sẵn.
     *
     * @param detail Thông tin vừa lấy từ máy chủ.
     */
    @Synchronized
    internal fun saveDetail(detail: OnlineNovelDetail) {
        if (kept(detail.novelId) == null) return
        // Đoạn xem trước của hàng nghìn chương không dùng tới khi mất mạng.
        val slim = detail.copy(chapters = detail.chapters.map { it.copy(translatedTextPreview = null) })
        write(File(folder(detail.novelId), DETAIL_FILE), slim)
    }

    /**
     * Đọc một chương đã giữ.
     *
     * @param novelId Mã truyện.
     * @param chapter Số chương.
     * @return Chương, `null` khi chưa có hoặc file hỏng.
     */
    internal fun chapter(novelId: String, chapter: Int): SavedChapter? =
        read(chapterFile(novelId, chapter), SavedChapter::class.java)?.takeIf { it.content.isNotBlank() }

    /**
     * Lưu một chương nếu truyện vẫn đang cần chương đó.
     *
     * @param novelId Mã truyện.
     * @param chapter Số chương.
     * @param saved Nội dung.
     */
    @Synchronized
    internal fun saveChapter(novelId: String, chapter: Int, saved: SavedChapter) {
        if (kept(novelId)?.keeps(chapter) == true) write(chapterFile(novelId, chapter), saved)
    }

    /**
     * Liệt kê các chương đã giữ.
     *
     * @param novelId Mã truyện.
     * @return Số các chương, tăng dần.
     */
    internal fun savedChapters(novelId: String): List<Int> = folder(novelId).listFiles().orEmpty()
        .filter { it.extension == CHAPTER_EXTENSION }.mapNotNull { it.nameWithoutExtension.toIntOrNull() }.sorted()

    /**
     * Xóa các chương đã ra khỏi khoảng cần giữ.
     *
     * @param novelId Mã truyện.
     */
    @Synchronized
    internal fun dropPassedChapters(novelId: String) {
        val kept = kept(novelId) ?: return
        val dropped = savedChapters(novelId).filterNot(kept::keeps).count { chapterFile(novelId, it).delete() }
        if (dropped > 0) _changes.update { it + 1 }
    }

    /**
     * Tắt giữ sẵn và xóa mọi thứ của truyện.
     *
     * @param novelId Mã truyện.
     */
    @Synchronized
    internal fun remove(novelId: String) {
        folder(novelId).deleteRecursively()
        _changes.update { it + 1 }
    }

    /**
     * Liệt kê các truyện có ít nhất một chương trên máy.
     *
     * @return Thông tin truyện.
     */
    internal fun novels(): List<OnlineNovelDetail> = ownerFolder().listFiles().orEmpty().mapNotNull { folder ->
        read(File(folder, DETAIL_FILE), OnlineNovelDetail::class.java)?.takeIf { savedChapters(it.novelId).isNotEmpty() }
    }

    private fun ownerFolder() = File(root, SyncBooks.sha256(owner()))

    private fun folder(novelId: String) = File(ownerFolder(), SyncBooks.sha256(novelId))

    private fun chapterFile(novelId: String, chapter: Int) = File(folder(novelId), "$chapter.$CHAPTER_EXTENSION")

    /**
     * Đọc một file JSON.
     *
     * @param file File.
     * @param type Kiểu dữ liệu.
     * @return Dữ liệu, `null` khi không có file hoặc file hỏng.
     */
    private fun <T> read(file: File, type: Class<T>): T? = try {
        if (file.isFile) gson.fromJson(file.readText(), type) else null
    } catch (_: IOException) {
        null
    } catch (_: JsonParseException) {
        null
    }

    /**
     * Ghi trọn một file rồi mới thay file cũ, để app bị tắt giữa chừng không để lại file dở.
     *
     * @param file File đích.
     * @param value Dữ liệu.
     * @throws IOException Khi không ghi được, ví dụ máy hết chỗ.
     */
    private fun write(file: File, value: Any) {
        file.parentFile?.mkdirs()
        val temporary = File(file.path + ".tmp")
        temporary.writeText(gson.toJson(value))
        if (!temporary.renameTo(file)) {
            // Windows không cho đổi tên đè lên file đang có.
            file.delete()
            if (!temporary.renameTo(file)) throw IOException("Không thay được ${file.name}")
        }
        _changes.update { it + 1 }
    }

    internal companion object {
        const val FOLDER = "online_chapters"
        private const val KEPT_FILE = "kept.json"
        private const val DETAIL_FILE = "detail.json"
        private const val CHAPTER_EXTENSION = "chapter"
    }
}
