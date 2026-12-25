package com.epubpro.feature.reader

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import com.epubpro.core.designsystem.R
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsPlayerState
import com.epubpro.feature.reader.tts.TtsMiniPlayerBar

/**
 * Coi hai trạng thái là như nhau khi chúng chỉ khác phần đổi liên tục lúc đọc và nghe: vị trí trang và câu đang nghe.
 *
 * [ReaderScreen] dùng cách so sánh này để không vẽ lại cả màn theo từng trang hay từng câu. Bản nó giữ vì vậy có thể
 * cũ ở đúng các trường dưới đây; thành phần nào cần chúng thì tự đọc trạng thái gốc bằng [select].
 */
internal object ReaderFramePolicy : SnapshotMutationPolicy<ReaderUiState> {
    override fun equivalent(a: ReaderUiState, b: ReaderUiState): Boolean = a === b || a == b.copy(
        currentPageInChapter = a.currentPageInChapter,
        initialPageRequest = a.initialPageRequest,
        totalPagesInChapter = a.totalPagesInChapter,
        firstVisibleParagraphIndex = a.firstVisibleParagraphIndex,
        firstVisibleParagraphFraction = a.firstVisibleParagraphFraction,
        currentCfi = a.currentCfi,
        ttsPlayerState = a.ttsPlayerState
    )
}

/**
 * Theo dõi một phần của trạng thái Reader; composable gọi hàm này chỉ vẽ lại khi đúng phần đó đổi.
 *
 * @param selector Lấy ra phần cần theo dõi. Được giữ từ lần gọi đầu, nên không dùng biến bên ngoài có thể đổi.
 * @return Phần trạng thái hiện tại.
 */
@Composable
internal fun <T> State<ReaderUiState>.select(selector: (ReaderUiState) -> T): T {
    val source = this
    return remember(source) { derivedStateOf { selector(source.value) } }.value
}

/** Câu đang đọc hoặc đang tạm dừng ở đó, `null` khi không nghe. */
internal val TtsPlayerState.activeChunk: TtsChunk?
    get() = when (this) {
        is TtsPlayerState.Preparing -> currentChunk
        is TtsPlayerState.Playing -> currentChunk
        is TtsPlayerState.Paused -> currentChunk
        else -> null
    }

/**
 * Dòng tiến độ ở chân trang: trang hoặc chương đang đọc, kèm thời gian còn lại của chương.
 *
 * @param liveState Trạng thái Reader đổi theo từng trang.
 * @param minutesLeft Số phút còn lại của chương, `null` khi chưa ước lượng được.
 * @param chapterNumber Số chương hiện cho người đọc.
 * @param showChapterWithPage `true` thì ghi thêm số chương cạnh số trang.
 * @param style Kiểu chữ.
 * @param textAlign Căn lề chữ.
 * @param modifier Modifier của dòng chữ.
 * @param color Màu chữ; để trống thì theo màu nội dung xung quanh.
 */
@Composable
internal fun ReaderProgressText(
    liveState: State<ReaderUiState>,
    minutesLeft: State<Int?>,
    chapterNumber: Int,
    showChapterWithPage: Boolean,
    style: TextStyle,
    textAlign: TextAlign,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified
) {
    val totalPages = liveState.select { it.totalPagesInChapter }
    val progress = when {
        !liveState.select { it.settings.isHorizontalPagination } -> stringResource(
            R.string.reader_chapter_progress_format,
            liveState.select { it.currentChapterIndex } + 1,
            liveState.select { it.chapters.size }.coerceAtLeast(1)
        )
        // Chương vừa commit trong DOM, JS chưa đo xong số trang: không hiện "1 / 1".
        totalPages <= UNKNOWN_TOTAL_PAGES -> stringResource(R.string.reader_chapter_number_format, chapterNumber)
        showChapterWithPage -> stringResource(
            R.string.reader_page_chapter_progress_format,
            liveState.select { it.currentPageInChapter },
            totalPages,
            chapterNumber
        )
        else -> stringResource(
            R.string.reader_page_progress_format,
            liveState.select { it.currentPageInChapter },
            totalPages
        )
    }
    Text(
        text = minutesLeft.value?.let { stringResource(R.string.reader_time_left_format, progress, it) } ?: progress,
        color = color,
        textAlign = textAlign,
        style = style,
        modifier = modifier
    )
}

/**
 * [ChapterPageSlider] đi theo trang đang đọc.
 *
 * @param liveState Trạng thái Reader đổi theo từng trang.
 * @param accentColor Màu phần đã đọc và nút kéo.
 * @param trackColor Màu phần còn lại.
 * @param onJumpStarted Gọi khi bắt đầu kéo.
 * @param onPageChange Gọi mỗi khi kéo sang một trang khác.
 * @param onJumpFinished Gọi khi thả tay.
 * @param modifier Modifier của thanh kéo.
 */
@Composable
internal fun ReaderPageSlider(
    liveState: State<ReaderUiState>,
    accentColor: Color,
    trackColor: Color,
    onJumpStarted: () -> Unit,
    onPageChange: (page: Int) -> Unit,
    onJumpFinished: (page: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    ChapterPageSlider(
        currentPage = liveState.select { it.currentPageInChapter },
        totalPages = liveState.select { it.totalPagesInChapter },
        accentColor = accentColor,
        trackColor = trackColor,
        onJumpStarted = onJumpStarted,
        onPageChange = onPageChange,
        onJumpFinished = onJumpFinished,
        modifier = modifier
    )
}

/**
 * [TtsMiniPlayerBar] đi theo câu đang nghe.
 *
 * @param liveState Trạng thái Reader đổi theo từng câu.
 * @param onExpand Mở màn nghe đầy đủ.
 * @param onPlayPause Phát hoặc tạm dừng.
 * @param onClose Kết thúc phiên nghe.
 */
@Composable
internal fun ReaderMiniPlayerBar(
    liveState: State<ReaderUiState>,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onClose: () -> Unit
) {
    TtsMiniPlayerBar(
        playerState = liveState.select { it.ttsPlayerState },
        onExpand = onExpand,
        onPlayPause = onPlayPause,
        onClose = onClose
    )
}
