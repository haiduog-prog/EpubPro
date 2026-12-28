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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.repository.OfflineAmount
import com.epubpro.domain.repository.OfflineChapterPhase
import com.epubpro.domain.repository.OfflineChapters
import com.epubpro.domain.repository.OfflineListening

/** Các mức giữ theo số chương. */
private val CHAPTER_AMOUNTS = listOf(5, 10, 20).map(OfflineAmount::Chapters)

/** Các mức giữ theo thời gian nghe, từ một chuyến xe buýt tới một chuyến đi xa. */
private val TIME_AMOUNTS = listOf(30, 60, 90, 180, 300).map(OfflineAmount::ListeningTime)

/**
 * Hàng "Giữ sẵn chương" ở màn chi tiết truyện: cho biết đang có chương nào trên máy, nghe liên tục được bao lâu
 * và mở bảng chọn mức giữ.
 *
 * @param chapters Tình trạng giữ sẵn.
 * @param onChooseAmount Nhận mức vừa chọn.
 * @param modifier Modifier cho hàng.
 */
@Composable
internal fun OfflineChapterRow(
    chapters: OfflineChapters,
    onChooseAmount: (OfflineAmount) -> Unit,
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
                color = if (chapters.isOn && chapters.phase == OfflineChapterPhase.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            chapters.listening?.let {
                Text(
                    text = listeningStatus(it, chapters.isShortOfTime),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (isChoosing) {
        OfflineAmountDialog(
            selected = chapters.amount,
            onChoose = {
                isChoosing = false
                onChooseAmount(it)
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
    if (!chapters.isOn) return stringResource(R.string.offline_chapters_off)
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
 * Viết phần nghe được liên tục khi mất mạng thành câu.
 *
 * @param listening Khoảng chương và thời gian nghe.
 * @param isShortOfTime `true` khi không còn chương nào để tải thêm cho đủ giờ đã chọn.
 * @return Câu hiển thị.
 */
@Composable
private fun listeningStatus(listening: OfflineListening, isShortOfTime: Boolean): String {
    if (listening.untilChapter < listening.fromChapter) {
        return stringResource(R.string.offline_listening_none_format, listening.fromChapter)
    }
    val minutes = (listening.durationMs / 60_000L).toInt().coerceAtLeast(1)
    val status = stringResource(
        R.string.offline_listening_format,
        listeningTime(minutes),
        listening.fromChapter,
        listening.untilChapter
    )
    return if (isShortOfTime) stringResource(R.string.offline_listening_short_format, status) else status
}

/**
 * Viết một khoảng thời gian.
 *
 * @param minutes Số phút.
 * @return Ví dụ "45 phút", "2 giờ", "1 giờ 30 phút".
 */
@Composable
private fun listeningTime(minutes: Int): String = when {
    minutes < 60 -> stringResource(R.string.duration_minutes_format, minutes)
    minutes % 60 == 0 -> stringResource(R.string.duration_hours_format, minutes / 60)
    else -> stringResource(R.string.duration_hours_minutes_format, minutes / 60, minutes % 60)
}

/**
 * Bảng chọn mức giữ sẵn theo số chương hoặc theo thời gian nghe. Chọn lại đúng mức đang dùng thì app kiểm tra lại với
 * máy chủ.
 *
 * @param selected Mức đang dùng.
 * @param onChoose Nhận mức vừa chọn.
 * @param onDismiss Đóng bảng, không đổi gì.
 */
@Composable
private fun OfflineAmountDialog(selected: OfflineAmount, onChoose: (OfflineAmount) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.offline_chapters_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.offline_chapters_dialog),
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Column(modifier = Modifier.selectableGroup()) {
                    AmountOption(
                        label = stringResource(
                            if (selected == OfflineAmount.Off) R.string.offline_chapters_do_not_keep
                            else R.string.offline_chapters_turn_off
                        ),
                        isSelected = selected == OfflineAmount.Off,
                        onClick = { onChoose(OfflineAmount.Off) }
                    )
                    AmountHeading(stringResource(R.string.offline_chapters_by_time))
                    TIME_AMOUNTS.forEach {
                        AmountOption(listeningTime(it.minutes), it == selected) { onChoose(it) }
                    }
                    AmountHeading(stringResource(R.string.offline_chapters_by_count))
                    CHAPTER_AMOUNTS.forEach {
                        AmountOption(stringResource(R.string.offline_chapters_count_format, it.count), it == selected) {
                            onChoose(it)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

/**
 * Tên một nhóm mức giữ sẵn.
 *
 * @param text Tên nhóm.
 */
@Composable
private fun AmountHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() }
    )
}

/**
 * Một mức giữ sẵn.
 *
 * @param label Tên mức.
 * @param isSelected `true` khi đang dùng mức này.
 * @param onClick Chọn mức này.
 */
@Composable
private fun AmountOption(label: String, isSelected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
    ) {
        RadioButton(selected = isSelected, onClick = null)
        Text(text = label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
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
                val byTime = OfflineAmount.ListeningTime(90)
                val listening = OfflineListening(12, 19, 95 * 60_000L)
                OfflineChapterRow(OfflineChapters(), {})
                OfflineChapterRow(OfflineChapters(byTime, saved, listening = listening), {})
                OfflineChapterRow(OfflineChapters(byTime, saved, listening = listening.copy(durationMs = 3_000_000L)), {})
                OfflineChapterRow(
                    OfflineChapters(byTime, listOf(12), OfflineChapterPhase.DOWNLOADING, OfflineListening(12, 12, 600_000L)), {}
                )
                OfflineChapterRow(
                    OfflineChapters(OfflineAmount.Chapters(10), emptyList(), OfflineChapterPhase.FAILED, OfflineListening(12, 11, 0L)),
                    {}
                )
            }
        }
    }
}
