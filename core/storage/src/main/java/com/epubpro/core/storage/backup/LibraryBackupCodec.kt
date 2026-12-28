package com.epubpro.core.storage.backup

import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.core.storage.WebNovelSource
import com.epubpro.domain.model.AiRule
import com.epubpro.domain.model.AiRuleAction
import com.epubpro.domain.model.AiRuleScope
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.BookSourceFormat
import com.epubpro.domain.model.BookVoiceProfile
import com.epubpro.domain.model.CharacterVoice
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.Highlight
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.ReadingProgress
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Nội dung một bản sao lưu thư viện.
 *
 * @property createdAt Thời điểm sao lưu (mili-giây).
 * @property books Các sách kèm dữ liệu đọc.
 * @property globalRules Quy tắc AI áp dụng cho mọi sách.
 * @property readerSettings Cài đặt đọc; `null` khi người dùng chưa từng đổi cài đặt nào.
 * @property contentFilter Quy tắc lọc nội dung và cách phát âm dùng cho mọi sách.
 * @property onlineListening Chỗ nghe và giọng của các truyện online chưa tải về, không có mặt trong [books].
 */
internal data class LibraryBackup(
    val createdAt: Long,
    val books: List<BackedUpBook>,
    val globalRules: List<AiRule> = emptyList(),
    val readerSettings: JSONObject? = null,
    val contentFilter: ContentFilterPreferences = ContentFilterPreferences(),
    val onlineListening: List<OnlineListening> = emptyList()
)

/**
 * Dữ liệu nghe của một truyện online chưa tải về máy.
 *
 * @property bookId ID của phiên nghe, tạo bằng [OnlineBookId].
 * @property place Chỗ nghe dở.
 * @property voice Giọng riêng của truyện.
 * @property pronunciations Cách phát âm riêng của truyện; `bookId` của từng quy tắc để trống.
 */
internal data class OnlineListening(
    val bookId: String,
    val place: ListeningPlace?,
    val voice: BookVoiceProfile?,
    val pronunciations: List<ContentFilterRule> = emptyList()
)

/**
 * Một cuốn sách trong bản sao lưu.
 *
 * Không chứa đường dẫn trong máy, cookie hay thông tin đăng nhập, để file sao lưu dùng được trên máy khác.
 *
 * @property book Thông tin sách; `filePath` luôn rỗng, `coverPath` chỉ còn khi bìa là liên kết https.
 * @property fileEntry Tên entry chứa file sách; `null` nếu bản sao lưu không kèm file.
 * @property fileSize Dung lượng file sách (byte), để kiểm tra chỗ trống trước khi khôi phục.
 * @property coverEntry Tên entry chứa ảnh bìa; `null` nếu sách không có bìa trong máy.
 * @property progress Chỗ đang đọc.
 * @property bookmarks Dấu trang.
 * @property highlights Đoạn tô màu và ghi chú.
 * @property rules Quy tắc AI riêng của sách.
 * @property convertNames Bảng Name riêng của sách khi đọc Convert.
 * @property isConvertEnabled Sách đang bật Convert.
 * @property webSource Trang nguồn của truyện lưu từ web, để tải thêm chương.
 * @property hasEditedNames Người dùng đã tự sửa tên sách hoặc tác giả.
 * @property hasEditedCover Người dùng đã tự chọn ảnh bìa, nên bìa trong bản sao lưu được ưu tiên hơn bìa trong file.
 * @property voiceCast Nhân vật và giọng đã gán cho sách.
 * @property listening Chỗ nghe dở, tách khỏi chỗ đọc.
 * @property voice Giọng đọc riêng của sách.
 * @property pronunciations Cách phát âm riêng của sách; `bookId` của từng quy tắc để trống vì mã sách ở máy mới có
 *   thể khác.
 * @property contentKey Khóa nhận ra cùng một bản sách trên các máy; `null` khi không tính được hoặc bản sao lưu cũ.
 * @property firstChapters Tên vài chương đầu, để người dùng phân biệt hai bản trùng tên.
 * @property readChapters Phần đã đọc, đã nghe của từng chương.
 * @property chapterCodes Mã nội dung của các chương trong [readChapters], theo số chương; thiếu ở bản sao lưu cũ hoặc khi
 *   không đọc được file sách.
 */
internal data class BackedUpBook(
    val book: Book,
    val fileEntry: String? = null,
    val fileSize: Long = 0L,
    val coverEntry: String? = null,
    val progress: ReadingProgress? = null,
    val bookmarks: List<Bookmark> = emptyList(),
    val highlights: List<Highlight> = emptyList(),
    val rules: List<AiRule> = emptyList(),
    val convertNames: List<Pair<String, String>> = emptyList(),
    val isConvertEnabled: Boolean = false,
    val webSource: WebNovelSource? = null,
    val hasEditedNames: Boolean = false,
    val hasEditedCover: Boolean = false,
    val voiceCast: List<CharacterVoice> = emptyList(),
    val listening: ListeningPlace? = null,
    val voice: BookVoiceProfile? = null,
    val pronunciations: List<ContentFilterRule> = emptyList(),
    val contentKey: String? = null,
    val firstChapters: List<String> = emptyList(),
    val readChapters: List<ReadChapter> = emptyList(),
    val chapterCodes: Map<Int, String> = emptyMap()
)

/** File được chọn không phải bản sao lưu của ứng dụng, hoặc đã hỏng. */
internal class NotALibraryBackupException(cause: Throwable? = null) :
    Exception("Not a library backup", cause)

/**
 * Bản sao lưu do phiên bản ứng dụng mới hơn tạo ra nên chưa đọc được.
 *
 * @property version Số phiên bản định dạng ghi trong file.
 */
internal class NewerLibraryBackupException(val version: Int) :
    Exception("Backup format $version is newer than supported")

/** Chuyển [LibraryBackup] sang JSON và ngược lại. */
internal object LibraryBackupCodec {
    /** Tăng khi định dạng đổi tới mức bản ứng dụng cũ đọc sẽ sai; thêm trường mới thì không cần tăng. */
    const val FORMAT_VERSION = 1
    private const val APP_MARK = "epubpro-library"

    /** Mã sách lấy từ file ngoài chỉ được chứa ký tự an toàn, vì vài nơi dùng nó làm tên file. */
    private val SAFE_ID = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,199}")

    /**
     * Ghi bản sao lưu thành JSON.
     *
     * @param backup Nội dung cần ghi.
     * @return Chuỗi JSON.
     */
    fun encode(backup: LibraryBackup): String = JSONObject()
        .put("app", APP_MARK)
        .put("version", FORMAT_VERSION)
        .put("createdAt", backup.createdAt)
        .put("books", backup.books.toJsonArray(::encodeBook))
        .put("rules", backup.globalRules.toJsonArray(::encodeRule))
        .putOpt("settings", backup.readerSettings)
        .put("filter", encodeFilter(backup.contentFilter))
        .put("online", backup.onlineListening.toJsonArray { item ->
            JSONObject()
                .put("id", item.bookId)
                .putOpt("listening", item.place?.let(::encodeListening))
                .putOpt("voice", item.voice?.let(BookVoiceProfileStore::encode))
                .put("pronunciations", item.pronunciations.toJsonArray(::encodeFilterRule))
        })
        .toString()

    /**
     * Đọc bản sao lưu từ JSON. Mục nào hỏng thì bỏ riêng mục đó, để một dòng lỗi không làm mất cả bản sao lưu.
     *
     * @param json Chuỗi JSON trong file sao lưu.
     * @return Nội dung bản sao lưu.
     * @throws NotALibraryBackupException Khi không phải bản sao lưu của ứng dụng.
     * @throws NewerLibraryBackupException Khi định dạng mới hơn phiên bản đang chạy.
     */
    fun decode(json: String): LibraryBackup {
        val root = try {
            JSONObject(json)
        } catch (error: JSONException) {
            throw NotALibraryBackupException(error)
        }
        if (root.optString("app") != APP_MARK) throw NotALibraryBackupException()
        val version = root.optInt("version", 0)
        if (version > FORMAT_VERSION) throw NewerLibraryBackupException(version)
        return LibraryBackup(
            createdAt = root.optLong("createdAt"),
            books = root.optJSONArray("books").mapObjects(::decodeBook).distinctBy { it.book.id },
            globalRules = root.optJSONArray("rules").mapObjects { decodeRule(it, bookId = null) },
            readerSettings = root.optJSONObject("settings"),
            contentFilter = root.optJSONObject("filter")?.let(::decodeFilter) ?: ContentFilterPreferences(),
            onlineListening = root.optJSONArray("online").mapObjects(::decodeOnlineListening)
        )
    }

    /**
     * Ghi một cuốn sách kèm dữ liệu đọc.
     *
     * @param item Sách cần ghi.
     * @return Object JSON.
     */
    private fun encodeBook(item: BackedUpBook): JSONObject {
        val book = item.book
        return JSONObject()
            .put("id", book.id)
            .put("title", book.title)
            .put("author", book.author)
            .put("format", book.sourceFormat.name)
            .put("addedAt", book.addedAt)
            .put("lastReadAt", book.lastReadAt)
            .put("chapters", book.totalChapters)
            .putOpt("onlineNovelId", book.onlineNovelId)
            .putOpt("coverUrl", book.coverPath)
            .putOpt("file", item.fileEntry)
            .put("fileSize", item.fileSize)
            .putOpt("cover", item.coverEntry)
            .putOpt("progress", item.progress?.let(::encodeProgress))
            .put("bookmarks", item.bookmarks.toJsonArray(::encodeBookmark))
            .put("highlights", item.highlights.toJsonArray(::encodeHighlight))
            .put("rules", item.rules.toJsonArray(::encodeRule))
            .put("names", item.convertNames.toJsonArray { (source, target) ->
                JSONObject().put("source", source).put("target", target)
            })
            .put("convert", item.isConvertEnabled)
            .putOpt("web", item.webSource?.let {
                JSONObject().put("start", it.startUrl).put("last", it.lastChapterUrl)
            })
            .put("editedNames", item.hasEditedNames)
            .put("editedCover", item.hasEditedCover)
            .put("cast", item.voiceCast.toJsonArray {
                JSONObject().put("name", it.name).put("aliases", JSONArray(it.aliases)).putOpt("voice", it.voiceId)
            })
            .putOpt("listening", item.listening?.let(::encodeListening))
            .putOpt("voice", item.voice?.let(BookVoiceProfileStore::encode))
            // Để cạnh sách chứ không chung với "filter": bản ứng dụng cũ sẽ bỏ qua thay vì áp cho mọi sách.
            .put("pronunciations", item.pronunciations.toJsonArray(::encodeFilterRule))
            .putOpt("key", item.contentKey)
            .put("firstChapters", JSONArray(item.firstChapters))
            .put("read", item.readChapters.toJsonArray { chapter ->
                encodeReadChapter(chapter).putOpt("code", item.chapterCodes[chapter.chapterIndex])
            })
    }

    /**
     * Đọc một cuốn sách kèm dữ liệu đọc.
     *
     * @param json Object JSON của sách.
     * @return Sách, hoặc `null` nếu mã sách chứa ký tự không an toàn.
     * @throws JSONException Khi thiếu mã hoặc tên sách.
     */
    private fun decodeBook(json: JSONObject): BackedUpBook? {
        val id = json.getString("id").takeIf { SAFE_ID.matches(it) && ".." !in it } ?: return null
        val format = json.enumOrNull<BookSourceFormat>("format") ?: BookSourceFormat.EPUB
        return BackedUpBook(
            book = Book(
                id = id,
                title = json.getString("title"),
                author = json.optString("author"),
                coverPath = json.stringOrNull("coverUrl")?.takeIf(::isWebCover),
                filePath = "",
                addedAt = json.optLong("addedAt"),
                lastReadAt = json.optLong("lastReadAt"),
                totalChapters = json.optInt("chapters").coerceAtLeast(0),
                onlineNovelId = json.stringOrNull("onlineNovelId"),
                sourceFormat = format
            ),
            fileEntry = json.stringOrNull("file"),
            fileSize = json.optLong("fileSize").coerceAtLeast(0L),
            coverEntry = json.stringOrNull("cover"),
            progress = json.optJSONObject("progress")?.let { runCatching { decodeProgress(it, id) }.getOrNull() },
            bookmarks = json.optJSONArray("bookmarks").mapObjects { decodeBookmark(it, id) },
            highlights = json.optJSONArray("highlights").mapObjects { decodeHighlight(it, id) },
            rules = json.optJSONArray("rules").mapObjects { decodeRule(it, id) },
            convertNames = json.optJSONArray("names").mapObjects { it.getString("source") to it.getString("target") },
            isConvertEnabled = json.optBoolean("convert"),
            webSource = json.optJSONObject("web")?.let(::decodeWebSource),
            hasEditedNames = json.optBoolean("editedNames"),
            hasEditedCover = json.optBoolean("editedCover"),
            voiceCast = json.optJSONArray("cast").mapObjects(::decodeCharacter),
            listening = json.optJSONObject("listening")?.let { decodeListening(it, id) },
            voice = json.optJSONObject("voice")?.let(BookVoiceProfileStore::decode),
            pronunciations = json.optJSONArray("pronunciations").mapObjects(::decodeFilterRule)
                .filter { it.isSpeechOnly },
            contentKey = json.stringOrNull("key"),
            firstChapters = json.optJSONArray("firstChapters").let { titles ->
                List(titles?.length() ?: 0) { titles?.optString(it).orEmpty() }.filter { it.isNotBlank() }
            },
            readChapters = json.optJSONArray("read").mapObjects(::decodeReadChapter),
            chapterCodes = json.optJSONArray("read").mapObjects { chapter ->
                chapter.stringOrNull("code")?.let { chapter.getInt("chapter") to it }
            }.toMap()
        )
    }

    /** Ghi phần đã đọc của một chương; khoảng chỉ có một số nghĩa là đọc từ đó tới hết chương. */
    private fun encodeReadChapter(chapter: ReadChapter) = JSONObject()
        .put("chapter", chapter.chapterIndex)
        .put("title", chapter.chapterTitle)
        .put("ranges", JSONArray().apply {
            chapter.ranges.forEach { range ->
                put(JSONArray().put(range.start).apply { if (range.end < ReadRange.CHAPTER_END) put(range.end) })
            }
        })

    /**
     * Đọc phần đã đọc của một chương; khoảng hỏng bị bỏ để không coi nhầm phần chưa đọc là đã đọc.
     *
     * @param json Object JSON.
     * @return Phần đã đọc, hoặc `null` khi không còn khoảng nào dùng được.
     * @throws JSONException Khi thiếu số chương.
     */
    private fun decodeReadChapter(json: JSONObject): ReadChapter? {
        val saved = json.optJSONArray("ranges") ?: return null
        val ranges = (0 until saved.length()).mapNotNull { index ->
            val pair = saved.optJSONArray(index) ?: return@mapNotNull null
            val start = pair.optDouble(0)
            val end = if (pair.length() == 1) ReadRange.CHAPTER_END else pair.optDouble(1)
            // So sánh với NaN luôn sai nên số hỏng cũng bị loại ở đây.
            ReadRange(start, end).takeIf { start >= 0.0 && end > start }
        }.fold(emptyList(), ReadChapter::merge)
        return ReadChapter(json.getInt("chapter"), json.optString("title"), ranges)
            .takeIf { it.chapterIndex >= 0 && ranges.isNotEmpty() }
    }

    /**
     * Đọc dữ liệu nghe của một truyện online.
     *
     * @param json Object JSON.
     * @return Dữ liệu nghe, hoặc `null` nếu mã không phải của truyện online.
     * @throws JSONException Khi thiếu mã.
     */
    private fun decodeOnlineListening(json: JSONObject): OnlineListening? {
        val id = json.getString("id").takeIf { SAFE_ID.matches(it) && OnlineBookId.novelIdOrNull(it) != null }
            ?: return null
        return OnlineListening(
            bookId = id,
            place = json.optJSONObject("listening")?.let { decodeListening(it, id) },
            voice = json.optJSONObject("voice")?.let(BookVoiceProfileStore::decode),
            pronunciations = json.optJSONArray("pronunciations").mapObjects(::decodeFilterRule)
                .filter { it.isSpeechOnly }
        )
    }

    /** Ghi chỗ nghe dở. */
    private fun encodeListening(place: ListeningPlace) = JSONObject()
        .put("at", encodePoint(place.point))
        .put("percent", place.bookProgress.toDouble())
        .put("chapters", place.totalChapters)
        .put("updatedAt", place.updatedAt)
        .putOpt("timerStart", place.sleepTimerStart?.let(::encodePoint))

    /**
     * Đọc chỗ nghe dở.
     *
     * @param json Object JSON.
     * @param bookId Mã sách chứa mục này.
     * @return Chỗ nghe, hoặc `null` nếu không có vị trí hợp lệ.
     */
    private fun decodeListening(json: JSONObject, bookId: String): ListeningPlace? {
        val point = json.optJSONObject("at")?.let(::decodePoint) ?: return null
        return ListeningPlace(
            bookId = bookId,
            point = point,
            bookProgress = json.optDouble("percent", 0.0).toFloat().coerceIn(0f, 1f),
            totalChapters = json.optInt("chapters").coerceAtLeast(0),
            updatedAt = json.optLong("updatedAt"),
            sleepTimerStart = json.optJSONObject("timerStart")?.let(::decodePoint)
        )
    }

    /** Ghi một điểm trong sách. */
    private fun encodePoint(point: BookPoint) = JSONObject()
        .put("chapter", point.chapterIndex)
        .put("paragraph", point.paragraphIndex)
        .put("fraction", point.paragraphFraction.toDouble())

    /** Đọc một điểm trong sách; trả về `null` khi thiếu hoặc âm. */
    private fun decodePoint(json: JSONObject): BookPoint? = BookPoint(
        chapterIndex = json.optInt("chapter", -1),
        paragraphIndex = json.optInt("paragraph", -1),
        paragraphFraction = json.optDouble("fraction", 0.0).toFloat().coerceIn(0f, 1f)
    ).takeIf { it.chapterIndex >= 0 && it.paragraphIndex >= 0 }

    /**
     * Đọc một nhân vật.
     *
     * @param json Object JSON.
     * @return Nhân vật, hoặc `null` nếu tên rỗng.
     * @throws JSONException Khi thiếu tên.
     */
    private fun decodeCharacter(json: JSONObject): CharacterVoice? {
        val name = json.getString("name").takeIf { it.isNotBlank() } ?: return null
        val aliases = json.optJSONArray("aliases")
        return CharacterVoice(
            name = name,
            aliases = List(aliases?.length() ?: 0) { aliases?.optString(it).orEmpty() }.filter { it.isNotBlank() },
            voiceId = json.stringOrNull("voice")
        )
    }

    /** Ghi chỗ đang đọc. */
    private fun encodeProgress(progress: ReadingProgress) = JSONObject()
        .put("place", progress.currentCfi)
        .put("chapter", progress.chapterIndex)
        .put("page", progress.pageIndex)
        .put("percent", progress.progressPercentage.toDouble())
        .put("chapters", progress.totalChapters)
        .put("updatedAt", progress.updatedAt)

    /**
     * Đọc chỗ đang đọc.
     *
     * @param json Object JSON.
     * @param bookId Mã sách chứa mục này.
     * @return Chỗ đang đọc, hoặc `null` nếu số chương âm.
     * @throws JSONException Khi thiếu vị trí hoặc số chương.
     */
    private fun decodeProgress(json: JSONObject, bookId: String) = ReadingProgress(
        bookId = bookId,
        currentCfi = json.getString("place"),
        chapterIndex = json.getInt("chapter"),
        pageIndex = json.optInt("page", 1),
        progressPercentage = json.optDouble("percent", 0.0).toFloat().coerceIn(0f, 1f),
        totalChapters = json.optInt("chapters"),
        updatedAt = json.optLong("updatedAt")
    ).takeIf { it.chapterIndex >= 0 }

    /** Ghi một dấu trang. */
    private fun encodeBookmark(bookmark: Bookmark) = JSONObject()
        .put("id", bookmark.id)
        .put("chapter", bookmark.chapterIndex)
        .put("title", bookmark.chapterTitle)
        .put("place", bookmark.cfi)
        .put("createdAt", bookmark.createdAt)

    /**
     * Đọc một dấu trang.
     *
     * @param json Object JSON.
     * @param bookId Mã sách chứa mục này.
     * @return Dấu trang, hoặc `null` nếu số chương âm.
     * @throws JSONException Khi thiếu trường bắt buộc.
     */
    private fun decodeBookmark(json: JSONObject, bookId: String) = Bookmark(
        id = json.getString("id"),
        bookId = bookId,
        chapterIndex = json.getInt("chapter"),
        chapterTitle = json.optString("title"),
        cfi = json.getString("place"),
        createdAt = json.optLong("createdAt")
    ).takeIf { it.chapterIndex >= 0 }

    /** Ghi một đoạn tô màu. */
    private fun encodeHighlight(highlight: Highlight) = JSONObject()
        .put("id", highlight.id)
        .put("chapter", highlight.chapterIndex)
        .put("start", highlight.startCfi)
        .put("end", highlight.endCfi)
        .put("text", highlight.selectedText)
        .put("color", highlight.colorHex)
        .putOpt("note", highlight.note)
        .put("createdAt", highlight.createdAt)

    /**
     * Đọc một đoạn tô màu.
     *
     * @param json Object JSON.
     * @param bookId Mã sách chứa mục này.
     * @return Đoạn tô màu, hoặc `null` nếu số chương âm.
     * @throws JSONException Khi thiếu trường bắt buộc.
     */
    private fun decodeHighlight(json: JSONObject, bookId: String) = Highlight(
        id = json.getString("id"),
        bookId = bookId,
        chapterIndex = json.getInt("chapter"),
        startCfi = json.getString("start"),
        endCfi = json.getString("end"),
        selectedText = json.getString("text"),
        colorHex = json.getString("color"),
        note = json.stringOrNull("note"),
        createdAt = json.optLong("createdAt")
    ).takeIf { it.chapterIndex >= 0 }

    /** Ghi một quy tắc AI; phạm vi suy ra từ nơi đặt quy tắc trong file. */
    private fun encodeRule(rule: AiRule) = JSONObject()
        .put("id", rule.id)
        .put("source", rule.source)
        .put("action", rule.action.name)
        .putOpt("replacement", rule.replacement)
        .put("caseSensitive", rule.caseSensitive)
        .put("updatedAt", rule.updatedAt)

    /**
     * Đọc một quy tắc AI.
     *
     * @param json Object JSON.
     * @param bookId Mã sách chứa quy tắc, `null` nếu là quy tắc chung.
     * @return Quy tắc, hoặc `null` nếu hành động không còn được hỗ trợ.
     * @throws JSONException Khi thiếu trường bắt buộc.
     */
    private fun decodeRule(json: JSONObject, bookId: String?): AiRule? {
        val action = json.enumOrNull<AiRuleAction>("action") ?: return null
        return AiRule(
            id = json.getString("id"),
            scope = if (bookId == null) AiRuleScope.GLOBAL else AiRuleScope.BOOK,
            bookId = bookId,
            source = json.getString("source"),
            action = action,
            // Chuỗi rỗng khác với không có: quy tắc thay bằng chuỗi rỗng nghĩa là bỏ từ đó.
            replacement = if (json.isNull("replacement")) null else json.optString("replacement"),
            caseSensitive = json.optBoolean("caseSensitive"),
            updatedAt = json.optLong("updatedAt")
        )
    }

    /**
     * Đọc trang nguồn của truyện web.
     *
     * @param json Object JSON.
     * @return Trang nguồn, hoặc `null` nếu địa chỉ không phải trang web.
     */
    private fun decodeWebSource(json: JSONObject): WebNovelSource? {
        val start = json.stringOrNull("start")?.takeIf(::isWebUrl) ?: return null
        val last = json.stringOrNull("last")?.takeIf(::isWebUrl) ?: return null
        // User-Agent đi cùng cookie của máy cũ nên không có giá trị ở máy mới.
        return WebNovelSource(startUrl = start, lastChapterUrl = last, userAgent = null)
    }

    /** Ghi hai công tắc và các quy tắc lọc dùng cho mọi sách. */
    private fun encodeFilter(filter: ContentFilterPreferences) = JSONObject()
        .put("enabled", filter.isFilterEnabled)
        .put("pronunciationEnabled", filter.isPronunciationEnabled)
        .put("rules", filter.rules.toJsonArray(::encodeFilterRule))

    /** Ghi một quy tắc lọc hoặc phát âm, kèm mã để lúc khôi phục nhận ra quy tắc đã sửa mẫu. */
    private fun encodeFilterRule(rule: ContentFilterRule) = JSONObject()
        .put("id", rule.id)
        .put("pattern", rule.pattern)
        .put("replacement", rule.replacement)
        .put("regex", rule.isRegex)
        .put("enabled", rule.isEnabled)
        .put("speechOnly", rule.isSpeechOnly)
        .put("caseSensitive", rule.isCaseSensitive)
        .put("wholeParagraph", rule.isWholeParagraph)

    /** Đọc hai công tắc và các quy tắc lọc; bản sao lưu cũ chỉ có một công tắc chung cho cả hai. */
    private fun decodeFilter(json: JSONObject): ContentFilterPreferences {
        val isEnabled = json.optBoolean("enabled")
        return ContentFilterPreferences(
            isFilterEnabled = isEnabled,
            rules = json.optJSONArray("rules").mapObjects(::decodeFilterRule),
            isPronunciationEnabled = json.optBoolean("pronunciationEnabled", isEnabled)
        )
    }

    /**
     * Đọc một quy tắc lọc hoặc phát âm; bản sao lưu cũ không ghi mã thì quy tắc nhận mã mới.
     *
     * @param json Object JSON.
     * @return Quy tắc.
     * @throws JSONException Khi thiếu mẫu.
     */
    private fun decodeFilterRule(json: JSONObject) = ContentFilterRule(
        id = json.stringOrNull("id") ?: UUID.randomUUID().toString(),
        pattern = json.getString("pattern"),
        replacement = json.optString("replacement"),
        isRegex = json.optBoolean("regex"),
        isEnabled = json.optBoolean("enabled", true),
        isSpeechOnly = json.optBoolean("speechOnly"),
        isCaseSensitive = json.optBoolean("caseSensitive"),
        isWholeParagraph = json.optBoolean("wholeParagraph")
    )

    /** Cho biết chuỗi có phải địa chỉ trang web hay không. */
    private fun isWebUrl(url: String): Boolean = url.startsWith("https://") || url.startsWith("http://")

    /** Bìa trên mạng chỉ được giữ khi dùng https; đường dẫn trong máy cũ không có nghĩa ở máy khác. */
    internal fun isWebCover(path: String): Boolean = path.startsWith("https://")

    /** Ghi danh sách thành mảng JSON theo đúng thứ tự. */
    private fun <T> List<T>.toJsonArray(encode: (T) -> JSONObject): JSONArray =
        JSONArray().also { array -> forEach { array.put(encode(it)) } }

    /**
     * Đọc từng object trong mảng, bỏ qua phần tử thiếu trường bắt buộc.
     *
     * @param decode Hàm đọc một object; trả về `null` để bỏ phần tử.
     * @return Các phần tử đọc được, theo thứ tự trong mảng.
     */
    private fun <T : Any> JSONArray?.mapObjects(decode: (JSONObject) -> T?): List<T> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index ->
            optJSONObject(index)?.let { item ->
                try {
                    decode(item)
                } catch (_: JSONException) {
                    null
                }
            }
        }
    }

    /** Đọc chuỗi; trả về `null` khi không có, là null hoặc rỗng. */
    private fun JSONObject.stringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    /** Đọc giá trị enum theo tên; trả về `null` khi không có hoặc tên lạ. */
    private inline fun <reified T : Enum<T>> JSONObject.enumOrNull(key: String): T? =
        stringOrNull(key)?.let { name -> enumValues<T>().firstOrNull { it.name == name } }
}
