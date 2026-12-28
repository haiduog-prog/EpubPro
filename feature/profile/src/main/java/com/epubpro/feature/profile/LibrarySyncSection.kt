package com.epubpro.feature.profile

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.repository.LibrarySyncReport
import com.epubpro.domain.repository.LibrarySyncStatus
import com.epubpro.domain.repository.RefusedSyncItem
import com.epubpro.domain.repository.SyncDataType
import com.epubpro.domain.repository.SyncRefusal

/**
 * Nhóm đồng bộ giữa các máy ở tab Cá nhân: bật tắt, xem lần đồng bộ gần nhất và đồng bộ ngay.
 *
 * @param status Tình trạng đồng bộ.
 * @param report Những gì chưa sang được máy chủ.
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
    report: LibrarySyncReport,
    onEnabledChange: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onLogin: () -> Unit,
    onUseCurrentAccount: () -> Unit,
    otherDeviceBookCount: Int,
    onShowOtherDeviceBooks: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isAccountDialogOpen by rememberSaveable { mutableStateOf(false) }
    var isProblemDialogOpen by rememberSaveable { mutableStateOf(false) }
    val isSyncOn = status is LibrarySyncStatus.Idle || status is LibrarySyncStatus.Syncing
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
                subtitle = syncSubtitle(status, report),
                icon = Icons.Outlined.Sync,
                onClick = onSyncNow,
                showChevron = false
            )
        }
        if (isSyncOn && !report.isClear) {
            ProfileNavRow(
                title = stringResource(R.string.library_sync_problem_title),
                subtitle = stringResource(
                    R.string.library_sync_problem_count_format,
                    report.waiting.values.sum() + report.refused.size + report.unreadable.size
                ),
                icon = Icons.Outlined.ErrorOutline,
                onClick = { isProblemDialogOpen = true }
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
    if (isProblemDialogOpen && !report.isClear) {
        AlertDialog(
            onDismissRequest = { isProblemDialogOpen = false },
            title = { Text(stringResource(R.string.library_sync_problem_title)) },
            text = { SyncProblemList(report) },
            confirmButton = {
                TextButton(onClick = {
                    isProblemDialogOpen = false
                    onSyncNow()
                }) { Text(stringResource(R.string.library_sync_now)) }
            },
            dismissButton = {
                TextButton(onClick = { isProblemDialogOpen = false }) { Text(stringResource(R.string.action_close)) }
            }
        )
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
 * @param report Những gì chưa sang được máy chủ.
 * @return Câu mô tả tình trạng; chỉ nói máy chủ đã nhận đủ khi không còn mục nào sót.
 */
@Composable
private fun syncSubtitle(status: LibrarySyncStatus, report: LibrarySyncReport): String {
    val idle = status as? LibrarySyncStatus.Idle
    return when {
        status is LibrarySyncStatus.Syncing -> stringResource(R.string.library_sync_running)
        idle == null -> stringResource(R.string.library_sync_unsupported)
        idle.isFailed -> stringResource(R.string.library_sync_failed)
        idle.lastSyncAt > 0L -> stringResource(
            if (report.isClear) R.string.library_sync_last_format else R.string.library_sync_partial_format,
            formatBackupTime(LocalContext.current, idle.lastSyncAt)
        )
        else -> stringResource(R.string.library_sync_never)
    }
}

/**
 * Liệt kê các mục chưa sang được máy chủ, kèm lý do và cách xử lý.
 *
 * @param report Báo cáo của lượt đồng bộ gần nhất.
 */
@Composable
private fun SyncProblemList(report: LibrarySyncReport) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (report.refused.isNotEmpty()) {
            SyncProblemGroup(stringResource(R.string.library_sync_problem_refused)) {
                report.refused.groupBy { it.refusal }.forEach { (refusal, items) ->
                    items.take(MAX_LISTED_ITEMS).forEach { Text(refusedItemName(it)) }
                    if (items.size > MAX_LISTED_ITEMS) {
                        Text(stringResource(R.string.library_sync_problem_more_format, items.size - MAX_LISTED_ITEMS))
                    }
                    Text(
                        text = stringResource(
                            when (refusal) {
                                SyncRefusal.TOO_LARGE -> R.string.library_sync_problem_too_large
                                SyncRefusal.TOO_MANY -> R.string.library_sync_problem_too_many
                                SyncRefusal.UNKNOWN -> R.string.library_sync_problem_unknown
                            }
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        if (report.waiting.isNotEmpty()) {
            SyncProblemGroup(stringResource(R.string.library_sync_problem_waiting)) {
                report.waiting.forEach { (type, count) ->
                    Text(
                        stringResource(
                            R.string.library_sync_problem_waiting_item_format,
                            stringResource(syncTypeNameRes(type)),
                            count
                        )
                    )
                }
            }
        }
        if (report.unreadable.isNotEmpty()) {
            SyncProblemGroup(stringResource(R.string.library_sync_problem_unreadable)) {
                report.unreadable.forEach { Text(stringResource(syncTypeNameRes(it))) }
                Text(
                    text = stringResource(R.string.library_sync_problem_unreadable_hint),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Text(text = stringResource(R.string.library_sync_problem_safe), style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * Một nhóm mục cùng tình trạng.
 *
 * @param title Tên tình trạng.
 * @param content Các mục trong nhóm.
 */
@Composable
private fun SyncProblemGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() }
        )
        content()
    }
}

/**
 * Tên một mục bị từ chối, kèm tên sách nếu có.
 *
 * @param item Mục bị từ chối.
 * @return Tên để hiện.
 */
@Composable
private fun refusedItemName(item: RefusedSyncItem): String {
    val type = stringResource(syncTypeNameRes(item.type))
    val bookTitle = item.bookTitle ?: return type
    return stringResource(R.string.library_sync_problem_book_item_format, type, bookTitle)
}

/**
 * Tên của một loại dữ liệu.
 *
 * @param type Loại dữ liệu.
 * @return Chuỗi trong `strings.xml`.
 */
private fun syncTypeNameRes(type: SyncDataType): Int = when (type) {
    SyncDataType.LISTENING_PLACE -> R.string.sync_type_listening_place
    SyncDataType.READING_PLACE -> R.string.sync_type_reading_place
    SyncDataType.VOICE -> R.string.sync_type_voice
    SyncDataType.CHARACTER_VOICES -> R.string.sync_type_character_voices
    SyncDataType.BOOKMARK -> R.string.sync_type_bookmark
    SyncDataType.HIGHLIGHT -> R.string.sync_type_highlight
    SyncDataType.TEXT_RULE -> R.string.sync_type_text_rule
    SyncDataType.AI_RULE -> R.string.sync_type_ai_rule
    SyncDataType.NAMES -> R.string.sync_type_names
    SyncDataType.SETTINGS -> R.string.sync_type_settings
    SyncDataType.LISTENING_MARKS -> R.string.sync_type_listening_marks
    SyncDataType.READ_SHARING -> R.string.sync_type_read_sharing
    SyncDataType.READ_HISTORY -> R.string.sync_type_read_history
    SyncDataType.SHELF -> R.string.sync_type_shelf
}

/** Số mục bị từ chối liệt kê cho mỗi lý do. */
private const val MAX_LISTED_ITEMS = 10

/** Xem trước các mục chưa gửi được. */
@Preview(name = "Mục lỗi, sáng", widthDp = 360)
@Preview(name = "Mục lỗi, tối", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Mục lỗi, chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SyncProblemListPreview() {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface { SyncProblemList(sampleReport) }
    }
}

/** Báo cáo mẫu cho phần xem trước. */
private val sampleReport = LibrarySyncReport(
    waiting = mapOf(SyncDataType.VOICE to 2, SyncDataType.BOOKMARK to 14),
    refused = listOf(RefusedSyncItem(SyncDataType.HIGHLIGHT, "Phàm Nhân Tu Tiên", SyncRefusal.TOO_LARGE)),
    unreadable = setOf(SyncDataType.NAMES)
)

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
                ).forEach { status ->
                    LibrarySyncSection(status, if (status is LibrarySyncStatus.Idle && status.isFailed) sampleReport else LibrarySyncReport(), {}, {}, {}, {}, if (status is LibrarySyncStatus.Idle) 3 else 0, {})
                }
            }
        }
    }
}
