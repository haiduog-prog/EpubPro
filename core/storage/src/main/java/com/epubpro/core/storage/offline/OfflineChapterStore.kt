package com.epubpro.core.storage.offline

import android.content.Context
import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.ServerPreferencesManager
import com.epubpro.core.storage.sync.SyncBooks
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.ListeningPace
import com.epubpro.domain.model.OnlineNovelDetail
import com.epubpro.domain.repository.OfflineAmount
import com.epubpro.domain.repository.OfflineListening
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
import java.util.concurrent.ConcurrentHashMap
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
 * @property minutes Số phút nghe cần giữ, `0` khi giữ theo [count] chương.
 * @property isListeningLast `true` khi lần mở chương gần nhất là để nghe.
 * @property filledPace Tốc độ nghe của lượt tải gần nhất; tốc độ đổi thì phải tính lại số chương.
 */
internal data class KeptNovel(
    @SerializedName("novel_id") val novelId: String,
    @SerializedName("count") val count: Int,
    @SerializedName("reading") val readingChapter: Int? = null,
    @SerializedName("listening") val listeningChapter: Int? = null,
    @SerializedName("refresh_at") val refreshRequestedAt: Long = 0L,
    @SerializedName("minutes") val minutes: Int = 0,
    @SerializedName("listening_last") val isListeningLast: Boolean = false,
    @SerializedName("pace") val filledPace: String? = null
) {
    /** Mức giữ sẵn đang chọn. */
    val amount: OfflineAmount
        get() = if (minutes > 0) OfflineAmount.ListeningTime(minutes) else OfflineAmount.Chapters(count)

    /**
     * Các chương được phép tải: chương đang đọc, đang nghe và các chương sau mỗi chỗ. Khi giữ theo thời gian nghe thì đây
     * là mức tối đa, bộ tải dừng sớm hơn khi đã đủ giờ.
     */
    val wantedChapters: List<IntRange>
        get() {
            val ahead = if (minutes > 0) MAX_CHAPTERS_BY_TIME else count
            return listOfNotNull(listeningChapter, readingChapter).distinct().map { it..it + ahead }
        }

    /** Chương sẽ nghe tiếp khi mất mạng: chỗ vừa mở gần nhất. */
    val currentChapter: Int?
        get() = if (isListeningLast) listeningChapter ?: readingChapter else readingChapter ?: listeningChapter

    /**
     * Cho biết một chương đã tải có nên giữ lại không.
     *
     * @param chapter Số chương.
     * @return `true` khi còn trong khoảng cần giữ, tính cả vài chương vừa qua để quay lại nghe.
     */
    fun keeps(chapter: Int): Boolean = isNear(chapter, wantedChapters)

    companion object {
        private const val KEPT_BEHIND = 2

        /** Nhiều chương rất ngắn thì cũng chỉ tải tới mức này. */
        private const val MAX_CHAPTERS_BY_TIME = 200

        /**
         * Cho biết một chương có nằm trong các khoảng cần giữ không, tính cả vài chương vừa qua.
         *
         * @param chapter Số chương.
         * @param ranges Các khoảng cần giữ.
         * @return `true` khi nên giữ.
         */
        fun isNear(chapter: Int, ranges: List<IntRange>): Boolean =
            ranges.any { chapter in it.first - KEPT_BEHIND..it.last }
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
    private val durations = ConcurrentHashMap<Triple<String, Long, ListeningPace>, Long>()

    /** Tăng mỗi khi có gì đó trong kho thay đổi. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /**
     * Đọc lựa chọn giữ sẵn.
     *
     * @param novelId Mã truyện.
     * @param forOwner Chủ của kho theo [currentOwner].
     * @return Lựa chọn, `null` khi truyện không bật giữ sẵn.
     */
    internal fun kept(novelId: String, forOwner: String = owner()): KeptNovel? =
        read(File(folder(novelId, forOwner), KEPT_FILE), KeptNovel::class.java)

    /**
     * Sửa lựa chọn giữ sẵn.
     *
     * @param novelId Mã truyện.
     * @param change Tính lựa chọn mới từ lựa chọn đang có; trả về `null` thì không ghi.
     * @return Lựa chọn sau khi sửa.
     */
    @Synchronized
    internal fun updateKept(novelId: String, change: (KeptNovel?) -> KeptNovel?): KeptNovel? {
        val forOwner = owner()
        val before = kept(novelId, forOwner)
        val after = change(before) ?: return before
        if (after != before) write(File(folder(novelId, forOwner), KEPT_FILE), after)
        return after
    }

    /**
     * Đọc thông tin truyện đã lưu.
     *
     * @param novelId Mã truyện.
     * @param forOwner Chủ của kho theo [currentOwner].
     * @return Thông tin truyện, `null` khi chưa lưu.
     */
    internal fun detail(novelId: String, forOwner: String = owner()): OnlineNovelDetail? =
        read(File(folder(novelId, forOwner), DETAIL_FILE), OnlineNovelDetail::class.java)

    /**
     * Cho biết thông tin truyện được lưu lúc nào.
     *
     * @param novelId Mã truyện.
     * @param forOwner Chủ của kho theo [currentOwner].
     * @return Mili-giây, `0` khi chưa lưu.
     */
    internal fun detailSavedAt(novelId: String, forOwner: String = owner()): Long =
        File(folder(novelId, forOwner), DETAIL_FILE).lastModified()

    /**
     * Lưu thông tin truyện nếu truyện đang bật giữ sẵn.
     *
     * @param detail Thông tin vừa lấy từ máy chủ.
     * @param forOwner Chủ lúc bắt đầu hỏi máy chủ, theo [currentOwner]; đã đổi chủ thì không lưu.
     */
    @Synchronized
    internal fun saveDetail(detail: OnlineNovelDetail, forOwner: String) {
        if (forOwner != owner() || kept(detail.novelId, forOwner) == null) return
        // Đoạn xem trước của hàng nghìn chương không dùng tới khi mất mạng.
        val slim = detail.copy(chapters = detail.chapters.map { it.copy(translatedTextPreview = null) })
        write(File(folder(detail.novelId, forOwner), DETAIL_FILE), slim)
    }

    /**
     * Đọc một chương đã giữ.
     *
     * @param novelId Mã truyện.
     * @param chapter Số chương.
     * @param forOwner Chủ của kho theo [currentOwner].
     * @return Chương, `null` khi chưa có hoặc file hỏng.
     */
    internal fun chapter(novelId: String, chapter: Int, forOwner: String = owner()): SavedChapter? =
        read(chapterFile(novelId, chapter, forOwner), SavedChapter::class.java)?.takeIf { it.content.isNotBlank() }

    /**
     * Ước tính nghe hết một chương đã giữ bao lâu. Kết quả được nhớ lại vì một truyện có thể giữ cả trăm chương.
     *
     * @param novelId Mã truyện.
     * @param chapter Số chương.
     * @param pace Tốc độ nghe.
     * @param forOwner Chủ của kho theo [currentOwner].
     * @return Mili-giây, `null` khi chương chưa có trên máy.
     */
    internal fun listeningMs(novelId: String, chapter: Int, pace: ListeningPace, forOwner: String = owner()): Long? {
        val file = chapterFile(novelId, chapter, forOwner)
        val key = Triple(file.path, file.lastModified(), pace)
        durations[key]?.let { return it }
        val duration = pace.durationMs((chapter(novelId, chapter, forOwner) ?: return null).content)
        if (durations.size >= MAX_DURATIONS) durations.clear()
        durations[key] = duration
        return duration
    }

    /**
     * Tính phần nghe được liên tục từ một chương, dừng trước chương thiếu đầu tiên. Các chương có sau chỗ thiếu không tính
     * vì giọng đọc không tới được.
     *
     * @param novelId Mã truyện.
     * @param fromChapter Chương bắt đầu nghe.
     * @param fromParagraph Đoạn bắt đầu nghe trong chương đó.
     * @param pace Tốc độ nghe.
     * @return Khoảng chương và thời gian nghe.
     */
    internal fun offlineListening(
        novelId: String,
        fromChapter: Int,
        fromParagraph: Int,
        pace: ListeningPace
    ): OfflineListening {
        val first = chapter(novelId, fromChapter) ?: return OfflineListening(fromChapter, fromChapter - 1, 0L)
        var until = fromChapter
        var total = pace.durationMs(first.content, fromParagraph)
        while (true) {
            total += listeningMs(novelId, until + 1, pace) ?: break
            until++
        }
        return OfflineListening(fromChapter, until, total)
    }

    /**
     * Cho biết đang giữ chương cho ai, để lượt tải chạy lâu nhận ra người dùng đã đổi tài khoản hay máy chủ.
     *
     * @return Khóa của tài khoản và máy chủ.
     */
    internal fun currentOwner(): String = owner()

    /**
     * Cho biết một chương được lưu lúc nào.
     *
     * @param novelId Mã truyện.
     * @param chapter Số chương.
     * @param forOwner Chủ của kho theo [currentOwner].
     * @return Mili-giây, `0` khi chưa có.
     */
    internal fun chapterSavedAt(novelId: String, chapter: Int, forOwner: String = owner()): Long =
        chapterFile(novelId, chapter, forOwner).lastModified()

    /**
     * Lưu một chương nếu truyện vẫn đang cần chương đó.
     *
     * @param novelId Mã truyện.
     * @param chapter Số chương.
     * @param saved Nội dung.
     * @param forOwner Chủ của nội dung theo [currentOwner]; đã đổi chủ thì không lưu.
     */
    @Synchronized
    internal fun saveChapter(novelId: String, chapter: Int, saved: SavedChapter, forOwner: String = owner()) {
        if (forOwner != owner() || kept(novelId, forOwner)?.keeps(chapter) != true) return
        write(chapterFile(novelId, chapter, forOwner), saved)
    }

    /**
     * Liệt kê các chương đã giữ.
     *
     * @param novelId Mã truyện.
     * @param forOwner Chủ của kho theo [currentOwner].
     * @return Số các chương, tăng dần.
     */
    internal fun savedChapters(novelId: String, forOwner: String = owner()): List<Int> = folder(novelId, forOwner).listFiles().orEmpty()
        .filter { it.extension == CHAPTER_EXTENSION }.mapNotNull { it.nameWithoutExtension.toIntOrNull() }.sorted()

    /**
     * Xóa các chương đã ra khỏi khoảng cần giữ. Lựa chọn hoặc chủ đã đổi so với lúc bắt đầu lượt tải thì không xóa gì:
     * các khoảng đó tính cho chỗ đọc cũ, lượt tải mới sẽ tự dọn. Đổi chủ giữa lúc đang xóa thì vẫn chỉ đụng tới kho của
     * [forOwner].
     *
     * @param kept Lựa chọn mà lượt tải đã dùng.
     * @param forOwner Chủ lúc bắt đầu lượt tải, theo [currentOwner].
     * @param filled Các khoảng của lượt tải vừa xong.
     */
    @Synchronized
    internal fun dropPassedChapters(kept: KeptNovel, forOwner: String, filled: List<IntRange>) {
        val novelId = kept.novelId
        if (forOwner != owner() || kept(novelId, forOwner) != kept) return
        val dropped = savedChapters(novelId, forOwner).filterNot { KeptNovel.isNear(it, filled) }
            .count { chapterFile(novelId, it, forOwner).delete() }
        if (dropped > 0) _changes.update { it + 1 }
    }

    /**
     * Tắt giữ sẵn và xóa mọi thứ của truyện.
     *
     * @param novelId Mã truyện.
     */
    @Synchronized
    internal fun remove(novelId: String) {
        folder(novelId, owner()).deleteRecursively()
        _changes.update { it + 1 }
    }

    /**
     * Liệt kê các truyện có ít nhất một chương trên máy.
     *
     * @return Thông tin truyện.
     */
    internal fun novels(): List<OnlineNovelDetail> {
        val forOwner = owner()
        return ownerFolder(forOwner).listFiles().orEmpty().mapNotNull { folder ->
            read(File(folder, DETAIL_FILE), OnlineNovelDetail::class.java)
                ?.takeIf { savedChapters(it.novelId, forOwner).isNotEmpty() }
        }
    }

    private fun ownerFolder(forOwner: String) = File(root, SyncBooks.sha256(forOwner))

    private fun folder(novelId: String, forOwner: String) = File(ownerFolder(forOwner), SyncBooks.sha256(novelId))

    private fun chapterFile(novelId: String, chapter: Int, forOwner: String) =
        File(folder(novelId, forOwner), "$chapter.$CHAPTER_EXTENSION")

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
        private const val MAX_DURATIONS = 2_000
        private const val KEPT_FILE = "kept.json"
        private const val DETAIL_FILE = "detail.json"
        private const val CHAPTER_EXTENSION = "chapter"
    }
}
