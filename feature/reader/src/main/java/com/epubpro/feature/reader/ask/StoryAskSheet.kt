package com.epubpro.feature.reader.ask

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.model.StoryAnswerPart
import com.epubpro.domain.model.StoryPassage
import com.epubpro.domain.model.StoryQuestion
import com.epubpro.domain.repository.SharedReadHistory
import com.epubpro.feature.reader.recap.RecapMessage

/**
 * Các việc làm được trong bảng "Hỏi về truyện".
 *
 * @property onAsk Hỏi một câu.
 * @property onAiAllowedChange Bật hoặc tắt việc gửi đoạn đã đọc cho AI.
 * @property onSharedChange Bật hoặc tắt dùng chung phần đã đọc với máy khác.
 * @property onMarkEarlierRead Xác nhận đã đọc hết phần trước.
 * @property onPassageClick Mở truyện tới chỗ của đoạn.
 * @property onShowQuestion Xem lại một câu đã hỏi.
 * @property onDeleteQuestion Xóa một câu đã hỏi.
 * @property onClearHistory Xóa mọi câu đã hỏi của sách.
 */
internal class StoryAskActions(
    val onAsk: (String) -> Unit,
    val onAiAllowedChange: (Boolean) -> Unit,
    val onSharedChange: (Boolean) -> Unit,
    val onMarkEarlierRead: () -> Unit,
    val onPassageClick: (StoryPassage) -> Unit,
    val onShowQuestion: (StoryQuestion) -> Unit,
    val onDeleteQuestion: (StoryQuestion) -> Unit,
    val onClearHistory: () -> Unit
)

/** Việc đang chờ người đọc xác nhận. */
private enum class AskConfirm { MARK_READ, CLEAR_HISTORY }

/**
 * Bảng "Hỏi về truyện".
 *
 * @param state Trạng thái hiện tại.
 * @param actions Các việc làm được.
 * @param onDismiss Đóng bảng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoryAskSheet(state: StoryAskState, actions: StoryAskActions, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        StoryAskContent(state = state, actions = actions, modifier = Modifier.imePadding())
    }
}

/**
 * Nội dung cuộn được của bảng.
 *
 * @param state Trạng thái hiện tại.
 * @param actions Các việc làm được.
 * @param modifier Modifier của khung cuộn.
 */
@Composable
internal fun StoryAskContent(state: StoryAskState, actions: StoryAskActions, modifier: Modifier = Modifier) {
    var question by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf<AskConfirm?>(null) }
    val focus = LocalFocusManager.current
    val ask = { text: String ->
        focus.clearFocus()
        question = text
        actions.onAsk(text)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.reader_ask_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        AskScope(state, onMarkEarlierRead = { confirm = AskConfirm.MARK_READ })
        state.selection?.let { selection ->
            Text(
                text = selection.text,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        OutlinedTextField(
            value = question,
            onValueChange = { question = it },
            label = { Text(stringResource(R.string.reader_ask_input)) },
            trailingIcon = {
                IconButton(onClick = { ask(question) }, enabled = question.isNotBlank() && !state.isBusy) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.reader_ask_send))
                }
            },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Send
            ),
            keyboardActions = KeyboardActions(onSend = { if (question.isNotBlank() && !state.isBusy) ask(question) }),
            maxLines = 4,
            modifier = Modifier.fillMaxWidth()
        )
        if (state.result == null && !state.isBusy && state.hasRead) AskSuggestions(state, ask)
        AskSwitch(
            title = stringResource(R.string.reader_ask_ai),
            note = stringResource(if (state.usesAi) R.string.reader_ask_ai_on else R.string.reader_ask_ai_off),
            isOn = state.usesAi,
            onChange = actions.onAiAllowedChange
        )
        state.sharing?.let { AskSharing(it, actions.onSharedChange) }
        AskProgressPart(state.progress)
        state.result?.let { AskResult(it, state, actions.onPassageClick) }
        AskHistory(state, actions, onClear = { confirm = AskConfirm.CLEAR_HISTORY })
    }
    confirm?.let { kind ->
        AskConfirmDialog(
            kind = kind,
            onConfirm = {
                confirm = null
                if (kind == AskConfirm.MARK_READ) actions.onMarkEarlierRead() else actions.onClearHistory()
            },
            onDismiss = { confirm = null }
        )
    }
}

/**
 * Cho biết câu trả lời lấy từ đâu và cách bổ sung phần đã đọc ở nơi khác.
 *
 * @param state Trạng thái hiện tại.
 * @param onMarkEarlierRead Bấm "Tôi đã đọc hết phần trước".
 */
@Composable
private fun AskScope(state: StoryAskState, onMarkEarlierRead: () -> Unit) {
    val count = state.readChapterCount
    RecapMessage(
        when {
            count == null -> stringResource(R.string.reader_ask_scope_loading)
            !state.hasRead -> stringResource(R.string.reader_ask_scope_empty)
            else -> stringResource(R.string.reader_ask_scope, count)
        }
    )
    if (count != null && state.unreadBefore > 0) {
        RecapMessage(stringResource(R.string.reader_ask_unread_before, state.unreadBefore))
        OutlinedButton(onClick = onMarkEarlierRead, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.reader_ask_mark_read))
        }
    }
    if (state.isAiVersion) RecapMessage(stringResource(R.string.reader_who_ai_note))
}

/**
 * Các câu hỏi gợi ý từ tên trong phần đã đọc.
 *
 * @param state Trạng thái hiện tại.
 * @param onAsk Hỏi câu được bấm.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskSuggestions(state: StoryAskState, onAsk: (String) -> Unit) {
    val questions = buildList {
        add(stringResource(R.string.reader_ask_suggest_recent))
        state.names.forEachIndexed { index, name ->
            add(
                stringResource(
                    when (index) {
                        0 -> R.string.reader_ask_suggest_first
                        1 -> R.string.reader_ask_suggest_latest
                        else -> R.string.reader_ask_suggest_who
                    },
                    name
                )
            )
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        questions.forEach { SuggestionChip(onClick = { onAsk(it) }, label = { Text(it) }) }
    }
}

/**
 * Công tắc dùng chung phần đã đọc, kèm phần của máy khác chưa ghép được.
 *
 * @param sharing Tình trạng dùng chung.
 * @param onChange Nhận lựa chọn mới.
 */
@Composable
private fun AskSharing(sharing: SharedReadHistory, onChange: (Boolean) -> Unit) {
    AskSwitch(
        title = stringResource(R.string.reader_ask_share),
        note = stringResource(if (sharing.isShared) R.string.reader_ask_share_on else R.string.reader_ask_share_off),
        isOn = sharing.isShared,
        onChange = onChange
    )
    if (!sharing.isShared) return
    if (!sharing.isSyncReady) RecapMessage(stringResource(R.string.reader_ask_share_not_ready))
    if (sharing.unmatchedChapters > 0) {
        RecapMessage(stringResource(R.string.reader_ask_share_unmatched, sharing.unmatchedChapters))
    }
}

/**
 * Công tắc của bảng, kèm câu nói rõ thứ sẽ được gửi.
 *
 * @param title Tên công tắc.
 * @param note Câu giải thích cho trạng thái đang chọn.
 * @param isOn `true` khi đang bật.
 * @param onChange Nhận lựa chọn mới.
 */
@Composable
private fun AskSwitch(title: String, note: String, isOn: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = isOn, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 48.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = isOn, onCheckedChange = null)
    }
}

/**
 * Thông báo đang tìm, đang chờ AI hoặc lỗi.
 *
 * @param progress Bước đang làm.
 */
@Composable
private fun AskProgressPart(progress: AskProgress) {
    val message = when (progress) {
        AskProgress.Idle -> return
        AskProgress.Failed -> stringResource(R.string.reader_ask_failed)
        AskProgress.WaitingAi -> stringResource(R.string.reader_ask_ai_waiting)
        is AskProgress.Searching -> {
            val done = progress.done
            val total = progress.total
            when {
                done == null || total == null -> stringResource(R.string.reader_who_loading)
                progress.isIndexing -> stringResource(R.string.search_indexing, done, total)
                else -> stringResource(R.string.reader_who_progress, done, total)
            }
        }
    }
    RecapMessage(message)
    if (progress != AskProgress.Failed) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
}

/**
 * Câu hỏi, câu trả lời của AI nếu có, và các đoạn nguyên văn.
 *
 * @param result Kết quả đang hiện.
 * @param state Trạng thái của bảng.
 * @param onPassageClick Mở truyện tới chỗ của đoạn.
 */
@Composable
private fun AskResult(result: StoryQuestion, state: StoryAskState, onPassageClick: (StoryPassage) -> Unit) {
    Text(
        text = result.question,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface
    )
    if (result.passages.isEmpty()) {
        RecapMessage(stringResource(R.string.reader_ask_nothing))
        return
    }
    state.aiError?.let {
        Text(text = it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
    if (result.isAskedAi) AskAnswer(result, onPassageClick)
    if (result.isAboutFirstTime) {
        RecapMessage(
            stringResource(
                if (result.isCoverageComplete) R.string.reader_ask_first_sure else R.string.reader_ask_first_unsure
            )
        )
    }
    AskHeading(stringResource(R.string.reader_ask_passages))
    val openLabel = stringResource(R.string.reader_who_open_quote)
    result.passages.forEachIndexed { index, passage ->
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = openLabel) { onPassageClick(passage) }
                .heightIn(min = 48.dp)
                .padding(vertical = 4.dp)
        ) {
            Text(
                text = stringResource(R.string.reader_ask_source, index + 1, passage.chapterTitle),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = passage.text,
                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * Câu trả lời của AI, mỗi ý kèm các nguồn bấm được.
 *
 * @param result Kết quả đang hiện.
 * @param onPassageClick Mở truyện tới chỗ của nguồn.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskAnswer(result: StoryQuestion, onPassageClick: (StoryPassage) -> Unit) {
    AskHeading(stringResource(R.string.reader_ask_ai_title))
    if (result.answer.isEmpty()) {
        RecapMessage(stringResource(R.string.reader_ask_ai_no_basis))
        return
    }
    result.answer.forEach { part ->
        Column {
            Text(
                text = part.text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                part.sourceIds.forEach { id ->
                    val index = result.passages.indexOfFirst { it.id == id }
                    val passage = result.passages.getOrNull(index) ?: return@forEach
                    AssistChip(
                        onClick = { onPassageClick(passage) },
                        label = {
                            Text(
                                text = stringResource(R.string.reader_ask_source, index + 1, passage.chapterTitle),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
        }
    }
    RecapMessage(stringResource(R.string.reader_ask_ai_note))
}

/**
 * Các câu đã hỏi trước đó. Không có câu nào thì không hiện gì.
 *
 * @param state Trạng thái hiện tại.
 * @param actions Các việc làm được.
 * @param onClear Bấm xóa hết.
 */
@Composable
private fun AskHistory(state: StoryAskState, actions: StoryAskActions, onClear: () -> Unit) {
    val rows = state.history.filter { it.id != state.result?.id }
    if (rows.isEmpty() || state.isBusy) return
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        AskHeading(stringResource(R.string.reader_ask_history), Modifier.weight(1f))
        TextButton(onClick = onClear) { Text(stringResource(R.string.reader_ask_history_clear)) }
    }
    rows.forEach { row ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = row.question,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clickable { actions.onShowQuestion(row) }
                    .padding(vertical = 12.dp)
            )
            IconButton(onClick = { actions.onDeleteQuestion(row) }) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = stringResource(R.string.reader_ask_history_delete, row.question),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Tên một phần của bảng.
 *
 * @param text Tên phần.
 * @param modifier Modifier của dòng.
 */
@Composable
private fun AskHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
    )
}

/**
 * Hỏi lại trước khi đánh dấu đã đọc hoặc xóa lịch sử.
 *
 * @param kind Việc cần xác nhận.
 * @param onConfirm Đồng ý.
 * @param onDismiss Thôi.
 */
@Composable
private fun AskConfirmDialog(kind: AskConfirm, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val isMark = kind == AskConfirm.MARK_READ
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (isMark) R.string.reader_ask_mark_read_title else R.string.reader_ask_clear_title))
        },
        text = {
            Text(stringResource(if (isMark) R.string.reader_ask_mark_read_body else R.string.reader_ask_clear_body))
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    stringResource(
                        if (isMark) R.string.reader_ask_mark_read_confirm else R.string.reader_ask_history_clear
                    )
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

/**
 * Khung dùng chung cho các ảnh xem trước của bảng.
 *
 * @param state Trạng thái cần xem.
 */
@Composable
private fun StoryAskPreviewFrame(state: StoryAskState) {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface { StoryAskContent(state, StoryAskActions({}, {}, {}, {}, {}, {}, {}, {})) }
    }
}

private val previewQuestion = StoryQuestion(
    id = 1,
    bookId = "a",
    question = "Lâm Phong lần đầu gặp Tô Vân ở đâu?",
    passages = listOf(
        StoryPassage("S1", 2, "Chương 3: Bến đò", 4, 0f, "Trời sắp sáng thì Lâm Phong tới được bến đò. Tô Vân đã đợi sẵn."),
        StoryPassage("S2", 6, "Chương 7: Thanh Vân môn mở hội lớn", 9, 0f, "“Từ hôm ở bến đò, ta đã biết ngươi sẽ tới.”")
    ),
    answer = listOf(StoryAnswerPart("Hai người gặp nhau lần đầu ở bến đò, lúc trời sắp sáng.", listOf("S1", "S2"))),
    isAskedAi = true,
    isAboutFirstTime = true,
    askedAt = 0
)

/** Xem trước bảng khi mới mở, chưa bật AI và còn chương chưa đọc. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun StoryAskOpenPreview() {
    StoryAskPreviewFrame(
        StoryAskState(
            readChapterCount = 12,
            hasRead = true,
            unreadBefore = 3,
            names = listOf("Lâm Phong", "Tô Vân", "Hàn Lập"),
            sharing = SharedReadHistory(isShared = true, isSyncReady = false, unmatchedChapters = 4),
            history = listOf(previewQuestion, previewQuestion.copy(id = 2, question = "Thanh kiếm gãy từ đâu ra?"))
        )
    )
}

/** Xem trước bảng khi AI đã trả lời. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun StoryAskAnswerPreview() {
    StoryAskPreviewFrame(
        StoryAskState(readChapterCount = 12, hasRead = true, usesAi = true, result = previewQuestion)
    )
}
