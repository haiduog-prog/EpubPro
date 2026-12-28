package com.epubpro.core.designsystem.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R

/** Trạng thái của một nút nghe thử: chưa nghe, đang chuẩn bị giọng, đang phát. */
enum class VoicePreviewStatus { IDLE, LOADING, PLAYING }

/**
 * Lần nghe thử giọng đang chạy. Mỗi lúc chỉ có một lần, nên một giá trị đủ để biết nút nào đang bận.
 *
 * @property owner Nơi đang nghe thử: tên nhân vật hoặc loại lời thoại.
 * @property voiceId Giọng đang nghe, `null` là lựa chọn mặc định của nơi đó.
 * @property isLoading Chưa có tiếng.
 */
data class VoicePreview(val owner: String, val voiceId: String?, val isLoading: Boolean = true) {
    companion object {
        /** Nơi nghe thử là giọng lời thoại chung. */
        const val DIALOGUE = "dialogue"

        /** Nơi nghe thử là giọng lời thoại nữ. */
        const val FEMALE_DIALOGUE = "female_dialogue"
    }
}

/**
 * Trạng thái của nút chung ở một nơi, bất kể đang nghe giọng nào.
 *
 * @param owner Nơi có nút.
 * @return Trạng thái để vẽ nút.
 */
fun VoicePreview?.statusOf(owner: String): VoicePreviewStatus = when {
    this == null || this.owner != owner -> VoicePreviewStatus.IDLE
    isLoading -> VoicePreviewStatus.LOADING
    else -> VoicePreviewStatus.PLAYING
}

/**
 * Trạng thái của nút bên cạnh một giọng trong danh sách chọn.
 *
 * @param owner Nơi có danh sách.
 * @param voiceId Giọng của dòng, `null` là lựa chọn mặc định.
 * @return Trạng thái để vẽ nút.
 */
fun VoicePreview?.statusOf(owner: String, voiceId: String?): VoicePreviewStatus =
    if (this?.voiceId == voiceId) statusOf(owner) else VoicePreviewStatus.IDLE

/**
 * Nút nghe thử có chữ, đổi thành "Đang tải" rồi "Dừng". Bấm lúc đang tải cũng là dừng.
 *
 * @param status Trạng thái hiện tại.
 * @param description Lời đọc cho TalkBack khi chưa nghe, nói rõ giọng của ai.
 * @param onClick Nghe thử, hoặc dừng khi đang nghe.
 * @param enabled Nghe thử được; đang nghe thì luôn bấm dừng được.
 */
@Composable
fun VoicePreviewTextButton(
    status: VoicePreviewStatus,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    val stopDescription = stringResource(R.string.voice_preview_stop)
    val spoken = if (status == VoicePreviewStatus.IDLE) description else stopDescription
    TextButton(
        onClick = onClick,
        enabled = enabled || status != VoicePreviewStatus.IDLE,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics { contentDescription = spoken }
    ) {
        VoicePreviewIcon(status)
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(
                when (status) {
                    VoicePreviewStatus.IDLE -> R.string.audio_test_play
                    VoicePreviewStatus.LOADING -> R.string.voice_preview_loading
                    VoicePreviewStatus.PLAYING -> R.string.tts_action_stop
                }
            ),
            maxLines = 1
        )
    }
}

/**
 * Nút nghe thử chỉ có biểu tượng, đặt cuối mỗi dòng của danh sách chọn giọng.
 *
 * @param status Trạng thái của dòng.
 * @param voiceName Tên giọng của dòng, cho TalkBack.
 * @param onClick Nghe thử, hoặc dừng khi đang nghe.
 * @param enabled Nghe thử được; đang nghe thì luôn bấm dừng được.
 */
@Composable
fun VoicePreviewIconButton(
    status: VoicePreviewStatus,
    voiceName: String,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    val description = if (status == VoicePreviewStatus.IDLE) {
        stringResource(R.string.voice_preview_named, voiceName)
    } else {
        stringResource(R.string.voice_preview_stop)
    }
    IconButton(
        onClick = onClick,
        enabled = enabled || status != VoicePreviewStatus.IDLE,
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary),
        modifier = Modifier.semantics { contentDescription = description }
    ) {
        VoicePreviewIcon(status)
    }
}

/**
 * Biểu tượng loa, vòng chờ hoặc ô dừng.
 *
 * @param status Trạng thái cần vẽ.
 */
@Composable
private fun VoicePreviewIcon(status: VoicePreviewStatus) {
    if (status == VoicePreviewStatus.LOADING) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 2.dp
        )
    } else {
        Icon(
            imageVector = if (status == VoicePreviewStatus.PLAYING) {
                Icons.Default.Stop
            } else {
                Icons.AutoMirrored.Filled.VolumeUp
            },
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
    }
}
