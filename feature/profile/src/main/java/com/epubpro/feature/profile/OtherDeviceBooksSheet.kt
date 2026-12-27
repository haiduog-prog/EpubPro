package com.epubpro.feature.profile

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.repository.OtherDeviceBook

/**
 * Bảng các sách có ở máy khác mà máy này chưa có.
 *
 * @param books Danh sách sách.
 * @param onOpenNovel Mở trang truyện trên máy chủ để đọc hoặc tải về.
 * @param onOpenWeb Mở trang nguồn của truyện lưu từ web.
 * @param onDismiss Đóng bảng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OtherDeviceBooksSheet(
    books: List<OtherDeviceBook>,
    onOpenNovel: (String) -> Unit,
    onOpenWeb: (String) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        OtherDeviceBooksList(books, onOpenNovel, onOpenWeb)
    }
}

/**
 * Nội dung bảng [OtherDeviceBooksSheet].
 *
 * @param books Danh sách sách.
 * @param onOpenNovel Mở trang truyện trên máy chủ.
 * @param onOpenWeb Mở trang nguồn của truyện lưu từ web.
 */
@Composable
private fun OtherDeviceBooksList(
    books: List<OtherDeviceBook>,
    onOpenNovel: (String) -> Unit,
    onOpenWeb: (String) -> Unit
) {
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.navigationBarsPadding()) {
        item {
            Text(
                text = stringResource(R.string.other_device_books_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }
        items(books, key = { it.key }) { book ->
            val novelId = book.onlineNovelId
            val webUrl = book.webUrl
            OtherDeviceBookRow(
                book = book,
                onOpen = when {
                    novelId != null -> ({ onOpenNovel(novelId) })
                    webUrl != null -> ({ onOpenWeb(webUrl) })
                    else -> null
                }
            )
        }
    }
}

/**
 * Một cuốn sách ở máy khác.
 *
 * @param book Sách.
 * @param onOpen Mở nơi lấy sách, `null` khi chỉ có file trên máy kia.
 */
@Composable
private fun OtherDeviceBookRow(book: OtherDeviceBook, onOpen: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val hint = when {
        book.onlineNovelId != null -> R.string.other_device_books_online_hint
        book.webUrl != null -> R.string.other_device_books_web_hint
        else -> R.string.other_device_books_file_hint
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier)
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val details = listOf(book.author, book.deviceNames.joinToString()).filter { it.isNotBlank() }
            if (details.isNotEmpty()) {
                Text(
                    text = details.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
            }
            Text(
                text = stringResource(hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        if (onOpen != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}

/** Xem trước danh sách ở nền sáng, tối và chữ phóng to. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun OtherDeviceBooksPreview() {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            OtherDeviceBooksList(
                books = listOf(
                    OtherDeviceBook("a", "Quỷ Bí Chi Chủ", "Ái Tiềm Thủy Đích Ô Tặc", listOf("Galaxy S25 Ultra"), "n1", null),
                    OtherDeviceBook("b", "Truyện lưu từ trang web có tên rất dài để xem chữ xuống hai dòng ra sao", "", listOf("Galaxy S25+"), null, "https://a"),
                    OtherDeviceBook("c", "Sổ tay cá nhân", "", listOf("Galaxy S25+", "Galaxy S25 Ultra"), null, null)
                ),
                onOpenNovel = {},
                onOpenWeb = {}
            )
        }
    }
}
