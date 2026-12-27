package com.epubpro.feature.reader.who

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.feature.reader.recap.RecapMessage

/** Trạng thái của bảng "Người này là ai?" đang mở. */
sealed interface CharacterIntroState {
    /**
     * Đang tìm trong phần đã đọc.
     *
     * @property done Số chương đã xem hoặc đã lập chỉ mục; `null` khi chưa có tiến độ.
     * @property total Tổng số chương của tiến độ đó.
     * @property isIndexing `true` khi đang lập dữ liệu tìm kiếm.
     */
    data class Loading(val done: Int? = null, val total: Int? = null, val isIndexing: Boolean = false) :
        CharacterIntroState

    /**
     * Đã có câu trích.
     *
     * @property intro Phần giới thiệu.
     * @property isAiVersion `true` khi đang đọc bản AI.
     */
    data class Ready(val intro: CharacterIntro, val isAiVersion: Boolean = false) : CharacterIntroState

    /**
     * Tên chưa xuất hiện trước chỗ bôi đen.
     *
     * @property isAiVersion `true` khi đang đọc bản AI.
     */
    data class FirstSeenHere(val isAiVersion: Boolean = false) : CharacterIntroState

    /** Chữ được chọn không phải một tên. */
    data object NotAName : CharacterIntroState

    /** Không đọc được chữ truyện. */
    data object Failed : CharacterIntroState
}

/**
 * Bảng "Người này là ai?".
 *
 * @param state Trạng thái hiện tại.
 * @param onQuoteClick Mở tới chỗ của câu trích.
 * @param onDismiss Đóng bảng.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CharacterIntroSheet(
    state: CharacterIntroState,
    onQuoteClick: (CharacterQuote) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        CharacterIntroContent(state = state, onQuoteClick = onQuoteClick)
    }
}

/**
 * Nội dung cuộn được của bảng.
 *
 * @param state Trạng thái hiện tại.
 * @param onQuoteClick Mở tới chỗ của câu trích.
 */
@Composable
internal fun CharacterIntroContent(state: CharacterIntroState, onQuoteClick: (CharacterQuote) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = (state as? CharacterIntroState.Ready)?.intro?.name
                ?: stringResource(R.string.reader_who_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        when (state) {
            is CharacterIntroState.Loading -> CharacterIntroLoading(state)
            CharacterIntroState.NotAName -> RecapMessage(stringResource(R.string.reader_who_not_a_name))
            CharacterIntroState.Failed -> RecapMessage(stringResource(R.string.reader_who_failed))
            is CharacterIntroState.FirstSeenHere -> {
                RecapMessage(stringResource(R.string.reader_who_first_seen_here))
                if (state.isAiVersion) RecapMessage(stringResource(R.string.reader_who_ai_note))
            }
            is CharacterIntroState.Ready -> CharacterIntroQuotes(state, onQuoteClick)
        }
    }
}

/**
 * Thông báo đang tìm, kèm tiến độ nếu có.
 *
 * @param state Tiến độ hiện tại.
 */
@Composable
private fun CharacterIntroLoading(state: CharacterIntroState.Loading) {
    val done = state.done
    val total = state.total
    RecapMessage(
        if (done != null && total != null) {
            stringResource(
                if (state.isIndexing) R.string.search_indexing else R.string.reader_who_progress,
                done,
                total
            )
        } else {
            stringResource(R.string.reader_who_loading)
        }
    )
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
}

/**
 * Các phần câu trích: lần đầu, giới thiệu thêm và lần gần nhất.
 *
 * @param state Phần giới thiệu đã có.
 * @param onQuoteClick Mở tới chỗ của câu trích.
 */
@Composable
private fun CharacterIntroQuotes(state: CharacterIntroState.Ready, onQuoteClick: (CharacterQuote) -> Unit) {
    val intro = state.intro
    intro.chapterCount?.let { RecapMessage(stringResource(R.string.reader_who_chapter_count, it)) }
    if (state.isAiVersion) RecapMessage(stringResource(R.string.reader_who_ai_note))
    QuotePart(stringResource(R.string.reader_who_first), intro.quotes.take(1), onQuoteClick)
    QuotePart(stringResource(R.string.reader_who_more), intro.quotes.drop(1), onQuoteClick)
    QuotePart(stringResource(R.string.reader_who_latest), listOfNotNull(intro.latest), onQuoteClick)
}

/**
 * Một phần của bảng: tiêu đề rồi các câu bấm được. Không có câu thì không hiện gì.
 *
 * @param title Tên phần.
 * @param quotes Các câu trích.
 * @param onQuoteClick Mở tới chỗ của câu trích.
 */
@Composable
private fun QuotePart(title: String, quotes: List<CharacterQuote>, onQuoteClick: (CharacterQuote) -> Unit) {
    if (quotes.isEmpty()) return
    val openLabel = stringResource(R.string.reader_who_open_quote)
    Column(modifier = Modifier.padding(top = 4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        quotes.forEach { quote ->
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = openLabel) { onQuoteClick(quote) }
                    .heightIn(min = 48.dp)
                    .padding(vertical = 8.dp)
            ) {
                Text(
                    text = quote.chapterTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = quote.text,
                    style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

/**
 * Khung dùng chung cho các ảnh xem trước của bảng.
 *
 * @param state Trạng thái cần xem.
 */
@Composable
private fun CharacterIntroPreviewFrame(state: CharacterIntroState) {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            CharacterIntroContent(state = state, onQuoteClick = {})
        }
    }
}

/** Xem trước bảng khi có câu trích. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun CharacterIntroReadyPreview() {
    CharacterIntroPreviewFrame(
        CharacterIntroState.Ready(
            CharacterIntro(
                name = "Lâm Phong",
                quotes = listOf(
                    CharacterQuote(0, "Chương 1: Sơn môn", "Lâm Phong là đệ tử ngoại môn của Thanh Vân.", 2, 0f),
                    CharacterQuote(1, "Chương 2: Kiếm gãy", "Ai cũng biết Lâm Phong vốn chỉ giữ một thanh kiếm gãy.", 4, 0f)
                ),
                latest = CharacterQuote(12, "Chương 13: Bến đò", "Trời sắp sáng thì Lâm Phong tới được bến đò.", 8, 0f),
                chapterCount = 9
            )
        )
    )
}

/** Xem trước bảng lúc đang tìm. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun CharacterIntroLoadingPreview() {
    CharacterIntroPreviewFrame(CharacterIntroState.Loading(done = 120, total = 840))
}

/** Xem trước bảng khi tên mới xuất hiện lần đầu. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun CharacterIntroFirstSeenPreview() {
    CharacterIntroPreviewFrame(CharacterIntroState.FirstSeenHere(isAiVersion = true))
}

/** Xem trước bảng khi chữ chọn không phải tên. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun CharacterIntroNotANamePreview() {
    CharacterIntroPreviewFrame(CharacterIntroState.NotAName)
}

/** Xem trước bảng khi không tra được. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun CharacterIntroFailedPreview() {
    CharacterIntroPreviewFrame(CharacterIntroState.Failed)
}
