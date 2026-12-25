package com.epubpro.feature.reader.tts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.epubpro.core.designsystem.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.epubpro.domain.model.TtsPlayerState

/**
 * Thanh nghe thu nhỏ: trạng thái, câu đang đọc, nút phát/tạm dừng và nút tắt.
 *
 * @param playerState Trạng thái phát; không hiện gì khi [TtsPlayerState.Idle].
 * @param onExpand Mở màn nghe đầy đủ.
 * @param onPlayPause Phát hoặc tạm dừng.
 * @param onClose Kết thúc phiên nghe.
 * @param title Tên sách, hiện thay dòng trạng thái khi đang phát ở ngoài Reader; `null` khi đang ở trong sách.
 */
@Composable
fun TtsMiniPlayerBar(
    playerState: TtsPlayerState,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onClose: () -> Unit,
    title: String? = null
) {
    if (playerState is TtsPlayerState.Idle) return

    val isPlaying = playerState is TtsPlayerState.Playing ||
        playerState is TtsPlayerState.Preparing
    val isError = playerState is TtsPlayerState.Error

    MiniPlayerContent(
        status = title?.takeIf { it.isNotBlank() && !isError } ?: stringResource(
            when {
                isPlaying -> R.string.tts_playing_status
                playerState is TtsPlayerState.Loading -> R.string.tts_loading_status
                isError -> R.string.tts_error_status
                else -> R.string.tts_paused_status
            }
        ),
        sentence = when (playerState) {
            is TtsPlayerState.Preparing -> playerState.currentChunk.text
            is TtsPlayerState.Playing -> playerState.currentChunk.text
            is TtsPlayerState.Paused -> playerState.currentChunk.text
            is TtsPlayerState.Error -> playerState.message
            else -> ""
        },
        isPlaying = isPlaying,
        isError = isError,
        onExpand = onExpand,
        onPlayPause = onPlayPause,
        onClose = onClose
    )
}

/**
 * Phần vẽ của [TtsMiniPlayerBar]. Chỉ nhận chữ và cờ, nên một câu đi từ đang chuẩn bị sang đang đọc không vẽ lại.
 *
 * @param status Dòng trên: tên sách hoặc trạng thái phát.
 * @param sentence Dòng dưới: câu đang đọc hoặc lý do lỗi.
 * @param isPlaying `true` thì nút tròn là tạm dừng, ngược lại là phát.
 * @param isError `true` thì dòng trên dùng màu lỗi.
 * @param onExpand Mở màn nghe đầy đủ.
 * @param onPlayPause Phát hoặc tạm dừng.
 * @param onClose Kết thúc phiên nghe.
 */
@Composable
private fun MiniPlayerContent(
    status: String,
    sentence: String,
    isPlaying: Boolean,
    isError: Boolean,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onClose: () -> Unit
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .shadow(elevation = 8.dp, shape = RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp)),
        color = surfaceColor,
        tonalElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(primaryColor),
                contentAlignment = Alignment.Center
            ) {
                IconButton(onClick = onPlayPause, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(
                            if (isPlaying) R.string.tts_action_pause else R.string.tts_action_play
                        ),
                        tint = onPrimaryColor,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onExpand() }
            ) {
                Text(
                    text = status,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isError) MaterialTheme.colorScheme.error else primaryColor
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = sentence,
                    fontSize = 13.sp,
                    color = onSurfaceColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            IconButton(onClick = onExpand, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.action_expand),
                    tint = onSurfaceVariantColor
                )
            }

            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.action_stop),
                    tint = onSurfaceVariantColor
                )
            }
        }
    }
}
