package com.epubpro.feature.reader.check

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.core.storage.network.StoryReport
import com.epubpro.domain.model.IssueConfidence
import com.epubpro.domain.model.StoryCheck
import com.epubpro.domain.model.StoryIssue
import com.epubpro.domain.model.StoryIssueStatus
import com.epubpro.domain.model.StoryIssueType
import com.epubpro.feature.reader.recap.RecapMessage

/**
 * Các việc làm được trong bảng "Soát lỗi truyện".
 *
 * @property onRescan Soát lại.
 * @property onOpen Mở truyện tới chỗ lỗi.
 * @property onIgnoreChange Bỏ qua hoặc đưa trở lại danh sách.
 * @property onReport Xem trước góp ý.
 * @property onSendReport Gửi góp ý đang xem.
 * @property onCancelReport Thôi không gửi.
 * @property onReload Tải bản trên trang của chương.
 * @property onAcceptReload Thay chương bằng bản vừa tải.
 * @property onCancelReload Giữ bản đang có.
 */
internal class StoryCheckActions(
    val onRescan: () -> Unit,
    val onOpen: (StoryIssue) -> Unit,
    val onIgnoreChange: (StoryIssue, Boolean) -> Unit,
    val onReport: (StoryIssue) -> Unit,
    val onSendReport: () -> Unit,
    val onCancelReport: () -> Unit,
    val onReload: (StoryIssue) -> Unit,
    val onAcceptReload: () -> Unit,
    val onCancelReload: () -> Unit
)

/**
 * Bảng "Soát lỗi truyện".
 *
 * @param state Trạng thái hiện tại.
 * @param actions Các việc làm được.
 * @param onDismiss Đóng bảng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoryCheckSheet(state: StoryCheckState, actions: StoryCheckActions, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        StoryCheckContent(state, actions)
    }
    state.report?.let { ReportDialog(it, actions) }
    (state.reload as? ChapterReload.Compare)?.let { ReloadDialog(it, actions) }
}

/**
 * Danh sách các chỗ có vẻ lỗi.
 *
 * @param state Trạng thái hiện tại.
 * @param actions Các việc làm được.
 */
@Composable
internal fun StoryCheckContent(state: StoryCheckState, actions: StoryCheckActions) {
    var showsIgnored by rememberSaveable { mutableStateOf(false) }
    val issues = state.check?.issues.orEmpty()
    val open = issues.filter { it.status != StoryIssueStatus.IGNORED }
    val ignored = issues.filter { it.status == StoryIssueStatus.IGNORED }
    LazyColumn(
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "header") { CheckHeader(state, open.size, actions.onRescan) }
        items(open, key = { it.key }) { IssueRow(it, state, actions) }
        if (ignored.isNotEmpty()) {
            item(key = "ignored") {
                TextButton(onClick = { showsIgnored = !showsIgnored }) {
                    Text(
                        stringResource(
                            if (showsIgnored) R.string.reader_check_hide_ignored else R.string.reader_check_show_ignored,
                            ignored.size
                        )
                    )
                }
            }
            if (showsIgnored) items(ignored, key = { it.key }) { IssueRow(it, state, actions) }
        }
    }
}

/**
 * Tên bảng, kết quả chung, tiến độ và nút soát lại.
 *
 * @param state Trạng thái hiện tại.
 * @param openCount Số chỗ chưa bỏ qua.
 * @param onRescan Soát lại.
 */
@Composable
private fun CheckHeader(state: StoryCheckState, openCount: Int, onRescan: () -> Unit) {
    val progress = state.progress
    val check = state.check
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.reader_check_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        state.messageRes?.let {
            Text(
                text = stringResource(it),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        if (progress != null) {
            RecapMessage(
                stringResource(
                    if (progress.isIndexing) R.string.search_indexing else R.string.reader_check_progress,
                    progress.done,
                    progress.total
                )
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (state.reload == ChapterReload.Loading) {
            RecapMessage(stringResource(R.string.reader_check_reload_loading))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (state.hasFailed) RecapMessage(stringResource(R.string.reader_check_failed))
        if (check != null) {
            RecapMessage(
                if (openCount == 0) {
                    stringResource(R.string.reader_check_clean, check.chapterCount)
                } else {
                    stringResource(R.string.reader_check_found, openCount, check.chapterCount)
                }
            )
            if (state.isOutdated && progress == null) RecapMessage(stringResource(R.string.reader_check_outdated))
        }
        if (progress == null) {
            OutlinedButton(onClick = onRescan, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (check == null) R.string.reader_check_start else R.string.reader_check_again))
            }
        }
    }
}

/**
 * Một chỗ có vẻ lỗi.
 *
 * @param issue Phát hiện.
 * @param state Trạng thái của bảng.
 * @param actions Các việc làm được.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IssueRow(issue: StoryIssue, state: StoryCheckState, actions: StoryCheckActions) {
    var revealsUnread by rememberSaveable(issue.key) { mutableStateOf(false) }
    val isUnread = issue.chapterIndex > state.currentIndex
    val (reasonRes, args) = issue.reason()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(modifier = Modifier.padding(bottom = 8.dp))
        Text(
            text = stringResource(
                R.string.reader_check_type_and_confidence,
                stringResource(issue.type.labelRes()),
                stringResource(
                    when (issue.confidence) {
                        IssueConfidence.HIGH -> R.string.reader_check_confidence_high
                        IssueConfidence.MEDIUM -> R.string.reader_check_confidence_medium
                        IssueConfidence.LOW -> R.string.reader_check_confidence_low
                    }
                )
            ),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = issue.chapterTitle.ifBlank { stringResource(R.string.reader_chapter_number_format, issue.chapterIndex + 1) },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        RecapMessage(stringResource(reasonRes, *args))
        if (issue.excerpt.isNotBlank()) {
            if (isUnread && !revealsUnread) {
                TextButton(onClick = { revealsUnread = true }) { Text(stringResource(R.string.reader_check_reveal)) }
            } else {
                Text(
                    text = issue.excerpt,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        if (issue.status == StoryIssueStatus.REPORTED) RecapMessage(stringResource(R.string.reader_check_reported))
        val isIgnored = issue.status == StoryIssueStatus.IGNORED
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { actions.onOpen(issue) }) { Text(stringResource(R.string.reader_check_open)) }
            if (state.canReload && !isIgnored && issue.type in RELOADABLE) {
                TextButton(onClick = { actions.onReload(issue) }, enabled = state.reload == null) {
                    Text(stringResource(R.string.reader_check_reload))
                }
            }
            if (state.canReport && issue.status == StoryIssueStatus.NEW) {
                TextButton(onClick = { actions.onReport(issue) }) { Text(stringResource(R.string.reader_check_report)) }
            }
            TextButton(onClick = { actions.onIgnoreChange(issue, !isIgnored) }) {
                Text(stringResource(if (isIgnored) R.string.reader_check_restore else R.string.reader_check_ignore))
            }
        }
    }
}

/** Những lỗi mà tải lại chính chương đó có thể sửa được. */
private val RELOADABLE = setOf(
    StoryIssueType.EMPTY, StoryIssueType.SHORT, StoryIssueType.DUPLICATE_TEXT, StoryIssueType.HAN_TEXT
)

/**
 * Cho xem đúng những gì sẽ gửi cho người biên tập.
 *
 * @param preview Góp ý.
 * @param actions Các việc làm được.
 */
@Composable
private fun ReportDialog(preview: ReportPreview, actions: StoryCheckActions) {
    AlertDialog(
        onDismissRequest = actions.onCancelReport,
        title = { Text(stringResource(R.string.reader_check_report_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(stringResource(R.string.reader_check_report_intro))
                Text(
                    stringResource(
                        R.string.reader_check_report_place, preview.bookTitle, preview.report.novelId,
                        preview.report.chapterNumber
                    )
                )
                Text(preview.report.note)
                Text(
                    text = preview.report.quote,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onSendReport, enabled = !preview.isSending) {
                Text(
                    stringResource(
                        if (preview.isSending) R.string.reader_check_report_sending else R.string.reader_check_report_send
                    )
                )
            }
        },
        dismissButton = { TextButton(onClick = actions.onCancelReport) { Text(stringResource(R.string.action_cancel)) } }
    )
}

/**
 * So bản đang có với bản trên trang trước khi thay.
 *
 * @param compare Hai bản.
 * @param actions Các việc làm được.
 */
@Composable
private fun ReloadDialog(compare: ChapterReload.Compare, actions: StoryCheckActions) {
    AlertDialog(
        onDismissRequest = actions.onCancelReload,
        title = { Text(stringResource(R.string.reader_check_reload_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                if (compare.isSame) Text(stringResource(R.string.reader_check_reload_same))
                CompareSide(R.string.reader_check_reload_old, compare.chapterTitle, compare.oldLength, compare.oldExcerpt)
                val text = compare.reloaded.paragraphs.joinToString(" ")
                CompareSide(R.string.reader_check_reload_new, compare.reloaded.title, text.length, text.take(200))
                if (!compare.isSame) Text(stringResource(R.string.reader_check_reload_note))
            }
        },
        confirmButton = {
            if (!compare.isSame) {
                TextButton(onClick = actions.onAcceptReload, enabled = !compare.isSaving) {
                    Text(
                        stringResource(
                            if (compare.isSaving) R.string.reader_check_reload_saving else R.string.reader_check_reload_accept
                        )
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onCancelReload, enabled = !compare.isSaving) {
                Text(stringResource(R.string.reader_check_reload_keep))
            }
        }
    )
}

/**
 * Một bên của phần so hai bản chương.
 *
 * @param labelRes Tên bên, có chỗ cho số ký tự.
 * @param title Tên chương của bản đó.
 * @param length Số ký tự.
 * @param excerpt Phần đầu.
 */
@Composable
private fun CompareSide(labelRes: Int, title: String, length: Int, excerpt: String) {
    Text(
        text = stringResource(labelRes, length),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary
    )
    Text(text = title, style = MaterialTheme.typography.bodyMedium)
    Text(text = excerpt, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif))
}

/**
 * Khung dùng chung cho các ảnh xem trước.
 *
 * @param state Trạng thái cần xem.
 */
@Composable
private fun StoryCheckPreviewFrame(state: StoryCheckState) {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface { StoryCheckContent(state, StoryCheckActions({}, {}, { _, _ -> }, {}, {}, {}, {}, {}, {})) }
    }
}

private val previewIssues = listOf(
    StoryIssue(
        "a", StoryIssueType.SHORT, 6, "Chương 7: Bến đò", "Trời sắp sáng thì Lâm Phong tới được bến đò. Rồi hắn",
        first = 410, second = 6200, confidence = IssueConfidence.HIGH
    ),
    StoryIssue(
        "b", StoryIssueType.GAP, 20, "Chương 21: Tuyết đầu mùa", "Tuyết rơi suốt đêm.", first = 22, second = 24,
        confidence = IssueConfidence.MEDIUM, status = StoryIssueStatus.REPORTED
    ),
    StoryIssue(
        "c", StoryIssueType.AD, 2, "Chương 3", "Truy cập trang web để đọc nhanh.", first = 12,
        confidence = IssueConfidence.LOW, status = StoryIssueStatus.IGNORED
    )
)

/** Xem trước bảng khi có lỗi. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun StoryCheckIssuesPreview() {
    StoryCheckPreviewFrame(
        StoryCheckState(
            check = StoryCheck("a", "x", 320, previewIssues, 0), currentIndex = 10, canReport = true, canReload = true
        )
    )
}

/** Xem trước hộp xem góp ý trước khi gửi. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Chữ 1.3x tối", widthDp = 360, fontScale = 1.3f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun StoryCheckReportPreview() {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        ReportDialog(
            ReportPreview(
                previewIssues[0], "Kiếm Lai",
                StoryReport("kiem-lai", 7, previewIssues[0].excerpt, "Ngắn bất thường. Có 410 ký tự.", "a")
            ),
            StoryCheckActions({}, {}, { _, _ -> }, {}, {}, {}, {}, {}, {})
        )
    }
}
