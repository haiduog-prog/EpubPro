package com.epubpro.feature.reader.toc

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.reader.engine.EpubChapterHeader
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.Highlight

/**
 * Danh sách dấu trang của sách đang đọc, theo thứ tự trong sách.
 *
 * @param bookmarks Các dấu trang.
 * @param excerpts Câu trích theo ID dấu trang; chưa nạp xong thì hiện tên chương.
 * @param onClick Gọi khi chọn một dấu trang.
 */
@Composable
internal fun BookmarkList(
    bookmarks: List<Bookmark>,
    excerpts: Map<String, String>,
    onClick: (Bookmark) -> Unit
) {
    if (bookmarks.isEmpty()) {
        EmptyPlaces(stringResource(R.string.reader_bookmarks_empty))
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(items = bookmarks, key = { it.id }, contentType = { "bookmark" }) { bookmark ->
            val excerpt = excerpts[bookmark.id].orEmpty()
            val savedAt = savedTimeLabel(bookmark.createdAt)
            ListItem(
                headlineContent = {
                    Text(
                        text = excerpt.ifEmpty { bookmark.chapterTitle },
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                supportingContent = {
                    PlaceCaption(
                        if (excerpt.isEmpty()) savedAt
                        else stringResource(R.string.bookmark_saved_place_format, bookmark.chapterTitle, savedAt)
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Default.Bookmark,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                modifier = Modifier.clickable { onClick(bookmark) }
            )
            HorizontalDivider()
        }
    }
}

/**
 * Danh sách đoạn tô màu của sách đang đọc, theo thứ tự trong sách.
 *
 * @param highlights Các đoạn tô màu.
 * @param chapters Danh sách chương, để hiện tên chương của từng đoạn.
 * @param onClick Gọi khi chọn một đoạn.
 */
@Composable
internal fun HighlightList(
    highlights: List<Highlight>,
    chapters: List<EpubChapterHeader>,
    onClick: (Highlight) -> Unit
) {
    if (highlights.isEmpty()) {
        EmptyPlaces(stringResource(R.string.reader_highlights_empty))
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(items = highlights, key = { it.id }, contentType = { "highlight" }) { highlight ->
            val note = highlight.note
            val chapterTitle = chapters.getOrNull(highlight.chapterIndex)?.title
                ?: stringResource(R.string.reader_chapter_number_format, highlight.chapterIndex + 1)
            ListItem(
                overlineContent = if (note.isNullOrBlank()) {
                    null
                } else {
                    {
                        Text(
                            text = stringResource(R.string.highlight_note_format, note),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                headlineContent = {
                    Text(
                        text = highlight.selectedText,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                supportingContent = { PlaceCaption(chapterTitle) },
                leadingContent = { HighlightSwatch(highlight.colorHex) },
                modifier = Modifier.clickable { onClick(highlight) }
            )
            HorizontalDivider()
        }
    }
}

/**
 * Vạch màu của đoạn tô.
 *
 * @param colorHex Màu đã lưu, dạng `#RRGGBB`; sai dạng thì dùng màu nhấn.
 */
@Composable
private fun HighlightSwatch(colorHex: String) {
    val fallback = MaterialTheme.colorScheme.primary
    val color = remember(colorHex, fallback) {
        runCatching { Color(android.graphics.Color.parseColor(colorHex)) }.getOrDefault(fallback)
    }
    Box(
        modifier = Modifier
            .width(4.dp)
            .height(40.dp)
            .background(color, RoundedCornerShape(2.dp))
    )
}

/**
 * Dòng phụ của một chỗ đã lưu.
 *
 * @param text Nội dung, cắt bớt khi dài quá một dòng.
 */
@Composable
private fun PlaceCaption(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/**
 * Thông báo khi chưa lưu chỗ nào, kèm cách tạo.
 *
 * @param message Nội dung hướng dẫn.
 */
@Composable
private fun EmptyPlaces(message: String) {
    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 48.dp)) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }
}

/**
 * Đổi thời điểm lưu thành chữ ngắn theo ngôn ngữ máy.
 *
 * @param createdAt Thời điểm lưu (epoch millis).
 * @return Ngày và giờ dạng rút gọn.
 */
@Composable
private fun savedTimeLabel(createdAt: Long): String {
    val context = LocalContext.current
    return remember(context, createdAt) {
        DateUtils.formatDateTime(
            context,
            createdAt,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL
        )
    }
}
