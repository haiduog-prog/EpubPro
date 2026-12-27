package com.epubpro.feature.profile

import android.content.res.Configuration
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.core.storage.update.AppUpdate
import com.epubpro.core.storage.update.AppUpdateError
import com.epubpro.core.storage.update.AppUpdateState
import com.epubpro.core.storage.update.messageRes
import java.io.File

/**
 * Nội dung hộp thoại cập nhật, không phụ thuộc bộ quản lý để xem trước được.
 *
 * @param state Trạng thái cập nhật; không vẽ gì nếu trạng thái không có bản mới.
 * @param canInstall App đã được phép mở trình cài đặt chưa.
 * @param onOpenSettings Mở trang cấp quyền cài ứng dụng.
 * @param onDownload Bắt đầu tải hoặc tải lại.
 * @param onInstall Mở trình cài đặt cho file đã tải.
 * @param onCancel Hủy lượt tải.
 * @param onLater Đóng hộp thoại, nhắc lại sau.
 * @param onSkip Không báo lại bản này.
 */
@Composable
fun AppUpdateDialog(
    state: AppUpdateState,
    canInstall: Boolean,
    onOpenSettings: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit
) {
    when (state) {
        is AppUpdateState.Available -> UpdateDialogFrame(
            title = stringResource(R.string.app_update_title_available, state.update.versionName),
            confirm = if (canInstall) R.string.app_update_action_download else R.string.app_update_action_open_settings,
            onConfirm = if (canInstall) onDownload else onOpenSettings,
            onDismiss = onLater,
            dismissButtons = {
                if (!state.update.isRequired) {
                    TextButton(onClick = onSkip) { Text(stringResource(R.string.app_update_action_skip)) }
                }
                TextButton(onClick = onLater) { Text(stringResource(R.string.app_update_action_later)) }
            }
        ) {
            val size = Formatter.formatShortFileSize(LocalContext.current, state.update.sizeBytes)
            if (state.update.isRequired) Text(stringResource(R.string.app_update_required))
            if (state.update.changelog.isNotEmpty()) Text(state.update.changelog)
            Text(stringResource(R.string.app_update_size, size))
            if (!canInstall) Text(stringResource(R.string.app_update_permission))
        }

        is AppUpdateState.Downloading -> UpdateDialogFrame(
            title = stringResource(R.string.app_update_title_downloading, state.update.versionName),
            confirm = R.string.app_update_action_hide,
            onConfirm = onLater,
            onDismiss = onLater,
            dismissButtons = {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.app_update_action_cancel)) }
            }
        ) {
            LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.app_update_progress, state.percent))
            Text(stringResource(R.string.app_update_hide_hint))
        }

        is AppUpdateState.Ready -> UpdateDialogFrame(
            title = stringResource(R.string.app_update_title_ready, state.update.versionName),
            confirm = if (canInstall) R.string.app_update_action_install else R.string.app_update_action_open_settings,
            onConfirm = if (canInstall) onInstall else onOpenSettings,
            onDismiss = onLater,
            dismissButtons = {
                TextButton(onClick = onLater) { Text(stringResource(R.string.app_update_action_later)) }
            }
        ) {
            Text(stringResource(R.string.app_update_ready_message))
            if (!canInstall) Text(stringResource(R.string.app_update_permission))
        }

        is AppUpdateState.DownloadFailed -> UpdateDialogFrame(
            title = stringResource(R.string.app_update_title_failed, state.update.versionName),
            confirm = R.string.app_update_action_retry,
            onConfirm = onDownload,
            onDismiss = onLater,
            dismissButtons = {
                TextButton(onClick = onLater) { Text(stringResource(R.string.app_update_action_later)) }
            }
        ) {
            Text(stringResource(state.reason.messageRes))
        }

        else -> Unit
    }
}

/**
 * Khung chung của hộp thoại cập nhật; phần thân cuộn được khi ghi chú dài hoặc chữ lớn.
 *
 * @param title Tiêu đề.
 * @param confirm Nhãn nút chính.
 * @param onConfirm Bấm nút chính.
 * @param onDismiss Chạm ra ngoài hoặc bấm Back.
 * @param dismissButtons Các nút phụ.
 * @param body Phần thân.
 */
@Composable
private fun UpdateDialogFrame(
    title: String,
    @StringRes confirm: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissButtons: @Composable () -> Unit,
    body: @Composable () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) { body() }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(confirm)) } },
        dismissButton = dismissButtons
    )
}

private val previewUpdate = AppUpdate(
    versionCode = 12,
    versionName = "1.0.4",
    sizeBytes = 26_934_815,
    sha256 = "",
    changelog = "- App tự báo khi có bản mới.\n- Dịch chương trên máy chủ không còn báo lỗi khi đã dịch xong.\n" +
        "- Chỗ đọc trên hai máy không còn bị vị trí cũ đè lên.",
    apkUrl = "",
    isRequired = false
)

/**
 * Dựng hộp thoại với dữ liệu mẫu cho các bản xem trước.
 *
 * @param state Trạng thái mẫu.
 * @param canInstall Đã có quyền cài hay chưa.
 */
@Composable
private fun PreviewHost(state: AppUpdateState, canInstall: Boolean = true) {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        AppUpdateDialog(state, canInstall, {}, {}, {}, {}, {}, {})
    }
}

/** Xem trước lúc có bản mới: sáng, tối, chữ lớn. */
@Preview(name = "Sang", widthDp = 360, heightDp = 640)
@Preview(name = "Toi", widthDp = 360, heightDp = 640, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chu130", widthDp = 360, heightDp = 640, fontScale = 1.3f)
@Composable
fun AppUpdateAvailablePreview() = PreviewHost(AppUpdateState.Available(previewUpdate))

/** Xem trước lúc chưa có quyền cài và bản đang dùng không còn được hỗ trợ. */
@Preview(widthDp = 360, heightDp = 640)
@Composable
fun AppUpdatePermissionPreview() =
    PreviewHost(AppUpdateState.Available(previewUpdate.copy(isRequired = true)), canInstall = false)

/** Xem trước lúc đang tải. */
@Preview(widthDp = 360, heightDp = 640)
@Composable
fun AppUpdateDownloadingPreview() = PreviewHost(AppUpdateState.Downloading(previewUpdate, 42))

/** Xem trước lúc tải xong. */
@Preview(widthDp = 360, heightDp = 640)
@Composable
fun AppUpdateReadyPreview() = PreviewHost(AppUpdateState.Ready(previewUpdate, File("")))

/** Xem trước lúc tải hỏng. */
@Preview(widthDp = 360, heightDp = 640)
@Composable
fun AppUpdateFailedPreview() = PreviewHost(AppUpdateState.DownloadFailed(previewUpdate, AppUpdateError.CORRUPTED))
