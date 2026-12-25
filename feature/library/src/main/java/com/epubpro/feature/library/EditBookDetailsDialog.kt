package com.epubpro.feature.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.epubpro.core.designsystem.R
import com.epubpro.domain.model.Book
import com.epubpro.feature.library.components.GeneratedBookCover

/**
 * Hộp thoại sửa tên, tác giả và ảnh bìa của sách trên kệ.
 *
 * @param book Sách cần sửa.
 * @param onSave Gọi với tên sách (không rỗng), tác giả (có thể rỗng) và ảnh bìa mới (`null` nếu giữ bìa cũ).
 * @param onDismiss Gọi khi người dùng thôi không sửa.
 */
@Composable
internal fun EditBookDetailsDialog(
    book: Book,
    onSave: (title: String, author: String, coverUri: Uri?) -> Unit,
    onDismiss: () -> Unit
) {
    var title by rememberSaveable(book.id) { mutableStateOf(book.title) }
    var author by rememberSaveable(book.id) { mutableStateOf(book.displayAuthor) }
    var coverUri by rememberSaveable(book.id) { mutableStateOf<Uri?>(null) }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) coverUri = uri
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_edit_details)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverPreview(model = coverUri ?: book.coverPath?.takeIf(String::isNotBlank), title = title, author = author)
                    OutlinedButton(
                        onClick = {
                            coverPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                    ) {
                        Text(stringResource(R.string.library_edit_details_pick_cover))
                    }
                }
                BookNameFields(title, { title = it }, author, { author = it })
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(title.trim(), author.trim(), coverUri) },
                enabled = title.isNotBlank()
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

/**
 * Ảnh bìa thu nhỏ; chưa có ảnh hoặc ảnh hỏng thì hiện bìa tự sinh theo tên đang nhập.
 *
 * @param model Đường dẫn hoặc URI ảnh, `null` nếu sách chưa có bìa.
 * @param title Tên sách đang nhập.
 * @param author Tác giả đang nhập.
 */
@Composable
private fun CoverPreview(model: Any?, title: String, author: String) {
    val modifier = Modifier
        .width(92.dp)
        .height(124.dp)
        .clip(RoundedCornerShape(8.dp))
    var isBroken by remember(model) { mutableStateOf(false) }
    if (model != null && !isBroken) {
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onError = { isBroken = true },
            modifier = modifier
        )
    } else {
        GeneratedBookCover(title = title, author = author, modifier = modifier)
    }
}
