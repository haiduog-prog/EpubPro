package com.epubpro.core.storage.sync

import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.database.entity.ListeningOfferEntity
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.TtsPlaybackSnapshotStore
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ChapterDescriptor
import com.epubpro.domain.model.ChapterNumberNormalizer
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.repository.ListeningPlaceRepository
import com.epubpro.domain.repository.OpenListeningSession
import com.google.gson.JsonObject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Chỗ nghe dở của từng sách.
 *
 * Chương được ghi theo số trên máy chủ với truyện có trên máy chủ, để máy đã tải EPUB và máy nghe online hiểu nhau;
 * sách khác ghi theo thứ tự trong file. Không bao giờ dời chỗ của phiên nghe đang mở: khi đó chỗ của máy kia thành một
 * lời mời.
 */
@Singleton
class ListeningSyncKind @Inject constructor(
    private val books: SyncBooks,
    private val places: ListeningPlaceRepository,
    private val dao: LibrarySyncDao,
    private val epubEngine: EpubEngine,
    private val storage: EpubStorageManager,
    private val snapshots: TtsPlaybackSnapshotStore,
    private val openSession: OpenListeningSession
) : SyncKind {
    override val name: String = "listening"

    /** Xóa sách trên một máy không có nghĩa là máy kia thôi nghe. */
    override val sendsDeletions: Boolean = false

    private val _arrivals = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** ID các sách vừa nhận chỗ nghe mới. */
    val arrivals: SharedFlow<String> = _arrivals.asSharedFlow()

    /** Chỗ nghe đã đổi sang dạng gửi đi, để không phải mở lại file EPUB khi chưa có gì đổi. */
    private val encoded = ConcurrentHashMap<String, Pair<ListeningPlace, JsonObject>>()

    override suspend fun read(): LocalItems {
        val shelf = books.shelf()
        val newest = places.observeAll().first()
            .mapNotNull { place -> shelf.keyOf(place.bookId)?.let { it to place } }
            .groupBy({ it.first }, { it.second })
            // Cùng truyện, cùng lúc thì lấy sách trên kệ vì có số đoạn của file EPUB.
            .mapValues { (_, same) ->
                same.maxWith(compareBy({ it.updatedAt }, { OnlineBookId.novelIdOrNull(it.bookId) == null }))
            }
        val values = newest.mapNotNull { (key, place) ->
            val book = shelf.booksByKey[key]?.firstOrNull { it.id == place.bookId }
            encode(place, book)?.let { key to it }
        }.toMap()
        // Có chỗ nghe mà không đọc được file để đổi số chương thì chưa đụng tới mục đó.
        val unreadable = newest.keys - values.keys
        return LocalItems(values) { it !in unreadable && shelf.bookIdsOf(it).isNotEmpty() }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
        val shelf = books.shelf()
        val received = value?.let { placesFrom(itemId, it, shelf) }.orEmpty()
        if (received.isEmpty()) return true
        val listeningTo = openSession.bookId()
        received.firstOrNull { it.bookId == listeningTo }?.let { place ->
            offer(place, deviceName)
            return false
        }
        val bookIds = received.map { it.bookId }
        received.forEach { places.save(it) }
        dao.deleteOffers(bookIds)
        // Bấm phát từ widget hay tai nghe phải về chỗ vừa nhận, không phải câu cuối nghe trên máy này.
        snapshots.getSnapshot()?.takeIf { it.bookId in bookIds }
            ?.let { snapshots.saveSnapshot(it.copy(isReadingPlace = true)) }
        bookIds.forEach { _arrivals.emit(it) }
        return true
    }

    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult {
        if (remote == null) return MergeResult.KeepLocal
        if (local == null || isSameSpot(local, remote)) return MergeResult.TakeRemote
        if (base == null) {
            // Lần đầu hai máy gặp nhau: chưa có mốc chung nên theo lần nghe gần hơn.
            val isRemoteNewer = remote.long(FIELD_AT) > local.long(FIELD_AT)
            return if (isRemoteNewer) MergeResult.TakeRemote else MergeResult.KeepLocal
        }
        // Máy này chỉ ghi khác cách, chưa nghe đi đâu so với mốc chung.
        if (isSameSpot(local, base)) return MergeResult.TakeRemote
        placesFrom(itemId, remote, books.shelf()).forEach { offer(it, deviceName) }
        return MergeResult.WaitForUser
    }

    /**
     * Ghi lời mời nghe từ chỗ của máy khác, bỏ qua khi máy này đang ở gần đó.
     *
     * @param remote Chỗ nghe của máy khác.
     * @param deviceName Tên máy khác.
     */
    private suspend fun offer(remote: ListeningPlace, deviceName: String) {
        val here = places.get(remote.bookId)?.point
        val isNear = here != null && !remote.point.isAwayFrom(here.chapterIndex, here.paragraphIndex)
        if (!isNear) dao.saveOffers(listOf(ListeningOfferEntity.of(remote, deviceName)))
    }

    /**
     * Cho biết hai chỗ nghe có phải cùng một câu không.
     *
     * @param first Chỗ thứ nhất.
     * @param second Chỗ thứ hai.
     * @return `true` khi cùng chương và cùng dấu vết câu, hoặc cùng đoạn của cùng một dạng nội dung.
     */
    private fun isSameSpot(first: JsonObject, second: JsonObject): Boolean {
        if (first.int(FIELD_CHAPTER) != second.int(FIELD_CHAPTER)) return false
        val sentence = first.text(FIELD_SENTENCE)
        if (sentence != null && sentence == second.text(FIELD_SENTENCE)) return true
        return sentence == null && second.text(FIELD_SENTENCE) == null &&
            first.text(FIELD_FORM) == second.text(FIELD_FORM) && first.int(FIELD_PARAGRAPH) == second.int(FIELD_PARAGRAPH)
    }

    /**
     * Đổi chỗ nghe trên máy sang dạng gửi đi.
     *
     * @param place Chỗ nghe.
     * @param book Sách trên kệ; `null` khi là phiên nghe online.
     * @return Nội dung gửi đi, `null` khi không đọc được file để biết số chương.
     */
    private suspend fun encode(place: ListeningPlace, book: Book?): JsonObject? {
        encoded[place.bookId]?.let { (known, value) -> if (known == place) return value }
        val chapters = book?.takeIf(::usesServerNumbers)?.let { chaptersOf(it) ?: return null }
        val numberOf = { index: Int ->
            if (chapters == null) index + 1
            else ChapterNumberNormalizer.toCanonicalChapterNumber(chapters, index, book.onlineNovelId)
        }
        val value = JsonObject().apply {
            addProperty(FIELD_CHAPTER, numberOf(place.point.chapterIndex))
            addPoint(place.point)
            addProperty(FIELD_FORM, if (book == null) FORM_WEB else FORM_FILE)
            addProperty(FIELD_PROGRESS, place.bookProgress.toDouble())
            addProperty(FIELD_CHAPTERS, place.totalChapters)
            addProperty(FIELD_AT, place.updatedAt)
            place.sleepTimerStart?.let { start ->
                add(FIELD_TIMER, JsonObject().apply {
                    addProperty(FIELD_CHAPTER, numberOf(start.chapterIndex))
                    addPoint(start)
                })
            }
        }
        encoded[place.bookId] = place to value
        return value
    }

    /**
     * Đổi chỗ nghe nhận được sang chương của từng sách trên máy này.
     *
     * @param key Khóa sách.
     * @param value Nội dung nhận được.
     * @param shelf Kệ sách.
     * @return Chỗ nghe cho sách trên kệ và cho phiên nghe online của cùng truyện.
     */
    private suspend fun placesFrom(key: String, value: JsonObject, shelf: SyncShelf): List<ListeningPlace> =
        shelf.bookIdsOf(key).mapNotNull { bookId ->
            val book = shelf.booksByKey[key]?.firstOrNull { it.id == bookId }
            val chapters = book?.let { chaptersOf(it) ?: return@mapNotNull null }
            val isSameForm = value.text(FIELD_FORM) == if (book == null) FORM_WEB else FORM_FILE
            fun pointOf(point: JsonObject): BookPoint {
                val number = point.int(FIELD_CHAPTER).coerceAtLeast(1)
                return BookPoint(
                    chapterIndex = when {
                        chapters == null -> number - 1
                        usesServerNumbers(book) ->
                            ChapterNumberNormalizer.toEpubChapterIndex(chapters, number, book.onlineNovelId)
                        else -> (number - 1).coerceIn(0, chapters.lastIndex.coerceAtLeast(0))
                    },
                    // Bản online và file EPUB chia đoạn khác nhau: khi khác dạng thì chỉ tìm theo câu.
                    paragraphIndex = if (isSameForm) point.int(FIELD_PARAGRAPH).coerceAtLeast(0) else 0,
                    paragraphFraction = if (isSameForm) point.float(FIELD_FRACTION).coerceIn(0f, 1f) else 0f,
                    sentenceKey = point.text(FIELD_SENTENCE)
                )
            }
            ListeningPlace(
                bookId = bookId,
                point = pointOf(value),
                bookProgress = value.float(FIELD_PROGRESS).coerceIn(0f, 1f),
                totalChapters = chapters?.size ?: value.int(FIELD_CHAPTERS).coerceAtLeast(0),
                // Đồng hồ máy kia chạy nhanh thì không để chỗ này mới hơn mọi lần nghe sắp tới.
                updatedAt = value.long(FIELD_AT).coerceIn(0L, System.currentTimeMillis()),
                sleepTimerStart = (value.get(FIELD_TIMER) as? JsonObject)?.let(::pointOf)
            )
        }

    /**
     * Cho biết chương của sách được ghi theo số trên máy chủ hay theo thứ tự trong file.
     *
     * @param book Sách trên kệ.
     * @return `true` khi sách gắn với truyện trên máy chủ.
     */
    private fun usesServerNumbers(book: Book): Boolean = !book.onlineNovelId.isNullOrBlank()

    /**
     * Đọc danh sách chương của sách.
     *
     * @param book Sách trên kệ.
     * @return Các chương, `null` khi file mất hoặc không có chương nào.
     */
    private suspend fun chaptersOf(book: Book): List<ChapterDescriptor>? {
        val file: File = storage.getBookFile(book.filePath)
        if (!file.isFile) return null
        return epubEngine.extractChapterHeaders(file)
            .map { ChapterDescriptor(it.index, it.title, it.entryName, it.countsAsServerChapter) }
            .takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val FIELD_CHAPTER = "chapter"
        const val FIELD_PARAGRAPH = "paragraph"
        const val FIELD_FRACTION = "fraction"
        const val FIELD_SENTENCE = "sentence"
        const val FIELD_FORM = "form"
        const val FIELD_PROGRESS = "progress"
        const val FIELD_CHAPTERS = "chapters"
        const val FIELD_AT = "at"
        const val FIELD_TIMER = "timer"
        const val FORM_WEB = "web"
        const val FORM_FILE = "file"

        /**
         * Ghi đoạn, phần đoạn và dấu vết câu của một điểm.
         *
         * @param point Điểm trong sách.
         */
        fun JsonObject.addPoint(point: BookPoint) {
            addProperty(FIELD_PARAGRAPH, point.paragraphIndex)
            addProperty(FIELD_FRACTION, point.paragraphFraction.toDouble())
            point.sentenceKey?.let { addProperty(FIELD_SENTENCE, it) }
        }
    }
}
