package com.epubpro.feature.reader.suggest

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme

/**
 * Trạng thái của bảng "Gợi ý cho sách này" đang mở.
 *
 * @property isScanning Đang quét sách.
 * @property scanned Số chương đã quét.
 * @property total Số chương sẽ quét.
 * @property chapterCount Số chương của sách; lớn hơn [total] nghĩa là chỉ quét mẫu.
 * @property failed Không đọc được chương nào.
 * @property items Gợi ý dòng rác còn chờ duyệt.
 * @property selected Khóa của các dòng rác đã chọn.
 * @property appliedCount Số quy tắc dòng rác vừa áp dụng, `0` khi chưa áp dụng.
 * @property revivedRules Số quy tắc cũ sẽ chạy lại; khác `0` thì đang hỏi người đọc.
 * @property saveFailed Không lưu được lần bỏ qua gần nhất.
 * @property tab Tab đang mở.
 * @property readings Gợi ý cách đọc còn chờ duyệt.
 * @property selectedReadings Khóa của các từ đã chọn.
 * @property edited Cách đọc người đọc đã sửa, theo khóa.
 * @property appliedReadingCount Số quy tắc phát âm vừa áp dụng.
 * @property previewingKey Dòng đang được nghe thử.
 * @property canResumeBook Nghe thử đã làm sách tạm dừng, cần nút nghe tiếp.
 */
data class SuggestionSheetState(
    val isScanning: Boolean = true,
    val scanned: Int = 0,
    val total: Int = 0,
    val chapterCount: Int = 0,
    val failed: Boolean = false,
    val items: List<JunkSuggestion> = emptyList(),
    val selected: Set<String> = emptySet(),
    val appliedCount: Int = 0,
    val revivedRules: Int = 0,
    val saveFailed: Boolean = false,
    val tab: SuggestionTab = SuggestionTab.JUNK,
    val readings: List<ReadingSuggestion> = emptyList(),
    val selectedReadings: Set<String> = emptySet(),
    val edited: Map<String, String> = emptyMap(),
    val appliedReadingCount: Int = 0,
    val previewingKey: String? = null,
    val canResumeBook: Boolean = false
) {
    /**
     * Cách đọc đang có trong ô của một dòng.
     *
     * @param item Gợi ý.
     * @return Chữ người đọc đã sửa, chưa sửa thì cách đọc gợi ý.
     */
    fun readingText(item: ReadingSuggestion): String = edited[item.key] ?: item.reading.trim()

    /** Các từ đã chọn và đã có cách đọc, tức là áp dụng được. */
    val applicableReadings: List<ReadingSuggestion>
        get() = readings.filter { it.key in selectedReadings && readingText(it).isNotBlank() }
}

/** Hai tab của bảng gợi ý. */
enum class SuggestionTab { JUNK, READING }

/**
 * Các thao tác trong bảng.
 *
 * @property onToggle Chọn hoặc bỏ chọn một gợi ý theo khóa.
 * @property onApply Áp dụng các gợi ý đã chọn.
 * @property onDismissSelected Bỏ qua các gợi ý đã chọn.
 * @property onApplyChoice Trả lời câu hỏi về quy tắc cũ: `true` là dùng cả quy tắc cũ.
 * @property onCancelChoice Đóng câu hỏi, chưa áp dụng.
 * @property onRetry Quét lại.
 * @property onSelectTab Đổi tab.
 * @property onEditReading Người đọc sửa ô "Đọc là".
 * @property onPreview Nghe thử một dòng, đang nghe dòng đó thì dừng.
 * @property onResumeBook Nghe tiếp sách.
 */
class SuggestionSheetActions(
    val onToggle: (String) -> Unit = {},
    val onApply: () -> Unit = {},
    val onDismissSelected: () -> Unit = {},
    val onApplyChoice: (Boolean) -> Unit = {},
    val onCancelChoice: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onSelectTab: (SuggestionTab) -> Unit = {},
    val onEditReading: (String, String) -> Unit = { _, _ -> },
    val onPreview: (String) -> Unit = {},
    val onResumeBook: () -> Unit = {}
)

/**
 * Bảng "Gợi ý cho sách này".
 *
 * @param state Trạng thái hiện tại.
 * @param actions Các thao tác.
 * @param onDismiss Đóng bảng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SuggestionSheet(state: SuggestionSheetState, actions: SuggestionSheetActions, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        SuggestionContent(state = state, actions = actions)
    }
    if (state.revivedRules > 0) {
        OldRulesDialog(count = state.revivedRules, actions = actions)
    }
}

/**
 * Nội dung bảng: danh sách cuộn được, hai nút luôn nằm ở đáy và không bị bàn phím che.
 *
 * @param state Trạng thái hiện tại.
 * @param actions Các thao tác.
 */
@Composable
internal fun SuggestionContent(state: SuggestionSheetState, actions: SuggestionSheetActions) {
    val isReading = state.tab == SuggestionTab.READING
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
    ) {
        // Mỗi tab cuộn riêng.
        val listState = key(state.tab) { rememberLazyListState() }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "header") { SuggestionHeader(state = state, actions = actions) }
            if (isReading) {
                items(state.readings, key = { "reading:${it.key}" }) { item ->
                    ReadingRow(
                        item = item,
                        reading = state.readingText(item),
                        isSelected = item.key in state.selectedReadings,
                        isPreviewing = state.previewingKey == item.key,
                        actions = actions
                    )
                }
            } else {
                items(state.items, key = { it.key }) { item ->
                    SuggestionRow(
                        item = item,
                        isSelected = item.key in state.selected,
                        onToggle = { actions.onToggle(item.key) }
                    )
                }
            }
        }
        if (if (isReading) state.readings.isNotEmpty() else state.items.isNotEmpty()) {
            val dismissCount = if (isReading) state.selectedReadings.size else state.selected.size
            val applyCount = if (isReading) state.applicableReadings.size else state.selected.size
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = actions.onDismissSelected,
                    enabled = dismissCount > 0,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.reader_suggest_dismiss, dismissCount))
                }
                Button(
                    onClick = actions.onApply,
                    enabled = applyCount > 0,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.reader_suggest_apply, applyCount))
                }
            }
        }
    }
}

/**
 * Tiêu đề, hai tab, giải thích và trạng thái phía trên danh sách.
 *
 * @param state Trạng thái hiện tại.
 * @param actions Các thao tác.
 */
@Composable
private fun SuggestionHeader(state: SuggestionSheetState, actions: SuggestionSheetActions) {
    val isReading = state.tab == SuggestionTab.READING
    val applied = if (isReading) state.appliedReadingCount else state.appliedCount
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.reader_suggest_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        SuggestionTabs(state = state, onSelectTab = actions.onSelectTab)
        SuggestionMessage(
            stringResource(if (isReading) R.string.reader_suggest_reading_note else R.string.reader_suggest_note)
        )
        if (!state.isScanning && !state.failed && state.total < state.chapterCount) {
            SuggestionMessage(stringResource(R.string.reader_suggest_sampled, state.total, state.chapterCount))
        }
        if (isReading && state.canResumeBook) {
            Button(
                onClick = actions.onResumeBook,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.reader_cast_resume))
            }
        }
        if (applied > 0) {
            Text(
                text = stringResource(R.string.reader_suggest_applied, applied),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        if (state.saveFailed) SuggestionMessage(stringResource(R.string.reader_suggest_save_failed), isStatus = true)
        when {
            state.isScanning -> {
                SuggestionMessage(stringResource(R.string.reader_suggest_scanning), isStatus = true)
                if (state.total > 0) {
                    LinearProgressIndicator(
                        progress = { state.scanned.toFloat() / state.total },
                        modifier = Modifier.fillMaxWidth()
                    )
                    SuggestionMessage(stringResource(R.string.reader_suggest_progress, state.scanned, state.total))
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            state.failed -> {
                SuggestionMessage(stringResource(R.string.reader_suggest_failed), isStatus = true)
                TextButton(onClick = actions.onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.reader_suggest_retry))
                }
            }
            applied == 0 && (if (isReading) state.readings.isEmpty() else state.items.isEmpty()) ->
                SuggestionMessage(
                    stringResource(
                        if (isReading) R.string.reader_suggest_reading_empty else R.string.reader_suggest_empty
                    ),
                    isStatus = true
                )
        }
    }
}

/**
 * Hai tab "Dòng rác" và "Cách đọc", kèm số gợi ý khi quét xong.
 *
 * @param state Trạng thái hiện tại.
 * @param onSelectTab Đổi tab.
 */
@Composable
private fun SuggestionTabs(state: SuggestionSheetState, onSelectTab: (SuggestionTab) -> Unit) {
    TabRow(selectedTabIndex = state.tab.ordinal, containerColor = MaterialTheme.colorScheme.surface) {
        SuggestionTab.entries.forEach { tab ->
            val isJunk = tab == SuggestionTab.JUNK
            val name = stringResource(
                if (isJunk) R.string.reader_suggest_junk_header else R.string.reader_suggest_reading_tab
            )
            val count = if (isJunk) state.items.size else state.readings.size
            Tab(
                selected = state.tab == tab,
                onClick = { onSelectTab(tab) },
                modifier = Modifier.heightIn(min = 48.dp),
                text = {
                    Text(
                        if (state.isScanning || state.failed) {
                            name
                        } else {
                            stringResource(R.string.reader_suggest_tab_count, name, count)
                        }
                    )
                }
            )
        }
    }
}

/**
 * Một từ: chọn, câu ví dụ, ô "Đọc là" và nút nghe thử.
 *
 * @param item Gợi ý.
 * @param reading Cách đọc đang có.
 * @param isSelected Đang được chọn.
 * @param isPreviewing Đang nghe thử dòng này.
 * @param actions Các thao tác.
 */
@Composable
private fun ReadingRow(
    item: ReadingSuggestion,
    reading: String,
    isSelected: Boolean,
    isPreviewing: Boolean,
    actions: SuggestionSheetActions
) {
    // Giữ chữ đang gõ tại chỗ để con trỏ không nhảy khi trạng thái cập nhật trễ một khung hình.
    var text by remember(item.key) { mutableStateOf(reading) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { actions.onToggle(item.key) })
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Checkbox(checked = isSelected, onCheckedChange = null)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.word,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SuggestionMessage(stringResource(R.string.reader_suggest_reading_chapters, item.chapterCount))
            }
        }
        SuggestionMessage(item.example ?: stringResource(R.string.reader_suggest_reading_unread))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    actions.onEditReading(item.key, it)
                },
                label = { Text(stringResource(R.string.reader_suggest_reading_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = { actions.onPreview(item.key) },
                enabled = isPreviewing || text.isNotBlank(),
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = if (isPreviewing) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = stringResource(
                        if (isPreviewing) R.string.reader_cast_preview_stop else R.string.reader_suggest_reading_preview,
                        item.word
                    ),
                    tint = if (isPreviewing || text.isNotBlank()) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        LocalContentColor.current
                    }
                )
            }
        }
    }
}

/**
 * Câu giải thích hoặc thông báo trạng thái.
 *
 * @param text Chữ hiển thị.
 * @param isStatus `true` để trình đọc màn hình tự đọc khi thông báo hiện ra.
 */
@Composable
private fun SuggestionMessage(text: String, isStatus: Boolean = false) {
    Text(
        text = text,
        modifier = if (isStatus) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * Một gợi ý: cả dòng bấm được để chọn.
 *
 * @param item Gợi ý.
 * @param isSelected Đang được chọn.
 * @param onToggle Đổi lựa chọn.
 */
@Composable
private fun SuggestionRow(item: JunkSuggestion, isSelected: Boolean, onToggle: () -> Unit) {
    Column {
        HorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { onToggle() })
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Checkbox(checked = isSelected, onCheckedChange = null)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.example,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                val kind = if (item.kind == JunkKind.PROMO) {
                    R.string.reader_suggest_kind_promo
                } else {
                    R.string.reader_suggest_kind_repeated
                }
                SuggestionMessage(
                    stringResource(R.string.reader_suggest_detail, stringResource(kind), item.chapterCount)
                )
            }
        }
    }
}

/**
 * Hỏi người đọc khi áp dụng sẽ bật lại bộ lọc còn quy tắc cũ.
 *
 * @param count Số quy tắc cũ đang bật.
 * @param actions Các thao tác.
 */
@Composable
private fun OldRulesDialog(count: Int, actions: SuggestionSheetActions) {
    AlertDialog(
        onDismissRequest = actions.onCancelChoice,
        title = { Text(stringResource(R.string.reader_suggest_old_title)) },
        text = { Text(stringResource(R.string.reader_suggest_old_message, count)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { actions.onApplyChoice(true) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.reader_suggest_old_keep))
                }
                TextButton(onClick = { actions.onApplyChoice(false) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.reader_suggest_old_only_new))
                }
                TextButton(onClick = actions.onCancelChoice, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    )
}

/**
 * Khung dùng chung cho các ảnh xem trước của bảng.
 *
 * @param state Trạng thái cần xem.
 */
@Composable
private fun SuggestionPreviewFrame(state: SuggestionSheetState) {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface { SuggestionContent(state = state, actions = SuggestionSheetActions()) }
    }
}

/** Gợi ý mẫu cho ảnh xem trước. */
private val previewItems = listOf(
    JunkSuggestion("a", false, "Truyện được đăng tại example.com, mời các bạn ghé đọc.", 42, 42, JunkKind.PROMO),
    JunkSuggestion("b", false, "Cầu nguyệt phiếu, cầu đề cử!", 17, 17, JunkKind.PROMO),
    JunkSuggestion("c", false, "Bản chữ này được chia sẻ miễn phí cho cộng đồng yêu đọc sách.", 9, 9, JunkKind.REPEATED)
)

/** Xem trước bảng có gợi ý, đã chọn một dòng. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SuggestionReadyPreview() {
    SuggestionPreviewFrame(
        SuggestionSheetState(
            isScanning = false,
            total = 200,
            chapterCount = 1200,
            items = previewItems,
            selected = setOf(previewItems.first().key)
        )
    )
}

/** Xem trước bảng lúc đang quét. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SuggestionScanningPreview() {
    SuggestionPreviewFrame(SuggestionSheetState(scanned = 37, total = 120, chapterCount = 120))
}

/** Xem trước bảng khi không có gì. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SuggestionEmptyPreview() {
    SuggestionPreviewFrame(SuggestionSheetState(isScanning = false, total = 12, chapterCount = 12))
}

/** Xem trước bảng khi quét lỗi. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SuggestionFailedPreview() {
    SuggestionPreviewFrame(SuggestionSheetState(isScanning = false, failed = true))
}

/** Xem trước bảng sau khi áp dụng hết. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SuggestionAppliedPreview() {
    SuggestionPreviewFrame(SuggestionSheetState(isScanning = false, total = 12, chapterCount = 12, appliedCount = 3))
}

/** Xem trước hộp hỏi về quy tắc cũ. */
@Preview(name = "Sáng 360dp", widthDp = 360, heightDp = 640)
@Preview(name = "Tối 360dp", widthDp = 360, heightDp = 640, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, heightDp = 640, fontScale = 1.3f)
@Composable
fun SuggestionOldRulesPreview() {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface { OldRulesDialog(count = 4, actions = SuggestionSheetActions()) }
    }
}

/** Gợi ý cách đọc mẫu cho ảnh xem trước. */
private val previewReadings = listOf(
    ReadingSuggestion("MP", "MP", false, "em pi", "Hắn chỉ còn 20 MP.", 31, 80, ReadingKind.ABBREVIATION),
    ReadingSuggestion("BOSS", "BOSS", false, "boss", null, 12, 15, ReadingKind.UPPERCASE_WORD),
    ReadingSuggestion("ZKT", "ZKT", false, "", "Người của ZKT đã tới.", 3, 4, ReadingKind.UNKNOWN)
)

/** Xem trước tab "Cách đọc", đang nghe thử dòng đầu. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SuggestionReadingPreview() {
    SuggestionPreviewFrame(
        SuggestionSheetState(
            isScanning = false,
            total = 120,
            chapterCount = 120,
            tab = SuggestionTab.READING,
            readings = previewReadings,
            selectedReadings = setOf(previewReadings.first().key),
            previewingKey = previewReadings.first().key,
            canResumeBook = true
        )
    )
}
