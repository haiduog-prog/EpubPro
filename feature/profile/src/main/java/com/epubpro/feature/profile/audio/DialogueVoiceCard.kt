package com.epubpro.feature.profile.audio

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.VoicePreview
import com.epubpro.core.designsystem.components.VoicePreviewIconButton
import com.epubpro.core.designsystem.components.VoicePreviewStatus
import com.epubpro.core.designsystem.components.VoicePreviewTextButton
import com.epubpro.core.designsystem.components.statusOf
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.model.AiTtsBackend

/**
 * Dữ liệu hiển thị của thẻ "Giọng cho lời thoại".
 *
 * @property voices Các giọng cùng loại với giọng người dẫn.
 * @property dialogueVoiceId Giọng lời thoại đã lưu; giọng khác loại được hiện như chưa chọn.
 * @property femaleDialogueVoiceId Giọng lời thoại nữ đã lưu.
 * @property readsWithEmotion Đang bật đọc có cảm xúc.
 * @property isPlaying Đang nghe thử đoạn hội thoại.
 * @property voicePreview Lần nghe thử riêng một giọng đang chạy.
 * @property canPreview Model đã sẵn sàng để nghe thử.
 */
internal data class DialogueVoiceCardState(
    val voices: List<AiVoiceUiItem>,
    val dialogueVoiceId: String?,
    val femaleDialogueVoiceId: String?,
    val readsWithEmotion: Boolean,
    val isPlaying: Boolean,
    val voicePreview: VoicePreview?,
    val canPreview: Boolean
)

/**
 * Thẻ chọn giọng cho lời thoại, bật đọc có cảm xúc và nghe thử một đoạn hội thoại.
 *
 * @param state Dữ liệu hiển thị.
 * @param onDialogueVoiceSelected Gọi khi chọn giọng lời thoại; `null` là giống giọng người dẫn.
 * @param onFemaleVoiceSelected Gọi khi chọn giọng lời thoại nữ; `null` là giống giọng lời thoại.
 * @param onReadsWithEmotionChange Gọi khi bật hoặc tắt đọc có cảm xúc.
 * @param onVoicePreview Gọi để nghe thử một giọng cho một loại lời thoại mà không chọn; đang nghe đúng giọng đó thì dừng.
 * @param onStopVoicePreview Gọi để dừng nghe thử một giọng.
 * @param onPreviewClick Gọi để nghe thử đoạn hội thoại, hoặc dừng khi đang nghe.
 */
@Composable
internal fun DialogueVoiceCard(
    state: DialogueVoiceCardState,
    onDialogueVoiceSelected: (String?) -> Unit,
    onFemaleVoiceSelected: (String?) -> Unit,
    onReadsWithEmotionChange: (Boolean) -> Unit,
    onVoicePreview: (owner: String, voiceId: String?) -> Unit,
    onStopVoicePreview: () -> Unit,
    onPreviewClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.audio_dialogue_title), fontWeight = FontWeight.SemiBold)
                Text(
                    text = stringResource(R.string.audio_dialogue_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            DialogueVoicePicker(
                label = stringResource(R.string.audio_dialogue_voice_label),
                defaultName = stringResource(R.string.audio_dialogue_same_as_narrator),
                voices = state.voices,
                selectedId = state.dialogueVoiceId,
                owner = VoicePreview.DIALOGUE,
                preview = state.voicePreview,
                canPreview = state.canPreview,
                onSelected = onDialogueVoiceSelected,
                onPreview = { onVoicePreview(VoicePreview.DIALOGUE, it) },
                onStopPreview = onStopVoicePreview
            )
            DialogueVoicePicker(
                label = stringResource(R.string.audio_dialogue_female_voice_label),
                defaultName = stringResource(R.string.audio_dialogue_same_as_dialogue),
                voices = state.voices,
                selectedId = state.femaleDialogueVoiceId,
                owner = VoicePreview.FEMALE_DIALOGUE,
                preview = state.voicePreview,
                canPreview = state.canPreview,
                onSelected = onFemaleVoiceSelected,
                onPreview = { onVoicePreview(VoicePreview.FEMALE_DIALOGUE, it) },
                onStopPreview = onStopVoicePreview,
                hint = stringResource(R.string.audio_dialogue_female_voice_hint)
            )
            if (!state.canPreview) {
                Text(
                    text = stringResource(R.string.audio_dialogue_preview_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp))
        AudioSwitchRow(
            title = stringResource(R.string.audio_emotion_title),
            description = stringResource(R.string.audio_emotion_desc),
            checked = state.readsWithEmotion,
            onCheckedChange = onReadsWithEmotionChange
        )
        OutlinedButton(
            onClick = onPreviewClick,
            enabled = state.isPlaying || state.canPreview,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp)
                .heightIn(min = 48.dp)
        ) {
            Icon(
                imageVector = if (state.isPlaying) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(
                    if (state.isPlaying) R.string.tts_action_stop else R.string.audio_dialogue_preview_button
                )
            )
        }
    }
}

/**
 * Nhãn kèm ô chọn một giọng, nghe thử được giọng đang chọn và từng giọng trong danh sách.
 *
 * @param label Tên lựa chọn.
 * @param defaultName Tên của lựa chọn không dùng giọng riêng.
 * @param voices Các giọng có thể chọn.
 * @param selectedId Giọng đã lưu; không có trong [voices] thì hiện [defaultName].
 * @param owner Nơi nghe thử của ô này, theo [VoicePreview.owner].
 * @param preview Lần nghe thử đang chạy.
 * @param canPreview Model đã sẵn sàng để nghe thử.
 * @param onSelected Gọi khi người dùng chọn.
 * @param onPreview Nghe thử một giọng; `null` là [defaultName].
 * @param onStopPreview Dừng nghe thử, gọi khi danh sách đóng.
 * @param hint Câu giải thích dưới ô chọn, nếu có.
 */
@Composable
private fun DialogueVoicePicker(
    label: String,
    defaultName: String,
    voices: List<AiVoiceUiItem>,
    selectedId: String?,
    owner: String,
    preview: VoicePreview?,
    canPreview: Boolean,
    onSelected: (String?) -> Unit,
    onPreview: (String?) -> Unit,
    onStopPreview: () -> Unit,
    hint: String? = null
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = voices.firstOrNull { it.id == selectedId }
    val status = preview.statusOf(owner)
    val close = {
        expanded = false
        onStopPreview()
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            VoicePreviewTextButton(
                status = status,
                description = stringResource(R.string.voice_preview_named, selected?.name ?: defaultName),
                enabled = canPreview,
                onClick = { if (status == VoicePreviewStatus.IDLE) onPreview(selected?.id) else onStopPreview() }
            )
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            SettingSelector(text = selected?.name ?: defaultName, enabled = true, onClick = { expanded = true })
            DropdownMenu(expanded = expanded, onDismissRequest = close) {
                (listOf<AiVoiceUiItem?>(null) + voices).forEach { voice ->
                    DropdownMenuItem(
                        text = {
                            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                Text(voice?.name ?: defaultName)
                                if (!voice?.description.isNullOrBlank()) {
                                    Text(
                                        text = voice?.description.orEmpty(),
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
                                status = preview.statusOf(owner, voice?.id),
                                voiceName = voice?.name ?: defaultName,
                                enabled = canPreview,
                                onClick = { onPreview(voice?.id) }
                            )
                        },
                        onClick = {
                            onSelected(voice?.id)
                            close()
                        }
                    )
                }
            }
        }
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Xem trước thẻ giọng lời thoại: sáng, tối và chữ phóng to.
 */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun DialogueVoiceCardPreview() {
    val voices = listOf(
        AiVoiceUiItem("vieneu:a", "Minh Quân", "", true, AiTtsBackend.VIENEU_NANO),
        AiVoiceUiItem("vieneu:b", "Ngọc Huyền", "", true, AiTtsBackend.VIENEU_NANO)
    )
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            DialogueVoiceCard(
                state = DialogueVoiceCardState(
                    voices = voices,
                    dialogueVoiceId = "vieneu:a",
                    femaleDialogueVoiceId = null,
                    readsWithEmotion = true,
                    isPlaying = false,
                    voicePreview = VoicePreview(VoicePreview.DIALOGUE, "vieneu:a"),
                    canPreview = true
                ),
                onDialogueVoiceSelected = {},
                onFemaleVoiceSelected = {},
                onReadsWithEmotionChange = {},
                onVoicePreview = { _, _ -> },
                onStopVoicePreview = {},
                onPreviewClick = {}
            )
        }
    }
}
