package com.epubpro.feature.reader.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Kiểm thử cử chỉ kéo quá mép chương khi cuộn dọc. */
class ChapterPullDetectorTest {

    private val detector = ChapterPullDetector(
        touchSlopPx = 8f,
        hintDistancePx = 30f,
        triggerDistancePx = 120f,
        longPressTimeoutMs = 500L
    )

    /** Ở cuối chương, kéo lên đủ xa rồi thả thì sang chương sau; kéo chưa đủ thì chỉ hiện gợi ý. */
    @Test
    fun pullingUpAtBottomOpensNextChapter() {
        touchDown(isAtBottom = true)
        detector.onMove(0f, 940f, 50L)
        assertEquals(ChapterPull(ChapterTransitionDirection.NEXT, isReady = false), detector.pull)

        detector.onMove(0f, 870f, 90L)
        assertEquals(ChapterPull(ChapterTransitionDirection.NEXT, isReady = true), detector.pull)
        assertEquals(ChapterTransitionDirection.NEXT, detector.onUp())
        assertNull(detector.pull)
    }

    /** Ở đầu chương, kéo xuống thì về chương trước. */
    @Test
    fun pullingDownAtTopOpensPreviousChapter() {
        touchDown(isAtTop = true)
        detector.onMove(0f, 1130f, 80L)

        assertEquals(ChapterTransitionDirection.PREVIOUS, detector.onUp())
    }

    /** Kéo thật chậm vẫn là kéo, miễn là ngón tay đã nhúc nhích trước khi tính là giữ lâu. */
    @Test
    fun slowPullStillCounts() {
        touchDown(isAtBottom = true)
        detector.onMove(0f, 988f, 300L)
        detector.onMove(0f, 960f, 900L)
        assertEquals(ChapterPull(ChapterTransitionDirection.NEXT, isReady = false), detector.pull)

        detector.onMove(0f, 870f, 2_000L)
        assertEquals(ChapterTransitionDirection.NEXT, detector.onUp())
    }

    /** Kéo quá ngưỡng rồi kéo ngược lại trước khi thả nghĩa là đổi ý. */
    @Test
    fun movingBackBeforeReleaseCancels() {
        touchDown(isAtBottom = true)
        detector.onMove(0f, 860f, 60L)
        detector.onMove(0f, 960f, 120L)

        assertNull(detector.onUp())
    }

    /** Vuốt từ giữa chương, dù dài tới đâu, chỉ là cuộn trang. */
    @Test
    fun swipeStartedMidChapterNeverChangesChapter() {
        touchDown()
        detector.onMove(0f, 100f, 80L)

        assertNull(detector.pull)
        assertNull(detector.onUp())
    }

    /** Ở cuối chương mà kéo xuống là cuộn ngược lên đọc lại, không phải lùi chương. */
    @Test
    fun pullingAwayFromEdgeIsScrolling() {
        touchDown(isAtBottom = true)
        detector.onMove(0f, 1300f, 80L)

        assertNull(detector.onUp())
    }

    /** Giữ yên rồi mới kéo là chọn chữ; vuốt ngang cũng không phải kéo chuyển chương. */
    @Test
    fun longPressAndHorizontalSwipeAreIgnored() {
        touchDown(isAtBottom = true)
        detector.onMove(0f, 998f, 600L)
        detector.onMove(0f, 800f, 700L)
        assertNull(detector.onUp())

        touchDown(isAtBottom = true)
        detector.onMove(200f, 960f, 50L)
        detector.onMove(200f, 800f, 90L)
        assertNull(detector.onUp())
    }

    /** Chương ngắn vừa một màn hình thì kéo được cả hai hướng. */
    @Test
    fun shortChapterCanBePulledBothWays() {
        touchDown(isAtTop = true, isAtBottom = true)
        detector.onMove(0f, 860f, 60L)
        assertEquals(ChapterTransitionDirection.NEXT, detector.onUp())

        touchDown(isAtTop = true, isAtBottom = true)
        detector.onMove(0f, 1140f, 60L)
        assertEquals(ChapterTransitionDirection.PREVIOUS, detector.onUp())
    }

    /**
     * Đặt ngón tay xuống ở tung độ 1000.
     *
     * @param isAtTop Trang đang ở đầu chương.
     * @param isAtBottom Trang đang ở cuối chương.
     */
    private fun touchDown(isAtTop: Boolean = false, isAtBottom: Boolean = false) {
        detector.onDown(x = 0f, y = 1000f, timeMs = 0L, isAtTop = isAtTop, isAtBottom = isAtBottom)
    }
}
