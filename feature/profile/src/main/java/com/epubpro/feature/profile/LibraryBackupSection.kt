package com.epubpro.feature.profile

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.res.Configuration
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.core.storage.backup.AutoBackupSettings
import com.epubpro.core.storage.backup.LibraryAutoBackup
import com.epubpro.core.storage.backup.LibraryBackupError
import com.epubpro.core.storage.backup.LibraryBackupManager
import com.epubpro.core.storage.backup.LibraryBackupState
import com.epubpro.core.storage.backup.LibraryBackupSummary
import com.epubpro.core.storage.backup.LibraryBackupTask
import com.epubpro.core.storage.backup.LibraryRestoreResult
import com.epubpro.core.storage.backup.ShelfCandidate
import com.epubpro.core.storage.backup.UnsureBackupBook
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val BACKUP_MIME_TYPE = "application/zip"

/** Các kiểu mà trình quản lý file hay gán cho file ZIP. */
private val BACKUP_OPEN_TYPES = arrayOf(BACKUP_MIME_TYPE, "application/x-zip-compressed", "application/octet-stream")

/** Số tên sách tối đa liệt kê trong kết quả khôi phục. */
private const val MAX_LISTED_TITLES = 3

/**
 * Nhóm "Dữ liệu thư viện" ở tab Cá nhân: sao lưu ra một file và khôi phục từ file đó.
 *
 * Tiến độ hiện ngay trong nhóm thay vì hộp thoại chặn màn hình, để người dùng vẫn đọc và nghe được trong lúc chờ.
 *
 * @param manager Bộ sao lưu và khôi phục.
 * @param autoBackup Bộ tự sao lưu hằng tuần.
 * @param modifier Modifier cho nhóm.
 */
@Composable
fun LibraryBackupSection(
    manager: LibraryBackupManager,
    autoBackup: LibraryAutoBackup,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by manager.state.collectAsStateWithLifecycle()
    val lastBackupAt by manager.lastBackupAt.collectAsStateWithLifecycle()
    val autoSettings by autoBackup.settings.collectAsStateWithLifecycle()
    var isSaveDialogOpen by rememberSaveable { mutableStateOf(false) }
    var isAutoSetupOpen by rememberSaveable { mutableStateOf(false) }
    var isAutoDetailOpen by rememberSaveable { mutableStateOf(false) }
    var includeFiles by rememberSaveable { mutableStateOf(true) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE)
    ) { uri -> if (uri != null) manager.save(uri, includeFiles) }
    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) manager.open(uri) }
    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) autoBackup.enable(uri, includeFiles) }

    ProfileSection(title = stringResource(R.string.profile_section_library_data), modifier = modifier) {
        val working = state as? LibraryBackupState.Working
        if (working != null) {
            BackupProgressRow(working = working, onStop = manager::cancel)
        } else {
            ProfileNavRow(
                title = stringResource(R.string.library_backup_title),
                subtitle = if (lastBackupAt > 0L) {
                    stringResource(R.string.library_backup_last_format, formatBackupTime(context, lastBackupAt))
                } else {
                    stringResource(R.string.library_backup_never)
                },
                icon = Icons.Outlined.SaveAlt,
                onClick = { isSaveDialogOpen = true }
            )
            ProfileNavRow(
                title = stringResource(R.string.library_auto_backup_title),
                subtitle = autoBackupSubtitle(autoSettings),
                icon = Icons.Outlined.EventRepeat,
                onClick = { if (autoSettings == null) isAutoSetupOpen = true else isAutoDetailOpen = true }
            )
            ProfileNavRow(
                title = stringResource(R.string.library_restore_title),
                subtitle = stringResource(R.string.library_restore_subtitle),
                icon = Icons.Outlined.SettingsBackupRestore,
                onClick = { launchPicker(context) { openLauncher.launch(BACKUP_OPEN_TYPES) } }
            )
        }
    }

    val filesSize by produceState<Long?>(initialValue = null, manager, isSaveDialogOpen, isAutoSetupOpen) {
        if (isSaveDialogOpen || isAutoSetupOpen) value = manager.bookFilesSize()
    }
    if (isSaveDialogOpen) {
        SaveBackupDialog(
            title = stringResource(R.string.library_backup_title),
            message = stringResource(R.string.library_backup_dialog_message),
            confirmLabel = stringResource(R.string.library_backup_choose_place),
            filesSize = filesSize,
            includeFiles = includeFiles,
            onIncludeFilesChange = { includeFiles = it },
            onConfirm = {
                isSaveDialogOpen = false
                launchPicker(context) { saveLauncher.launch(backupFileName(System.currentTimeMillis())) }
            },
            onDismiss = { isSaveDialogOpen = false }
        )
    }

    if (isAutoSetupOpen) {
        SaveBackupDialog(
            title = stringResource(R.string.library_auto_backup_title),
            message = stringResource(R.string.library_auto_backup_message),
            confirmLabel = stringResource(R.string.library_auto_backup_choose_folder),
            filesSize = filesSize,
            includeFiles = includeFiles,
            onIncludeFilesChange = { includeFiles = it },
            onConfirm = {
                isAutoSetupOpen = false
                launchPicker(context) { folderLauncher.launch(null) }
            },
            onDismiss = { isAutoSetupOpen = false }
        )
    }

    val currentAuto = autoSettings
    if (isAutoDetailOpen && currentAuto != null) {
        AutoBackupDetailDialog(
            settings = currentAuto,
            onChange = {
                isAutoDetailOpen = false
                includeFiles = currentAuto.includeFiles
                isAutoSetupOpen = true
            },
            onTurnOff = {
                isAutoDetailOpen = false
                autoBackup.disable()
            },
            onDismiss = { isAutoDetailOpen = false }
        )
    }

    when (val current = state) {
        is LibraryBackupState.ReadyToRestore -> RestoreConfirmDialog(
            summary = current.summary,
            onConfirm = manager::restore,
            onDismiss = manager::dismiss
        )
        is LibraryBackupState.Saved -> BackupMessageDialog(
            title = stringResource(R.string.library_backup_done_title),
            lines = listOf(savedMessage(current)),
            onDismiss = manager::dismiss
        )
        is LibraryBackupState.Restored -> BackupMessageDialog(
            title = stringResource(R.string.library_restore_done_title),
            lines = restoredMessages(current.result),
            onDismiss = manager::dismiss
        )
        is LibraryBackupState.Failed -> BackupMessageDialog(
            title = stringResource(
                if (current.task == LibraryBackupTask.SAVE) {
                    R.string.library_backup_failed_title
                } else {
                    R.string.library_restore_failed_title
                }
            ),
            lines = listOf(stringResource(backupErrorMessageRes(current.error))),
            onDismiss = manager::dismiss
        )
        LibraryBackupState.Idle, is LibraryBackupState.Working -> Unit
    }
}

/**
 * Hàng tiến độ thay cho hai hàng sao lưu, khôi phục trong lúc đang chạy.
 *
 * @param working Việc đang chạy.
 * @param onStop Dừng việc.
 */
@Composable
private fun BackupProgressRow(working: LibraryBackupState.Working, onStop: () -> Unit) {
    val hasCount = working.total > 0
    val currentBook = (working.done + 1).coerceAtMost(working.total)
    val title = when (working.task) {
        LibraryBackupTask.SAVE -> if (hasCount) {
            stringResource(R.string.library_backup_saving_format, currentBook, working.total)
        } else {
            stringResource(R.string.library_backup_saving)
        }
        LibraryBackupTask.READ -> stringResource(R.string.library_restore_reading)
        LibraryBackupTask.RESTORE -> if (hasCount) {
            stringResource(R.string.library_restore_running_format, currentBook, working.total)
        } else {
            stringResource(R.string.library_restore_running)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            if (hasCount) {
                LinearProgressIndicator(
                    progress = { working.done.toFloat() / working.total },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        TextButton(onClick = onStop) { Text(text = stringResource(R.string.library_backup_stop)) }
    }
}

/** Dòng phụ của mục tự sao lưu: đang tắt, đang lưu vào đâu, hoặc lượt gần nhất bị lỗi. */
@Composable
private fun autoBackupSubtitle(settings: AutoBackupSettings?): String = when {
    settings == null -> stringResource(R.string.library_auto_backup_off)
    settings.hasFailed -> stringResource(R.string.library_auto_backup_failed_format, settings.folderName)
    else -> stringResource(R.string.library_auto_backup_on_format, settings.folderName)
}

/**
 * Hộp thoại xem, đổi hoặc tắt tự sao lưu.
 *
 * @param settings Lựa chọn hiện tại.
 * @param onChange Chọn lại thư mục và nội dung sao lưu.
 * @param onTurnOff Tắt tự sao lưu.
 * @param onDismiss Đóng hộp thoại.
 */
@Composable
private fun AutoBackupDetailDialog(
    settings: AutoBackupSettings,
    onChange: () -> Unit,
    onTurnOff: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.library_auto_backup_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = autoBackupSubtitle(settings))
                Text(
                    text = stringResource(
                        if (settings.includeFiles) {
                            R.string.library_auto_backup_detail_files
                        } else {
                            R.string.library_auto_backup_detail_data_only
                        }
                    )
                )
                Text(
                    text = stringResource(R.string.library_auto_backup_turn_off_hint),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onChange) { Text(text = stringResource(R.string.library_auto_backup_change)) }
        },
        dismissButton = {
            TextButton(onClick = onTurnOff) { Text(text = stringResource(R.string.library_auto_backup_turn_off)) }
        }
    )
}

/**
 * Hộp thoại chọn nội dung sao lưu trước khi mở bộ chọn nơi lưu.
 *
 * @param title Tiêu đề.
 * @param message Giải thích sẽ lưu gì, vào lúc nào.
 * @param confirmLabel Chữ trên nút mở bộ chọn.
 * @param filesSize Dung lượng các file sách (byte); `null` khi đang tính.
 * @param includeFiles `true` nếu kèm file sách.
 * @param onIncludeFilesChange Đổi lựa chọn kèm file sách.
 * @param onConfirm Mở bộ chọn nơi lưu.
 * @param onDismiss Đóng hộp thoại.
 */
@Composable
private fun SaveBackupDialog(
    title: String,
    message: String,
    confirmLabel: String,
    filesSize: Long?,
    includeFiles: Boolean,
    onIncludeFilesChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(text = message)
                CheckboxRow(
                    title = if (filesSize == null) {
                        stringResource(R.string.library_backup_include_files)
                    } else {
                        stringResource(
                            R.string.library_backup_include_files_size_format,
                            Formatter.formatShortFileSize(context, filesSize)
                        )
                    },
                    hint = stringResource(R.string.library_backup_include_files_hint),
                    checked = includeFiles,
                    onCheckedChange = onIncludeFilesChange
                )
                Text(
                    text = stringResource(R.string.library_backup_no_password),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(text = confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.action_cancel)) }
        }
    )
}

/**
 * Hộp thoại xem trước bản sao lưu và hỏi trước khi khôi phục.
 *
 * @param summary Tóm tắt bản sao lưu.
 * @param onConfirm Bắt đầu khôi phục; nhận `true` nếu dùng lại cài đặt đọc, và sách trên kệ đã chọn cho từng sách
 *   trùng tên.
 * @param onDismiss Bỏ qua bản sao lưu này.
 */
@Composable
private fun RestoreConfirmDialog(
    summary: LibraryBackupSummary,
    onConfirm: (includeSettings: Boolean, choices: Map<String, String>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var includeSettings by rememberSaveable { mutableStateOf(summary.hasSettings) }
    // HashMap lưu được vào Bundle nên lựa chọn còn nguyên khi xoay máy.
    var choices by rememberSaveable { mutableStateOf(HashMap<String, String>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.library_restore_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(
                        R.string.library_restore_dialog_summary_format,
                        formatBackupTime(context, summary.createdAt),
                        summary.bookCount,
                        summary.bookmarkCount,
                        summary.highlightCount
                    )
                )
                if (summary.restorableCount > 0) {
                    Text(text = stringResource(R.string.library_restore_dialog_new_format, summary.restorableCount))
                }
                if (summary.onShelfCount > 0) {
                    Text(text = stringResource(R.string.library_restore_dialog_known_format, summary.onShelfCount))
                }
                if (summary.missingFileCount > 0) {
                    Text(text = stringResource(R.string.library_restore_dialog_missing_format, summary.missingFileCount))
                }
                if (summary.unsureBooks.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.library_restore_unsure_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() }
                    )
                    summary.unsureBooks.forEach { book ->
                        UnsureBookChoice(
                            book = book,
                            chosenId = choices[book.id],
                            onChoose = { shelfId ->
                                choices = HashMap(choices).apply {
                                    if (shelfId == null) remove(book.id) else put(book.id, shelfId)
                                }
                            }
                        )
                    }
                }
                if (summary.hasSettings) {
                    CheckboxRow(
                        title = stringResource(R.string.library_restore_include_settings),
                        hint = null,
                        checked = includeSettings,
                        onCheckedChange = { includeSettings = it }
                    )
                }
                Text(
                    text = stringResource(R.string.library_restore_dialog_safe),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(includeSettings, choices) }) {
                Text(text = stringResource(R.string.library_restore_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.action_cancel)) }
        }
    )
}

/**
 * Chọn cách xử lý một sách trùng tên. Mặc định không gộp, để ghi chú của bản này không lẫn sang bản kia.
 *
 * @param book Sách trong bản sao lưu.
 * @param chosenId Mã sách trên kệ đang chọn để gộp, `null` khi không gộp.
 * @param onChoose Đổi lựa chọn.
 */
@Composable
private fun UnsureBookChoice(book: UnsureBackupBook, chosenId: String?, onChoose: (String?) -> Unit) {
    val context = LocalContext.current
    Column(modifier = Modifier.selectableGroup()) {
        Text(
            text = book.title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(R.string.library_restore_unsure_in_backup) + "\n" +
                bookSample(book.chapterCount, book.firstChapters),
            style = MaterialTheme.typography.bodySmall
        )
        book.candidates.forEach { candidate ->
            ChoiceRow(
                title = stringResource(
                    R.string.library_restore_unsure_merge_format,
                    formatBackupTime(context, candidate.addedAt)
                ),
                hint = bookSample(candidate.chapterCount, candidate.firstChapters),
                isChosen = chosenId == candidate.id,
                onClick = { onChoose(candidate.id) }
            )
        }
        ChoiceRow(
            title = stringResource(
                if (book.hasFile) R.string.library_restore_unsure_separate else R.string.library_restore_unsure_skip
            ),
            hint = null,
            isChosen = chosenId == null,
            onClick = { onChoose(null) }
        )
    }
}

/**
 * Số chương và tên vài chương đầu, mỗi thứ một dòng, để so hai bản sách.
 *
 * @param chapterCount Số chương, `0` khi không rõ.
 * @param firstChapters Tên vài chương đầu.
 * @return Chữ để hiện.
 */
@Composable
private fun bookSample(chapterCount: Int, firstChapters: List<String>): String = buildList {
    if (chapterCount > 0) add(stringResource(R.string.library_restore_unsure_chapters_format, chapterCount))
    addAll(firstChapters)
}.joinToString("\n")

/**
 * Một lựa chọn trong nhóm; cả hàng bấm được.
 *
 * @param title Tên lựa chọn.
 * @param hint Thông tin thêm, `null` nếu không có.
 * @param isChosen `true` khi đang được chọn.
 * @param onClick Gọi khi chọn.
 */
@Composable
private fun ChoiceRow(title: String, hint: String?, isChosen: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = isChosen, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = isChosen, onClick = null)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            if (!hint.isNullOrEmpty()) Text(text = hint, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Xem trước việc chọn giữa hai bản trùng tên. */
@Preview(name = "Trùng tên, sáng", widthDp = 360)
@Preview(name = "Trùng tên, tối", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Trùng tên, chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun UnsureBookChoicePreview() {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            UnsureBookChoice(
                book = UnsureBackupBook(
                    "cu", "Phàm Nhân Tu Tiên", 2446, listOf("Chương 1: Sơn thôn", "Chương 2: Thanh Ngưu trấn"), true,
                    listOf(
                        ShelfCandidate("a", 2446, 1_766_900_000_000L, listOf("Chương 1: Làng nhỏ ven núi")),
                        ShelfCandidate("b", 1200, 1_756_900_000_000L, emptyList())
                    )
                ),
                chosenId = null,
                onChoose = {}
            )
        }
    }
}

/**
 * Hộp thoại báo kết quả hoặc lỗi, chỉ có nút đóng.
 *
 * @param title Tiêu đề.
 * @param lines Các dòng nội dung.
 * @param onDismiss Đóng hộp thoại.
 */
@Composable
private fun BackupMessageDialog(title: String, lines: List<String>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { lines.forEach { Text(text = it) } }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.action_close)) }
        }
    )
}

/**
 * Hàng chọn có/không; cả hàng là một ô chọn để TalkBack đọc thành một phần tử.
 *
 * @param title Tên lựa chọn.
 * @param hint Giải thích ngắn, `null` nếu không cần.
 * @param checked Trạng thái hiện tại.
 * @param onCheckedChange Callback khi đổi trạng thái.
 */
@Composable
private fun CheckboxRow(title: String, hint: String?, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (hint != null) Text(text = hint, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Câu báo kết quả sao lưu, nói rõ có kèm file sách hay không. */
@Composable
private fun savedMessage(saved: LibraryBackupState.Saved): String = when (saved.fileCount) {
    0 -> stringResource(R.string.library_backup_done_data_only_format, saved.bookCount)
    saved.bookCount -> stringResource(R.string.library_backup_done_all_format, saved.bookCount)
    else -> stringResource(R.string.library_backup_done_some_format, saved.bookCount, saved.fileCount)
}

/** Các dòng báo kết quả khôi phục; dòng gộp dữ liệu luôn có khi không thêm sách nào. */
@Composable
private fun restoredMessages(result: LibraryRestoreResult): List<String> = buildList {
    if (result.addedBooks > 0) add(stringResource(R.string.library_restore_done_added_format, result.addedBooks))
    if (result.matchedBooks > 0 || isEmpty()) {
        add(stringResource(R.string.library_restore_done_matched_format, result.matchedBooks))
    }
    if (result.restoredPlaces > 0) {
        add(stringResource(R.string.library_restore_done_places_format, result.restoredPlaces))
    }
    if (result.skippedTitles.isNotEmpty()) {
        val hasMore = result.skippedTitles.size > MAX_LISTED_TITLES
        add(
            stringResource(
                if (hasMore) {
                    R.string.library_restore_done_skipped_more_format
                } else {
                    R.string.library_restore_done_skipped_format
                },
                result.skippedTitles.size,
                result.skippedTitles.take(MAX_LISTED_TITLES).joinToString(", ")
            )
        )
    }
}

/** Chuỗi giải thích lỗi và việc người dùng có thể làm tiếp. */
private fun backupErrorMessageRes(error: LibraryBackupError): Int = when (error) {
    LibraryBackupError.NOT_A_BACKUP -> R.string.library_restore_error_not_backup
    LibraryBackupError.NEWER_VERSION -> R.string.library_restore_error_newer
    LibraryBackupError.NOT_ENOUGH_SPACE -> R.string.library_restore_error_space
    LibraryBackupError.CANNOT_WRITE -> R.string.library_backup_error_write
    LibraryBackupError.CANNOT_READ -> R.string.library_restore_error_read
}

/** Ngày giờ sao lưu theo định dạng của máy. */
internal fun formatBackupTime(context: Context, timeMs: Long): String = DateUtils.formatDateTime(
    context,
    timeMs,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_NUMERIC_DATE
)

/**
 * Tên gợi ý cho file sao lưu, có ngày để phân biệt các bản.
 *
 * @param timeMs Thời điểm sao lưu.
 * @return Tên file ZIP.
 */
internal fun backupFileName(timeMs: Long): String =
    "epubpro-sao-luu-${SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(timeMs))}.zip"

/** Mở bộ chọn file; máy không có ứng dụng nào nhận thì báo cho người dùng. */
private fun launchPicker(context: Context, launch: () -> Unit) {
    try {
        launch()
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.library_backup_no_picker, Toast.LENGTH_LONG).show()
    }
}
