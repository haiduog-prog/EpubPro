package com.epubpro.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.feature.reader.webview.ChapterPull
import com.epubpro.feature.reader.webview.ChapterTransitionDirection
import com.epubpro.feature.reader.webview.ReaderChapterNavigator

/** Khoảng cách từ mép màn hình tới gợi ý, đủ để không nằm dưới thanh công cụ khi thanh đang hiện. */
private val HINT_EDGE_PADDING = 88.dp

/**
 * Gợi ý hiện khi người đọc kéo quá cuối hoặc đầu chương lúc cuộn dọc.
 *
 * Đọc trạng thái kéo ngay tại đây để mỗi lần đổi trạng thái không vẽ lại cả màn đọc.
 *
 * @param navigator Nơi [com.epubpro.feature.reader.webview.EpubProWebView] báo trạng thái kéo.
 * @param hasPreviousChapter Còn chương trước để mở.
 * @param hasNextChapter Còn chương sau để mở.
 * @param containerColor Màu nền theo giao diện đọc.
 * @param contentColor Màu chữ theo giao diện đọc.
 * @param accentColor Màu nhấn khi đã kéo đủ xa.
 */
@Composable
internal fun ChapterPullHint(
    navigator: ReaderChapterNavigator,
    hasPreviousChapter: Boolean,
    hasNextChapter: Boolean,
    containerColor: Color,
    contentColor: Color,
    accentColor: Color
) {
    val pull = navigator.pull
    // Giữ nội dung cuối cùng để gợi ý mờ dần thay vì trống chữ ngay khi thả tay.
    var lastPull by remember { mutableStateOf<ChapterPull?>(null) }
    if (pull != null && pull != lastPull) lastPull = pull
    val shown = lastPull ?: return
    val isNext = shown.direction == ChapterTransitionDirection.NEXT
    val hasTarget = if (isNext) hasNextChapter else hasPreviousChapter
    val isReady = shown.isReady && hasTarget

    Box(
        contentAlignment = if (isNext) Alignment.BottomCenter else Alignment.TopCenter,
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(vertical = HINT_EDGE_PADDING, horizontal = 24.dp)
    ) {
        AnimatedVisibility(
            visible = pull != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(160))
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = containerColor,
                contentColor = if (isReady) accentColor else contentColor,
                shadowElevation = 4.dp
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    if (hasTarget) {
                        Icon(
                            imageVector = if (isNext) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .size(20.dp)
                        )
                    }
                    Text(
                        text = stringResource(pullHintText(isNext, hasTarget, isReady)),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

/**
 * Chọn câu gợi ý theo hướng kéo và mức đã kéo.
 *
 * @param isNext Đang kéo về phía chương sau.
 * @param hasTarget Còn chương để mở theo hướng đó.
 * @param isReady Đã kéo đủ xa, thả tay là chuyển.
 * @return Resource id của câu gợi ý.
 */
private fun pullHintText(isNext: Boolean, hasTarget: Boolean, isReady: Boolean): Int = when {
    !hasTarget -> if (isNext) R.string.reader_pull_no_next else R.string.reader_pull_no_previous
    isReady -> if (isNext) R.string.reader_pull_release_next else R.string.reader_pull_release_previous
    else -> if (isNext) R.string.reader_pull_next else R.string.reader_pull_previous
}
