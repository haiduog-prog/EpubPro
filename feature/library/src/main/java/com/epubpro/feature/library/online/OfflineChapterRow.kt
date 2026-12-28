package com.epubpro.feature.library.online

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.repository.OfflineChapterPhase
import com.epubpro.domain.repository.OfflineChapters

/** Các mức giữ sẵn cho chọn; `0` là tắt. */
private val OFFLINE_COUNTS = listOf(0, 5, 10, 20)

/**
 * Hàng "Giữ sẵn chương" ở màn chi tiết truyện: cho biết đang có chương nào trên máy và mở bảng chọn số chương.
 *
 * @param chapters Tình trạng giữ sẵn.
 * @param currentChapter Chương sẽ bắt đầu giữ, đếm từ 1.
 * @param onChooseCount Nhận số chương vừa chọn, `0` để tắt.
 * @param modifier Modifier cho hàng.
 */
@Composable
internal fun OfflineChapterRow(
    chapters: OfflineChapters,
    currentChapter: Int,
    onChooseCount: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button) { isChoosing = true }
            .padding(vertical = 8.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.OfflinePin,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.offline_chapters_title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = offlineStatus(chapters),
                style = MaterialTheme.typography.bodySmall,
                color = if (chapters.count > 0 && chapters.phase == OfflineChapterPhase.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (isChoosing) {
        OfflineCountDialog(
            selectedCount = chapters.count,
            currentChapter = currentChapter,
            onChoose = {
                isChoosing = false
                onChooseCount(it)
            },
            onDismiss = { isChoosing = false }
        )
    }
}

/**
 * Viết tình trạng giữ sẵn thành câu.
 *
 * @param chapters Tình trạng.
 * @return Câu hiển thị.
 */
@Composable
private fun offlineStatus(chapters: OfflineChapters): String {
    if (chapters.count <= 0) return stringResource(R.string.offline_chapters_off)
    val ranges = chapters.savedRanges.map {
        if (it.first == it.last) it.first.toString()
        else stringResource(R.string.offline_chapters_range_format, it.first, it.last)
    }.joinToString(", ")
    val saved = if (ranges.isEmpty()) stringResource(R.string.offline_chapters_none)
    else stringResource(R.string.offline_chapters_saved_format, ranges)
    val phaseRes = when (chapters.phase) {
        OfflineChapterPhase.IDLE -> return saved
        OfflineChapterPhase.DOWNLOADING -> R.string.offline_chapters_downloading
        OfflineChapterPhase.WAITING -> R.string.offline_chapters_waiting
        OfflineChapterPhase.FAILED -> R.string.offline_chapters_failed
    }
    return stringResource(R.string.offline_chapters_status_format, saved, stringResource(phaseRes))
}

/**
 * Bảng chọn số chương giữ sẵn. Chọn lại đúng mức đang dùng thì app kiểm tra lại với máy chủ.
 *
 * @param selectedCount Mức đang dùng.
 * @param currentChapter Chương sẽ bắt đầu giữ.
 * @param onChoose Nhận mức vừa chọn.
 * @param onDismiss Đóng bảng, không đổi gì.
 */
@Composable
private fun OfflineCountDialog(selectedCount: Int, currentChapter: Int, onChoose: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.offline_chapters_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.offline_chapters_dialog_format, currentChapter),
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Column(modifier = Modifier.selectableGroup()) {
                    OFFLINE_COUNTS.forEach { count ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(selected = count == selectedCount, role = Role.RadioButton) { onChoose(count) }
                                .heightIn(min = 48.dp)
                        ) {
                            RadioButton(selected = count == selectedCount, onClick = null)
                            Text(
                                text = if (count == 0) stringResource(
                                    if (selectedCount == 0) R.string.offline_chapters_do_not_keep
                                    else R.string.offline_chapters_turn_off
                                )
                                else stringResource(R.string.offline_chapters_count_format, count),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

/** Xem trước các trạng thái của hàng giữ sẵn. */
@Preview(name = "Sáng", widthDp = 412)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun OfflineChapterRowPreview() {
    EpubProTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp)) {
                val saved = (12..19).toList() + (40..45)
                OfflineChapterRow(OfflineChapters(), 12, {})
                OfflineChapterRow(OfflineChapters(10, saved), 12, {})
                OfflineChapterRow(OfflineChapters(10, listOf(12), OfflineChapterPhase.DOWNLOADING), 12, {})
                OfflineChapterRow(OfflineChapters(10, saved, OfflineChapterPhase.WAITING), 12, {})
                OfflineChapterRow(OfflineChapters(10, emptyList(), OfflineChapterPhase.FAILED), 12, {})
            }
        }
    }
}
