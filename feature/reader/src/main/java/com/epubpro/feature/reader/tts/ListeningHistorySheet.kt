package com.epubpro.feature.reader.tts

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.domain.model.ListeningMark
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

/**
 * Bảng các chỗ đã nghe tới, xếp theo ngày, để quay lại chỗ còn nhớ trước khi ngủ quên.
 *
 * @param marks Các mốc, mới nhất trước.
 * @param chapterTitleOf Lấy tên chương theo chỉ số.
 * @param onSelect Nghe lại từ một mốc.
 * @param onDismiss Đóng bảng.
 * @param titleRes Tên bảng; bảng này cũng dùng cho các câu đánh dấu bằng tai nghe.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListeningHistorySheet(
    marks: List<ListeningMark>,
    chapterTitleOf: (Int) -> String,
    onSelect: (ListeningMark) -> Unit,
    onDismiss: () -> Unit,
    @StringRes titleRes: Int = R.string.listening_history_title
) {
    val days = remember(marks) { groupByDay(marks, ZoneId.systemDefault()) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item(contentType = "title") {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(titleRes),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = stringResource(
                            if (marks.isEmpty()) R.string.listening_history_empty else R.string.listening_history_subtitle
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            days.forEach { (day, marksOfDay) ->
                item(contentType = "day") {
                    Text(
                        text = dayLabel(day),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(horizontal = 24.dp)
                            .padding(top = 16.dp, bottom = 4.dp)
                            .semantics { heading() }
                    )
                }
                items(marksOfDay, contentType = { "mark" }) { mark ->
                    ListeningMarkRow(mark = mark, chapterTitle = chapterTitleOf(mark.chapterIndex), onClick = { onSelect(mark) })
                }
            }
        }
    }
}

/**
 * Một mốc: giờ nghe bên trái, chương và câu bên phải.
 *
 * @param mark Mốc cần hiện.
 * @param chapterTitle Tên chương của mốc.
 * @param onClick Gọi khi chọn mốc.
 */
@Composable
private fun ListeningMarkRow(mark: ListeningMark, chapterTitle: String, onClick: () -> Unit) {
    val context = LocalContext.current
    val time = remember(mark.recordedAt) { DateFormat.getTimeFormat(context).format(Date(mark.recordedAt)) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = time,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .widthIn(min = 48.dp)
                .alignByBaseline()
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .alignByBaseline(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = chapterTitle,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.listening_history_sentence, mark.text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Nhãn của một ngày.
 *
 * @param day Ngày cần gọi tên.
 * @return "Hôm nay", "Hôm qua" hoặc ngày/tháng.
 */
@Composable
private fun dayLabel(day: LocalDate): String {
    val today = LocalDate.now()
    return when (day) {
        today -> stringResource(R.string.listening_history_today)
        today.minusDays(1) -> stringResource(R.string.listening_history_yesterday)
        else -> day.format(DAY_FORMAT)
    }
}

/**
 * Gom các mốc theo ngày của người dùng, giữ nguyên thứ tự.
 *
 * @param marks Các mốc, mới nhất trước.
 * @param zone Múi giờ của máy.
 * @return Từng ngày kèm các mốc của ngày đó.
 */
internal fun groupByDay(marks: List<ListeningMark>, zone: ZoneId): List<Pair<LocalDate, List<ListeningMark>>> =
    marks.groupBy { Instant.ofEpochMilli(it.recordedAt).atZone(zone).toLocalDate() }.toList()

private val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d/M/yyyy")
