package com.epubpro.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R

/**
 * Hộp thoại nhập tên sách và tác giả cho các trang sách giấy vừa quét, trước khi chạy OCR.
 *
 * @param pageCount Số trang đã quét/chọn.
 * @param onConfirm Gọi với tên sách (không rỗng) và tác giả (có thể rỗng) khi người dùng xác nhận.
 * @param onDismiss Gọi khi người dùng hủy; các trang đang chờ bị bỏ.
 */
@Composable
fun ScanBookDetailsDialog(
    pageCount: Int,
    onConfirm: (title: String, author: String) -> Unit,
    onDismiss: () -> Unit
) {
    var title by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.scan_book_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.scan_book_dialog_page_count, pageCount),
                    style = MaterialTheme.typography.bodyMedium
                )
                BookNameFields(title, { title = it }, author, { author = it })
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(title.trim(), author.trim()) }, enabled = title.isNotBlank()) {
                Text(stringResource(R.string.scan_book_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

/**
 * Hai ô nhập tên sách và tác giả, dùng chung cho sách quét và sách đã có trên kệ.
 *
 * @param title Tên sách đang nhập.
 * @param onTitleChange Gọi khi sửa tên sách.
 * @param author Tác giả đang nhập.
 * @param onAuthorChange Gọi khi sửa tác giả.
 */
@Composable
internal fun BookNameFields(
    title: String,
    onTitleChange: (String) -> Unit,
    author: String,
    onAuthorChange: (String) -> Unit
) {
    OutlinedTextField(
        value = title,
        onValueChange = onTitleChange,
        label = { Text(stringResource(R.string.scan_book_title_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = author,
        onValueChange = onAuthorChange,
        label = { Text(stringResource(R.string.scan_book_author_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}
