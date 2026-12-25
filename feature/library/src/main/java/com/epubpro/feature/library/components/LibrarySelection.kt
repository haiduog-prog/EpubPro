package com.epubpro.feature.library.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R

/** Số tên sách liệt kê trong hộp xác nhận xóa; phần còn lại chỉ ghi số lượng. */
private const val MAX_LISTED_TITLES = 5

/**
 * Thanh trên của kệ sách khi đang chọn nhiều cuốn.
 *
 * @param selectedCount Số sách đang được chọn trong danh sách đang hiện.
 * @param canSelectAll `false` khi mọi cuốn đang hiện đều đã được chọn.
 * @param onClose Bỏ chọn hết và về kệ bình thường.
 * @param onSelectAll Chọn mọi cuốn đang hiện theo bộ lọc và ô tìm kiếm.
 * @param onDelete Hỏi xóa các cuốn đã chọn.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySelectionTopBar(
    selectedCount: Int,
    canSelectAll: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onDelete: () -> Unit
) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.library_selection_exit))
            }
        },
        title = {
            Text(
                text = stringResource(R.string.library_selected_count, selectedCount),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                }
            )
        },
        actions = {
            IconButton(onClick = onSelectAll, enabled = canSelectAll) {
                Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.library_select_all))
            }
            IconButton(onClick = onDelete, enabled = selectedCount > 0) {
                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.library_delete_selected))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    )
}

/**
 * Hộp hỏi lại trước khi xóa sách, nêu tên sách sắp mất để người dùng kịp nhận ra chọn nhầm.
 *
 * @param titles Tên các sách sắp xóa, có ít nhất một tên.
 * @param onConfirm Gọi khi người dùng đồng ý xóa.
 * @param onDismiss Gọi khi người dùng thôi không xóa.
 */
@Composable
internal fun DeleteBooksDialog(titles: List<String>, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val single = titles.singleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (single != null) {
                    stringResource(R.string.library_delete_confirm_title)
                } else {
                    stringResource(R.string.library_delete_selected_title, titles.size)
                },
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            if (single != null) {
                Text(stringResource(R.string.library_delete_confirm_message, single))
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    titles.take(MAX_LISTED_TITLES).forEach { title ->
                        Text(
                            text = title,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val hiddenCount = titles.size - MAX_LISTED_TITLES
                    if (hiddenCount > 0) Text(stringResource(R.string.library_delete_selected_more, hiddenCount))
                    Text(
                        text = stringResource(R.string.library_delete_selected_message),
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.library_delete_book),
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
