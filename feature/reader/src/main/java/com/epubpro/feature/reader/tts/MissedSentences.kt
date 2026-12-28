package com.epubpro.feature.reader.tts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.core.reader.tts.TtsService
import com.epubpro.domain.model.MissedSentence
import kotlinx.coroutines.flow.flowOf

/**
 * Gắn phần nghe bù vào màn nghe: lời mời khi sách có câu bị bỏ qua vì giọng đọc lỗi, và bảng các câu đó.
 *
 * @param service Dịch vụ nghe, `null` khi chưa kết nối.
 * @param bookId ID sách đang mở, `null` khi chưa rõ.
 * @return Lời mời để đặt trong thẻ câu đang đọc, `null` khi không có câu nào.
 */
@Composable
internal fun missedSentencesSuggestion(service: TtsService?, bookId: String?): PlayerSuggestion? {
    val missed by remember(service, bookId) {
        if (service == null || bookId == null) flowOf(null) else service.missedSentencesOf(bookId)
    }.collectAsState(initial = null)
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val sentences = missed
    // Nghe bù hết thì đóng bảng, để lần sau có câu lỗi mới bảng không tự mở.
    LaunchedEffect(sentences) { if (sentences?.isEmpty() == true) isOpen = false }
    if (service == null || bookId == null || sentences.isNullOrEmpty()) return null

    if (isOpen) {
        val playing by service.missedSentencePlaying.collectAsState()
        // Nghe bù xong hết hoặc đóng bảng thì sách phát tiếp từ đúng chỗ đang dừng.
        DisposableEffect(service) { onDispose { service.endReadingTrial() } }
        MissedSentencesSheet(
            sentences = sentences,
            playing = playing,
            onListen = { service.listenToMissed(bookId, it) },
            onStop = service::stopPreview,
            onDismiss = { isOpen = false }
        )
    }
    return PlayerSuggestion(R.string.tts_missed_suggestion, sentences.size.toString()) { isOpen = true }
}

/**
 * Bảng các câu bị bỏ qua: nghe từng câu hoặc nghe lần lượt cả danh sách.
 *
 * @param sentences Các câu chưa nghe được.
 * @param playing Câu đang được đọc bù, `null` khi không đọc.
 * @param onListen Nghe các câu cho trước.
 * @param onStop Dừng nghe bù.
 * @param onDismiss Đóng bảng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MissedSentencesSheet(
    sentences: List<MissedSentence>,
    playing: MissedSentence?,
    onListen: (List<MissedSentence>) -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) { MissedSentencesContent(sentences, playing, onListen, onStop) }
}

/**
 * Nội dung của [MissedSentencesSheet].
 *
 * @param sentences Các câu chưa nghe được.
 * @param playing Câu đang được đọc bù.
 * @param onListen Nghe các câu cho trước.
 * @param onStop Dừng nghe bù.
 */
@Composable
private fun MissedSentencesContent(
    sentences: List<MissedSentence>,
    playing: MissedSentence?,
    onListen: (List<MissedSentence>) -> Unit,
    onStop: () -> Unit
) {
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item(contentType = "title") {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.tts_missed_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = stringResource(R.string.tts_missed_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = { if (playing != null) onStop() else onListen(sentences) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(stringResource(if (playing != null) R.string.tts_missed_stop else R.string.tts_missed_listen_all))
                }
            }
        }
        items(sentences, contentType = { "sentence" }) { sentence ->
            val isPlaying = sentence == playing
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { if (isPlaying) onStop() else onListen(listOf(sentence)) }
                    .padding(horizontal = 24.dp, vertical = 12.dp)
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = stringResource(if (isPlaying) R.string.tts_missed_stop else R.string.tts_missed_listen),
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = sentence.chapterTitle.ifBlank {
                            stringResource(R.string.online_chapter_format, sentence.chapterIndex + 1)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = sentence.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Xem trước bảng nghe bù khi đang đọc câu đầu. */
@Preview(widthDp = 412, showBackground = true)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f, showBackground = true)
@Composable
fun MissedSentencesPreview() {
    EpubProTheme {
        val sentences = listOf(
            MissedSentence(1L, 11, "Chương 12: Đêm mưa", 4, 0f, "“Ngươi rốt cuộc là ai?” Lâm Phong lùi lại một bước."),
            MissedSentence(2L, 12, "", 9, 0.5f, "Gió lạnh thổi qua khe núi.")
        )
        MissedSentencesContent(sentences, sentences.first(), {}, {})
    }
}
