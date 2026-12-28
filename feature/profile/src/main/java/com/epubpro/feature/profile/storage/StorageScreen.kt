package com.epubpro.feature.profile.storage

import android.content.res.Configuration
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.core.storage.space.BookStorage
import com.epubpro.core.storage.space.CacheKind
import com.epubpro.core.storage.space.StorageGroup
import com.epubpro.core.storage.space.StorageReport
import com.epubpro.feature.profile.ProfileSection

/**
 * Màn Dung lượng: app đang giữ gì trên máy, dọn dữ liệu tạm và gỡ từng gói tải thêm.
 *
 * @param onNavigateBack Quay lại tab Cá nhân.
 * @param viewModel Nguồn dữ liệu của màn hình.
 */
@Composable
fun StorageScreen(onNavigateBack: () -> Unit, viewModel: StorageViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(state.outcome) {
        val outcome = state.outcome ?: return@LaunchedEffect
        val message = when (outcome) {
            is StorageOutcome.Freed ->
                context.getString(R.string.storage_freed, Formatter.formatShortFileSize(context, outcome.bytes))
            StorageOutcome.InUse -> context.getString(R.string.storage_in_use)
        }
        snackbar.showSnackbar(message)
        viewModel.consumeOutcome()
    }
    StorageContent(
        state = state,
        snackbar = snackbar,
        onNavigateBack = onNavigateBack,
        onClearCache = viewModel::clearCache,
        onCacheLimitChange = viewModel::setCacheLimit,
        onRemove = viewModel::remove
    )
}

/**
 * Nội dung màn Dung lượng, không phụ thuộc ViewModel để xem trước được.
 *
 * @param state Dữ liệu hiển thị.
 * @param snackbar Nơi báo kết quả dọn.
 * @param onNavigateBack Quay lại.
 * @param onClearCache Dọn dữ liệu tạm, chỉ gọi sau khi người dùng đã xem danh sách.
 * @param onCacheLimitChange Đổi giới hạn dữ liệu tạm.
 * @param onRemove Gỡ một nhóm, chỉ gọi sau khi người dùng xác nhận.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StorageContent(
    state: StorageUiState,
    snackbar: SnackbarHostState,
    onNavigateBack: () -> Unit,
    onClearCache: () -> Unit,
    onCacheLimitChange: (Long) -> Unit,
    onRemove: (StorageGroup) -> Unit
) {
    var isCacheDialogOpen by rememberSaveable { mutableStateOf(false) }
    var isLimitDialogOpen by rememberSaveable { mutableStateOf(false) }
    var groupToRemove by rememberSaveable { mutableStateOf<StorageGroup?>(null) }
    var showsAllBooks by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.storage_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        val report = state.report
        if (report == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 32.dp)
        ) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        text = sizeText(report.totalBytes),
                        style = MaterialTheme.typography.displaySmall,
                        fontFamily = FontFamily.Serif
                    )
                    Text(
                        text = stringResource(R.string.storage_total_desc, sizeText(report.freeBytes)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item {
                ProfileSection(title = stringResource(R.string.storage_section_cache)) {
                    StorageRow(
                        title = stringResource(R.string.storage_cache),
                        description = stringResource(R.string.storage_cache_desc),
                        bytes = report.groups[StorageGroup.CACHE] ?: 0L,
                        actionLabel = stringResource(R.string.storage_action_clean),
                        isActionEnabled = !state.isWorking && report.clearableBytes > 0L,
                        onAction = { isCacheDialogOpen = true }
                    )
                    LimitRow(limitBytes = state.cacheLimitBytes, onClick = { isLimitDialogOpen = true })
                }
            }
            val removable = REMOVABLE_GROUPS.filter { it in report.groups }
            if (removable.isNotEmpty()) {
                item {
                    ProfileSection(title = stringResource(R.string.storage_section_removable)) {
                        removable.forEach { group ->
                            StorageRow(
                                title = stringResource(group.titleRes),
                                description = stringResource(group.descriptionRes),
                                bytes = report.groups[group] ?: 0L,
                                actionLabel = stringResource(R.string.storage_action_remove),
                                isActionEnabled = !state.isWorking,
                                onAction = { groupToRemove = group }
                            )
                        }
                    }
                }
            }
            item {
                ProfileSection(title = stringResource(R.string.storage_section_kept)) {
                    KEPT_GROUPS.filter { it in report.groups }.forEach { group ->
                        StorageRow(
                            title = stringResource(group.titleRes),
                            description = stringResource(group.descriptionRes),
                            bytes = report.groups[group] ?: 0L
                        )
                    }
                }
            }
            if (report.books.isNotEmpty()) {
                item { ProfileSection(title = stringResource(R.string.storage_section_books)) {} }
                val shown = if (showsAllBooks) report.books else report.books.take(BOOKS_SHOWN_FIRST)
                items(shown, key = { it.bookId }) { BookRow(it) }
                if (shown.size < report.books.size) {
                    item {
                        TextButton(onClick = { showsAllBooks = true }, modifier = Modifier.padding(horizontal = 4.dp)) {
                            Text(stringResource(R.string.storage_show_all_books, report.books.size))
                        }
                    }
                }
            }
        }

        if (isCacheDialogOpen) {
            ConfirmDialog(
                title = stringResource(R.string.storage_clean_title, sizeText(report.clearableBytes)),
                confirmLabel = stringResource(R.string.storage_action_clean),
                onConfirm = onClearCache,
                onDismiss = { isCacheDialogOpen = false }
            ) {
                report.clearableCache.entries.sortedByDescending { it.value }.forEach { (kind, bytes) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(kind.titleRes), Modifier.weight(1f))
                        Text(sizeText(bytes))
                    }
                }
                Text(stringResource(R.string.storage_clean_note))
            }
        }
        groupToRemove?.let { group ->
            ConfirmDialog(
                title = stringResource(
                    R.string.storage_remove_title,
                    stringResource(group.titleRes),
                    sizeText(report.groups[group] ?: 0L)
                ),
                confirmLabel = stringResource(R.string.storage_action_remove),
                onConfirm = { onRemove(group) },
                onDismiss = { groupToRemove = null }
            ) {
                Text(stringResource(group.removeNoteRes))
            }
        }
    }

    if (isLimitDialogOpen) {
        LimitDialog(
            selected = state.cacheLimitBytes,
            onSelect = {
                isLimitDialogOpen = false
                onCacheLimitChange(it)
            },
            onDismiss = { isLimitDialogOpen = false }
        )
    }
}

/**
 * Một nhóm dữ liệu, kèm nút khi nhóm xóa được.
 *
 * @param title Tên nhóm.
 * @param description Giải thích ngắn.
 * @param bytes Dung lượng của nhóm.
 * @param actionLabel Chữ trên nút, `null` khi không xóa được.
 * @param isActionEnabled Nút bấm được.
 * @param onAction Gọi khi bấm nút.
 */
@Composable
private fun StorageRow(
    title: String,
    description: String,
    bytes: Long,
    actionLabel: String? = null,
    isActionEnabled: Boolean = true,
    onAction: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = if (actionLabel == null) 16.dp else 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(R.string.storage_row_desc, sizeText(bytes), description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (actionLabel != null) {
            // Nhiều nút cùng chữ "Gỡ" nên trình đọc màn hình cần nghe cả tên nhóm.
            TextButton(
                onClick = onAction,
                enabled = isActionEnabled,
                modifier = Modifier.semantics { contentDescription = "$actionLabel $title" }
            ) { Text(actionLabel) }
        }
    }
}

/**
 * Hàng mở bảng chọn giới hạn dữ liệu tạm.
 *
 * @param limitBytes Giới hạn hiện tại.
 * @param onClick Mở bảng chọn.
 */
@Composable
private fun LimitRow(limitBytes: Long, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(stringResource(R.string.storage_limit_title), style = MaterialTheme.typography.bodyLarge)
        Text(
            text = limitText(limitBytes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Dung lượng của một sách.
 *
 * @param book Kết quả đo của sách.
 */
@Composable
private fun BookRow(book: BookStorage) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val parts = listOfNotNull(
                book.aiBytes.takeIf { it > 0 }?.let { stringResource(R.string.storage_book_ai, sizeText(it)) },
                book.cacheBytes.takeIf { it > 0 }?.let { stringResource(R.string.storage_book_cache, sizeText(it)) }
            )
            parts.forEach {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Text(sizeText(book.totalBytes), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Hộp thoại xem trước rồi mới xóa.
 *
 * @param title Việc sắp làm kèm dung lượng.
 * @param confirmLabel Chữ trên nút xác nhận.
 * @param onConfirm Gọi khi đồng ý; hộp thoại tự đóng.
 * @param onDismiss Đóng hộp thoại.
 * @param content Danh sách hoặc lời giải thích.
 */
@Composable
private fun ConfirmDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() } },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm()
                }
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

/**
 * Bảng chọn giới hạn dữ liệu tạm.
 *
 * @param selected Giới hạn hiện tại.
 * @param onSelect Nhận giới hạn mới.
 * @param onDismiss Đóng bảng.
 */
@Composable
private fun LimitDialog(selected: Long, onSelect: (Long) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.storage_limit_title)) },
        text = {
            Column(Modifier.selectableGroup()) {
                CACHE_LIMITS.forEach { limit ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = limit == selected,
                                role = Role.RadioButton,
                                onClick = { onSelect(limit) }
                            )
                            .heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = limit == selected, onClick = null)
                        Text(limitText(limit))
                    }
                }
                Text(
                    text = stringResource(R.string.storage_limit_note),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

/**
 * Đổi số byte thành chữ theo đơn vị của máy.
 *
 * @param bytes Số byte.
 * @return Chữ như "12 MB".
 */
@Composable
private fun sizeText(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/**
 * Chữ của một mức giới hạn.
 *
 * @param bytes Giới hạn, `0` là không giới hạn.
 * @return Chữ hiển thị.
 */
@Composable
private fun limitText(bytes: Long): String = when (bytes) {
    0L -> stringResource(R.string.storage_limit_none)
    512L shl 20 -> stringResource(R.string.storage_limit_512mb)
    2L shl 30 -> stringResource(R.string.storage_limit_2gb)
    else -> stringResource(R.string.storage_limit_1gb)
}

private val CACHE_LIMITS = listOf(512L shl 20, 1L shl 30, 2L shl 30, 0L)
private const val BOOKS_SHOWN_FIRST = 10

private val REMOVABLE_GROUPS = listOf(
    StorageGroup.OFFLINE_CHAPTERS,
    StorageGroup.VOICE_TURBO,
    StorageGroup.VOICE_NANO,
    StorageGroup.VOICE_BASIC,
    StorageGroup.OCR_MODEL,
    StorageGroup.UPDATE,
    StorageGroup.TRANSFERS
)
private val KEPT_GROUPS = listOf(StorageGroup.BOOKS, StorageGroup.AI_CHAPTERS, StorageGroup.OTHER)

private val StorageGroup.titleRes: Int
    @StringRes get() = when (this) {
        StorageGroup.BOOKS -> R.string.storage_books
        StorageGroup.AI_CHAPTERS -> R.string.storage_ai
        StorageGroup.OFFLINE_CHAPTERS -> R.string.storage_offline_chapters
        StorageGroup.VOICE_NANO -> R.string.storage_voice_nano
        StorageGroup.VOICE_TURBO -> R.string.storage_voice_turbo
        StorageGroup.VOICE_BASIC -> R.string.storage_voice_basic
        StorageGroup.OCR_MODEL -> R.string.storage_ocr
        StorageGroup.UPDATE -> R.string.storage_update
        StorageGroup.TRANSFERS -> R.string.storage_transfers
        StorageGroup.CACHE -> R.string.storage_cache
        StorageGroup.OTHER -> R.string.storage_other
    }

private val StorageGroup.descriptionRes: Int
    @StringRes get() = when (this) {
        StorageGroup.BOOKS -> R.string.storage_books_desc
        StorageGroup.AI_CHAPTERS -> R.string.storage_ai_desc
        StorageGroup.OFFLINE_CHAPTERS -> R.string.storage_offline_chapters_desc
        StorageGroup.VOICE_NANO, StorageGroup.VOICE_TURBO, StorageGroup.VOICE_BASIC -> R.string.storage_voice_desc
        StorageGroup.OCR_MODEL -> R.string.storage_ocr_desc
        StorageGroup.UPDATE -> R.string.storage_update_desc
        StorageGroup.TRANSFERS -> R.string.storage_transfers_desc
        StorageGroup.CACHE -> R.string.storage_cache_desc
        StorageGroup.OTHER -> R.string.storage_other_desc
    }

private val StorageGroup.removeNoteRes: Int
    @StringRes get() = when (this) {
        StorageGroup.OFFLINE_CHAPTERS -> R.string.storage_offline_chapters_remove_note
        StorageGroup.OCR_MODEL -> R.string.storage_ocr_remove_note
        StorageGroup.UPDATE -> R.string.storage_update_remove_note
        StorageGroup.TRANSFERS -> R.string.storage_transfers_remove_note
        else -> R.string.storage_voice_remove_note
    }

private val CacheKind.titleRes: Int
    @StringRes get() = when (this) {
        CacheKind.IMAGES -> R.string.storage_cache_images
        CacheKind.WEB -> R.string.storage_cache_web
        CacheKind.COMIC_TRANSLATION -> R.string.storage_cache_comic
        CacheKind.QUICK_OPEN -> R.string.storage_cache_quick_open
        CacheKind.TEMPORARY -> R.string.storage_cache_temporary
    }

/** Xem trước màn Dung lượng: sáng, tối và chữ phóng to. */
@Preview(name = "Sáng 360dp", widthDp = 360, heightDp = 1150)
@Preview(name = "Tối 360dp", widthDp = 360, heightDp = 1150, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, heightDp = 1500, fontScale = 1.3f)
@Composable
fun StorageContentPreview() {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        StorageContent(
            state = StorageUiState(
                report = StorageReport(
                    groups = StorageGroup.entries.associateWith { (it.ordinal + 1) * 31_400_000L },
                    clearableCache = CacheKind.entries.associateWith { (it.ordinal + 1) * 2_100_000L },
                    books = listOf(
                        BookStorage("a", "Tên truyện rất dài để thử xuống dòng trên màn hình hẹp của điện thoại", 24_000_000, 1_200_000, 300_000),
                        BookStorage("b", "Truyện ngắn", 800_000, 0, 0)
                    ),
                    freeBytes = 120_000_000_000L
                )
            ),
            snackbar = remember { SnackbarHostState() },
            onNavigateBack = {},
            onClearCache = {},
            onCacheLimitChange = {},
            onRemove = {}
        )
    }
}
