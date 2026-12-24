package com.epubpro.feature.reader

import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.epubpro.core.designsystem.R
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Thời gian chờ trang báo lại vị trí sau khi thả tay, để nút kéo không giật về chỗ cũ. */
private const val PAGE_REPORT_DELAY_MS = 400L

/**
 * Thanh kéo tới trang bất kỳ trong chương. Kéo tới đâu trang phía sau đổi tới đó.
 *
 * @param currentPage Trang đang hiện, tính từ 1.
 * @param totalPages Tổng số trang của chương; chưa đo xong hoặc chỉ có một trang thì thanh bị khóa.
 * @param accentColor Màu phần đã đọc và nút kéo.
 * @param trackColor Màu phần còn lại.
 * @param onJumpStarted Gọi một lần khi bắt đầu kéo, trước lần [onPageChange] đầu tiên.
 * @param onPageChange Gọi mỗi khi kéo sang một trang khác.
 * @param onJumpFinished Gọi khi thả tay, kèm trang dừng lại.
 * @param modifier Modifier áp dụng cho thanh kéo.
 */
@Composable
internal fun ChapterPageSlider(
    currentPage: Int,
    totalPages: Int,
    accentColor: Color,
    trackColor: Color,
    onJumpStarted: () -> Unit,
    onPageChange: (page: Int) -> Unit,
    onJumpFinished: (page: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var isDragging by remember { mutableStateOf(false) }
    // 0: hiện theo trang thật. Khác 0: trang người đọc đang kéo tới.
    var draggedPage by remember(totalPages) { mutableIntStateOf(0) }
    LaunchedEffect(isDragging) {
        if (!isDragging) {
            delay(PAGE_REPORT_DELAY_MS)
            draggedPage = 0
        }
    }

    val lastPage = totalPages.coerceAtLeast(2)
    val shownPage = (if (draggedPage > 0) draggedPage else currentPage).coerceIn(1, lastPage)
    val description = stringResource(R.string.reader_page_slider)
    val pageDescription = stringResource(R.string.reader_page_progress_format, shownPage, totalPages)
    Slider(
        value = shownPage.toFloat(),
        onValueChange = { value ->
            val page = value.roundToInt()
            if (!isDragging) {
                isDragging = true
                onJumpStarted()
            }
            if (page != shownPage) onPageChange(page)
            draggedPage = page
        },
        onValueChangeFinished = {
            isDragging = false
            onJumpFinished(shownPage)
        },
        valueRange = 1f..lastPage.toFloat(),
        enabled = totalPages > 1,
        colors = SliderDefaults.colors(
            thumbColor = accentColor,
            activeTrackColor = accentColor,
            inactiveTrackColor = trackColor,
            disabledThumbColor = trackColor,
            disabledActiveTrackColor = trackColor,
            disabledInactiveTrackColor = trackColor
        ),
        modifier = modifier.semantics {
            contentDescription = description
            stateDescription = pageDescription
        }
    )
}
