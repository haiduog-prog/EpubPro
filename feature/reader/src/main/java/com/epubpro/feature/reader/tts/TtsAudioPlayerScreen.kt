package com.epubpro.feature.reader.tts

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ListeningPlace
import android.content.res.Configuration
import android.text.format.DateUtils.formatElapsedTime
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.core.reader.tts.TtsTimeline
import com.epubpro.domain.model.SleepTimerOption
import com.epubpro.domain.model.SleepTimerState
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsPlayerState
import com.epubpro.domain.model.TtsSettings
import kotlinx.coroutines.delay

/**
 * Màn nghe toàn màn hình: câu đang đọc, tiến độ trong chương, điều khiển theo câu và theo chương, hẹn giờ tắt.
 *
 * @param bookTitle Tên sách.
 * @param author Tác giả, rỗng khi chưa rõ.
 * @param coverPath Đường dẫn ảnh bìa, `null` khi sách không có bìa.
 * @param chapterTitle Tên chương đang nghe.
 * @param hasNextChapter `false` khi đang ở chương cuối.
 * @param playerState Trạng thái giọng đọc.
 * @param settings Cài đặt giọng đọc.
 * @param sleepTimer Hẹn giờ đang chạy.
 * @param timeline Đọc vị trí và độ dài chương tại lúc gọi.
 * @param onCollapse Thu nhỏ màn nghe.
 * @param onPlayPause Phát hoặc tạm dừng.
 * @param onSkipNext Sang câu sau.
 * @param onSkipPrevious Về câu trước.
 * @param onPreviousChapter Về đầu chương, hoặc về chương trước nếu đang ở đầu chương.
 * @param onNextChapter Sang chương sau.
 * @param onOpenHistory Mở lịch sử nghe; `null` để ẩn nút khi nguồn đọc không lưu lịch sử nghe.
 * @param onOpenCast Mở bảng giọng nhân vật; `null` để ẩn nút khi nguồn đọc chưa hỗ trợ giọng nhân vật.
 * @param onOpenSetup Mở phần thiết lập giọng đọc.
 * @param onSelectSleepTimer Đặt hẹn giờ; số chương chỉ có nghĩa với [SleepTimerOption.END_OF_CHAPTER].
 * @param onSeek Nhảy tới một thời điểm trong chương, tính bằng mili giây.
 * @param suggestions Các chỗ mời nghe tiếp, hiện ngay trong thẻ câu đang đọc.
 */
@Composable
fun TtsAudioPlayerScreen(
    bookTitle: String,
    author: String,
    coverPath: String?,
    chapterTitle: String,
    hasNextChapter: Boolean,
    playerState: TtsPlayerState,
    settings: TtsSettings,
    sleepTimer: SleepTimerState,
    timeline: () -> TtsTimeline,
    onCollapse: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onOpenHistory: (() -> Unit)? = null,
    onOpenSetup: () -> Unit,
    onSelectSleepTimer: (option: SleepTimerOption, chapters: Int) -> Unit,
    onSeek: (positionMs: Long) -> Unit,
    onOpenCast: (() -> Unit)? = null,
    suggestions: List<PlayerSuggestion> = emptyList()
) {
    val controls: @Composable () -> Unit = {
        ChapterSwitcher(
            title = chapterTitle,
            hasNextChapter = hasNextChapter,
            onPreviousChapter = onPreviousChapter,
            onNextChapter = onNextChapter
        )
        ChapterProgress(playerState = playerState, timeline = timeline, onSeek = onSeek)

        Spacer(modifier = Modifier.height(16.dp))

        PlaybackButtons(
            isPlaying = playerState is TtsPlayerState.Playing || playerState is TtsPlayerState.Preparing,
            onSkipPrevious = onSkipPrevious,
            onPlayPause = onPlayPause,
            onSkipNext = onSkipNext
        )

        Spacer(modifier = Modifier.height(24.dp))

        QuickActions(
            speed = settings.speed,
            isAiVoice = settings.isAiVoice,
            sleepTimer = sleepTimer,
            onOpenSetup = onOpenSetup,
            onSelectSleepTimer = onSelectSleepTimer
        )
    }
    val sentence: @Composable (Modifier) -> Unit = { modifier ->
        SentenceCard(
            playerState = playerState,
            onRetry = onPlayPause,
            onChooseVoice = onOpenSetup,
            suggestions = suggestions,
            modifier = modifier
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
    ) {
        val fontScale = LocalDensity.current.fontScale
        if (maxWidth > maxHeight && maxHeight < MIN_HEIGHT_FOR_ONE_COLUMN) {
            // Điện thoại xoay ngang: xếp dọc thì nút điều khiển rơi ra ngoài màn.
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    PlayerHeader(onCollapse = onCollapse, onOpenCast = onOpenCast, onOpenHistory = onOpenHistory)
                    Spacer(modifier = Modifier.height(8.dp))
                    sentence(Modifier.fillMaxWidth().weight(1f))
                }
                Column(
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                ) { controls() }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                PlayerHeader(onCollapse = onCollapse, onOpenCast = onOpenCast, onOpenHistory = onOpenHistory)

                // Màn thấp hoặc chữ lớn: bỏ thẻ sách để câu đang đọc còn chỗ hiện ra.
                if (this@BoxWithConstraints.maxHeight >= HEIGHT_AROUND_SENTENCE + MIN_SENTENCE_HEIGHT * fontScale) {
                    Spacer(modifier = Modifier.height(24.dp))
                    BookCard(title = bookTitle, author = author, coverPath = coverPath)
                }

                Spacer(modifier = Modifier.height(20.dp))
                sentence(Modifier.fillMaxWidth().weight(1f))
                Spacer(modifier = Modifier.height(12.dp))
                controls()
            }
        }
    }
}

/**
 * Một chỗ mời nghe tiếp trong màn nghe.
 *
 * @property labelRes Câu mời, có một chỗ trống.
 * @property argument Phần điền vào chỗ trống: tên chương, hoặc số câu cần nghe bù.
 * @property onClick Nghe từ chỗ đó.
 */
class PlayerSuggestion(
    @StringRes val labelRes: Int,
    val argument: String,
    val onClick: () -> Unit
)

/**
 * Lập các lời mời nghe tiếp từ chỗ nghe dở đã lưu.
 *
 * @param place Chỗ nghe dở, `null` khi chưa nghe lần nào.
 * @param totalChapters Số chương sách đang có.
 * @param isIdle `true` khi không có phiên nghe nào của sách này.
 * @param isAtPlace Cho biết trang đang hiện có ở ngay chỗ nghe dở không, khi đó bấm phát là đủ.
 * @param chapterTitleOf Lấy tên chương theo chỉ số.
 * @param otherDevicePlace Chỗ nghe trên máy khác đang chờ chọn, `null` khi không có.
 * @param onListenOtherDevice Nghe từ [otherDevicePlace].
 * @param onListen Nghe từ chỗ nghe dở.
 * @param onListenFromTimerStart Nghe lại từ lúc bật hẹn giờ.
 * @return Lời mời theo thứ tự hiện; rỗng khi không có gì để mời.
 */
internal fun playerSuggestions(
    place: ListeningPlace?,
    totalChapters: Int,
    isIdle: Boolean,
    isAtPlace: (BookPoint) -> Boolean,
    chapterTitleOf: (Int) -> String,
    otherDevicePlace: ListeningPlace?,
    onListenOtherDevice: () -> Unit,
    onListen: (BookPoint) -> Unit,
    onListenFromTimerStart: (BookPoint) -> Unit
): List<PlayerSuggestion> = buildList {
    if (otherDevicePlace != null) {
        val title = chapterTitleOf(otherDevicePlace.point.chapterIndex)
        add(PlayerSuggestion(R.string.tts_player_other_device, title, onListenOtherDevice))
    }
    val point = place?.resumePoint(totalChapters)
    if (isIdle && point != null && !isAtPlace(point)) {
        add(PlayerSuggestion(R.string.tts_player_continue_place, chapterTitleOf(point.chapterIndex)) { onListen(point) })
    }
    val timerStart = place?.sleepTimerStart
    if (timerStart != null && timerStart.chapterIndex in 0 until totalChapters) {
        add(PlayerSuggestion(R.string.tts_player_from_timer, chapterTitleOf(timerStart.chapterIndex)) {
            onListenFromTimerStart(timerStart)
        })
    }
}

/**
 * Thẻ câu đang đọc, hoặc lý do lỗi khi giọng đọc hỏng.
 *
 * @param playerState Trạng thái giọng đọc.
 * @param onRetry Đọc lại từ đúng chỗ đang nghe.
 * @param onChooseVoice Mở phần thiết lập giọng đọc.
 * @param suggestions Các chỗ mời nghe tiếp, nằm dưới câu đang đọc.
 * @param modifier Kích thước của thẻ.
 */
@Composable
private fun SentenceCard(
    playerState: TtsPlayerState,
    onRetry: () -> Unit,
    onChooseVoice: () -> Unit,
    suggestions: List<PlayerSuggestion>,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant

    val (currentChunkIndex, totalChunks, currentChunkText) = remember(playerState) {
        when (playerState) {
            is TtsPlayerState.Preparing -> Triple(playerState.currentChunkIndex, playerState.totalChunks, playerState.currentChunk.text)
            is TtsPlayerState.Playing -> Triple(playerState.currentChunkIndex, playerState.totalChunks, playerState.currentChunk.text)
            is TtsPlayerState.Paused -> Triple(playerState.currentChunkIndex, playerState.totalChunks, playerState.currentChunk.text)
            else -> Triple(0, 1, "")
        }
    }

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        if (playerState is TtsPlayerState.Error) {
            PlaybackErrorContent(
                message = playerState.message,
                onRetry = onRetry,
                onChooseVoice = onChooseVoice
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
                            when {
                                currentChunkText.isEmpty() -> R.string.tts_ready_status
                                playerState is TtsPlayerState.Paused -> R.string.tts_bubble_paused
                                else -> R.string.reader_reading_now
                            }
                        ),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryColor
                    )
                }
                Text(text = currentChunkInfo, fontSize = 12.sp, color = onSurfaceVariantColor)
            }

            Spacer(modifier = Modifier.height(12.dp))

            FittedSentence(text = currentText, modifier = Modifier.weight(1f).fillMaxWidth())

            suggestions.forEach { suggestion ->
                TextButton(
                    onClick = suggestion.onClick,
                    contentPadding = PaddingValues(horizontal = 0.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(
                        text = stringResource(suggestion.labelRes, suggestion.argument),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/**
 * Câu đang đọc, tự chọn cỡ chữ lớn nhất trong [SENTENCE_FONT_SIZES] mà vẫn hiện trọn câu, vì người đang nghe thường
 * không cầm máy để cuộn. Cỡ nhỏ nhất vẫn không vừa thì cho cuộn và mờ dần ở đáy để biết là còn chữ.
 *
 * @param text Câu cần hiện.
 * @param modifier Modifier quyết định khung chứa câu.
 */
@Composable
private fun FittedSentence(text: String, modifier: Modifier = Modifier) {
    val textMeasurer = rememberTextMeasurer()
    val baseStyle = LocalTextStyle.current

    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val style = remember(text, constraints, density, baseStyle) {
            val styles = SENTENCE_FONT_SIZES.map { size ->
                baseStyle.copy(fontSize = size.sp, lineHeight = (size * SENTENCE_LINE_HEIGHT_RATIO).sp)
            }
            styles.firstOrNull { candidate ->
                textMeasurer.measure(
                    text = text,
                    style = candidate,
                    constraints = Constraints(maxWidth = constraints.maxWidth)
                ).size.height <= constraints.maxHeight
            } ?: styles.last()
        }
        // Sang câu mới thì bắt đầu lại từ dòng đầu.
        val scroll = key(text) { rememberScrollState() }
        Text(
            text = text,
            style = style,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .fillMaxSize()
                // Vẽ riêng một lớp để vùng mờ chỉ xóa chữ, không xóa nền thẻ.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    if (scroll.canScrollForward) {
                        val fadeTop = size.height - SENTENCE_FADE_HEIGHT.toPx()
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.Black, Color.Transparent),
                                startY = fadeTop,
                                endY = size.height
                            ),
                            topLeft = Offset(0f, fadeTop),
                            blendMode = BlendMode.DstIn
                        )
                    }
                }
                .verticalScroll(scroll)
        )
    }
}

/** Các cỡ chữ (sp) thử cho câu đang đọc, từ lớn tới nhỏ. */
private val SENTENCE_FONT_SIZES = listOf(18f, 17f, 16f, 15f, 14f)

/** Tỉ lệ chiều cao dòng so với cỡ chữ của câu đang đọc. */
private const val SENTENCE_LINE_HEIGHT_RATIO = 1.5f

/** Chiều cao vùng mờ dần báo còn chữ bên dưới. */
private val SENTENCE_FADE_HEIGHT = 36.dp

/**
 * Hàng trên cùng: nút thu nhỏ, tiêu đề, nút giọng nhân vật và lịch sử nghe. Nút nào không dùng được thì để trống chỗ
 * để tiêu đề vẫn nằm giữa.
 *
 * @param onCollapse Thu nhỏ màn nghe.
 * @param onOpenCast Mở bảng giọng nhân vật, hoặc `null` để ẩn nút.
 * @param onOpenHistory Mở lịch sử nghe, hoặc `null` để ẩn nút.
 */
@Composable
private fun PlayerHeader(onCollapse: () -> Unit, onOpenCast: (() -> Unit)?, onOpenHistory: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onCollapse) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = stringResource(R.string.reader_minimize),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(32.dp)
            )
        }
        // Bù cho hai nút bên phải để tiêu đề vẫn nằm giữa.
        Spacer(modifier = Modifier.width(48.dp))
        Text(
            text = stringResource(R.string.tts_player_header),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 1.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            modifier = Modifier.weight(1f)
        )
        if (onOpenCast != null) {
            IconButton(onClick = onOpenCast) {
                Icon(
                    imageVector = Icons.Default.Groups,
                    contentDescription = stringResource(R.string.reader_cast_title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Spacer(modifier = Modifier.size(48.dp))
        }
        if (onOpenHistory != null) {
            IconButton(onClick = onOpenHistory) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = stringResource(R.string.listening_history_title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Spacer(modifier = Modifier.size(48.dp))
        }
    }
}

/**
 * Thẻ tên sách, tác giả và ảnh bìa.
 *
 * @param title Tên sách.
 * @param author Tác giả, rỗng khi chưa rõ.
 * @param coverPath Đường dẫn ảnh bìa, `null` khi sách không có bìa.
 */
@Composable
private fun BookCard(title: String, author: String, coverPath: String?) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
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
                    text = title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (author.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = author,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            // Ảnh bìa phủ lên biểu tượng sách, nên bìa thiếu hoặc hỏng vẫn còn biểu tượng.
            Box(
                modifier = Modifier
                    .width(80.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Book,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(36.dp)
                )
                if (!coverPath.isNullOrBlank()) {
                    AsyncImage(
                        model = coverPath,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

/**
 * Hàng nút câu trước, phát hoặc tạm dừng, câu sau.
 *
 * @param isPlaying `true` thì nút giữa là tạm dừng, ngược lại là phát.
 * @param onSkipPrevious Về câu trước.
 * @param onPlayPause Phát hoặc tạm dừng.
 * @param onSkipNext Sang câu sau.
 */
@Composable
private fun PlaybackButtons(
    isPlaying: Boolean,
    onSkipPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit
) {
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
                tint = MaterialTheme.colorScheme.onSurface
            )
        }

        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .clickable { onPlayPause() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (isPlaying) stringResource(R.string.tts_action_pause) else stringResource(R.string.tts_action_play),
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(36.dp)
            )
        }

        IconButton(onClick = onSkipNext) {
            Icon(
                imageVector = Icons.Default.SkipNext,
                contentDescription = stringResource(R.string.tts_action_next),
                modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * Hàng dưới cùng: tốc độ đọc, loại giọng và hẹn giờ tắt.
 *
 * @param speed Tốc độ đọc.
 * @param isAiVoice `true` khi đang dùng giọng AI.
 * @param sleepTimer Hẹn giờ đang chạy.
 * @param onOpenSetup Mở phần thiết lập giọng đọc.
 * @param onSelectSleepTimer Đặt hẹn giờ.
 */
@Composable
private fun QuickActions(
    speed: Float,
    isAiVoice: Boolean,
    sleepTimer: SleepTimerState,
    onOpenSetup: () -> Unit,
    onSelectSleepTimer: (option: SleepTimerOption, chapters: Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        QuickAction(
            icon = Icons.Default.Speed,
            label = String.format("%.1fx", speed),
            onClick = onOpenSetup
        )
        QuickAction(
            icon = Icons.Default.RecordVoiceOver,
            label = stringResource(if (isAiVoice) R.string.tts_voice_ai else R.string.profile_voice_system),
            onClick = onOpenSetup,
            // Tên giọng nhường chỗ trước khi màn hẹp hoặc chữ lớn.
            modifier = Modifier.weight(1f, fill = false)
        )
        SleepTimerButton(state = sleepTimer, onSelect = onSelectSleepTimer)
    }
}

/**
 * Tên chương đang nghe, hai bên là nút chuyển chương.
 *
 * @param title Tên chương.
 * @param hasNextChapter `false` thì khóa nút chương sau.
 * @param onPreviousChapter Về đầu chương hoặc chương trước.
 * @param onNextChapter Sang chương sau.
 */
@Composable
private fun ChapterSwitcher(
    title: String,
    hasNextChapter: Boolean,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit
) {
    val arrowColors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onBackground)
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPreviousChapter, colors = arrowColors) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.reader_prev_chapter)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onNextChapter, enabled = hasNextChapter, colors = arrowColors) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = stringResource(R.string.reader_next_chapter)
            )
        }
    }
}

/**
 * Thanh tiến độ của chương kèm thời gian đã nghe và còn lại. Kéo chỉ xem trước, thả tay mới nhảy, để giọng đọc
 * không phải khởi động lại liên tục.
 *
 * @param playerState Trạng thái giọng đọc, dùng để biết khi nào cần đọc lại vị trí.
 * @param timeline Đọc vị trí và độ dài chương tại lúc gọi.
 * @param onSeek Nhảy tới một thời điểm trong chương.
 */
@Composable
private fun ChapterProgress(
    playerState: TtsPlayerState,
    timeline: () -> TtsTimeline,
    onSeek: (positionMs: Long) -> Unit
) {
    val currentTimeline by rememberUpdatedState(timeline)
    val clock by produceState(initialValue = timeline(), playerState) {
        value = currentTimeline()
        while (playerState is TtsPlayerState.Playing) {
            // Thức đúng lúc số giây đổi, nên mỗi giây chỉ vẽ lại một lần.
            delay((1_000L - value.positionMs % 1_000L).coerceAtLeast(MIN_CLOCK_TICK_MS))
            value = currentTimeline()
        }
    }
    var isDragging by remember { mutableStateOf(false) }
    var draggedTo by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(clock) {
        // Giữ nút kéo ở chỗ vừa thả cho tới khi giọng đọc nhảy tới đó.
        if (!isDragging) draggedTo = null
    }

    val playedFraction = if (clock.durationMs > 0) clock.positionMs.toFloat() / clock.durationMs else 0f
    val fraction = (draggedTo ?: playedFraction).coerceIn(0f, 1f)
    val shownPositionMs = (fraction * clock.durationMs).toLong()
    val remaining = formatElapsedTime((clock.durationMs - shownPositionMs) / 1_000)
    val remainingDescription = stringResource(R.string.tts_time_remaining_description, remaining)

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = fraction,
            enabled = clock.durationMs > 0,
            onValueChange = {
                isDragging = true
                draggedTo = it
            },
            onValueChangeFinished = {
                isDragging = false
                draggedTo?.let { onSeek((it * clock.durationMs).toLong()) }
            },
            colors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant)
        )
        // Chưa nghe thì chưa có số liệu: giữ chỗ nhưng không hiện "00:00".
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (clock.durationMs > 0) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatElapsedTime(shownPositionMs / 1_000),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.tts_time_remaining, remaining),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { contentDescription = remainingDescription }
            )
        }
    }
}

/**
 * Nút nhỏ ở hàng dưới cùng, chữ luôn nằm trên một dòng để không đẩy các phần phía trên.
 *
 * @param icon Biểu tượng.
 * @param label Chữ cạnh biểu tượng.
 * @param onClick Việc cần làm khi bấm.
 * @param modifier Modifier của nút.
 * @param iconDescription Mô tả cho trình đọc màn hình khi [label] chưa nói đủ.
 * @param iconTint Màu biểu tượng.
 */
@Composable
private fun QuickAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconDescription: String? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = iconDescription, modifier = Modifier.size(18.dp), tint = iconTint)
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Nút hẹn giờ tắt: hiện thời gian hoặc số chương còn lại khi đang hẹn, bấm để chọn mức khác.
 *
 * @param state Hẹn giờ đang chạy.
 * @param onSelect Đặt mức mới; số chương chỉ có nghĩa với [SleepTimerOption.END_OF_CHAPTER].
 */
@Composable
private fun SleepTimerButton(state: SleepTimerState, onSelect: (option: SleepTimerOption, chapters: Int) -> Unit) {
    var showMenu by remember { mutableStateOf(false) }
    var showChapterDialog by rememberSaveable { mutableStateOf(false) }
    val isActive = state.option != SleepTimerOption.OFF
    Box {
        QuickAction(
            icon = Icons.Default.Timer,
            iconDescription = if (isActive) stringResource(R.string.tts_sleep_timer) else null,
            label = when {
                !isActive -> stringResource(R.string.tts_sleep_timer)
                state.isFinishingSentence -> stringResource(R.string.tts_sleep_timer_finishing)
                state.option == SleepTimerOption.END_OF_CHAPTER -> sleepTimerLabel(state.option, state.remainingChapters)
                else -> formatElapsedTime(state.remainingSeconds.toLong())
            },
            iconTint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            onClick = { showMenu = true }
        )

        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
            SLEEP_TIMER_CHOICES.forEach { (option, chapters) ->
                val isSelected = isActive && option == state.option && chapters == state.remainingChapters
                DropdownMenuItem(
                    text = { Text(sleepTimerLabel(option, chapters)) },
                    enabled = isActive || option != SleepTimerOption.OFF,
                    onClick = {
                        showMenu = false
                        onSelect(option, chapters)
                    },
                    trailingIcon = if (isSelected) {
                        { Icon(imageVector = Icons.Default.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    modifier = Modifier.semantics { selected = isSelected }
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.tts_sleep_timer_custom_chapters)) },
                onClick = {
                    showMenu = false
                    showChapterDialog = true
                }
            )
        }
    }
    if (showChapterDialog) {
        SleepChaptersDialog(
            onConfirm = { chapters ->
                showChapterDialog = false
                onSelect(SleepTimerOption.END_OF_CHAPTER, chapters)
            },
            onDismiss = { showChapterDialog = false }
        )
    }
}

/**
 * Hộp nhập số chương muốn nghe trước khi tự dừng.
 *
 * @param onConfirm Nhận số chương hợp lệ, tính cả chương đang nghe.
 * @param onDismiss Đóng hộp mà không đổi gì.
 */
@Composable
private fun SleepChaptersDialog(onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val chapters = input.toIntOrNull()?.takeIf { it in 1..SleepTimerState.MAX_CHAPTERS }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tts_sleep_timer_custom_title)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { text -> if (text.length <= 2 && text.all { it in '0'..'9' }) input = text },
                label = { Text(stringResource(R.string.tts_sleep_timer_custom_label)) },
                supportingText = {
                    Text(stringResource(R.string.tts_sleep_timer_custom_hint, SleepTimerState.MAX_CHAPTERS))
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { chapters?.let(onConfirm) })
            )
        },
        confirmButton = {
            TextButton(onClick = { chapters?.let(onConfirm) }, enabled = chapters != null) {
                Text(stringResource(R.string.tts_sleep_timer_custom_set))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

/**
 * Tên của một mức hẹn giờ.
 *
 * @param option Mức hẹn giờ.
 * @param chapters Số chương còn được nghe, chỉ dùng với [SleepTimerOption.END_OF_CHAPTER].
 * @return Chữ hiển thị.
 */
@Composable
private fun sleepTimerLabel(option: SleepTimerOption, chapters: Int): String = when {
    option == SleepTimerOption.OFF -> stringResource(R.string.tts_sleep_timer_off)
    option != SleepTimerOption.END_OF_CHAPTER -> stringResource(R.string.tts_sleep_timer_minutes, option.minutes)
    chapters <= 1 -> stringResource(R.string.tts_sleep_timer_end_of_chapter)
    else -> stringResource(R.string.tts_sleep_timer_chapters, chapters)
}

/** Các mức trong bảng chọn, kèm số chương; mức tính theo phút thì số chương là `0`. */
private val SLEEP_TIMER_CHOICES: List<Pair<SleepTimerOption, Int>> =
    SleepTimerOption.entries.filter { it != SleepTimerOption.END_OF_CHAPTER }.map { it to 0 } +
        listOf(1, 2, 3, 5).map { SleepTimerOption.END_OF_CHAPTER to it }

/** Thấp hơn mức này khi xoay ngang thì chia hai cột. */
private val MIN_HEIGHT_FOR_ONE_COLUMN = 560.dp

/** Chiều cao mọi phần quanh thẻ câu, kể cả thẻ sách. */
private val HEIGHT_AROUND_SENTENCE = 570.dp

/** Thẻ câu cần cao từng này, ở cỡ chữ gốc, để hiện được vài dòng. */
private val MIN_SENTENCE_HEIGHT = 170.dp

/** Khoảng chờ ngắn nhất giữa hai lần đọc lại vị trí, phòng khi vị trí đứng yên sát mốc tròn giây. */
private const val MIN_CLOCK_TICK_MS = 200L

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
        // Phần chữ nhường chỗ và tự cuộn, để hai nút luôn hiện đủ khi thẻ thấp hoặc chữ to.
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.VoiceOverOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = stringResource(R.string.tts_error_status),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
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

/** Xem trước màn nghe: sáng, tối, chữ phóng to trên máy thấp và xoay ngang. */
@Preview(name = "Sáng", widthDp = 412, heightDp = 892)
@Preview(name = "Tối", widthDp = 412, heightDp = 892, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x, máy thấp", widthDp = 360, heightDp = 640, fontScale = 1.3f)
@Preview(name = "Xoay ngang", widthDp = 780, heightDp = 360)
@Composable
fun TtsAudioPlayerPreview() {
    val sentence = "Sau đó phái người hấp dẫn hấp huyết biên bức lại đây, không cần đổ máu cũng có thể tiêu diệt chúng, " +
        "chỉ cần một đoạn thời gian là có thể chiếm cứ Hắc hồ, rồi từ đó men theo dòng sông tiến thẳng về phía " +
        "tòa thành đá cũ nằm sau rặng núi phủ đầy tuyết trắng quanh năm."
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        TtsAudioPlayerScreen(
            bookTitle = "Ma Thú Lãnh Chúa",
            author = "Cao Pha",
            coverPath = null,
            chapterTitle = "Chương 107: Hấp huyết biên bức",
            hasNextChapter = true,
            playerState = TtsPlayerState.Playing(
                currentChunkIndex = 16,
                totalChunks = 101,
                currentChunk = TtsChunk(id = 16, paragraphIndex = 11, text = sentence)
            ),
            settings = TtsSettings(),
            sleepTimer = SleepTimerState(),
            timeline = { TtsTimeline(positionMs = 126_000L, durationMs = 735_000L) },
            onCollapse = {},
            onPlayPause = {},
            onSkipNext = {},
            onSkipPrevious = {},
            onPreviousChapter = {},
            onNextChapter = {},
            onOpenHistory = {},
            onOpenSetup = {},
            onSelectSleepTimer = { _, _ -> },
            onSeek = {},
            onOpenCast = {},
            suggestions = listOf(
                PlayerSuggestion(R.string.tts_player_from_timer, "Chương 105: Hắc hồ") {}
            )
        )
    }
}
