package com.epubpro.core.storage.sync

import com.epubpro.core.storage.ConvertDictionaryStore
import com.epubpro.core.storage.ListeningHistoryStore
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.domain.model.ListeningMark
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.repository.BookRepository
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Chỗ đang đọc của sách riêng và truyện lưu từ web. Truyện có trên máy chủ không đi đường này vì đã có API tiến độ dùng
 * chung với trang web.
 */
@Singleton
class ReadingPlaceSyncKind @Inject constructor(
    private val books: SyncBooks,
    private val repository: BookRepository
) : SyncKind {
    override val name: String = "reading"

    /** Xóa sách trên một máy không có nghĩa là máy kia mất chỗ đọc. */
    override val sendsDeletions: Boolean = false

    private val _arrivals = MutableSharedFlow<ReadingProgress>(extraBufferCapacity = 16)

    /** Chỗ đọc vừa nhận từ máy khác, để màn đang mở sách đó hỏi người đọc. */
    val arrivals: SharedFlow<ReadingProgress> = _arrivals.asSharedFlow()

    override suspend fun read(): LocalItems {
        val places = repository.getAllReadingProgress().first()
        val shelf = books.shelf()
        val values = places
            .mapNotNull { place -> shelf.keyByBookId[place.bookId]?.takeIf(::isPersonal)?.let { it to place } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, copies) -> encode(copies.maxBy { it.updatedAt }) }
        return LocalItems(values) { isPersonal(it) && it in shelf.booksByKey }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
        val place = value?.text(FIELD_PLACE) ?: return true
        val chapter = value.int(FIELD_CHAPTER)
        books.shelf().booksByKey[itemId].orEmpty()
            // Truyện web trên máy này có thể chưa tải tới chương đó.
            .filter { chapter >= 0 && (it.totalChapters <= 0 || chapter < it.totalChapters) }
            .forEach { book ->
                val progress = ReadingProgress(
                    bookId = book.id,
                    currentCfi = place,
                    chapterIndex = chapter,
                    pageIndex = value.int(FIELD_PAGE).coerceAtLeast(1),
                    progressPercentage = value.float("percent").coerceIn(0f, 1f),
                    totalChapters = book.totalChapters.takeIf { it > 0 } ?: value.int("chapters"),
                    // Đồng hồ máy kia chạy nhanh thì không để chỗ này mới hơn mọi lần đọc sắp tới.
                    updatedAt = value.long(FIELD_AT).coerceIn(1L, System.currentTimeMillis())
                )
                repository.saveReadingProgress(progress)
                _arrivals.emit(progress)
            }
        return true
    }

    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult = when {
        remote == null -> MergeResult.KeepLocal
        local == null || isSameSpot(local, remote) -> MergeResult.TakeRemote
        // Chỉ mở sách rồi đóng lại cũng ghi giờ mới: bên không đi đâu thì theo bên đã đọc tiếp.
        base != null && isSameSpot(local, base) -> MergeResult.TakeRemote
        base != null && isSameSpot(remote, base) -> MergeResult.KeepLocal
        remote.long(FIELD_AT) > local.long(FIELD_AT) -> MergeResult.TakeRemote
        else -> MergeResult.KeepLocal
    }

    private companion object {
        const val FIELD_PLACE = "place"
        const val FIELD_CHAPTER = "chapter"
        const val FIELD_PAGE = "page"
        const val FIELD_AT = "at"

        /**
         * Cho biết khóa có phải của sách không có trên máy chủ.
         *
         * @param key Khóa sách.
         * @return `true` với sách riêng và truyện lưu từ web.
         */
        fun isPersonal(key: String): Boolean = !key.startsWith("novel")

        /**
         * So hai chỗ đọc, bỏ qua phần lẻ trong đoạn vì cỡ chữ khác nhau thì trang bắt đầu ở phần khác nhau.
         *
         * @param first Chỗ thứ nhất.
         * @param second Chỗ thứ hai.
         * @return `true` khi cùng chương và cùng đoạn.
         */
        fun isSameSpot(first: JsonObject, second: JsonObject): Boolean =
            first.int(FIELD_CHAPTER) == second.int(FIELD_CHAPTER) &&
                first.text(FIELD_PLACE)?.substringBefore('@') == second.text(FIELD_PLACE)?.substringBefore('@')

        /**
         * Đổi chỗ đọc sang dạng gửi đi.
         *
         * @param progress Chỗ đọc.
         * @return Nội dung gửi đi.
         */
        fun encode(progress: ReadingProgress) = JsonObject().apply {
            addProperty(FIELD_PLACE, progress.currentCfi)
            addProperty(FIELD_CHAPTER, progress.chapterIndex)
            addProperty(FIELD_PAGE, progress.pageIndex)
            addProperty("percent", progress.progressPercentage.toDouble())
            addProperty("chapters", progress.totalChapters)
            addProperty(FIELD_AT, progress.updatedAt)
        }
    }
}

/** Các mốc đã nghe tới gần đây của sách trên kệ, để tìm lại chỗ ngủ quên từ máy kia. */
@Singleton
class ListeningMarksSyncKind @Inject constructor(
    private val books: SyncBooks,
    private val history: ListeningHistoryStore
) : SyncKind {
    override val name: String = "heard"
    override val sendsDeletions: Boolean = false

    override suspend fun read(): LocalItems {
        val shelf = books.shelf()
        val values = shelf.booksByKey.mapNotNull { (key, copies) ->
            val marks = copies.flatMap { history.read(it.id) }.sortedBy { it.recordedAt }.takeLast(MAX_MARKS)
            if (marks.isEmpty()) null else key to encode(marks)
        }.toMap()
        return LocalItems(values) { it in shelf.booksByKey }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
        val marks = value?.let(::decode).orEmpty()
        if (marks.isNotEmpty()) books.shelf().booksByKey[itemId].orEmpty().forEach { history.addAll(it.id, marks) }
        return true
    }

    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult = mergeByField(base, local, remote)

    private companion object {
        /** Khoảng 3 giờ nghe gần nhất. */
        const val MAX_MARKS = 36

        /**
         * Đổi các mốc sang dạng gửi đi, khóa là giờ nghe để hai máy gộp được.
         *
         * @param marks Các mốc.
         * @return Nội dung gửi đi.
         */
        fun encode(marks: List<ListeningMark>) = JsonObject().apply {
            marks.forEach { mark ->
                add(mark.recordedAt.toString(), JsonObject().apply {
                    addProperty("chapter", mark.chapterIndex)
                    addProperty("paragraph", mark.paragraphIndex)
                    addProperty("fraction", mark.fraction.toDouble())
                    addProperty("text", mark.text)
                })
            }
        }

        /**
         * Đọc lại các mốc.
         *
         * @param value Nội dung nhận được.
         * @return Các mốc; mục hỏng bị bỏ qua.
         */
        fun decode(value: JsonObject): List<ListeningMark> = value.entrySet().mapNotNull { (at, mark) ->
            val recordedAt = at.toLongOrNull() ?: return@mapNotNull null
            (mark as? JsonObject)?.let {
                ListeningMark(
                    recordedAt = recordedAt,
                    chapterIndex = it.int("chapter").coerceAtLeast(0),
                    paragraphIndex = it.int("paragraph").coerceAtLeast(0),
                    fraction = it.float("fraction").coerceIn(0f, 1f),
                    text = it.text("text").orEmpty()
                )
            }
        }
    }
}

/** Bảng Name riêng và công tắc Convert của từng sách; mỗi tên là một trường nên hai máy thêm tên khác nhau vẫn đủ cả. */
@Singleton
class BookNamesSyncKind @Inject constructor(
    private val books: SyncBooks,
    private val dictionaries: ConvertDictionaryStore
) : SyncKind {
    override val name: String = "names"
    override val sendsDeletions: Boolean = true

    override suspend fun read(): LocalItems {
        // Đọc kệ hai lần: sách bị xóa xen giữa thì bảng Name vừa mất không bị hiểu là người dùng xóa.
        val before = books.shelf()
        val values = before.booksByKey.mapNotNull { (key, copies) ->
            copies.firstNotNullOfOrNull { encode(dictionaries.bookNames(it.id), dictionaries.isConvertEnabled(it.id)) }
                ?.let { key to it }
        }.toMap()
        val after = books.shelf()
        return LocalItems(values) { it in before.booksByKey && it in after.booksByKey }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
        val names = (value?.get(FIELD_NAMES) as? JsonObject)?.entrySet().orEmpty()
            .mapNotNull { (source, target) -> target.takeIf { it.isJsonPrimitive }?.let { source to it.asString } }
        books.shelf().booksByKey[itemId].orEmpty().forEach { book ->
            dictionaries.replaceBookNames(book.id, names)
            dictionaries.setConvertEnabled(book.id, value?.flag(FIELD_CONVERT) == true)
        }
        return true
    }

    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult = mergeByField(base, local, remote)

    private companion object {
        const val FIELD_NAMES = "names"
        const val FIELD_CONVERT = "convert"

        /**
         * Đổi bảng Name sang dạng gửi đi.
         *
         * @param names Các cặp chữ Hán và tên tiếng Việt.
         * @param isConvertEnabled Sách đang bật Convert.
         * @return Nội dung gửi đi, `null` khi sách không có gì riêng.
         */
        fun encode(names: List<Pair<String, String>>, isConvertEnabled: Boolean): JsonObject? {
            if (names.isEmpty() && !isConvertEnabled) return null
            return JsonObject().apply {
                add(FIELD_NAMES, JsonObject().apply { names.forEach { (source, target) -> addProperty(source, target) } })
                addProperty(FIELD_CONVERT, isConvertEnabled)
            }
        }
    }
}

/** Cài đặt trang đọc, giao diện và hai công tắc bộ lọc; gộp theo từng cài đặt. */
@Singleton
class ReaderSettingsSyncKind @Inject constructor(private val preferences: ReaderPreferencesManager) : SyncKind {
    override val name: String = "settings"

    /** Xóa dữ liệu app trên một máy không đưa cài đặt của máy kia về mặc định. */
    override val sendsDeletions: Boolean = false

    override suspend fun read(): LocalItems {
        val settings = preferences.exportSyncedSettings()
            ?.let { JsonParser.parseString(it.toString()).asJsonObject }
        return LocalItems(settings?.let { mapOf(ITEM_READER to it) }.orEmpty()) { it == ITEM_READER }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
        if (value != null) preferences.importSyncedSettings(JSONObject(value.toString()))
        return true
    }

    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult = mergeByField(base, local, remote)

    private companion object {
        const val ITEM_READER = "reader"
    }
}
