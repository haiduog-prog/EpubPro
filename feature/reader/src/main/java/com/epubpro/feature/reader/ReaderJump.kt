package com.epubpro.feature.reader

import android.os.Bundle
import com.epubpro.feature.reader.webview.ReaderTextPosition

/**
 * Yêu cầu mở một chỗ khớp tìm kiếm trong Reader.
 *
 * @property chapterIndex Vị trí chương trong sách.
 * @property snippet Đoạn trích nguyên văn quanh chỗ khớp.
 * @property matchStart Vị trí phần khớp trong [snippet].
 * @property matchLength Độ dài phần khớp.
 */
data class ReaderTextJump(
    val chapterIndex: Int,
    val snippet: String,
    val matchStart: Int,
    val matchLength: Int
) {
    /** @return Bundle để gửi qua `SavedStateHandle` của back stack entry. */
    fun toBundle(): Bundle = Bundle().apply {
        putInt(KEY_CHAPTER, chapterIndex)
        putString(KEY_SNIPPET, snippet)
        putInt(KEY_START, matchStart)
        putInt(KEY_LENGTH, matchLength)
    }

    companion object {
        /** Khóa đặt yêu cầu trong `SavedStateHandle` của Reader. */
        const val RESULT_KEY = "reader_text_jump"

        private const val KEY_CHAPTER = "chapter"
        private const val KEY_SNIPPET = "snippet"
        private const val KEY_START = "start"
        private const val KEY_LENGTH = "length"

        /**
         * Đọc lại yêu cầu từ Bundle.
         *
         * @param bundle Bundle do [toBundle] tạo.
         * @return Yêu cầu mở chỗ khớp.
         */
        fun fromBundle(bundle: Bundle) = ReaderTextJump(
            chapterIndex = bundle.getInt(KEY_CHAPTER),
            snippet = bundle.getString(KEY_SNIPPET).orEmpty(),
            matchStart = bundle.getInt(KEY_START),
            matchLength = bundle.getInt(KEY_LENGTH)
        )
    }
}

/**
 * Chỗ đang đọc trước khi nhảy sang nơi khác bằng mục lục, tìm kiếm, chỗ đã lưu hoặc thanh kéo trang.
 *
 * @property chapterIndex Chương đang đọc lúc đó.
 * @property paragraphIndex Đoạn đầu trang lúc đó.
 * @property paragraphFraction Phần đoạn đã nằm ở trang trước.
 * @property jumpTargetChapterIndex Chương đã nhảy tới.
 * @property isBrowsing `true` nếu đang xem lướt kết quả tìm kiếm hoặc chỗ đã lưu.
 * @property jumpTargetPage Trang đã nhảy tới trong chương đó, tính từ 1.
 */
data class ReaderReturnPoint(
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val paragraphFraction: Float,
    val jumpTargetChapterIndex: Int,
    val isBrowsing: Boolean,
    val jumpTargetPage: Int = 1
)

/**
 * Tính chỗ quay về cho lần nhảy sắp tới.
 *
 * Xem lần lượt nhiều kết quả tìm kiếm hay chỗ đã lưu thì vẫn quay về chỗ đọc ban đầu. Còn chọn chương trong mục lục là chủ
 * động đổi chỗ đọc, nên lần nhảy sau lấy chỗ mới.
 *
 * @receiver Trạng thái Reader ngay trước khi nhảy.
 * @param jumpTargetChapterIndex Chương sắp nhảy tới.
 * @param isBrowsing `true` nếu đang xem lướt kết quả tìm kiếm hoặc chỗ đã lưu.
 * @return Chỗ quay về mới.
 */
internal fun ReaderUiState.returnPointForJump(
    jumpTargetChapterIndex: Int,
    isBrowsing: Boolean
): ReaderReturnPoint =
    activeReturnPoint?.takeIf { it.isBrowsing }?.copy(jumpTargetChapterIndex = jumpTargetChapterIndex)
        ?: ReaderReturnPoint(
            chapterIndex = currentChapterIndex,
            paragraphIndex = firstVisibleParagraphIndex,
            paragraphFraction = firstVisibleParagraphFraction,
            jumpTargetChapterIndex = jumpTargetChapterIndex,
            isBrowsing = isBrowsing
        )

/**
 * Tính chỗ quay về khi kéo tới trang khác trong cùng chương.
 *
 * Vừa nhảy tới đây mà chưa đọc tiếp (kéo thêm để chỉnh cho đúng chỗ) thì vẫn giữ chỗ đọc trước lần nhảy đầu.
 *
 * @receiver Trạng thái Reader ngay trước khi kéo.
 * @param targetPage Trang đã kéo tới.
 * @return Chỗ quay về mới.
 */
internal fun ReaderUiState.returnPointForPageJump(targetPage: Int): ReaderReturnPoint {
    val isStillAtLastJump = activeReturnPoint?.let {
        it.jumpTargetChapterIndex == currentChapterIndex && it.jumpTargetPage == currentPageInChapter
    } == true
    val point = activeReturnPoint?.takeIf { isStillAtLastJump }
        ?.copy(jumpTargetChapterIndex = currentChapterIndex)
        ?: returnPointForJump(currentChapterIndex, isBrowsing = false)
    return point.copy(jumpTargetPage = targetPage)
}

/**
 * Sắp các chỗ đã lưu theo thứ tự xuất hiện trong sách.
 *
 * @receiver Dấu trang hoặc đoạn tô màu của một cuốn sách.
 * @param chapterIndex Lấy chương của một chỗ đã lưu.
 * @param locator Lấy vị trí trong chương của một chỗ đã lưu.
 * @return Danh sách đã sắp; chỗ có vị trí sai dạng đứng đầu chương của nó.
 */
internal fun <T> List<T>.sortedByPlace(chapterIndex: (T) -> Int, locator: (T) -> String): List<T> {
    val positions = associateWith { ReaderTextPosition.fromLocator(locator(it)) }
    return sortedWith(
        compareBy<T> { chapterIndex(it) }
            .thenBy { positions[it]?.paragraphIndex ?: 0 }
            .thenBy { positions[it]?.fraction ?: 0f }
    )
}
