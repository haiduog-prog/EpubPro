package com.epubpro.feature.reader.toc

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ManageSearch
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.reader.engine.EpubChapterHeader
import com.epubpro.domain.model.BookTextQuery
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.Highlight
import kotlinx.coroutines.launch

/** Số dòng chừa lại phía trên chương đang đọc để người đọc thấy vài chương liền trước. */
private const val CONTEXT_ROWS_ABOVE_CURRENT = 2

/** Các tab của [TocBottomSheet]. */
private enum class TocTab { CHAPTERS, BOOKMARKS, HIGHLIGHTS }

/**
 * Bảng đi tới chỗ khác trong sách: mục lục, dấu trang và đoạn tô màu của sách đang đọc.
 *
 * @param chapters Danh sách chương của sách.
 * @param currentChapterIndex Vị trí chương đang đọc trong [chapters].
 * @param onChapterClick Gọi khi chọn một chương, kèm vị trí trong [chapters].
 * @param onSearchContent Gọi khi muốn tìm từ khóa trong nội dung sách thay vì trong tên chương.
 * @param bookmarks Dấu trang của sách, theo thứ tự trong sách.
 * @param bookmarkExcerpts Câu trích theo ID dấu trang.
 * @param highlights Đoạn tô màu của sách, theo thứ tự trong sách.
 * @param onBookmarksShown Gọi khi tab dấu trang hiện ra hoặc danh sách đổi, để nạp câu trích.
 * @param onPlaceClick Gọi khi chọn một dấu trang hoặc đoạn tô màu, kèm chương và vị trí đã lưu.
 * @param onDismiss Gọi khi người đọc đóng bảng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TocBottomSheet(
    chapters: List<EpubChapterHeader>,
    currentChapterIndex: Int,
    onChapterClick: (Int) -> Unit,
    onSearchContent: (query: String) -> Unit,
    bookmarks: List<Bookmark>,
    bookmarkExcerpts: Map<String, String>,
    highlights: List<Highlight>,
    onBookmarksShown: () -> Unit,
    onPlaceClick: (chapterIndex: Int, locator: String) -> Unit,
    onDismiss: () -> Unit
) {
    var tab by rememberSaveable { mutableStateOf(TocTab.CHAPTERS) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f).imePadding()) {
            TabRow(selectedTabIndex = tab.ordinal, containerColor = Color.Transparent) {
                TocTab.entries.forEach { item ->
                    Tab(
                        selected = item == tab,
                        onClick = { tab = item },
                        text = {
                            Text(
                                text = when (item) {
                                    TocTab.CHAPTERS -> stringResource(R.string.reader_toc)
                                    TocTab.BOOKMARKS -> stringResource(R.string.bookmark_tab_format, bookmarks.size)
                                    TocTab.HIGHLIGHTS -> stringResource(R.string.highlight_tab_format, highlights.size)
                                },
                                maxLines = 1
                            )
                        },
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            when (tab) {
                TocTab.CHAPTERS -> ChapterList(
                    chapters = chapters,
                    currentChapterIndex = currentChapterIndex,
                    onChapterClick = onChapterClick,
                    onSearchContent = onSearchContent
                )
                TocTab.BOOKMARKS -> {
                    LaunchedEffect(bookmarks) { onBookmarksShown() }
                    BookmarkList(
                        bookmarks = bookmarks,
                        excerpts = bookmarkExcerpts,
                        onClick = { onPlaceClick(it.chapterIndex, it.cfi) }
                    )
                }
                TocTab.HIGHLIGHTS -> HighlightList(
                    highlights = highlights,
                    chapters = chapters,
                    onClick = { onPlaceClick(it.chapterIndex, it.startCfi) }
                )
            }
        }
    }
}

/**
 * Tab mục lục: mở ngay tại chương đang đọc, tìm được theo tên hoặc số chương.
 *
 * @param chapters Danh sách chương của sách.
 * @param currentChapterIndex Vị trí chương đang đọc trong [chapters].
 * @param onChapterClick Gọi khi chọn một chương, kèm vị trí trong [chapters].
 * @param onSearchContent Gọi khi muốn tìm từ khóa trong nội dung sách.
 */
@Composable
private fun ChapterList(
    chapters: List<EpubChapterHeader>,
    currentChapterIndex: Int,
    onChapterClick: (Int) -> Unit,
    onSearchContent: (query: String) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val search = remember(chapters) { TocSearch(chapters) }
    val visiblePositions = remember(search, query) { search.find(query) }
    val currentRow = (currentChapterIndex - CONTEXT_ROWS_ABOVE_CURRENT).coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentRow)
    val coroutineScope = rememberCoroutineScope()
    var lastQuery by remember { mutableStateOf(query) }

    // Kết quả mới phải hiện từ đầu; xóa từ khóa thì quay lại quanh chương đang đọc.
    LaunchedEffect(query) {
        if (query == lastQuery) return@LaunchedEffect
        lastQuery = query
        listState.scrollToItem(if (query.isBlank()) currentRow else 0)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.reader_toc_search_hint, chapters.size)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = stringResource(R.string.library_action_clear_search)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                // Gõ số chương rồi bấm Đi trên bàn phím là mở luôn chương khớp nhất.
                keyboardActions = KeyboardActions(
                    onGo = {
                        if (query.isNotBlank()) visiblePositions.firstOrNull()?.let(onChapterClick)
                    }
                ),
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    query = ""
                    coroutineScope.launch { listState.scrollToItem(currentRow) }
                }
            ) {
                Icon(
                    imageVector = Icons.Default.MyLocation,
                    contentDescription = stringResource(R.string.reader_toc_go_current)
                )
            }
        }
        if (query.trim().length >= BookTextQuery.MIN_LENGTH) {
            ListItem(
                headlineContent = {
                    Text(
                        text = stringResource(R.string.reader_toc_search_content, query.trim()),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingContent = { Icon(Icons.Default.ManageSearch, contentDescription = null) },
                modifier = Modifier.clickable { onSearchContent(query.trim()) }
            )
            HorizontalDivider()
        }
        if (visiblePositions.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                Text(
                    text = stringResource(R.string.reader_toc_no_result, query.trim()),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        } else {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(
                    items = visiblePositions,
                    key = { it },
                    contentType = { "chapter" }
                ) { position ->
                    TocChapterRow(
                        title = chapters[position].title,
                        isCurrent = position == currentChapterIndex,
                        onClick = { onChapterClick(position) }
                    )
                }
            }
        }
    }
}

/**
 * Một dòng chương trong mục lục.
 *
 * @param title Tên chương.
 * @param isCurrent `true` nếu là chương đang đọc.
 * @param onClick Gọi khi chọn chương này.
 */
@Composable
private fun TocChapterRow(title: String, isCurrent: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = {
            Text(
                text = title,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = if (isCurrent) {
            { Text(stringResource(R.string.reader_reading_now)) }
        } else {
            null
        },
        colors = if (isCurrent) {
            ListItemDefaults.colors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                headlineColor = MaterialTheme.colorScheme.onSecondaryContainer,
                supportingColor = MaterialTheme.colorScheme.onSecondaryContainer
            )
        } else {
            ListItemDefaults.colors()
        },
        modifier = Modifier.clickable(onClick = onClick)
    )
}
