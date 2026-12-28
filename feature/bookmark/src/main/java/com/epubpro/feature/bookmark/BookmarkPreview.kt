package com.epubpro.feature.bookmark

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.Highlight

/** Một ngày cố định để ảnh xem trước không đổi theo ngày chạy. */
private const val PREVIEW_TIME = 1_766_800_000_000L

/** Dữ liệu mẫu: tên dài, sách không còn trong thư viện, dấu trang chưa có câu trích, đoạn tô chưa có tên chương. */
private val previewState = BookmarkUiState(
    isLoading = false,
    bookmarks = listOf(
        BookPlaces(
            "a", "Tên truyện rất dài để thử cắt bớt trên màn hình hẹp của điện thoại",
            listOf(
                Bookmark("a1", "a", 0, "Chương 1: Gió đầu mùa", "epubpro:paragraph:3", PREVIEW_TIME),
                Bookmark("a2", "a", 4, "Chương 5: Đường về", "epubpro:paragraph:9", PREVIEW_TIME)
            )
        ),
        BookPlaces("b", null, listOf(Bookmark("b1", "b", 1, "Chương 2", "epubpro:paragraph:1", PREVIEW_TIME)))
    ),
    highlights = listOf(
        BookPlaces(
            "a", "Truyện ngắn",
            listOf(
                Highlight(
                    "h1", "a", 0, "epubpro:paragraph:0@0.0", "epubpro:paragraph:0@0.5",
                    "Trời đã khuya mà ngọn đèn trong căn phòng nhỏ cuối ngõ vẫn còn sáng.",
                    "#FFEB3B", "Nhớ xem lại đoạn này khi đọc tới chương cuối", PREVIEW_TIME
                ),
                Highlight(
                    "h2", "a", 7, "epubpro:paragraph:2@0.0", "epubpro:paragraph:2@0.5",
                    "Cô khẽ gật đầu.", "#4CAF50", null, PREVIEW_TIME
                )
            )
        )
    ),
    excerpts = mapOf("a1" to "Sáng hôm ấy, gió đầu mùa thổi qua sân, mang theo mùi lúa mới và tiếng gọi nhau í ới."),
    chapterTitles = mapOf("a" to listOf("Chương 1: Gió đầu mùa"))
)

/** Xem trước ở nền sáng và nền tối. */
@Preview(name = "Sáng", widthDp = 360, heightDp = 640)
@Preview(name = "Tối", widthDp = 360, heightDp = 640, uiMode = Configuration.UI_MODE_NIGHT_YES)
private annotation class LightDarkPreview

/**
 * Bọc nội dung màn dấu trang trong theme của app cho các bản xem trước.
 *
 * @param state Trạng thái cần xem.
 */
@Composable
private fun BookmarkPreviewFrame(state: BookmarkUiState) {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        BookmarkContent(
            uiState = state,
            snackbarHostState = remember { SnackbarHostState() },
            onNavigateBack = {},
            onTabSelected = {},
            onOpenPlace = { _, _, _ -> },
            onDeleteBookmark = {},
            onDeleteHighlight = {}
        )
    }
}

/** Xem trước lúc chưa đọc xong danh sách: chỉ có thanh trên và hai tab. */
@LightDarkPreview
@Composable
fun BookmarkLoadingPreview() = BookmarkPreviewFrame(BookmarkUiState())

/** Xem trước lúc chưa lưu chỗ nào. */
@LightDarkPreview
@Composable
fun BookmarkEmptyPreview() = BookmarkPreviewFrame(BookmarkUiState(isLoading = false))

/** Xem trước tab dấu trang có dữ liệu, thêm cỡ chữ lớn. */
@LightDarkPreview
@Preview(name = "Chữ 1.3x", widthDp = 360, heightDp = 640, fontScale = 1.3f)
@Composable
fun BookmarkListPreview() = BookmarkPreviewFrame(previewState)

/** Xem trước tab đoạn tô màu có dữ liệu, thêm cỡ chữ lớn. */
@LightDarkPreview
@Preview(name = "Chữ 1.3x", widthDp = 360, heightDp = 640, fontScale = 1.3f)
@Composable
fun HighlightListPreview() = BookmarkPreviewFrame(previewState.copy(selectedTab = 1))
