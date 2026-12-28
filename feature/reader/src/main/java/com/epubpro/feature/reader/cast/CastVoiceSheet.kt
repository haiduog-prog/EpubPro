package com.epubpro.feature.reader.cast

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.VoicePreview
import com.epubpro.core.designsystem.components.VoicePreviewIconButton
import com.epubpro.core.designsystem.components.VoicePreviewStatus
import com.epubpro.core.designsystem.components.VoicePreviewTextButton
import com.epubpro.core.designsystem.components.statusOf
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.model.CharacterVoice
import com.epubpro.domain.model.TtsVoice

/**
 * Trạng thái của bảng giọng nhân vật đang mở.
 *
 * @property isSearching Đang quét phần đã đọc để gợi ý tên.
 * @property searchFailed Không quét được chữ truyện.
 * @property saveFailed Lần sửa gần nhất không lưu được.
 * @property cast Bảng đã lưu của sách.
 * @property suggestions Tên gợi ý.
 * @property hidden Khóa tên người đọc vừa bỏ khỏi danh sách, không gợi ý lại khi bảng còn mở.
 * @property preview Lần nghe thử đang chạy; nơi nghe là tên nhân vật.
 * @property canResumeBook Nghe thử đã làm sách tạm dừng, cần nút nghe tiếp.
 */
data class CastSheetState(
    val isSearching: Boolean = true,
    val searchFailed: Boolean = false,
    val saveFailed: Boolean = false,
    val cast: List<CharacterVoice> = emptyList(),
    val suggestions: List<NameCandidate> = emptyList(),
    val hidden: Set<String> = emptySet(),
    val preview: VoicePreview? = null,
    val canResumeBook: Boolean = false
)

/**
 * Các thao tác trong bảng.
 *
 * @property onVoiceSelected Gán giọng cho một người; giọng `null` là giống giọng lời thoại.
 * @property onPreview Nghe thử một giọng cho một người mà không gán, đang nghe đúng giọng đó thì dừng; giọng `null` là
 *   giống giọng lời thoại.
 * @property onStopPreview Dừng nghe thử.
 * @property onMerge Gộp người thứ nhất vào người thứ hai.
 * @property onSplit Tách một cách gọi khác.
 * @property onRemove Bỏ một người khỏi danh sách.
 * @property onAdd Thêm tên nhập tay.
 * @property onResumeBook Nghe tiếp sách.
 * @property onOpenSetup Mở phần chọn giọng đọc.
 */
class CastSheetActions(
    val onVoiceSelected: (String, String?) -> Unit = { _, _ -> },
    val onPreview: (String, String?) -> Unit = { _, _ -> },
    val onStopPreview: () -> Unit = {},
    val onMerge: (String, String) -> Unit = { _, _ -> },
    val onSplit: (String) -> Unit = {},
    val onRemove: (String) -> Unit = {},
    val onAdd: (String) -> Unit = {},
    val onResumeBook: () -> Unit = {},
    val onOpenSetup: () -> Unit = {}
)

/**
 * Bảng "Giọng nhân vật".
 *
 * @param state Trạng thái hiện tại.
 * @param voices Giọng cùng loại với giọng đang chọn; rỗng khi giọng đang chọn không phải VieNeu.
 * @param actions Các thao tác.
 * @param onDismiss Đóng bảng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CastVoiceSheet(
    state: CastSheetState,
    voices: List<TtsVoice>,
    actions: CastSheetActions,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        CastVoiceContent(state = state, voices = voices, actions = actions)
    }
}

/**
 * Nội dung cuộn được của bảng.
 *
 * @param state Trạng thái hiện tại.
 * @param voices Giọng chọn được; rỗng thì chỉ hiện giải thích.
 * @param actions Các thao tác.
 */
@Composable
internal fun CastVoiceContent(state: CastSheetState, voices: List<TtsVoice>, actions: CastSheetActions) {
    val rows = remember(state.cast, state.suggestions, state.hidden) {
        CastEditor.rows(state.cast, state.suggestions, state.hidden)
    }
    var merging by remember { mutableStateOf<CharacterVoice?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "title") {
            Text(
                text = stringResource(R.string.reader_cast_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        if (voices.isEmpty()) {
            item(key = "unsupported") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CastMessage(stringResource(R.string.reader_cast_needs_vieneu))
                    Button(
                        onClick = actions.onOpenSetup,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.tts_error_choose_voice))
                    }
                }
            }
            return@LazyColumn
        }
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CastMessage(stringResource(R.string.reader_cast_note))
                if (state.canResumeBook) {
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
                AddCharacterField(onAdd = actions.onAdd)
                if (state.saveFailed) CastMessage(stringResource(R.string.reader_cast_save_failed), isStatus = true)
                if (state.isSearching) {
                    CastMessage(stringResource(R.string.reader_cast_searching), isStatus = true)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else if (state.searchFailed) {
                    CastMessage(stringResource(R.string.reader_cast_search_failed), isStatus = true)
                } else if (rows.isEmpty()) {
                    CastMessage(stringResource(R.string.reader_cast_empty), isStatus = true)
                }
            }
        }
        items(rows, key = { "person:${it.person.name}" }) { row ->
            CastPersonRow(
                row = row,
                voices = voices,
                preview = state.preview,
                canMerge = rows.size > 1,
                actions = actions,
                onMergeClick = { merging = row.person }
            )
        }
    }

    merging?.let { source ->
        MergeDialog(
            source = source.name,
            targets = rows.map { it.person.name }.filter { it != source.name },
            onSelect = {
                actions.onMerge(source.name, it)
                merging = null
            },
            onDismiss = { merging = null }
        )
    }
}

/**
 * Câu giải thích hoặc thông báo trạng thái.
 *
 * @param text Chữ hiển thị.
 * @param isStatus `true` khi là trạng thái vừa đổi, để TalkBack đọc lên.
 */
@Composable
private fun CastMessage(text: String, isStatus: Boolean = false) {
    Text(
        text = text,
        modifier = if (isStatus) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * Ô nhập tay một tên bị sót.
 *
 * @param onAdd Nhận tên khi bấm thêm.
 */
@Composable
private fun AddCharacterField(onAdd: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val submit = {
        if (name.isNotBlank()) {
            onAdd(name)
            name = ""
        }
    }
    OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text(stringResource(R.string.reader_cast_add)) },
        singleLine = true,
        trailingIcon = {
            IconButton(onClick = submit, enabled = name.isNotBlank()) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.reader_cast_add))
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * Một người trong danh sách: tên, cách gọi khác, ô chọn giọng, nghe thử và menu.
 *
 * @param row Dữ liệu của dòng.
 * @param voices Giọng chọn được.
 * @param preview Lần nghe thử đang chạy, có thể của người khác.
 * @param canMerge Còn người khác để gộp.
 * @param actions Các thao tác.
 * @param onMergeClick Mở hộp chọn người để gộp.
 */
@Composable
private fun CastPersonRow(
    row: CastRow,
    voices: List<TtsVoice>,
    preview: VoicePreview?,
    canMerge: Boolean,
    actions: CastSheetActions,
    onMergeClick: () -> Unit
) {
    val person = row.person
    val playableVoiceId = person.voiceId.takeIf { id -> voices.any { it.id == id } }
    val previewStatus = preview.statusOf(person.name)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = person.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (person.aliases.isNotEmpty()) {
                    CastMessage(stringResource(R.string.reader_cast_aliases, person.aliases.joinToString(", ")))
                } else {
                    row.speechCount?.takeIf { it > 0 }?.let {
                        CastMessage(stringResource(R.string.reader_cast_speech_count, it))
                    }
                }
            }
            VoicePreviewTextButton(
                status = previewStatus,
                description = stringResource(R.string.reader_cast_preview, person.name),
                onClick = {
                    if (previewStatus == VoicePreviewStatus.IDLE) {
                        actions.onPreview(person.name, playableVoiceId)
                    } else {
                        actions.onStopPreview()
                    }
                }
            )
            PersonMenu(person = person, canMerge = canMerge, actions = actions, onMergeClick = onMergeClick)
        }
        CastVoicePicker(
            personName = person.name,
            voices = voices,
            selectedId = person.voiceId,
            preview = preview,
            onSelected = { actions.onVoiceSelected(person.name, it) },
            onPreview = { actions.onPreview(person.name, it) },
            onStopPreview = actions.onStopPreview
        )
    }
}

/**
 * Menu của một người: gộp, tách cách gọi khác, bỏ khỏi danh sách.
 *
 * @param person Người của dòng.
 * @param canMerge Còn người khác để gộp.
 * @param actions Các thao tác.
 * @param onMergeClick Mở hộp chọn người để gộp.
 */
@Composable
private fun PersonMenu(
    person: CharacterVoice,
    canMerge: Boolean,
    actions: CastSheetActions,
    onMergeClick: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.reader_cast_menu, person.name)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (canMerge) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.reader_cast_merge)) },
                    onClick = {
                        expanded = false
                        onMergeClick()
                    }
                )
            }
            person.aliases.forEach { alias ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.reader_cast_split, alias)) },
                    onClick = {
                        expanded = false
                        actions.onSplit(alias)
                    }
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reader_cast_remove)) },
                onClick = {
                    expanded = false
                    actions.onRemove(person.name)
                }
            )
        }
    }
}

/**
 * Ô chọn giọng của một người, theo mẫu ô chọn giọng lời thoại trong Cài đặt âm thanh.
 *
 * @param personName Tên người, cho trình đọc màn hình.
 * @param voices Giọng chọn được.
 * @param selectedId Giọng đã lưu; không có trong [voices] thì hiện mục "Giống giọng lời thoại".
 * @param preview Lần nghe thử đang chạy.
 * @param onSelected Gọi khi chọn; `null` là giống giọng lời thoại.
 * @param onPreview Nghe thử một giọng trong danh sách khi chưa chọn.
 * @param onStopPreview Dừng nghe thử, gọi khi danh sách đóng.
 */
@Composable
private fun CastVoicePicker(
    personName: String,
    voices: List<TtsVoice>,
    selectedId: String?,
    preview: VoicePreview?,
    onSelected: (String?) -> Unit,
    onPreview: (String?) -> Unit,
    onStopPreview: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = voices.firstOrNull { it.id == selectedId }
    val selectedVoiceId = selected?.id
    val defaultName = stringResource(R.string.audio_dialogue_same_as_dialogue)
    val description = stringResource(R.string.reader_cast_voice_of, personName, selected?.name ?: defaultName)
    val close = {
        expanded = false
        onStopPreview()
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics { contentDescription = description }
        ) {
            Text(
                text = selected?.name ?: defaultName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = close) {
            (listOf<TtsVoice?>(null) + voices).forEach { voice ->
                DropdownMenuItem(
                    text = {
                        Column(modifier = Modifier.padding(vertical = 6.dp)) {
                            Text(voice?.name ?: defaultName)
                            voice?.description?.takeIf { it.isNotBlank() }?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    leadingIcon = if (voice?.id == selected?.id) {
                        { Icon(Icons.Default.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    trailingIcon = {
                        VoicePreviewIconButton(
                            status = preview.statusOf(personName, voice?.id),
                            voiceName = voice?.name ?: defaultName,
                            onClick = { onPreview(voice?.id) }
                        )
                    },
                    onClick = {
                        onSelected(voice?.id)
                        close()
                    },
                    modifier = Modifier.semantics { this.selected = voice?.id == selectedVoiceId }
                )
            }
        }
    }
}

/**
 * Hộp chọn người để gộp vào.
 *
 * @param source Tên người sẽ thành cách gọi khác.
 * @param targets Tên những người còn lại.
 * @param onSelect Nhận tên người giữ lại.
 * @param onDismiss Đóng hộp.
 */
@Composable
private fun MergeDialog(source: String, targets: List<String>, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reader_cast_merge_title, source)) },
        text = {
            LazyColumn {
                items(targets, key = { it }) { target ->
                    TextButton(
                        onClick = { onSelect(target) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text(target)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

/**
 * Khung dùng chung cho các ảnh xem trước của bảng.
 *
 * @param state Trạng thái cần xem.
 * @param hasVoices `false` để xem lúc giọng đang chọn không phải VieNeu.
 */
@Composable
private fun CastPreviewFrame(state: CastSheetState, hasVoices: Boolean = true) {
    val voices = if (hasVoices) {
        listOf(TtsVoice("vieneu:a", "Minh Quân", "vi"), TtsVoice("vieneu:b", "Ngọc Huyền", "vi"))
    } else {
        emptyList()
    }
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            CastVoiceContent(state = state, voices = voices, actions = CastSheetActions())
        }
    }
}

/** Xem trước bảng khi có người đã gán và tên gợi ý. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun CastReadyPreview() {
    CastPreviewFrame(
        CastSheetState(
            isSearching = false,
            cast = listOf(CharacterVoice("Lâm Phong", listOf("Phong thiếu gia", "Lâm sư đệ"), "vieneu:a")),
            suggestions = listOf(NameCandidate("Tô Nhi", 12, 30), NameCandidate("Vương Đại Chuỳ", 3, 9)),
            preview = VoicePreview("Lâm Phong", "vieneu:a", isLoading = false),
            canResumeBook = true
        )
    )
}

/** Xem trước bảng lúc đang tìm. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun CastSearchingPreview() {
    CastPreviewFrame(CastSheetState())
}

/** Xem trước bảng khi chưa thấy ai. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun CastEmptyPreview() {
    CastPreviewFrame(CastSheetState(isSearching = false))
}

/** Xem trước bảng khi quét lỗi. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun CastFailedPreview() {
    CastPreviewFrame(CastSheetState(isSearching = false, searchFailed = true))
}

/** Xem trước bảng khi giọng đang chọn không phải VieNeu. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun CastUnsupportedPreview() {
    CastPreviewFrame(CastSheetState(isSearching = false), hasVoices = false)
}
