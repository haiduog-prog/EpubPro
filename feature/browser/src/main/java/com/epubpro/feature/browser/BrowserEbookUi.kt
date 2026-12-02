package com.epubpro.feature.browser

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.worker.EbookDownloadError
import com.epubpro.core.storage.worker.EbookDownloadState
import com.epubpro.core.webnovel.EbookLink
import com.epubpro.core.webnovel.EbookPage

/**
 * Lượt tải do trang web khởi tạo, chờ người dùng xác nhận.
 *
 * @property url URL tải.
 * @property fileName Tên file an toàn.
 * @property sizeBytes Dung lượng, 0 nếu không rõ.
 * @property host Tên miền chứa file.
 * @property userAgent User-Agent của WebView.
 * @property referer Trang khởi tạo lượt tải.
 */
data class BrowserDownloadRequest(
    val url: String,
    val fileName: String,
    val sizeBytes: Long,
    val host: String,
    val userAgent: String?,
    val referer: String?
)

/**
 * Gợi ý tải ebook của trang đang mở.
 *
 * @property page Tên sách và các liên kết.
 * @property url URL trang.
 * @property canAddSite true nếu trang chưa có trong kho ebook.
 */
data class BrowserEbookSuggestion(val page: EbookPage, val url: String, val canAddSite: Boolean)

/**
 * Ebook đang tải hoặc vừa tải xong.
 *
 * @property fileName Tên file.
 * @property state Trạng thái.
 */
data class BrowserEbookDownload(val fileName: String, val state: EbookDownloadState)

/**
 * Thông báo lỗi tải ebook.
 *
 * @receiver Lý do.
 * @return String resource.
 */
@StringRes
private fun EbookDownloadError.messageRes(): Int = when (this) {
    EbookDownloadError.NETWORK -> R.string.ebook_download_error_network
    EbookDownloadError.TOO_LARGE -> R.string.ebook_download_error_too_large
    EbookDownloadError.NOT_EBOOK -> R.string.ebook_download_error_not_ebook
}

/**
 * Thanh gợi ý tải ebook: mỗi định dạng một nút, định dạng tốt nhất đứng đầu.
 *
 * @param suggestion Gợi ý.
 * @param onOpen Callback mở liên kết tải trong trình duyệt.
 * @param onAddSite Callback thêm trang vào kho ebook.
 * @param onDismiss Callback ẩn thanh.
 * @param modifier Modifier vị trí.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EbookSuggestionBar(
    suggestion: BrowserEbookSuggestion,
    onOpen: (EbookLink) -> Unit,
    onAddSite: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    BottomBarSurface(title = suggestion.page.title, onClose = onDismiss, modifier = modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestion.page.links.forEachIndexed { index, link ->
                if (index == 0) {
                    Button(onClick = { onOpen(link) }) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Text(
                            stringResource(R.string.ebook_download_format, link.format.name),
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                } else {
                    TextButton(onClick = { onOpen(link) }) { Text(link.format.name) }
                }
            }
            if (suggestion.canAddSite) {
                TextButton(onClick = onAddSite) { Text(stringResource(R.string.ebook_add_site)) }
            }
        }
    }
}

/**
 * Thanh tiến độ tải và nhập ebook, kèm nút đọc khi xong.
 *
 * @param download Ebook đang tải.
 * @param onCancel Callback hủy tải.
 * @param onRead Callback mở sách (ID).
 * @param onClose Callback ẩn thanh; tải tiếp tục ở nền.
 * @param modifier Modifier vị trí.
 */
@Composable
internal fun EbookDownloadBar(
    download: BrowserEbookDownload,
    onCancel: () -> Unit,
    onRead: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    BottomBarSurface(title = download.fileName, onClose = onClose, modifier = modifier) {
        when (val state = download.state) {
            is EbookDownloadState.Downloading -> {
                val size = Formatter.formatShortFileSize(context, state.bytes)
                Text(
                    if (state.total > 0L) {
                        stringResource(R.string.ebook_downloading_total, size, Formatter.formatShortFileSize(context, state.total))
                    } else {
                        stringResource(R.string.ebook_downloading, size)
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.total > 0L) {
                        LinearProgressIndicator(
                            progress = { (state.bytes.toFloat() / state.total).coerceIn(0f, 1f) },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.weight(1f))
                    }
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
                }
            }
            EbookDownloadState.Importing -> {
                Text(stringResource(R.string.ebook_importing), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 4.dp))
            }
            is EbookDownloadState.Imported -> if (state.readable) {
                Button(onClick = { onRead(state.bookId) }) { Text(stringResource(R.string.browser_read_now)) }
            } else {
                Text(stringResource(R.string.ebook_imported_comic), style = MaterialTheme.typography.bodyMedium)
            }
            EbookDownloadState.NeedsChoice ->
                Text(stringResource(R.string.ebook_needs_choice), style = MaterialTheme.typography.bodyMedium)
            is EbookDownloadState.Failed -> Text(
                stringResource(state.error.messageRes()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
            EbookDownloadState.Cancelled ->
                Text(stringResource(R.string.ebook_download_cancelled), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * Hộp thoại xác nhận thêm ebook vào thư viện, hiện rõ tên, dung lượng và nơi chứa file.
 *
 * @param request Lượt tải.
 * @param onConfirm Callback đồng ý.
 * @param onDismiss Callback từ chối.
 */
@Composable
internal fun EbookDownloadDialog(request: BrowserDownloadRequest, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ebook_download_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(request.fileName, style = MaterialTheme.typography.titleSmall)
                Text(
                    if (request.sizeBytes > 0L) {
                        stringResource(
                            R.string.ebook_download_source_size, request.host,
                            Formatter.formatShortFileSize(context, request.sizeBytes)
                        )
                    } else {
                        stringResource(R.string.ebook_download_source, request.host)
                    }
                )
                Text(stringResource(R.string.ebook_download_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.ebook_download_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

/**
 * Khung thanh nổi ở cuối trình duyệt: tiêu đề, nút đóng và nội dung.
 *
 * @param title Tiêu đề một dòng.
 * @param onClose Callback đóng.
 * @param modifier Modifier vị trí.
 * @param content Nội dung.
 */
@Composable
private fun BottomBarSurface(title: String, onClose: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(12.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        shadowElevation = 6.dp
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.browser_suggestion_dismiss))
                }
            }
            content()
        }
    }
}
