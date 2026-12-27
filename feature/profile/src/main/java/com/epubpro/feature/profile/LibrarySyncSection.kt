package com.epubpro.feature.profile

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.repository.LibrarySyncStatus

/**
 * Nhóm đồng bộ giữa các máy ở tab Cá nhân: bật tắt, xem lần đồng bộ gần nhất và đồng bộ ngay.
 *
 * @param status Tình trạng đồng bộ.
 * @param onEnabledChange Bật hoặc tắt.
 * @param onSyncNow Đồng bộ ngay.
 * @param onLogin Mở màn đăng nhập.
 * @param onUseCurrentAccount Gộp dữ liệu trên máy vào tài khoản đang đăng nhập.
 * @param otherDeviceBookCount Số sách có ở máy khác mà máy này chưa có.
 * @param onShowOtherDeviceBooks Mở danh sách các sách đó.
 * @param modifier Modifier cho nhóm.
 */
@Composable
internal fun LibrarySyncSection(
    status: LibrarySyncStatus,
    onEnabledChange: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onLogin: () -> Unit,
    onUseCurrentAccount: () -> Unit,
    otherDeviceBookCount: Int,
    onShowOtherDeviceBooks: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isAccountDialogOpen by rememberSaveable { mutableStateOf(false) }
    ProfileSection(title = stringResource(R.string.library_sync_section), modifier = modifier) {
        ProfileToggleRow(
            title = stringResource(R.string.library_sync_title),
            subtitle = stringResource(R.string.library_sync_subtitle),
            icon = Icons.Outlined.Devices,
            checked = status !is LibrarySyncStatus.Off,
            onCheckedChange = onEnabledChange
        )
        when (status) {
            LibrarySyncStatus.Off -> Unit
            LibrarySyncStatus.SignedOut -> ProfileNavRow(
                title = stringResource(R.string.library_sync_sign_in),
                subtitle = stringResource(R.string.library_sync_sign_in_hint),
                icon = Icons.AutoMirrored.Outlined.Login,
                onClick = onLogin
            )
            LibrarySyncStatus.OtherAccount -> ProfileNavRow(
                title = stringResource(R.string.library_sync_other_account),
                subtitle = stringResource(R.string.library_sync_other_account_hint),
                icon = Icons.Outlined.ErrorOutline,
                onClick = { isAccountDialogOpen = true }
            )
            LibrarySyncStatus.Syncing, LibrarySyncStatus.Unsupported, is LibrarySyncStatus.Idle -> ProfileNavRow(
                title = stringResource(R.string.library_sync_now),
                subtitle = syncSubtitle(status),
                icon = Icons.Outlined.Sync,
                onClick = onSyncNow,
                showChevron = false
            )
        }
        if (otherDeviceBookCount > 0) {
            ProfileNavRow(
                title = stringResource(R.string.other_device_books_title),
                subtitle = stringResource(R.string.other_device_books_count_format, otherDeviceBookCount),
                icon = Icons.Outlined.CollectionsBookmark,
                onClick = onShowOtherDeviceBooks
            )
        }
    }
    if (isAccountDialogOpen) {
        AlertDialog(
            onDismissRequest = { isAccountDialogOpen = false },
            title = { Text(stringResource(R.string.library_sync_use_account_title)) },
            text = { Text(stringResource(R.string.library_sync_use_account_message)) },
            confirmButton = {
                TextButton(onClick = {
                    isAccountDialogOpen = false
                    onUseCurrentAccount()
                }) { Text(stringResource(R.string.library_sync_use_account_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { isAccountDialogOpen = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

/**
 * Dòng phụ của hàng "Đồng bộ ngay".
 *
 * @param status Tình trạng đồng bộ.
 * @return Câu mô tả tình trạng.
 */
@Composable
private fun syncSubtitle(status: LibrarySyncStatus): String {
    val idle = status as? LibrarySyncStatus.Idle
    return when {
        status is LibrarySyncStatus.Syncing -> stringResource(R.string.library_sync_running)
        idle == null -> stringResource(R.string.library_sync_unsupported)
        idle.isFailed -> stringResource(R.string.library_sync_failed)
        idle.lastSyncAt > 0L -> stringResource(
            R.string.library_sync_last_format,
            formatBackupTime(LocalContext.current, idle.lastSyncAt)
        )
        else -> stringResource(R.string.library_sync_never)
    }
}

/** Xem trước các tình trạng ở nền sáng, tối và chữ phóng to. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun LibrarySyncSectionPreview() {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            Column {
                listOf(
                    LibrarySyncStatus.Idle(lastSyncAt = 1_766_900_000_000L, isFailed = false),
                    LibrarySyncStatus.Idle(lastSyncAt = 0L, isFailed = true),
                    LibrarySyncStatus.SignedOut,
                    LibrarySyncStatus.OtherAccount,
                    LibrarySyncStatus.Off
                ).forEach { status -> LibrarySyncSection(status, {}, {}, {}, {}, if (status is LibrarySyncStatus.Idle) 3 else 0, {}) }
            }
        }
    }
}
