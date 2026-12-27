package com.epubpro.feature.reader.tts

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme

/**
 * Thẻ nhỏ ở đáy trang cho biết lần trước, hoặc máy khác, đã nghe tới chỗ khác, để nghe tiếp hoặc chuyển trang tới đó.
 *
 * @param chapterTitle Tên chương nghe dở.
 * @param containerColor Màu nền theo giao diện đọc.
 * @param contentColor Màu chữ theo giao diện đọc.
 * @param accentColor Màu nhấn theo giao diện đọc.
 * @param onReadThere Mở trang tới chỗ nghe dở mà không phát tiếng.
 * @param onContinueListening Nghe tiếp từ chỗ nghe dở.
 * @param onListenFromTimerStart Nghe lại từ lúc bật hẹn giờ; `null` khi lần nghe trước không dừng vì hết giờ hẹn.
 * @param onDismiss Đóng thẻ.
 * @param modifier Vị trí của thẻ trên trang.
 * @param otherDeviceName Tên máy khác đã nghe tới chỗ này, rỗng khi không rõ tên; `null` khi là chỗ nghe của máy này.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningPlaceCard(
    chapterTitle: String,
    containerColor: Color,
    contentColor: Color,
    accentColor: Color,
    onReadThere: () -> Unit,
    onContinueListening: () -> Unit,
    onListenFromTimerStart: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    otherDeviceName: String? = null
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 4.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when {
                        otherDeviceName == null -> stringResource(R.string.listening_place_message, chapterTitle)
                        otherDeviceName.isBlank() -> stringResource(R.string.listening_place_other_device, chapterTitle)
                        else -> stringResource(R.string.listening_place_named_device, otherDeviceName, chapterTitle)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                if (onListenFromTimerStart != null) {
                    CardAction(stringResource(R.string.listening_place_from_timer), accentColor, onListenFromTimerStart)
                }
                CardAction(stringResource(R.string.listening_place_read), accentColor, onReadThere)
                CardAction(stringResource(R.string.listening_place_continue), accentColor, onContinueListening)
            }
        }
    }
}

/**
 * Nút chữ trong thẻ.
 *
 * @param label Chữ trên nút.
 * @param color Màu chữ.
 * @param onClick Việc cần làm khi bấm.
 */
@Composable
private fun CardAction(label: String, color: Color, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = color),
        modifier = Modifier.heightIn(min = 48.dp)
    ) {
        Text(label)
    }
}

/** Xem trước thẻ: sáng, tối và chữ phóng to; chỗ của máy này, của máy khác, có và không có nút theo hẹn giờ. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun ListeningPlaceCardPreview() {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                listOf(null to null, {} to null, null to "Galaxy S25 Ultra").forEach { (onListenFromTimerStart, device) ->
                    ListeningPlaceCard(
                        chapterTitle = "Chương 107: Hấp huyết biên bức",
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        accentColor = MaterialTheme.colorScheme.primary,
                        onReadThere = {},
                        onContinueListening = {},
                        onListenFromTimerStart = onListenFromTimerStart,
                        onDismiss = {},
                        otherDeviceName = device
                    )
                }
            }
        }
    }
}
