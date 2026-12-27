package com.epubpro.feature.reader.recap

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme

/** Trạng thái của bảng nhắc lại đang mở. */
sealed interface StoryRecapState {
    /** Đang đọc chữ và chọn câu. */
    data object Loading : StoryRecapState

    /**
     * Đã có phần nhắc lại.
     *
     * @property recap Các câu được trích.
     * @property ai Phần tóm tắt do AI viết.
     */
    data class Ready(val recap: StoryRecap, val ai: AiRecapState = AiRecapState.Idle) : StoryRecapState

    /** Phần đã đọc chưa đủ để nhắc lại. */
    data object NotEnough : StoryRecapState

    /** Không đọc được chữ của sách. */
    data object Failed : StoryRecapState
}

/** Trạng thái phần tóm tắt do AI viết, chỉ chạy khi người đọc bấm. */
sealed interface AiRecapState {
    /** Chưa yêu cầu. */
    data object Idle : AiRecapState

    /** Đang chờ Gemini. */
    data object Loading : AiRecapState

    /**
     * Đã có tóm tắt.
     *
     * @property paragraphs Các đoạn theo thứ tự.
     */
    data class Ready(val paragraphs: List<String>) : AiRecapState

    /**
     * Không tóm tắt được.
     *
     * @property message Câu báo cho người đọc.
     */
    data class Failed(val message: String) : AiRecapState
}

/**
 * Bảng "Trước đó có gì?".
 *
 * @param state Trạng thái hiện tại.
 * @param isSpeaking `true` khi đang đọc phần nhắc lại.
 * @param onListenClick Nghe hoặc dừng; `null` thì ẩn nút.
 * @param onAiClick Yêu cầu AI tóm tắt, hoặc thử lại.
 * @param onDismiss Đóng bảng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoryRecapSheet(
    state: StoryRecapState,
    isSpeaking: Boolean,
    onListenClick: (() -> Unit)?,
    onAiClick: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        StoryRecapContent(
            state = state,
            isSpeaking = isSpeaking,
            onListenClick = onListenClick,
            onAiClick = onAiClick
        )
    }
}

/**
 * Nội dung cuộn được của bảng nhắc lại.
 *
 * @param state Trạng thái hiện tại.
 * @param isSpeaking `true` khi đang đọc phần nhắc lại.
 * @param onListenClick Nghe hoặc dừng; `null` thì ẩn nút.
 * @param onAiClick Yêu cầu AI tóm tắt, hoặc thử lại.
 */
@Composable
internal fun StoryRecapContent(
    state: StoryRecapState,
    isSpeaking: Boolean,
    onListenClick: (() -> Unit)?,
    onAiClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.reader_recap_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        when (state) {
            StoryRecapState.Loading -> {
                RecapMessage(stringResource(R.string.reader_recap_loading))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            StoryRecapState.NotEnough -> RecapMessage(stringResource(R.string.reader_recap_not_enough))
            StoryRecapState.Failed -> RecapMessage(stringResource(R.string.reader_recap_failed))
            is StoryRecapState.Ready -> {
                if (onListenClick != null) {
                    OutlinedButton(
                        onClick = onListenClick,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(
                            imageVector = if (isSpeaking) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                if (isSpeaking) R.string.tts_action_stop else R.string.reader_recap_listen
                            )
                        )
                    }
                }
                AiRecapPart(state = state.ai, onAiClick = onAiClick)
                if (state.ai !is AiRecapState.Ready) RecapMessage(stringResource(R.string.reader_recap_note))
                state.recap.sections.forEach { section ->
                    RecapPart(title = section.title, sentences = section.sentences)
                }
                RecapPart(title = stringResource(R.string.reader_recap_latest), sentences = state.recap.latest)
            }
        }
    }
}

/**
 * Phần tóm tắt bằng AI: nút yêu cầu, lúc chờ, kết quả hoặc lỗi.
 *
 * @param state Trạng thái của phần này.
 * @param onAiClick Yêu cầu AI tóm tắt, hoặc thử lại.
 */
@Composable
private fun AiRecapPart(state: AiRecapState, onAiClick: () -> Unit) {
    when (state) {
        AiRecapState.Loading -> {
            RecapMessage(stringResource(R.string.reader_recap_ai_loading))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        is AiRecapState.Ready -> {
            RecapPart(title = stringResource(R.string.reader_recap_ai_title), sentences = state.paragraphs)
            RecapMessage(stringResource(R.string.reader_recap_ai_note))
        }
        AiRecapState.Idle, is AiRecapState.Failed -> {
            OutlinedButton(
                onClick = onAiClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.reader_recap_ai_action))
            }
            if (state is AiRecapState.Failed) {
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            } else {
                RecapMessage(stringResource(R.string.reader_recap_ai_privacy))
            }
        }
    }
}

/**
 * Câu giải thích hoặc thông báo trạng thái của bảng.
 *
 * @param text Chữ hiển thị.
 */
@Composable
internal fun RecapMessage(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * Một phần của bảng: tiêu đề rồi mỗi câu một đoạn.
 *
 * @param title Tên chương hoặc tên phần.
 * @param sentences Các câu trích.
 */
@Composable
private fun RecapPart(title: String, sentences: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        sentences.forEach { sentence ->
            Text(
                text = sentence,
                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * Khung dùng chung cho các ảnh xem trước của bảng.
 *
 * @param state Trạng thái cần xem.
 */
@Composable
private fun RecapPreviewFrame(state: StoryRecapState) {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            StoryRecapContent(state = state, isSpeaking = false, onListenClick = {}, onAiClick = {})
        }
    }
}

/** Xem trước bảng khi có nội dung. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun StoryRecapReadyPreview() {
    RecapPreviewFrame(
        StoryRecapState.Ready(
            StoryRecap(
                sections = listOf(
                    RecapSection(
                        "Chương 12: Đêm ở Thanh Vân",
                        listOf(
                            "Lâm Phong mang thanh kiếm gãy rời khỏi Thanh Vân ngay trong đêm.",
                            "Tin trưởng lão mất tích lan khắp ngoại môn chỉ sau một canh giờ."
                        )
                    ),
                    RecapSection(
                        "Chương 13: Người đưa thư",
                        listOf("Trong phong thư chỉ có một mảnh bản đồ vẽ dở và nửa đồng tiền cổ.")
                    )
                ),
                latest = listOf(
                    "Trời sắp sáng thì hắn tới được bến đò.",
                    "Người lái đò nhìn nửa đồng tiền rất lâu rồi mới gật đầu."
                )
            )
        )
    )
}

/** Xem trước bảng khi AI đã tóm tắt. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun StoryRecapAiPreview() {
    RecapPreviewFrame(
        StoryRecapState.Ready(
            recap = StoryRecap(
                sections = emptyList(),
                latest = listOf("Trời sắp sáng thì hắn tới được bến đò.")
            ),
            ai = AiRecapState.Ready(
                listOf(
                    "Lâm Phong bị nghi trộm bí kíp nên mang thanh kiếm gãy rời Thanh Vân ngay trong đêm.",
                    "Nhờ mảnh bản đồ trong phong thư, hắn tìm tới bến đò phía nam và gặp người lái đò già."
                )
            )
        )
    )
}

/** Xem trước bảng lúc đang chuẩn bị. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun StoryRecapLoadingPreview() {
    RecapPreviewFrame(StoryRecapState.Loading)
}

/** Xem trước bảng khi chưa đủ chữ. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun StoryRecapNotEnoughPreview() {
    RecapPreviewFrame(StoryRecapState.NotEnough)
}
