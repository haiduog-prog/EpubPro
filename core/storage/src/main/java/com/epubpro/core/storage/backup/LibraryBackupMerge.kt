package com.epubpro.core.storage.backup

import com.epubpro.domain.model.CharacterVoice
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.Highlight
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.model.isJavaScriptCompatibleRegex
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

/**
 * Dữ liệu đọc cần thêm vào một cuốn sách trên kệ.
 *
 * @property progress Chỗ đọc mới hơn chỗ đang có; `null` nếu giữ nguyên chỗ trong máy.
 * @property bookmarks Dấu trang chưa có trong máy.
 * @property highlights Đoạn tô màu chưa có trong máy.
 */
internal data class PlaceMerge(
    val progress: ReadingProgress?,
    val bookmarks: List<Bookmark>,
    val highlights: List<Highlight>
)

/**
 * Kết quả ghép sách trong bản sao lưu với kệ sách. Khóa là mã sách trong bản sao lưu; sách không có trên kệ thì không
 * xuất hiện.
 *
 * @property same Chắc chắn cùng một bản: trùng mã hoặc trùng nội dung.
 * @property named Chỉ khớp tên nhưng không có gì cho thấy là bản khác, như bản sao lưu cũ chưa ghi khóa nội dung.
 * @property unsure Các sách trùng tên có thể là bản khác, phải hỏi người dùng.
 */
internal data class ShelfMatch(
    val same: Map<String, Book>,
    val named: Map<String, Book>,
    val unsure: Map<String, List<Book>>
)

/**
 * Ghép sách trong bản sao lưu với sách đang có trên kệ: trùng mã, rồi trùng nội dung. Chỉ trùng tên, tác giả và loại
 * sách thì tự ghép khi mỗi bên có đúng một cuốn và không có dấu hiệu khác bản.
 *
 * @param backedUp Sách trong bản sao lưu.
 * @param shelf Sách trên kệ trước khi khôi phục.
 * @param shelfKeys Khóa nội dung theo mã sách trên kệ.
 * @return Kết quả ghép.
 */
internal fun matchBackupToShelf(
    backedUp: List<BackedUpBook>,
    shelf: List<Book>,
    shelfKeys: Map<String, String>
): ShelfMatch {
    val byId = shelf.associateBy { it.id }
    val byContent = shelf.filter { it.id in shelfKeys }.groupBy { shelfKeys.getValue(it.id) }
    val same = backedUp.mapNotNull { item ->
        val match = byId[item.book.id] ?: item.contentKey?.let { byContent[it] }?.firstOrNull()
        match?.let { item.book.id to it }
    }.toMap()

    val taken = same.values.mapTo(HashSet()) { it.id }
    val free = shelf.filter { it.id !in taken }.groupBy(::nameKey)
    val named = mutableMapOf<String, Book>()
    val unsure = mutableMapOf<String, List<Book>>()
    backedUp.filter { it.book.id !in same }.groupBy { nameKey(it.book) }.forEach { (name, items) ->
        val candidates = free[name] ?: return@forEach
        val item = items.singleOrNull()
        val candidate = candidates.singleOrNull()
        if (item != null && candidate != null && !looksDifferent(item, candidate, shelfKeys[candidate.id])) {
            named[item.book.id] = candidate
        } else {
            items.forEach { unsure[it.book.id] = candidates }
        }
    }
    return ShelfMatch(same, named, unsure)
}

/** Hai cuốn trùng tên có dấu hiệu là hai bản khác nhau: khác nội dung, hoặc khác số chương. */
private fun looksDifferent(item: BackedUpBook, candidate: Book, candidateKey: String?): Boolean =
    (item.contentKey != null && candidateKey != null) ||
        (item.book.totalChapters > 0 && candidate.totalChapters > 0 &&
            item.book.totalChapters != candidate.totalChapters)

/**
 * Khóa so tên sách, bỏ qua khác biệt chữ hoa, khoảng trắng và cách tổ hợp dấu tiếng Việt.
 *
 * @param book Sách cần so.
 * @return Khóa gồm loại sách, tên và tác giả.
 */
private fun nameKey(book: Book): Triple<Boolean, String, String> =
    Triple(book.sourceFormat.isComic, foldName(book.title), foldName(book.author))

/** Chuẩn hóa tên để so: gộp dấu, chữ thường, một khoảng trắng giữa các từ. */
private fun foldName(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
    .lowercase(Locale.ROOT)
    .split(Regex("\\s+"))
    .filter { it.isNotEmpty() }
    .joinToString(" ")

/**
 * Tính phần dữ liệu đọc cần thêm. Không bao giờ thay dữ liệu đang có trong máy, trừ chỗ đọc cũ hơn.
 *
 * Mục còn đó nhưng đã dời chỗ (chương web được tải lại) vẫn giữ mã, nên trùng mã cũng là đã có: thêm lại sẽ thay mất
 * ghi chú vừa sửa.
 *
 * Bản trên kệ có thể ít chương hơn bản đã sao lưu; chỗ nằm ngoài sách bị bỏ để không mở nhầm chương.
 *
 * @param item Sách trong bản sao lưu.
 * @param target Sách trên kệ.
 * @param currentProgress Chỗ đang đọc trong máy.
 * @param currentBookmarks Dấu trang đang có của [target].
 * @param currentHighlights Đoạn tô màu đang có của [target].
 * @return Dữ liệu cần thêm, đã gắn với mã của [target].
 */
internal fun planPlaceMerge(
    item: BackedUpBook,
    target: Book,
    currentProgress: ReadingProgress?,
    currentBookmarks: List<Bookmark>,
    currentHighlights: List<Highlight>
): PlaceMerge {
    val chapterCount = target.totalChapters.takeIf { it > 0 } ?: Int.MAX_VALUE
    val isSameBook = target.id == item.book.id
    val knownBookmarks = currentBookmarks.mapTo(mutableSetOf()) { it.chapterIndex to it.cfi }
    val knownHighlights = currentHighlights.mapTo(mutableSetOf(), ::highlightKey)
    val bookmarkIds = currentBookmarks.mapTo(HashSet()) { it.id }
    val highlightIds = currentHighlights.mapTo(HashSet()) { it.id }
    return PlaceMerge(
        progress = item.progress
            ?.takeIf { it.chapterIndex < chapterCount }
            ?.takeIf { currentProgress == null || it.updatedAt > currentProgress.updatedAt }
            ?.copy(bookId = target.id),
        bookmarks = item.bookmarks
            .filter { it.chapterIndex < chapterCount && it.id !in bookmarkIds && knownBookmarks.add(it.chapterIndex to it.cfi) }
            .map { it.copy(id = restoredId(it.id, isSameBook), bookId = target.id) },
        highlights = item.highlights
            .filter { it.chapterIndex < chapterCount && it.id !in highlightIds && knownHighlights.add(highlightKey(it)) }
            .map { it.copy(id = restoredId(it.id, isSameBook), bookId = target.id) }
    )
}

/** Hai đoạn tô màu là một khi cùng nằm một chỗ trong chương. */
private fun highlightKey(highlight: Highlight): Triple<Int, String, String> =
    Triple(highlight.chapterIndex, highlight.startCfi, highlight.endCfi)

/** Giữ mã cũ khi vẫn là cuốn sách đó; đổi mã khi gắn sang bản sách khác để không đè dữ liệu của bản kia. */
private fun restoredId(id: String, isSameBook: Boolean): String = if (isSameBook) id else UUID.randomUUID().toString()

/**
 * Khóa nhận dạng quy tắc lọc: hai quy tắc trùng khóa là cùng một quy tắc, dù chữ thay thế khác nhau.
 *
 * @param rule Quy tắc.
 * @return Các phần của khóa.
 */
internal fun filterKey(rule: ContentFilterRule) = listOf(
    rule.isRegex,
    rule.isSpeechOnly,
    rule.isCaseSensitive,
    rule.isWholeParagraph,
    rule.bookId,
    // Regex thì hoa thường đổi nghĩa mẫu: \d và \D trái ngược nhau.
    if (rule.isCaseSensitive || rule.isRegex) rule.pattern else rule.pattern.lowercase(Locale.ROOT)
)

/**
 * Thêm các quy tắc lọc chưa có, giữ nguyên quy tắc đang dùng kể cả khi đã sửa mẫu sau lần sao lưu. Công tắc lọc chữ và công tắc phát âm chỉ theo bản sao
 * lưu khi máy chưa có quy tắc nào của phần đó.
 *
 * @param current Quy tắc trong máy.
 * @param backedUp Quy tắc trong bản sao lưu.
 * @return Quy tắc sau khi gộp.
 */
internal fun mergeFilters(current: ContentFilterPreferences, backedUp: ContentFilterPreferences): ContentFilterPreferences {
    val known = current.rules.mapTo(mutableSetOf(), ::filterKey)
    val currentById = current.rules.associateBy { it.id }
    val usedIds = currentById.keys.toMutableSet()
    val added = backedUp.rules.filter { rule ->
        // Người dùng có thể đã đổi phạm vi giữa một sách và mọi sách: vẫn là quy tắc đó.
        val mine = currentById[rule.id]
        val isKept = mine != null && (mine.bookId == rule.bookId || mine.bookId == null || rule.bookId == null)
        !isKept && rule.pattern.isNotBlank() &&
            (!rule.isRegex || isJavaScriptCompatibleRegex(rule.pattern)) &&
            known.add(filterKey(rule))
    }.map { rule ->
        // Cùng mã mà gắn với sách khác là hai quy tắc: đổi mã để danh sách không có hai mục trùng mã.
        if (usedIds.add(rule.id)) rule else rule.copy(id = UUID.randomUUID().toString())
    }
    val takesSwitch = { isSpeech: Boolean ->
        current.rules.none { it.isSpeechOnly == isSpeech } && added.any { it.isSpeechOnly == isSpeech }
    }
    return ContentFilterPreferences(
        isFilterEnabled = if (takesSwitch(false)) backedUp.isFilterEnabled else current.isFilterEnabled,
        rules = current.rules + added,
        isPronunciationEnabled =
            if (takesSwitch(true)) backedUp.isPronunciationEnabled else current.isPronunciationEnabled
    )
}

/**
 * Chọn chỗ nghe cần ghi khi khôi phục.
 *
 * @param incoming Chỗ nghe trong bản sao lưu.
 * @param current Chỗ nghe trong máy.
 * @param targetId Mã sách ở máy này.
 * @param totalChapters Số chương của sách ở máy này, `0` khi không rõ.
 * @return Chỗ nghe đã gắn với [targetId], hoặc `null` khi chỗ trong máy mới hơn hay sách ở máy này không có chương đó.
 */
internal fun newerListeningPlace(
    incoming: ListeningPlace?,
    current: ListeningPlace?,
    targetId: String,
    totalChapters: Int
): ListeningPlace? = incoming
    ?.takeIf { totalChapters <= 0 || it.point.chapterIndex < totalChapters }
    ?.takeIf { current == null || it.updatedAt > current.updatedAt }
    ?.let { place ->
        place.copy(
            bookId = targetId,
            sleepTimerStart = place.sleepTimerStart?.takeIf { totalChapters <= 0 || it.chapterIndex < totalChapters }
        )
    }

/**
 * Thêm những nhân vật trong bản sao lưu mà máy chưa có; lựa chọn đang có trong máy được giữ nguyên.
 *
 * @param current Bảng đang có trong máy.
 * @param incoming Bảng trong bản sao lưu.
 * @return Bảng trong máy, nối thêm người còn thiếu. Người đã có tên hoặc cách gọi nào trùng thì coi là đã có.
 */
internal fun mergeVoiceCast(current: List<CharacterVoice>, incoming: List<CharacterVoice>): List<CharacterVoice> {
    val known = current.flatMapTo(HashSet()) { person -> person.allNames.map(CharacterVoice::nameKey) }
    return current + incoming.filter { person ->
        val keys = person.allNames.map(CharacterVoice::nameKey)
        keys.none { it in known }.also { isMissing -> if (isMissing) known += keys }
    }
}
