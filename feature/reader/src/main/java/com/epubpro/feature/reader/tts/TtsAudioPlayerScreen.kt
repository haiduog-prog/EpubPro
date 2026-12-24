package com.epubpro.feature.reader.tts

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.epubpro.core.designsystem.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.epubpro.domain.model.SleepTimerOption
import com.epubpro.domain.model.TtsPlayerState
import com.epubpro.domain.model.TtsSettings

@Composable
fun TtsAudioPlayerScreen(
    bookTitle: String,
    author: String,
    playerState: TtsPlayerState,
    settings: TtsSettings,
    selectedSleepTimer: SleepTimerOption,
    onCollapse: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onOpenSetup: () -> Unit,
    onSelectSleepTimer: (SleepTimerOption) -> Unit,
    onSeekToChunk: (Int) -> Unit = {}
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val bgColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryContainerColor = MaterialTheme.colorScheme.primaryContainer
    val trackColor = MaterialTheme.colorScheme.outlineVariant

    val isPlaying = playerState is TtsPlayerState.Playing
    val (currentChunkIndex, totalChunks, currentChunkText) = remember(playerState) {
        when (playerState) {
            is TtsPlayerState.Preparing -> Triple(playerState.currentChunkIndex, playerState.totalChunks, playerState.currentChunk.text)
            is TtsPlayerState.Playing -> Triple(playerState.currentChunkIndex, playerState.totalChunks, playerState.currentChunk.text)
            is TtsPlayerState.Paused -> Triple(playerState.currentChunkIndex, playerState.totalChunks, playerState.currentChunk.text)
            else -> Triple(0, 1, "")
        }
    }

    var currentChunkElapsedMs by remember(currentChunkIndex) { mutableLongStateOf(0L) }

    LaunchedEffect(isPlaying, currentChunkIndex) {
        if (isPlaying) {
            val startTime = System.currentTimeMillis() - currentChunkElapsedMs
            while (true) {
                currentChunkElapsedMs = System.currentTimeMillis() - startTime
                kotlinx.coroutines.delay(250)
            }
        }
    }

    val chunkDurationMs = remember(currentChunkText, settings.speed) {
        ((currentChunkText.length / 15f / settings.speed.coerceAtLeast(0.5f)) * 1000f).toLong().coerceAtLeast(2000L)
    }

    val chunkProgressFraction = (currentChunkElapsedMs.toFloat() / chunkDurationMs).coerceIn(0f, 1f)
    val progressFraction = remember(currentChunkIndex, totalChunks, chunkProgressFraction) {
        if (totalChunks <= 0) 0f
        else ((currentChunkIndex + chunkProgressFraction) / totalChunks).coerceIn(0f, 1f)
    }

    val totalSeconds = remember(totalChunks, settings.speed) {
        ((totalChunks * 5f) / settings.speed.coerceAtLeast(0.5f)).toInt()
    }
    val currentSeconds = (progressFraction * totalSeconds).toInt()

    fun formatTime(sec: Int): String {
        val m = sec / 60
        val s = sec % 60
        return String.format("%02d:%02d", m, s)
    }

    var showSleepTimerMenu by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header Top Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCollapse) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.reader_minimize),
                        tint = onSurfaceVariantColor,
                        modifier = Modifier.size(32.dp)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.tts_player_header),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = onSurfaceVariantColor,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.weight(1f))
                Spacer(modifier = Modifier.width(32.dp))
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Book Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = surfaceColor),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = bookTitle,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (author.isNotBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = author,
                                fontSize = 13.sp,
                                color = onSurfaceVariantColor
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    // Cover placeholder
                    Box(
                        modifier = Modifier
                            .width(80.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(12.dp))
                            .background(primaryContainerColor),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Book,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Current Playing Paragraph Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = surfaceColor),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                if (playerState is TtsPlayerState.Error) {
                    PlaybackErrorContent(
                        message = playerState.message,
                        onRetry = onPlayPause,
                        onChooseVoice = onOpenSetup
                    )
                } else Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp)
                ) {
                    val currentText = when {
                        playerState is TtsPlayerState.Loading -> stringResource(R.string.tts_loading_status)
                        currentChunkText.isEmpty() -> stringResource(R.string.tts_ready_hint)
                        else -> currentChunkText
                    }

                    val currentChunkInfo = if (currentChunkText.isEmpty()) {
                        ""
                    } else {
                        stringResource(R.string.tts_player_position_format, currentChunkIndex + 1, totalChunks)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(text = "“ ", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = primaryColor)
                            Text(
                                text = stringResource(
                                    if (currentChunkText.isEmpty()) R.string.tts_ready_status else R.string.reader_reading_now
                                ),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryColor
                            )
                        }
                        Text(text = currentChunkInfo, fontSize = 12.sp, color = onSurfaceVariantColor)
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = currentText,
                        fontSize = 15.sp,
                        color = onSurfaceColor,
                        lineHeight = 22.sp,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    // Audio Visualizer waveform animation
                    AudioVisualizer(isPlaying = playerState is TtsPlayerState.Playing)
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Progress Slider
            Column(modifier = Modifier.fillMaxWidth()) {
                Slider(
                    value = progressFraction,
                    onValueChange = { newFraction ->
                        if (totalChunks > 0) {
                            val targetIndex = (newFraction * totalChunks).toInt().coerceIn(0, totalChunks - 1)
                            onSeekToChunk(targetIndex)
                        }
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = primaryColor,
                        activeTrackColor = primaryColor,
                        inactiveTrackColor = trackColor
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = formatTime(currentSeconds), fontSize = 12.sp, color = onSurfaceVariantColor)
                    Text(text = formatTime(totalSeconds), fontSize = 12.sp, color = onSurfaceVariantColor)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Playback Control Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onSkipPrevious) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = stringResource(R.string.tts_action_prev),
                        modifier = Modifier.size(36.dp),
                        tint = onSurfaceColor
                    )
                }

                val isPlayingOrPreparing = playerState is TtsPlayerState.Playing ||
                    playerState is TtsPlayerState.Preparing
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(primaryColor)
                        .clickable { onPlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlayingOrPreparing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlayingOrPreparing) stringResource(R.string.tts_action_pause) else stringResource(R.string.tts_action_play),
                        tint = onPrimaryColor,
                        modifier = Modifier.size(36.dp)
                    )
                }

                IconButton(onClick = onSkipNext) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = stringResource(R.string.tts_action_next),
                        modifier = Modifier.size(36.dp),
                        tint = onSurfaceColor
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Bottom Quick Actions Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Speed Button
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onOpenSetup() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(imageVector = Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp), tint = onSurfaceVariantColor)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = String.format("%.1fx", settings.speed), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = onSurfaceColor)
                }

                // Change Voice Button
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onOpenSetup() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(imageVector = Icons.Default.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp), tint = onSurfaceVariantColor)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = stringResource(if (settings.isAiVoice) R.string.tts_voice_ai else R.string.profile_voice_system), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = onSurfaceColor)
                }

                // Sleep Timer Button
                Box {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { showSleepTimerMenu = true }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(imageVector = Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(18.dp), tint = onSurfaceVariantColor)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (selectedSleepTimer == SleepTimerOption.OFF) {
                                stringResource(R.string.tts_sleep_timer)
                            } else {
                                selectedSleepTimer.label
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = onSurfaceColor
                        )
                    }

                    DropdownMenu(
                        expanded = showSleepTimerMenu,
                        onDismissRequest = { showSleepTimerMenu = false }
                    ) {
                        SleepTimerOption.values().forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    onSelectSleepTimer(option)
                                    showSleepTimerMenu = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Nội dung thẻ khi giọng đọc hỏng: nói lý do và cho thử lại hoặc đổi giọng ngay tại chỗ.
 *
 * @param message Lý do lỗi.
 * @param onRetry Đọc lại từ đúng chỗ đang nghe.
 * @param onChooseVoice Mở phần thiết lập giọng đọc.
 */
@Composable
private fun PlaybackErrorContent(message: String, onRetry: () -> Unit, onChooseVoice: () -> Unit) {
    Column(
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
    ) {
        Icon(
            imageVector = Icons.Default.VoiceOverOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(28.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.tts_error_status),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onChooseVoice, shape = RoundedCornerShape(12.dp)) {
                Text(stringResource(R.string.tts_error_choose_voice))
            }
            OutlinedButton(onClick = onRetry, shape = RoundedCornerShape(12.dp)) {
                Text(stringResource(R.string.reader_retry))
            }
        }
    }
}

@Composable
fun AudioVisualizer(isPlaying: Boolean) {
    val visualizerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
    val barTargets = remember {
        FloatArray(24) { index -> 18f + ((index * 7 + 5) % 22).toFloat() }
    }
    val phaseState = if (isPlaying) {
        val infiniteTransition = rememberInfiniteTransition(label = "tts_visualizer")
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "tts_visualizer_phase"
        )
    } else {
        null
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
    ) {
        val barCount = barTargets.size
        val barWidthPx = 4.dp.toPx()
        val spacingPx = 5.dp.toPx()
        val totalWidth = barCount * barWidthPx + (barCount - 1) * spacingPx
        val startX = ((size.width - totalWidth) / 2f).coerceAtLeast(0f)
        val corner = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx(), 2.dp.toPx())
        val barColor = visualizerColor
        val phase = phaseState?.value ?: 0f

        for (index in 0 until barCount) {
            val heightDp = if (isPlaying) {
                val wave = (kotlin.math.sin(phase + index * 0.55f) + 1f) * 0.5f
                8f + (barTargets[index] - 8f) * wave
            } else {
                8f
            }
            val barHeightPx = heightDp.dp.toPx().coerceAtMost(size.height)
            val x = startX + index * (barWidthPx + spacingPx)
            val y = (size.height - barHeightPx) / 2f
            drawRoundRect(
                color = barColor,
                topLeft = androidx.compose.ui.geometry.Offset(x, y),
                size = androidx.compose.ui.geometry.Size(barWidthPx, barHeightPx),
                cornerRadius = corner
            )
        }
    }
}
