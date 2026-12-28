package com.epubpro.core.reader.filter

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.epubpro.core.designsystem.R
import com.epubpro.core.reader.tts.ReadingSample
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.isJavaScriptCompatibleRegex
import kotlinx.coroutines.delay

/**
 * BottomSheet nhập nhanh quy tắc thay thế từ ngữ khi người dùng chọn văn bản trong sách.
 *
 * @param initialPattern Chuỗi văn bản gốc được lấy từ đoạn chọn (selection).
 * @param onDismiss Callback khi đóng BottomSheet.
 * @param onSaveRule Callback lưu quy tắc với từ gốc, từ thay thế, cờ Regex, cờ chỉ đổi cách phát âm và cờ chỉ dùng
 *   cho sách đang mở.
 * @param onListen Đọc thử cách đọc đang nhập.
 * @param findExisting Tìm quy tắc sẽ bị thay khi lưu với từ gốc, cờ Regex, cờ chỉ đổi cách phát âm và cờ chỉ dùng cho
 *   sách đang mở; `null` khi chưa có.
 * @param findSample Tìm câu trong truyện có từ gốc, để nghe thử cả câu; `null` khi không có.
 * @param onListenSample Đọc câu đó với cách đọc cho trước; cách đọc `null` là đọc như hiện tại.
 * @param modifier Modifier tùy chỉnh cho Composable.
 * @param isPronunciationOnly `true` khi màn đọc chỉ hỗ trợ sửa cách phát âm: bỏ các lựa chọn khác.
 * @param sheetState State điều khiển BottomSheet của Material3.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplaceTextBottomSheet(
    initialPattern: String,
    onDismiss: () -> Unit,
    onSaveRule: (pattern: String, replacement: String, isRegex: Boolean, isSpeechOnly: Boolean, isBookOnly: Boolean) -> Unit,
    onListen: (String) -> Unit,
    findExisting: (pattern: String, isRegex: Boolean, isSpeechOnly: Boolean, isBookOnly: Boolean) -> ContentFilterRule?,
    findSample: suspend (pattern: String) -> ReadingSample?,
    onListenSample: (sample: ReadingSample, pattern: String, reading: String?, isBookOnly: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isPronunciationOnly: Boolean = false,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
) {
    var pattern by remember(initialPattern) { mutableStateOf(initialPattern) }
    var replacement by remember { mutableStateOf("") }
    var isRegex by remember { mutableStateOf(false) }
    var isSpeechOnly by remember { mutableStateOf(isPronunciationOnly) }
    var isBookOnly by remember { mutableStateOf(true) }

    val invalidRegexMessage = stringResource(R.string.content_filter_invalid_regex)
    val errorMessage = remember(pattern, isRegex) {
        if (pattern.isBlank()) null
        else if (isRegex && !isJavaScriptCompatibleRegex(pattern)) {
            invalidRegexMessage
        } else null
    }

    val isInputValid = pattern.isNotBlank() && errorMessage == null
    val existing = remember(pattern, isRegex, isSpeechOnly, isBookOnly) {
        if (isInputValid) findExisting(pattern, isRegex, isSpeechOnly, isBookOnly) else null
    }

    val hasSentence = isSpeechOnly && !isRegex
    val found by produceState<FoundSample<ReadingSample>?>(initialValue = null, pattern, hasSentence) {
        if (value != null) delay(SAMPLE_SEARCH_DELAY_MS)
        value = if (hasSentence) FoundSample(pattern, findSample(pattern)) else null
    }
    // Trong lúc đợi tìm câu mới, câu cũ không được nghe thử với từ vừa sửa.
    val sample = found?.sampleFor(pattern).takeIf { hasSentence }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Tiêu đề căn giữa
            Text(
                text = stringResource(
                    if (isPronunciationOnly) R.string.replace_text_pronunciation_title else R.string.replace_text_title
                ),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Serif
                ),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(4.dp))

            // Trường 1: Từ gốc
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.replace_text_original_label),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Medium
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { pattern = it },
                    isError = errorMessage != null,
                    supportingText = errorMessage?.let { error ->
                        { Text(text = error, color = MaterialTheme.colorScheme.error) }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Trường 2: Thay thế bằng
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(
                        if (isSpeechOnly) R.string.replace_text_reading_label else R.string.replace_text_replacement_label
                    ),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Medium
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                OutlinedTextField(
                    value = replacement,
                    onValueChange = { replacement = it },
                    placeholder = {
                        Text(
                            text = stringResource(
                                if (isSpeechOnly) R.string.replace_text_speech_placeholder
                                else R.string.replace_text_placeholder
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            fontSize = 14.sp
                        )
                    },
                    trailingIcon = if (isSpeechOnly) {
                        {
                            IconButton(onClick = { onListen(replacement) }, enabled = replacement.isNotBlank()) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = stringResource(R.string.replace_text_listen)
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            sample?.let { found ->
                SampleListening(
                    sample = found,
                    onListenCurrent = { onListenSample(found, pattern, null, isBookOnly) },
                    onListenEdited = { onListenSample(found, pattern, replacement, isBookOnly) }
                )
            }

            existing?.let { DuplicateRuleNotice(it) }

            if (!isPronunciationOnly) {
                SwitchRow(
                    label = stringResource(R.string.replace_text_speech_only_label),
                    description = stringResource(R.string.replace_text_speech_only_desc),
                    checked = isSpeechOnly,
                    onCheckedChange = { isSpeechOnly = it }
                )
            }

            if (isSpeechOnly) {
                SwitchRow(
                    label = stringResource(R.string.replace_text_book_only_label),
                    description = stringResource(R.string.replace_text_book_only_desc),
                    checked = isBookOnly,
                    onCheckedChange = { isBookOnly = it }
                )
            }

            // Switch Regex
            if (!isPronunciationOnly) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.replace_text_regex_label),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Normal
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Switch(
                        checked = isRegex,
                        onCheckedChange = { isRegex = it }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Nút Lưu quy tắc
            Button(
                onClick = {
                    if (isInputValid) {
                        onSaveRule(pattern.trim(), replacement, isRegex, isSpeechOnly, isSpeechOnly && isBookOnly)
                        onDismiss()
                    }
                },
                enabled = isInputValid,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text(
                    text = stringResource(R.string.replace_text_save_button),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        }
    }
}

/**
 * Câu trong truyện có từ đang sửa, với hai nút nghe để so trước và sau.
 *
 * @param sample Câu mẫu.
 * @param onListenCurrent Đọc câu như hiện tại.
 * @param onListenEdited Đọc câu với cách đọc đang nhập.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SampleListening(sample: ReadingSample, onListenCurrent: () -> Unit, onListenEdited: () -> Unit) {
    val emphasis = MaterialTheme.colorScheme.primary
    val text = remember(sample, emphasis) {
        buildAnnotatedString {
            append(sample.shown)
            addStyle(SpanStyle(color = emphasis, fontWeight = FontWeight.Bold), sample.match.first, sample.match.last + 1)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.replace_text_sample_label),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = SAMPLE_MAX_LINES,
            overflow = TextOverflow.Ellipsis
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onListenCurrent) { Text(stringResource(R.string.replace_text_listen_current)) }
            TextButton(onClick = onListenEdited) { Text(stringResource(R.string.replace_text_listen_edited)) }
        }
    }
}

/** Đợi người dùng gõ xong rồi mới tìm câu mới. */
/**
 * Kết quả tìm câu mẫu, gắn với từ đã dùng để tìm.
 *
 * @property pattern Từ đã tìm.
 * @property sample Câu tìm được, `null` khi truyện không có từ đó.
 */
internal class FoundSample<T : Any>(private val pattern: String, private val sample: T?) {
    /**
     * Lấy câu mẫu nếu nó thuộc về từ đang nhập.
     *
     * @param current Từ đang nhập.
     * @return Câu mẫu, `null` khi từ đã đổi hoặc không tìm thấy câu nào.
     */
    fun sampleFor(current: String): T? = sample.takeIf { current == pattern }
}

private const val SAMPLE_SEARCH_DELAY_MS = 300L

private const val SAMPLE_MAX_LINES = 4

/**
 * Lời nhắc rằng từ đang nhập đã có quy tắc, lưu là thay quy tắc đó.
 *
 * @param existing Quy tắc đang có.
 */
@Composable
fun DuplicateRuleNotice(existing: ContentFilterRule) {
    Text(
        text = if (existing.replacement.isBlank()) {
            stringResource(R.string.content_filter_duplicate_empty, existing.pattern)
        } else {
            stringResource(R.string.content_filter_duplicate, existing.pattern, existing.replacement)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * Một công tắc có giải thích ngắn; cả dòng bấm được.
 *
 * @param label Tên tùy chọn.
 * @param description Giải thích.
 * @param checked Trạng thái hiện tại.
 * @param onCheckedChange Gọi khi người dùng đổi.
 */
@Composable
private fun SwitchRow(label: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
