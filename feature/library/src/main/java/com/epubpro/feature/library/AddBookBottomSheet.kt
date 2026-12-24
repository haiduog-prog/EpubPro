package com.epubpro.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddToDrive
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R

/**
 * Cho phép chọn nguồn sách để nhập vào thư viện hoặc gửi lên backend.
 *
 * @param onDismissRequest Đóng bảng chọn nguồn trước khi mở tác vụ khác.
 * @param onNavigateToOnlineLibrary Mở kho truyện online.
 * @param onPickLocalEpub Chọn file từ thiết bị.
 * @param onUploadEpubToServer Chọn file để gửi lên backend.
 * @param onPickDriveBook Mở hướng dẫn chọn truyện từ Google Drive.
 * @param onOpenBrowser Mở trình duyệt tích hợp.
 * @param onScanBook Mở trình quét tài liệu để chụp các trang sách giấy.
 * @param onPickPagePhotos Chọn ảnh các trang sách đã chụp sẵn trong máy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddBookBottomSheet(
    onDismissRequest: () -> Unit,
    onNavigateToOnlineLibrary: () -> Unit,
    onPickLocalEpub: () -> Unit,
    onUploadEpubToServer: () -> Unit,
    onPickDriveBook: () -> Unit,
    onOpenBrowser: () -> Unit,
    onScanBook: () -> Unit,
    onPickPagePhotos: () -> Unit
) {
    /** Đóng tấm rồi mở việc đã chọn. */
    fun choose(action: () -> Unit) {
        onDismissRequest()
        action()
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.add_book_source_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .semantics { heading() }
            )
            AddBookGroupTitle(stringResource(R.string.add_book_group_device))
            AddBookOptionItem(
                icon = Icons.Outlined.FolderOpen,
                title = stringResource(R.string.add_book_local),
                subtitle = stringResource(R.string.add_book_local_desc),
                onClick = { choose(onPickLocalEpub) }
            )
            AddBookOptionItem(
                icon = Icons.Outlined.DocumentScanner,
                title = stringResource(R.string.add_book_scan),
                subtitle = stringResource(R.string.add_book_scan_desc),
                onClick = { choose(onScanBook) }
            )
            AddBookOptionItem(
                icon = Icons.Outlined.PhotoLibrary,
                title = stringResource(R.string.add_book_scan_photos),
                subtitle = stringResource(R.string.add_book_scan_photos_desc),
                onClick = { choose(onPickPagePhotos) }
            )
            AddBookGroupTitle(stringResource(R.string.add_book_group_network))
            AddBookOptionItem(
                icon = Icons.Outlined.Language,
                title = stringResource(R.string.add_book_browser),
                subtitle = stringResource(R.string.add_book_browser_desc),
                onClick = { choose(onOpenBrowser) }
            )
            AddBookOptionItem(
                icon = Icons.Outlined.CloudDownload,
                title = stringResource(R.string.add_book_online),
                subtitle = stringResource(R.string.add_book_online_desc),
                onClick = { choose(onNavigateToOnlineLibrary) }
            )
            AddBookOptionItem(
                icon = Icons.Outlined.AddToDrive,
                title = stringResource(R.string.add_book_drive),
                subtitle = stringResource(R.string.add_book_drive_desc),
                onClick = { choose(onPickDriveBook) }
            )
            AddBookOptionItem(
                icon = Icons.Outlined.CloudUpload,
                title = stringResource(R.string.add_book_upload),
                subtitle = stringResource(R.string.add_book_upload_desc),
                onClick = { choose(onUploadEpubToServer) }
            )
        }
    }
}

/**
 * Tên nhóm nguồn sách.
 *
 * @param title Tên nhóm.
 */
@Composable
private fun AddBookGroupTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
            .semantics { heading() }
    )
}

/**
 * Một nguồn sách có thể chọn.
 *
 * @param icon Biểu tượng nguồn.
 * @param title Tên nguồn.
 * @param subtitle Giải thích ngắn.
 * @param onClick Mở nguồn này.
 */
@Composable
private fun AddBookOptionItem(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(text = title) },
        supportingContent = { Text(text = subtitle) },
        leadingContent = { Icon(imageVector = icon, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick)
    )
}
