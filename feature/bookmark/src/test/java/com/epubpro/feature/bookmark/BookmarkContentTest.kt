package com.epubpro.feature.bookmark

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.Highlight
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Kiểm tra [BookmarkContent] theo trạng thái truyền vào, không cần Hilt hay ViewModel. */
@RunWith(RobolectricTestRunner::class)
class BookmarkContentTest {

    @get:Rule
    val compose = createComposeRule()

    private val bookmark = Bookmark("bm-1", "book-a", 2, "Chương 3", "epubpro:paragraph:3", 100L)
    private val highlight = Highlight(
        "hl-1", "book-b", 4, "epubpro:paragraph:0@0.0", "epubpro:paragraph:0@0.5", "Đoạn đã tô", "#FFEB3B", null, 150L
    )
    private val filled = BookmarkUiState(
        isLoading = false,
        bookmarks = listOf(BookPlaces("book-a", "Sách A", listOf(bookmark))),
        highlights = listOf(BookPlaces("book-b", null, listOf(highlight))),
        excerpts = mapOf("bm-1" to "Câu trích")
    )

    private var state by mutableStateOf(BookmarkUiState())
    private val snackbarHostState = SnackbarHostState()
    private val events = mutableListOf<Any>()

    /**
     * Lấy chuỗi giao diện đúng ngôn ngữ của máy đang chạy test.
     *
     * @param id Mã chuỗi.
     * @param args Tham số định dạng.
     * @return Chuỗi hiện trên màn.
     */
    private fun text(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)

    /**
     * Mở màn; mọi thao tác được ghi vào [events], riêng đổi tab thì cập nhật luôn [state].
     *
     * @param initial Trạng thái ban đầu.
     */
    private fun show(initial: BookmarkUiState) {
        state = initial
        compose.setContent {
            EpubProTheme {
                BookmarkContent(
                    uiState = state,
                    snackbarHostState = snackbarHostState,
                    onNavigateBack = { events += "back" },
                    onTabSelected = { state = state.copy(selectedTab = it) },
                    onOpenPlace = { bookId, chapterIndex, cfi -> events += Triple(bookId, chapterIndex, cfi) },
                    onDeleteBookmark = { events += it },
                    onDeleteHighlight = { events += it }
                )
            }
        }
    }

    /** Đang tải thì không được báo là chưa lưu gì. */
    @Test
    fun loadingShowsNoEmptyMessageThenEachTabShowsItsOwn() {
        show(BookmarkUiState())
        compose.onNodeWithText(text(R.string.bookmark_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.bookmark_empty)).assertDoesNotExist()

        compose.runOnIdle { state = BookmarkUiState(isLoading = false) }
        compose.onNodeWithText(text(R.string.bookmark_empty)).assertIsDisplayed()

        compose.onNodeWithText(text(R.string.highlight_tab_format, 0)).performClick()
        compose.onNodeWithText(text(R.string.highlight_tab_format, 0)).assertIsSelected()
        compose.onNodeWithText(text(R.string.highlight_empty)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.bookmark_empty)).assertDoesNotExist()
    }

    /** Bấm dòng thì mở đúng sách và vị trí; bấm xóa thì chỉ xóa, không mở. */
    @Test
    fun bookmarkRowOpensItsPlaceAndDeletesSeparately() {
        show(filled)
        compose.onNodeWithText("Sách A").assertIsDisplayed()

        compose.onNodeWithText("Câu trích").performClick()
        compose.onNodeWithContentDescription(text(R.string.bookmark_delete_description, "Chương 3")).performClick()

        compose.runOnIdle {
            assertEquals(listOf(Triple("book-a", 2, "epubpro:paragraph:3"), bookmark), events)
        }
    }

    /** Đoạn tô mở ở chỗ bắt đầu; chưa có tên chương và tên sách thì dùng chữ thay thế. */
    @Test
    fun highlightRowOpensItsStartAndDeletesSeparately() {
        show(filled.copy(selectedTab = 1))
        compose.onNodeWithText(text(R.string.saved_places_unknown_book)).assertIsDisplayed()

        compose.onNodeWithText("Đoạn đã tô").performClick()
        val chapter = text(R.string.reader_chapter_number_format, 5)
        compose.onNodeWithContentDescription(text(R.string.highlight_delete_description, chapter)).performClick()

        compose.runOnIdle {
            assertEquals(listOf(Triple("book-b", 4, "epubpro:paragraph:0@0.0"), highlight), events)
        }
    }

    /** Lời mời hoàn tác của Route phải hiện được trên màn này, và nút quay lại chỉ gọi một lần. */
    @Test
    fun snackbarUsesTheGivenHostAndBackIsReported() {
        show(filled)
        val scope = CoroutineScope(Dispatchers.Main)
        scope.launch { snackbarHostState.showSnackbar(text(R.string.bookmark_deleted), text(R.string.action_undo)) }
        compose.onNodeWithText(text(R.string.action_undo)).assertIsDisplayed()

        compose.onNodeWithContentDescription(text(R.string.action_back)).performClick()

        compose.runOnIdle { assertEquals(listOf<Any>("back"), events) }
        scope.cancel()
    }
}
