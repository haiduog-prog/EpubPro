package com.epubpro.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import kotlinx.coroutines.delay

/** Thanh tự cuộn hiện thêm chừng này sau lần thao tác cuối rồi mờ đi, để không che dòng cuối trang. */
private const val AUTO_SCROLL_BAR_TIMEOUT_MS = 4_000L

/**
 * Thanh nổi điều khiển tự cuộn: chậm hơn, tốc độ, nhanh hơn, tạm dừng hoặc tiếp tục, tắt. Đang chạy thì tự mờ đi sau ít
 * giây; tạm dừng hoặc đang mở thanh công cụ thì hiện cho tới khi chạy tiếp.
 *
 * @param autoScroll Trạng thái tự cuộn.
 * @param isRunning `true` khi trang đang thật sự tự cuộn.
 * @param containerColor Màu nền, theo giao diện đọc.
 * @param contentColor Màu chữ và biểu tượng.
 * @param onChangeSpeed Đổi tốc độ theo nấc: `1` là nhanh hơn, `-1` là chậm hơn.
 * @param onPause Tạm dừng.
 * @param onResume Chạy tiếp.
 * @param onClose Tắt tự cuộn.
 * @param modifier Modifier của thanh.
 */
@Composable
internal fun AutoScrollBar(
    autoScroll: State<AutoScrollState>,
    isRunning: State<Boolean>,
    containerColor: Color,
    contentColor: Color,
    onChangeSpeed: (steps: Int) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by autoScroll
    val isScrolling by isRunning
    var isJustUsed by remember { mutableStateOf(true) }
    val accessibilityManager = LocalAccessibilityManager.current
    LaunchedEffect(isScrolling, state.wordsPerMinute) {
        isJustUsed = true
        delay(
            accessibilityManager?.calculateRecommendedTimeoutMillis(
                originalTimeoutMillis = AUTO_SCROLL_BAR_TIMEOUT_MS,
                containsIcons = true,
                containsText = true,
                containsControls = true
            ) ?: AUTO_SCROLL_BAR_TIMEOUT_MS
        )
        isJustUsed = false
    }
    AnimatedVisibility(
        visible = state.isOn && (!isScrolling || isJustUsed),
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = containerColor,
            contentColor = contentColor,
            shadowElevation = 8.dp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                IconButton(onClick = { onChangeSpeed(-1) }, enabled = state.canSlowDown) {
                    Icon(Icons.Default.Remove, contentDescription = stringResource(R.string.reader_auto_scroll_slower))
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .widthIn(min = 56.dp)
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                ) {
                    Text(state.wordsPerMinute.toString(), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.reader_auto_scroll_unit), style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = { onChangeSpeed(1) }, enabled = state.canSpeedUp) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.reader_auto_scroll_faster))
                }
                IconButton(onClick = if (isScrolling) onPause else onResume) {
                    Icon(
                        imageVector = if (isScrolling) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(
                            if (isScrolling) R.string.tts_action_pause else R.string.reader_auto_scroll_resume
                        )
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_stop))
                }
            }
        }
    }
}
