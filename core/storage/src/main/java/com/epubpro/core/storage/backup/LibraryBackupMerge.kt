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
 * Ghép sách trong bản sao lưu với sách đang có trên kệ: ưu tiên trùng mã, sau đó trùng tên, tác giả và loại sách (người
 * dùng đã nhập lại cùng cuốn sách ở máy mới).
 *
 * @param backedUp Sách trong bản sao lưu.
 * @param shelf Sách trên kệ trước khi khôi phục; nhiều bản trùng tên thì lấy bản đứng trước.
 * @return Sách trên kệ theo mã sách trong bản sao lưu; sách không có trên kệ thì không xuất hiện.
 */
internal fun matchBackupToShelf(backedUp: List<Book>, shelf: List<Book>): Map<String, Book> {
    val byId = shelf.associateBy { it.id }
    val byName = shelf.groupBy(::nameKey)
    return backedUp.mapNotNull { book ->
        val match = byId[book.id] ?: byName[nameKey(book)]?.firstOrNull()
        match?.let { book.id to it }
    }.toMap()
}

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
    return PlaceMerge(
        progress = item.progress
            ?.takeIf { it.chapterIndex < chapterCount }
            ?.takeIf { currentProgress == null || it.updatedAt > currentProgress.updatedAt }
            ?.copy(bookId = target.id),
        bookmarks = item.bookmarks
            .filter { it.chapterIndex < chapterCount && knownBookmarks.add(it.chapterIndex to it.cfi) }
            .map { it.copy(id = restoredId(it.id, isSameBook), bookId = target.id) },
        highlights = item.highlights
            .filter { it.chapterIndex < chapterCount && knownHighlights.add(highlightKey(it)) }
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
 * Thêm các quy tắc lọc chưa có, giữ nguyên quy tắc đang dùng. Công tắc lọc chữ và công tắc phát âm chỉ theo bản sao
 * lưu khi máy chưa có quy tắc nào của phần đó.
 *
 * @param current Quy tắc trong máy.
 * @param backedUp Quy tắc trong bản sao lưu.
 * @return Quy tắc sau khi gộp.
 */
internal fun mergeFilters(current: ContentFilterPreferences, backedUp: ContentFilterPreferences): ContentFilterPreferences {
    val known = current.rules.mapTo(mutableSetOf(), ::filterKey)
    val added = backedUp.rules.filter { rule ->
        rule.pattern.isNotBlank() &&
            (!rule.isRegex || isJavaScriptCompatibleRegex(rule.pattern)) &&
            known.add(filterKey(rule))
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
