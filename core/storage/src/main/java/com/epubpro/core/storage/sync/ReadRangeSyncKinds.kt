package com.epubpro.core.storage.sync

import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.repository.ReadRangeRepository
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

/** Lựa chọn dùng chung phần đã đọc của từng sách; bật ở một máy là bật ở mọi máy của tài khoản. */
@Singleton
class ReadShareSyncKind @Inject constructor(
    private val books: SyncBooks,
    private val store: SharedReadStore
) : SyncKind {
    override val name: String = "readshare"

    /** Tắt là ghi "tắt" chứ không xóa, để máy ngoại tuyến lâu ngày không bật lại. */
    override val sendsDeletions: Boolean = false

    override suspend fun read(): LocalItems {
        val shelf = books.shelf()
        val values = store.choices().filterKeys { it in shelf.booksByKey }
            .mapValues { (_, isShared) -> JsonObject().apply { addProperty(FIELD_ON, isShared) } }
        return LocalItems(values) { it in shelf.booksByKey }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
        if (value != null) store.choose(itemId, value.flag(FIELD_ON))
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
        const val FIELD_ON = "on"
    }
}

/**
 * Nhận dạng một chương trong file sách.
 *
 * @property title Tên chương.
 * @property code Mã của đúng nội dung file chương; cùng mã thì cách chia đoạn cũng giống.
 */
data class ChapterMark(val title: String, val code: String)

/** Tính [ChapterMark] từ mục lục ZIP của sách, không phải đọc chữ. */
@Singleton
class ChapterMarkReader @Inject constructor(
    private val engine: EpubEngine,
    private val storage: EpubStorageManager
) {
    private class Cached(val length: Long, val modifiedAt: Long, val marks: List<ChapterMark>)

    private val cache = ConcurrentHashMap<String, Cached>()

    /**
     * Đọc các chương của một sách.
     *
     * @param book Sách trên kệ.
     * @return Các chương theo thứ tự, `null` khi không đọc được file.
     */
    suspend fun read(book: Book): List<ChapterMark>? = withContext(Dispatchers.IO) {
        val file = storage.getBookFile(book.filePath)
        cache[book.id]?.takeIf { it.length == file.length() && it.modifiedAt == file.lastModified() }
            ?.let { return@withContext it.marks }
        val length = file.length()
        val modifiedAt = file.lastModified()
        try {
            marksOf(file).also { cache[book.id] = Cached(length, modifiedAt, it) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
    }

    private suspend fun marksOf(file: File): List<ChapterMark> {
        val headers = engine.extractChapterHeaders(file)
        return ZipFile(file).use { zip ->
            headers.map { header ->
                val entry = zip.getEntry(header.entryName) ?: throw IOException("Thiếu ${header.entryName}")
                ChapterMark(header.title, "%08x-%x".format(entry.crc, entry.size))
            }
        }
    }
}

/**
 * Phần đã đọc của các sách đang dùng chung. Chỉ gửi số thứ tự chương, mã nội dung chương và các khoảng, không gửi chữ.
 *
 * Mỗi mục gồm [CHAPTERS_PER_ITEM] chương liền nhau. Khoảng của máy khác chỉ được dùng khi chương ở cùng vị trí có đúng
 * nội dung đó, vì khác nội dung thì số đoạn trỏ sang chữ khác và có thể lộ phần chưa đọc.
 */
@Singleton
class ReadRangeSyncKind @Inject constructor(
    private val books: SyncBooks,
    private val ranges: ReadRangeRepository,
    private val marks: ChapterMarkReader,
    private val store: SharedReadStore
) : SyncKind {
    override val name: String = "readrange"

    /** App không có chỗ xóa phần đã đọc; thiếu trên máy chỉ có nghĩa là sách được cài lại hoặc đổi bản. */
    override val sendsDeletions: Boolean = false

    /** Một bản của sách trên máy này. */
    private class Copy(val bookId: String, val marks: List<ChapterMark>)

    override suspend fun read(): LocalItems {
        val copiesByKey = sharedCopies()
        copiesByKey.forEach { (key, copies) -> store.unmatched(key).forEach { (part, value) -> join(key, part, value, copies) } }
        val values = HashMap<String, JsonObject>()
        copiesByKey.forEach { (key, copies) ->
            val chapters = copies.flatMap { copy ->
                ranges.get(copy.bookId).values.mapNotNull { chapter ->
                    copy.marks.getOrNull(chapter.chapterIndex)
                        ?.takeIf { chapter.chapterTitle.isEmpty() || it.title == chapter.chapterTitle }
                        ?.let { Triple(chapter.chapterIndex, it.code, chapter.ranges) }
                }
            }
            store.unmatched(key).forEach { (part, value) -> values["$key/$part"] = value }
            chapters.forEach { (index, code, read) ->
                addTo(values.getOrPut("$key/${index / CHAPTERS_PER_ITEM}", ::JsonObject), index, code, read)
            }
            values.values.removeAll { it.size() == 0 }
        }
        return LocalItems(values) { itemId -> keyOf(itemId) in copiesByKey }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
        val key = keyOf(itemId)
        // Báo "chưa áp dụng được" thì lần gửi sau sẽ đè lên phần của máy kia; ném lỗi để lượt sau làm lại từ đầu.
        val copies = sharedCopies()[key] ?: throw IOException("Sách vừa bị xóa hoặc vừa tắt dùng chung")
        val part = itemId.substringAfterLast('/').toIntOrNull() ?: return true
        join(key, part, value ?: return true, copies)
        store.notifyChanged()
        return true
    }

    /**
     * Ghép phần nhận được vào các chương đúng nội dung, để dành phần còn lại.
     *
     * @param key Khóa sách.
     * @param part Số thứ tự nhóm chương.
     * @param value Nội dung mục.
     * @param copies Các bản của sách trên máy này.
     */
    private suspend fun join(key: String, part: Int, value: JsonObject, copies: List<Copy>) {
        val unmatched = JsonObject()
        val matched = copies.associate { it.bookId to mutableListOf<ReadChapter>() }
        forEachChapter(value) { index, code, read ->
            val owners = copies.filter { it.marks.getOrNull(index)?.code == code }
            owners.forEach { matched.getValue(it.bookId) += ReadChapter(index, it.marks[index].title, read) }
            if (owners.isEmpty()) addTo(unmatched, index, code, read)
        }
        matched.forEach { (bookId, chapters) -> if (chapters.isNotEmpty()) ranges.mergeIn(bookId, chapters) }
        store.saveUnmatched(key, part, unmatched)
    }

    /** Đã đọc ở máy nào cũng là đã đọc, nên gộp là lấy cả hai. */
    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult {
        if (remote == null) return MergeResult.KeepLocal
        if (local == null) return MergeResult.TakeRemote
        return MergeResult.Merged(union(remote, local))
    }

    /**
     * Máy chủ thay cả nhóm chương, nên nhóm gửi đi phải còn đủ phần đã có trên đó: xóa một trong hai bản của cùng cuốn
     * sách làm nhóm thiếu các chương chỉ bản đó có.
     */
    override fun completeForSending(local: JsonObject, remote: JsonObject?): JsonObject =
        if (remote == null) local else union(remote, local)

    /**
     * Đếm chương đọc ở máy khác chưa ghép được mà máy này cũng chưa đọc hết.
     *
     * @param key Khóa sách.
     * @param bookId Bản đang mở trên máy này.
     * @return Số chương.
     */
    internal suspend fun unmatchedCount(key: String, bookId: String): Int {
        val unmatched = store.unmatched(key).values.ifEmpty { return 0 }
        val read = ranges.get(bookId)
        val missing = HashSet<Int>()
        unmatched.forEach { value ->
            forEachChapter(value) { index, _, _ -> if (read[index]?.isWhole != true) missing += index }
        }
        return missing.size
    }

    /**
     * Lấy các sách đang dùng chung.
     *
     * @return Các bản theo khóa sách; sách không đọc được file thì không có mặt, để không bị coi là chưa đọc gì.
     */
    private suspend fun sharedCopies(): Map<String, List<Copy>> {
        val shared = store.choices().filterValues { it }.keys
        if (shared.isEmpty()) return emptyMap()
        return books.shelf().booksByKey.filterKeys { it in shared }.mapNotNull { (key, onShelf) ->
            val copies = onShelf.map { Copy(it.id, marks.read(it) ?: return@mapNotNull null) }
            key to copies
        }.toMap()
    }

    internal companion object {
        /** Đủ nhỏ để một mục đầy khoảng lẻ vẫn dưới 64 KB, đủ lớn để truyện nghìn chương chỉ có vài chục mục. */
        const val CHAPTERS_PER_ITEM = 50
        private const val DECIMALS = 4

        private fun keyOf(itemId: String) = itemId.substringBeforeLast('/')

        /**
         * Duyệt các chương trong nội dung một mục, bỏ qua chỗ hỏng.
         *
         * @param value Nội dung mục.
         * @param action Nhận vị trí chương, mã nội dung và các khoảng.
         */
        private inline fun forEachChapter(value: JsonObject, action: (Int, String, List<ReadRange>) -> Unit) {
            value.entrySet().forEach { (chapter, editions) ->
                val index = chapter.toIntOrNull()?.takeIf { it >= 0 } ?: return@forEach
                (editions as? JsonObject)?.keySet()?.forEach { code ->
                    val read = decode(editions.text(code).orEmpty())
                    if (read.isNotEmpty()) action(index, code, read)
                }
            }
        }

        /**
         * Lấy đủ phần đã đọc của cả hai bên, theo vị trí và mã nội dung chương.
         *
         * @param remote Bản trên máy chủ.
         * @param local Bản trên máy này.
         * @return Nội dung mục đã gộp.
         */
        private fun union(remote: JsonObject, local: JsonObject) = JsonObject().also { all ->
            listOf(remote, local).forEach { side ->
                forEachChapter(side) { index, code, read -> addTo(all, index, code, read) }
            }
        }

        /**
         * Thêm các khoảng của một chương vào nội dung mục, gộp với khoảng đã có của đúng bản chương đó.
         *
         * @param value Nội dung mục.
         * @param index Vị trí chương.
         * @param code Mã nội dung chương.
         * @param read Các khoảng.
         */
        private fun addTo(value: JsonObject, index: Int, code: String, read: List<ReadRange>) {
            val known = value.get(index.toString()) as? JsonObject
            val text = encode(decode(known?.text(code).orEmpty()) + read)
            if (text.isEmpty()) return
            val editions = known ?: JsonObject().also { value.add(index.toString(), it) }
            editions.addProperty(code, text)
        }

        /**
         * Ghi các khoảng thành chữ; cùng một phần đã đọc luôn ra cùng một chuỗi.
         *
         * @param read Các khoảng.
         * @return Các cặp `đầu:cuối` cách nhau bằng `;`, cuối trống là hết chương.
         */
        internal fun encode(read: List<ReadRange>): String = read
            .map { ReadRange(round(it.start), if (it.end >= ReadRange.CHAPTER_END) ReadRange.CHAPTER_END else round(it.end)) }
            .fold(emptyList(), ReadChapter::merge)
            .joinToString(";") { "${plain(it.start)}:${if (it.end >= ReadRange.CHAPTER_END) "" else plain(it.end)}" }

        /**
         * Đọc lại chữ của [encode].
         *
         * @param text Chữ nhận được.
         * @return Các khoảng; cặp hỏng bị bỏ qua.
         */
        internal fun decode(text: String): List<ReadRange> = text.split(';').mapNotNull { pair ->
            val start = pair.substringBefore(':', "").toDoubleOrNull() ?: return@mapNotNull null
            val end = pair.substringAfter(':', "").let { if (it.isEmpty()) ReadRange.CHAPTER_END else it.toDoubleOrNull() }
                ?: return@mapNotNull null
            ReadRange(start, end).takeIf { start >= 0.0 && end > start && end <= ReadRange.CHAPTER_END }
        }

        private fun round(value: Double): Double =
            BigDecimal.valueOf(value).setScale(DECIMALS, RoundingMode.HALF_UP).toDouble()

        private fun plain(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
    }
}
