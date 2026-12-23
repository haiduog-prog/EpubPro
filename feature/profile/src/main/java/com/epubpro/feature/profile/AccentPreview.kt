package com.epubpro.feature.profile

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.epubProFilterChipColors
import com.epubpro.core.designsystem.components.epubProSliderColors
import com.epubpro.core.designsystem.theme.seedColorScheme
import com.epubpro.domain.model.ReaderThemeMode
import com.epubpro.domain.model.pageColors

/** Tiến độ đọc mẫu của khung xem trước. */
private const val SAMPLE_PROGRESS = 0.45f

/** Độ mờ nền câu đang đọc trên trang sáng. */
private const val HIGHLIGHT_ALPHA_LIGHT = 0.16f

/** Độ mờ nền câu đang đọc trên trang tối. */
private const val HIGHLIGHT_ALPHA_DARK = 0.24f

/** Độ mờ nền câu đang đọc khi màu nhấn gần xám, trên trang sáng và trang tối. */
private const val NEUTRAL_HIGHLIGHT_ALPHA_LIGHT = 0.09f
private const val NEUTRAL_HIGHLIGHT_ALPHA_DARK = 0.14f

/** Độ lệch kênh màu tối thiểu để coi màu nhấn là có sắc; cùng ngưỡng với `CssInjector` của trang đọc. */
private const val CHROMATIC_CHANNEL_SPREAD = 40f / 255f

/** Độ mờ vòng nền của icon tai nghe đang bật trên thanh đọc. */
private const val ACTIVE_ICON_ALPHA = 0.16f

/** Chiều cao màn thu nhỏ tối thiểu để màn Thư viện còn chỗ cho hàng tiêu đề. */
private val LibraryHeaderMinHeight = 240.dp

/** Chiều cao màn thu nhỏ tối thiểu để màn Nghe còn chỗ cho ô bìa. */
private val PlayerCoverMinHeight = 220.dp

/**
 * Màn hình thu nhỏ có thể xem trước trong bảng tự chọn màu.
 *
 * @param titleRes Tên màn, dùng làm nhãn tab và trong mô tả cho trình đọc màn hình.
 */
internal enum class AccentPreviewScreen(@StringRes val titleRes: Int) {
    LIBRARY(R.string.nav_library),
    READER(R.string.accent_preview_screen_reader),
    PLAYER(R.string.accent_preview_screen_player)
}

/**
 * Một mục của thanh điều hướng mẫu.
 *
 * @param icon Icon của mục.
 * @param titleRes Nhãn của mục.
 * @param isSelected `true` nếu mục đang được chọn.
 */
private class SampleDestination(val icon: ImageVector, @StringRes val titleRes: Int, val isSelected: Boolean = false)

/** Các mục giống thanh điều hướng chính của ứng dụng, với Thư viện đang chọn. */
private val SampleDestinations = listOf(
    SampleDestination(Icons.Filled.Book, R.string.nav_library, isSelected = true),
    SampleDestination(Icons.Outlined.Cloud, R.string.nav_browse),
    SampleDestination(Icons.Outlined.Timeline, R.string.nav_story_progress),
    SampleDestination(Icons.Outlined.Person, R.string.nav_profile)
)

/**
 * Khung xem trước một màn hình thu nhỏ, dựng bằng component Material 3 thật với bảng màu sinh từ màu nháp.
 * Màn thu nhỏ nằm trong một tấm nền theo màu của ứng dụng đang dùng để không lẫn với nút thật của bảng.
 * Chỉ để xem: không bấm được, không cản cuộn và được gộp thành một mô tả cho trình đọc màn hình.
 *
 * @param seedArgb Màu gốc nháp.
 * @param darkTheme `true` để xem trước chế độ tối.
 * @param screen Màn hình thu nhỏ cần hiển thị.
 * @param modifier Modifier tùy biến bố cục; nơi gọi phải định chiều cao.
 */
@Composable
internal fun AccentComponentPreview(
    seedArgb: Int,
    darkTheme: Boolean,
    screen: AccentPreviewScreen,
    modifier: Modifier = Modifier
) {
    val scheme = remember(seedArgb, darkTheme) { seedColorScheme(Color(seedArgb), darkTheme) }
    val modeName = stringResource(
        if (darkTheme) R.string.appearance_mode_dark else R.string.appearance_mode_light
    )
    val description = stringResource(
        R.string.accent_picker_preview_description,
        stringResource(screen.titleRes),
        modeName
    )
    // Đọc màu của ứng dụng trước khi bọc MaterialTheme của màu nháp.
    val panelColor = MaterialTheme.colorScheme.surfaceContainerHighest

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(color = panelColor, shape = RoundedCornerShape(16.dp))
            .padding(12.dp)
            .clearAndSetSemantics { contentDescription = description }
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = MaterialTheme.typography,
            shapes = MaterialTheme.shapes
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Box {
                    // Chừa 1dp để nội dung không đè lên viền màn hình.
                    Box(modifier = Modifier.fillMaxSize().padding(1.dp)) {
                        when (screen) {
                            AccentPreviewScreen.LIBRARY -> SampleLibraryScreen()
                            AccentPreviewScreen.READER -> SampleReaderScreen(darkTheme = darkTheme)
                            AccentPreviewScreen.PLAYER -> SamplePlayerScreen()
                        }
                    }
                    // Lớp trong suốt chặn chạm vào component mẫu, vẫn để thao tác cuộn đi qua.
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .pointerInput(Unit) { detectTapGestures { } }
                    )
                }
            }
        }
    }
}

/** Màn Thư viện thu nhỏ: tiêu đề, ô lọc, một thẻ sách và thanh điều hướng ghim đáy. */
@Composable
private fun SampleLibraryScreen() {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Khung thấp thì bỏ tiêu đề trước để còn thấy thẻ sách.
        val showHeader = maxHeight >= LibraryHeaderMinHeight
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
            ) {
                // Giữ nguyên kích thước thật của nội dung, phần thừa bị cắt thay vì bị ép.
                Column(
                    modifier = Modifier
                        .wrapContentHeight(align = Alignment.Top, unbounded = true)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (showHeader) SampleLibraryHeader()
                    SampleFilterRow()
                    SampleBookCard()
                }
            }
            SampleNavigationBar()
        }
    }
}

/** Hàng tiêu đề mẫu gồm icon sách và tên ứng dụng theo màu nhấn. */
@Composable
private fun SampleLibraryHeader() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.MenuBook,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

/** Hàng ô lọc mẫu: một ô đang chọn và một ô chưa chọn. */
@Composable
private fun SampleFilterRow() {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = true,
            onClick = {},
            label = { Text(stringResource(R.string.online_filter_all)) },
            colors = epubProFilterChipColors()
        )
        FilterChip(
            selected = false,
            onClick = {},
            label = { Text(stringResource(R.string.reader_reading_now)) },
            colors = epubProFilterChipColors()
        )
    }
}

/** Thẻ sách mẫu, bản thu gọn của thẻ sách ở Thư viện. */
@Composable
private fun SampleBookCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.08f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 48.dp, height = 64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.MenuBook,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(R.string.accent_preview_book_title),
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.accent_preview_book_author),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LinearProgressIndicator(
                    progress = { SAMPLE_PROGRESS },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Text(
                    text = stringResource(
                        R.string.library_read_percentage_format,
                        (SAMPLE_PROGRESS * 100).toInt()
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/**
 * Màn Trang đọc thu nhỏ: thanh trên, đoạn văn có câu đang được đọc và thanh nghe nhỏ ở đáy.
 *
 * @param darkTheme `true` để dùng nền trang tối.
 */
@Composable
private fun SampleReaderScreen(darkTheme: Boolean) {
    val page = (if (darkTheme) ReaderThemeMode.DARK else ReaderThemeMode.LIGHT).pageColors()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(page.backgroundArgb))
    ) {
        SampleReaderTopBar()
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
        ) {
            SampleReadingPassage(
                darkTheme = darkTheme,
                textColor = Color(page.textArgb),
                modifier = Modifier.wrapContentHeight(align = Alignment.Top, unbounded = true)
            )
        }
        SampleMiniPlayer()
    }
}

/** Thanh trên mẫu của trang đọc, icon tai nghe ở trạng thái đang bật. */
@Composable
private fun SampleReaderTopBar() {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.accent_preview_book_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = ACTIVE_ICON_ALPHA),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Headphones,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Đoạn văn mẫu trên nền trang đọc, câu đầu được tô như khi TTS đang đọc.
 *
 * @param darkTheme `true` để dùng độ tô của trang tối.
 * @param textColor Màu chữ của trang đọc.
 * @param modifier Modifier tùy biến bố cục.
 */
@Composable
private fun SampleReadingPassage(darkTheme: Boolean, textColor: Color, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val channelSpread = maxOf(accent.red, accent.green, accent.blue) - minOf(accent.red, accent.green, accent.blue)
    val isChromatic = channelSpread >= CHROMATIC_CHANNEL_SPREAD
    val highlight = accent.copy(
        alpha = when {
            isChromatic && darkTheme -> HIGHLIGHT_ALPHA_DARK
            isChromatic -> HIGHLIGHT_ALPHA_LIGHT
            darkTheme -> NEUTRAL_HIGHLIGHT_ALPHA_DARK
            else -> NEUTRAL_HIGHLIGHT_ALPHA_LIGHT
        }
    )
    val textStyle = MaterialTheme.typography.bodyLarge.copy(
        fontFamily = FontFamily.Serif,
        color = textColor
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = stringResource(R.string.accent_preview_sentence_current),
            style = textStyle,
            modifier = Modifier
                .fillMaxWidth()
                .background(highlight)
                .drawBehind { drawRect(color = accent, size = Size(3.dp.toPx(), size.height)) }
                .padding(start = 12.dp, top = 4.dp, end = 8.dp, bottom = 4.dp)
        )
        Text(
            text = stringResource(R.string.accent_preview_sentence_next),
            style = textStyle,
            modifier = Modifier.padding(start = 12.dp, end = 8.dp)
        )
    }
}

/** Thanh nghe nhỏ mẫu ở đáy trang đọc. */
@Composable
private fun SampleMiniPlayer() {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SamplePauseButton(size = 40.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.tts_playing_status),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.accent_preview_sentence_current),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Nút tạm dừng tròn mẫu theo màu nhấn.
 *
 * @param size Đường kính nút.
 */
@Composable
private fun SamplePauseButton(size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .background(color = MaterialTheme.colorScheme.primary, shape = CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Filled.Pause,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary
        )
    }
}

/** Màn Nghe thu nhỏ: ô bìa, tên sách, thanh tiến độ và hàng nút điều khiển, chia đều theo chiều cao. */
@Composable
private fun SamplePlayerScreen() {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val showCover = maxHeight >= PlayerCoverMinHeight
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (showCover) {
                Box(
                    modifier = Modifier
                        .size(width = 56.dp, height = 72.dp)
                        .background(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(8.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.MenuBook,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.accent_preview_book_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.accent_preview_book_author),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SamplePlayerProgress()
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.SkipPrevious,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(32.dp)
                )
                SamplePauseButton(size = 56.dp)
                Icon(
                    imageVector = Icons.Filled.SkipNext,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(32.dp)
                )
            }
        }
    }
}

/** Thanh tiến độ nghe mẫu kèm mốc đã nghe và tổng thời lượng. */
@Composable
private fun SamplePlayerProgress() {
    Column {
        Slider(
            value = SAMPLE_PROGRESS,
            onValueChange = {},
            colors = epubProSliderColors(),
            // Thấp hơn mặc định để màn vừa khung; thanh mẫu không nhận chạm.
            modifier = Modifier.height(32.dp)
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = stringResource(R.string.accent_preview_time_elapsed),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.accent_preview_time_total),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Thanh điều hướng mẫu, cùng cách phối màu với thanh điều hướng chính của ứng dụng. */
@Composable
private fun SampleNavigationBar() {
    NavigationBar(
        modifier = Modifier.height(64.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        windowInsets = WindowInsets(0)
    ) {
        SampleDestinations.forEach { destination ->
            NavigationBarItem(
                selected = destination.isSelected,
                onClick = {},
                icon = { Icon(imageVector = destination.icon, contentDescription = null) },
                label = {
                    Text(
                        text = stringResource(destination.titleRes),
                        fontWeight = if (destination.isSelected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 12.sp,
                        softWrap = false,
                        overflow = TextOverflow.Visible
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        }
    }
}
