package com.epubpro.feature.search

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.epubpro.core.designsystem.R
import com.epubpro.domain.model.SearchResultItem

/**
 * Màn tìm từ hoặc cụm từ trong nội dung một cuốn sách, kết quả gom theo chương.
 *
 * @param onNavigateBack Gọi khi người đọc muốn quay lại.
 * @param onResultClick Gọi khi chọn một kết quả, kèm từ khóa đang tìm.
 * @param viewModel ViewModel của màn.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onNavigateBack: () -> Unit,
    onResultClick: (result: SearchResultItem, query: String) -> Unit,
    viewModel: SearchViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val view = LocalView.current
    val window = remember(view) { view.context.findWindow() }
    ResizeWindowForKeyboard(window)

    LaunchedEffect(Unit) {
        // Mở kèm từ khóa thì để người đọc xem kết quả trước, không bật bàn phím che mất.
        if (uiState.query.isBlank()) focusRequester.requestFocus()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    TextField(
                        value = uiState.query,
                        onValueChange = viewModel::onQueryChanged,
                        placeholder = { Text(stringResource(R.string.search_placeholder)) },
                        trailingIcon = {
                            if (uiState.query.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        viewModel.onQueryChanged("")
                                        focusRequester.requestFocus()
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Clear,
                                        contentDescription = stringResource(R.string.library_action_clear_search)
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        textStyle = MaterialTheme.typography.bodyLarge,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .imePadding()
        ) {
            val indexing = uiState.indexing
            when {
                indexing != null && indexing.totalChapters > 0 -> LinearProgressIndicator(
                    progress = { indexing.indexedChapters.toFloat() / indexing.totalChapters },
                    modifier = Modifier.fillMaxWidth()
                )
                uiState.isSearching -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                else -> HorizontalDivider()
            }
            SearchStatus(uiState)
            SearchResults(
                chapters = uiState.chapters,
                onResultClick = { onResultClick(it, uiState.query.trim()) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/**
 * Tìm cửa sổ của Activity đang chứa context này.
 *
 * @receiver Context của view đang hiển thị.
 * @return Cửa sổ, hoặc `null` nếu context không thuộc Activity nào.
 */
private fun Context.findWindow(): Window? =
    generateSequence(this) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>()
        .firstOrNull()
        ?.window

/**
 * Để màn này tự chừa chỗ cho bàn phím. Mặc định hệ thống đẩy cả cửa sổ lên, cộng với phần đã chừa thì ô tìm bị
 * lệch và lộ dải đen ở thanh trạng thái. Trả lại chế độ cũ khi rời màn.
 *
 * @param window Cửa sổ đang hiển thị màn này.
 */
@Composable
private fun ResizeWindowForKeyboard(window: Window?) {
    DisposableEffect(window) {
        val previousMode = window?.attributes?.softInputMode
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onDispose { if (previousMode != null) window.setSoftInputMode(previousMode) }
    }
}

/**
 * Dòng cho biết tìm được bao nhiêu, hoặc vì sao chưa có gì để hiện.
 *
 * @param uiState Trạng thái màn tìm kiếm.
 */
@Composable
private fun SearchStatus(uiState: SearchUiState) {
    val indexing = uiState.indexing
    val message = when {
        !uiState.canSearch -> stringResource(R.string.search_idle_hint)
        // Chưa quét hết sách thì chưa được nói là không có kết quả.
        indexing != null && uiState.matchCount == 0 -> stringResource(R.string.search_running)
        !uiState.isIndexed -> stringResource(R.string.search_not_indexed)
        uiState.reachedLimit -> stringResource(R.string.search_limit_reached, uiState.matchCount)
        uiState.matchCount > 0 ->
            stringResource(R.string.search_summary, uiState.matchCount, uiState.chapters.size)
        uiState.isSearching -> stringResource(R.string.search_running)
        else -> stringResource(R.string.search_no_results, uiState.query.trim())
    }
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (indexing != null) {
            Text(
                text = stringResource(R.string.search_indexing, indexing.indexedChapters, indexing.totalChapters),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Danh sách kết quả, tên chương dính ở đầu khi cuộn qua các đoạn của chương đó.
 *
 * @param chapters Kết quả gom theo chương.
 * @param onResultClick Gọi khi chọn một đoạn.
 * @param modifier Modifier của danh sách.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchResults(
    chapters: List<ChapterMatches>,
    onResultClick: (SearchResultItem) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        chapters.forEach { chapter ->
            stickyHeader(key = "chapter-${chapter.chapterIndex}", contentType = "chapter") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = chapter.chapterTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = chapter.matches.size.toString(),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                }
            }
            items(chapter.matches, contentType = { "match" }) { match ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onResultClick(match) }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = highlightedSnippet(
                            match = match,
                            highlight = SpanStyle(
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                background = MaterialTheme.colorScheme.primaryContainer,
                                fontWeight = FontWeight.Bold
                            )
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

/**
 * Dựng đoạn trích với phần khớp được tô nổi.
 *
 * @param match Chỗ khớp cần hiện.
 * @param highlight Kiểu chữ của phần khớp.
 * @return Chữ đã định dạng, có dấu ba chấm hai đầu để cho biết đây là đoạn trích.
 */
private fun highlightedSnippet(match: SearchResultItem, highlight: SpanStyle): AnnotatedString =
    buildAnnotatedString {
        val matchEnd = match.matchStart + match.matchLength
        append('…')
        append(match.snippet.substring(0, match.matchStart))
        withStyle(highlight) { append(match.snippet.substring(match.matchStart, matchEnd)) }
        append(match.snippet.substring(matchEnd))
        append('…')
    }
