package com.epubpro.feature.bookmark

import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.epubpro.core.designsystem.R
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.Highlight

/**
 * Màn dấu trang và đoạn tô màu của mọi sách (hoặc một cuốn), gom theo sách.
 *
 * @param onNavigateBack Quay về màn trước.
 * @param onJumpToCfi Mở vị trí trong sách của route khi không có [onJumpToBookChapter].
 * @param onJumpToBookChapter Mở vị trí trong đúng cuốn sách của chỗ đã lưu.
 * @param viewModel ViewModel của màn.
 */
@Composable
fun BookmarkRoute(
    onNavigateBack: () -> Unit,
    onJumpToCfi: (chapterIndex: Int, cfi: String) -> Unit,
    onJumpToBookChapter: ((bookId: String, chapterIndex: Int, cfi: String) -> Unit)? = null,
    viewModel: BookmarkViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    UndoPrompt(
        deletedPlace = uiState.deletedPlace,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel::undoDelete,
        onExpired = viewModel::onUndoExpired
    )
    BookmarkContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onNavigateBack = onNavigateBack,
        onTabSelected = viewModel::onTabSelected,
        onOpenPlace = { bookId, chapterIndex, cfi ->
            onJumpToBookChapter?.invoke(bookId, chapterIndex, cfi) ?: onJumpToCfi(chapterIndex, cfi)
        },
        onDeleteBookmark = viewModel::deleteBookmark,
        onDeleteHighlight = viewModel::deleteHighlight
    )
}

/**
 * Nội dung màn dấu trang, không phụ thuộc ViewModel để xem trước và kiểm tra được.
 *
 * @param uiState Dữ liệu hiển thị.
 * @param snackbarHostState Nơi hiện lời mời hoàn tác.
 * @param onNavigateBack Quay về màn trước.
 * @param onTabSelected Đổi tab: `0` là dấu trang, `1` là đoạn tô màu.
 * @param onOpenPlace Mở chỗ đã lưu trong đúng cuốn sách của nó.
 * @param onDeleteBookmark Xóa một dấu trang.
 * @param onDeleteHighlight Xóa một đoạn tô màu.
 * @param modifier Modifier của cả màn.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookmarkContent(
    uiState: BookmarkUiState,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: () -> Unit,
    onTabSelected: (Int) -> Unit,
    onOpenPlace: (bookId: String, chapterIndex: Int, cfi: String) -> Unit,
    onDeleteBookmark: (Bookmark) -> Unit,
    onDeleteHighlight: (Highlight) -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.bookmark_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            TabRow(selectedTabIndex = uiState.selectedTab) {
                Tab(
                    selected = uiState.selectedTab == 0,
                    onClick = { onTabSelected(0) },
                    text = { Text(stringResource(R.string.bookmark_tab_format, uiState.bookmarkCount)) }
                )
                Tab(
                    selected = uiState.selectedTab == 1,
                    onClick = { onTabSelected(1) },
                    text = { Text(stringResource(R.string.highlight_tab_format, uiState.highlightCount)) }
                )
            }
            when {
                uiState.isLoading -> Unit
                uiState.selectedTab == 0 -> PlacesByBook(
                    groups = uiState.bookmarks,
                    emptyMessage = stringResource(R.string.bookmark_empty),
                    key = Bookmark::id
                ) { bookmark ->
                    BookmarkRow(
                        bookmark = bookmark,
                        excerpt = uiState.excerpts[bookmark.id].orEmpty(),
                        onClick = { onOpenPlace(bookmark.bookId, bookmark.chapterIndex, bookmark.cfi) },
                        onDelete = { onDeleteBookmark(bookmark) }
                    )
                }
                else -> PlacesByBook(
                    groups = uiState.highlights,
                    emptyMessage = stringResource(R.string.highlight_empty),
                    key = Highlight::id
                ) { highlight ->
                    HighlightRow(
                        highlight = highlight,
                        chapterTitle = uiState.chapterTitles[highlight.bookId]?.getOrNull(highlight.chapterIndex)
                            ?: stringResource(R.string.reader_chapter_number_format, highlight.chapterIndex + 1),
                        onClick = { onOpenPlace(highlight.bookId, highlight.chapterIndex, highlight.startCfi) },
                        onDelete = { onDeleteHighlight(highlight) }
                    )
                }
            }
        }
    }
}

/**
 * Mời hoàn tác sau mỗi lần xóa. Xóa tiếp chỗ khác thì lời mời mới thay lời mời cũ.
 *
 * @param deletedPlace Chỗ vừa xóa, hoặc `null` nếu không có gì để hoàn tác.
 * @param snackbarHostState Nơi hiện lời mời.
 * @param onUndo Gọi khi người dùng chọn hoàn tác.
 * @param onExpired Gọi khi lời mời tự tắt.
 */
@Composable
private fun UndoPrompt(
    deletedPlace: DeletedPlace?,
    snackbarHostState: SnackbarHostState,
    onUndo: () -> Unit,
    onExpired: (DeletedPlace) -> Unit
) {
    val message = when (deletedPlace) {
        is DeletedPlace.OfBookmark -> stringResource(R.string.bookmark_deleted)
        is DeletedPlace.OfHighlight -> stringResource(R.string.highlight_deleted)
        null -> ""
    }
    val undoLabel = stringResource(R.string.action_undo)
    val currentOnUndo by rememberUpdatedState(onUndo)
    val currentOnExpired by rememberUpdatedState(onExpired)
    LaunchedEffect(deletedPlace) {
        if (deletedPlace == null) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(message, undoLabel, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) currentOnUndo() else currentOnExpired(deletedPlace)
    }
}

/**
 * Danh sách chỗ đã lưu, tên sách dính ở đầu khi cuộn qua các chỗ của sách đó.
 *
 * @param groups Các chỗ đã lưu gom theo sách.
 * @param emptyMessage Hướng dẫn hiện khi chưa lưu chỗ nào.
 * @param key Lấy khóa ổn định của một chỗ.
 * @param row Cách vẽ một chỗ.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun <T> PlacesByBook(
    groups: List<BookPlaces<T>>,
    emptyMessage: String,
    key: (T) -> String,
    row: @Composable (T) -> Unit
) {
    if (groups.isEmpty()) {
        EmptyPlaceholder(emptyMessage)
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        groups.forEach { group ->
            stickyHeader(key = "book-${group.bookId}", contentType = "book") { BookHeader(group) }
            items(items = group.places, key = key, contentType = { "place" }) { place ->
                row(place)
                HorizontalDivider()
            }
        }
    }
}

/**
 * Đầu nhóm: tên sách và số chỗ đã lưu.
 *
 * @param group Nhóm cần hiện.
 */
@Composable
private fun BookHeader(group: BookPlaces<*>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            text = group.bookTitle ?: stringResource(R.string.saved_places_unknown_book),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = group.places.size.toString(),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}

/**
 * Một dấu trang.
 *
 * @param bookmark Dấu trang.
 * @param excerpt Câu trích ở chỗ đánh dấu; rỗng khi chưa nạp xong thì hiện tên chương.
 * @param onClick Mở chỗ đánh dấu.
 * @param onDelete Xóa dấu trang.
 */
@Composable
private fun BookmarkRow(bookmark: Bookmark, excerpt: String, onClick: () -> Unit, onDelete: () -> Unit) {
    val savedAt = savedTimeLabel(bookmark.createdAt)
    ListItem(
        headlineContent = { PlaceText(excerpt.ifEmpty { bookmark.chapterTitle }, maxLines = 2) },
        supportingContent = {
            PlaceCaption(
                if (excerpt.isEmpty()) savedAt
                else stringResource(R.string.bookmark_saved_place_format, bookmark.chapterTitle, savedAt)
            )
        },
        trailingContent = {
            DeleteButton(stringResource(R.string.bookmark_delete_description, bookmark.chapterTitle), onDelete)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

/**
 * Một đoạn tô màu.
 *
 * @param highlight Đoạn tô màu.
 * @param chapterTitle Tên chương chứa đoạn đó.
 * @param onClick Mở chỗ tô màu.
 * @param onDelete Xóa đoạn tô màu.
 */
@Composable
private fun HighlightRow(highlight: Highlight, chapterTitle: String, onClick: () -> Unit, onDelete: () -> Unit) {
    val note = highlight.note
    ListItem(
        overlineContent = if (note.isNullOrBlank()) {
            null
        } else {
            {
                Text(
                    text = stringResource(R.string.highlight_note_format, note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        headlineContent = { PlaceText(highlight.selectedText, maxLines = 4) },
        supportingContent = {
            PlaceCaption(
                stringResource(
                    R.string.bookmark_saved_place_format, chapterTitle, savedTimeLabel(highlight.createdAt)
                )
            )
        },
        leadingContent = { HighlightSwatch(highlight.colorHex) },
        trailingContent = {
            DeleteButton(stringResource(R.string.highlight_delete_description, chapterTitle), onDelete)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

/**
 * Chữ trong sách ở chỗ đã lưu.
 *
 * @param text Nội dung.
 * @param maxLines Số dòng tối đa trước khi cắt bớt.
 */
@Composable
private fun PlaceText(text: String, maxLines: Int) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis
    )
}

/**
 * Dòng phụ của một chỗ đã lưu.
 *
 * @param text Tên chương và thời điểm lưu.
 */
@Composable
private fun PlaceCaption(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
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
 * Nút xóa ở cuối dòng.
 *
 * @param description Mô tả cho trình đọc màn hình, nói rõ xóa chỗ nào.
 * @param onClick Xóa chỗ đã lưu.
 */
@Composable
private fun DeleteButton(description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            Icons.Outlined.Delete,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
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

/**
 * Hướng dẫn hiện giữa màn khi chưa lưu chỗ nào.
 *
 * @param message Nội dung hướng dẫn.
 */
@Composable
private fun EmptyPlaceholder(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
