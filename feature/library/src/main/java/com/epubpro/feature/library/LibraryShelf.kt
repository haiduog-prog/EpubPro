package com.epubpro.feature.library

import com.epubpro.domain.model.ChapterNumberNormalizer
import com.epubpro.domain.model.LibrarySort
import java.text.Collator
import java.util.Locale

/** Nhãn đứng trước tên truyện, ví dụ "[Dịch] ", "【Full】". */
private val LEADING_LABELS = Regex("^(?:\\s*(?:\\[[^\\]]*]|\\([^)]*\\)|【[^】]*】))+\\s*")
private val DIGITS = Regex("\\d+")
private const val SORTABLE_NUMBER_LENGTH = 8

/**
 * Xếp sách trên kệ theo thứ tự người dùng chọn.
 *
 * @receiver Sách trên kệ.
 * @param sort Thứ tự cần xếp.
 * @return Danh sách đã xếp; tên và tác giả theo bảng chữ cái tiếng Việt.
 */
internal fun List<BookItemUiState>.sortedForShelf(sort: LibrarySort): List<BookItemUiState> {
    val alphabet = Collator.getInstance(Locale("vi"))
    return when (sort) {
        LibrarySort.RECENTLY_READ -> sortedByDescending { it.book.lastReadAt }
        LibrarySort.RECENTLY_ADDED -> sortedByDescending { it.book.addedAt }
        LibrarySort.TITLE -> sortedWith(compareBy(alphabet) { titleSortKey(it.book.title) })
        LibrarySort.AUTHOR -> sortedWith(
            compareBy<BookItemUiState> { it.book.displayAuthor.isBlank() }
                .thenBy(alphabet) { it.book.displayAuthor.trim() }
                .thenBy(alphabet) { titleSortKey(it.book.title) }
        )
    }
}

/**
 * Tên dùng để so thứ tự: bỏ nhãn kiểu "[Dịch]" ở đầu và để "Tập 2" đứng trước "Tập 10".
 *
 * @param title Tên sách.
 * @return Khóa so sánh.
 */
private fun titleSortKey(title: String): String = title.replaceFirst(LEADING_LABELS, "")
    .ifBlank { title }
    .trim()
    .replace(DIGITS) { it.value.trimStart('0').padStart(SORTABLE_NUMBER_LENGTH, '0') }

/**
 * Lọc sách theo tên hoặc tác giả. Từ khóa gõ không dấu khớp cả chữ có dấu; đã gõ dấu thì phải đúng dấu.
 *
 * @receiver Sách trên kệ.
 * @param query Chữ trong ô tìm.
 * @return Sách khớp, giữ nguyên thứ tự; từ khóa trống thì trả lại tất cả.
 */
internal fun List<BookItemUiState>.matching(query: String): List<BookItemUiState> {
    val typed = query.trim()
    if (typed.isEmpty()) return this
    val plain = ChapterNumberNormalizer.normalizeAscii(typed)
    val ignoresAccents = plain == typed.lowercase(Locale.ROOT)
    return filter { item ->
        listOf(item.book.title, item.book.displayAuthor).any { text ->
            text.contains(typed, ignoreCase = true) ||
                ignoresAccents && ChapterNumberNormalizer.normalizeAscii(text).contains(plain)
        }
    }
}
