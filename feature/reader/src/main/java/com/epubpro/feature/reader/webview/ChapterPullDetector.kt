package com.epubpro.feature.reader.webview

import kotlin.math.abs

/**
 * Trạng thái kéo quá mép chương khi đọc cuộn dọc.
 *
 * @property direction Hướng chương sẽ mở nếu thả tay lúc [isReady].
 * @property isReady `true` khi đã kéo đủ xa để thả tay là chuyển chương.
 */
internal data class ChapterPull(
    val direction: ChapterTransitionDirection,
    val isReady: Boolean
)

/**
 * Nhận ra cử chỉ kéo tiếp khi trang đã ở sát mép: ở cuối chương kéo lên để sang chương sau, ở đầu chương kéo
 * xuống để về chương trước.
 *
 * Chỉ tính khi ngón tay đặt xuống lúc trang đã đứng ở mép, nên một cú vuốt dài từ giữa chương chỉ đưa tới cuối
 * chương chứ không nhảy luôn sang chương khác.
 *
 * @param touchSlopPx Nhúc nhích quá mức này mới tính là đang kéo.
 * @param hintDistancePx Kéo chừng này thì bắt đầu hiện gợi ý.
 * @param triggerDistancePx Kéo chừng này thì thả tay sẽ chuyển chương.
 * @param longPressTimeoutMs Giữ yên lâu hơn mức này là đang chọn chữ, không phải kéo.
 */
internal class ChapterPullDetector(
    private val touchSlopPx: Float,
    private val hintDistancePx: Float,
    private val triggerDistancePx: Float,
    private val longPressTimeoutMs: Long
) {
    private var startX = 0f
    private var startY = 0f
    private var startTimeMs = 0L
    private var canPullToNext = false
    private var canPullToPrevious = false
    private var hasMoved = false

    /** Trạng thái kéo hiện tại, `null` khi chưa kéo đủ để hiện gợi ý. */
    var pull: ChapterPull? = null
        private set

    /**
     * Bắt đầu theo dõi một lần chạm mới.
     *
     * @param x Hoành độ ngón tay.
     * @param y Tung độ ngón tay.
     * @param timeMs Thời điểm chạm.
     * @param isAtTop Trang đang ở đầu chương.
     * @param isAtBottom Trang đang ở cuối chương.
     */
    fun onDown(x: Float, y: Float, timeMs: Long, isAtTop: Boolean, isAtBottom: Boolean) {
        startX = x
        startY = y
        startTimeMs = timeMs
        canPullToNext = isAtBottom
        canPullToPrevious = isAtTop
        hasMoved = false
        pull = null
    }

    /**
     * Cập nhật trạng thái kéo theo vị trí ngón tay.
     *
     * @param x Hoành độ ngón tay.
     * @param y Tung độ ngón tay.
     * @param timeMs Thời điểm di chuyển.
     */
    fun onMove(x: Float, y: Float, timeMs: Long) {
        if (!canPullToNext && !canPullToPrevious) return
        val deltaX = x - startX
        val deltaY = y - startY
        val distance = abs(deltaY)
        if (!hasMoved) {
            if (distance < touchSlopPx && abs(deltaX) < touchSlopPx) {
                if (timeMs - startTimeMs >= longPressTimeoutMs) cancel()
                return
            }
            if (abs(deltaX) > distance) {
                cancel()
                return
            }
            hasMoved = true
        }
        val direction = when {
            deltaY < 0 && canPullToNext -> ChapterTransitionDirection.NEXT
            deltaY > 0 && canPullToPrevious -> ChapterTransitionDirection.PREVIOUS
            else -> null
        }
        pull = direction
            ?.takeIf { distance >= hintDistancePx }
            ?.let { ChapterPull(it, isReady = distance >= triggerDistancePx) }
    }

    /**
     * Kết thúc lần chạm.
     *
     * @return Hướng cần chuyển chương, hoặc `null` nếu chưa kéo đủ xa.
     */
    fun onUp(): ChapterTransitionDirection? {
        val released = pull?.takeIf { it.isReady }?.direction
        cancel()
        return released
    }

    /** Bỏ lần kéo đang theo dõi, dùng khi chạm nhiều ngón hoặc cử chỉ bị giành mất. */
    fun cancel() {
        canPullToNext = false
        canPullToPrevious = false
        hasMoved = false
        pull = null
    }
}
