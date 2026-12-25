package com.epubpro.feature.reader

import kotlin.math.ceil

/**
 * Trang đang đọc, đủ để biết khi nào người đọc lật sang trang kế.
 *
 * @property chapterIndex Chương đang đọc, tính từ 0.
 * @property page Trang trong chương, tính từ 1.
 * @property totalPages Tổng số trang của chương, [UNKNOWN_TOTAL_PAGES] khi chưa đo xong.
 * @property isListening `true` khi giọng đọc đang tự lật trang, lúc đó thời gian ở mỗi trang không nói lên tốc độ đọc.
 * @property autoCharactersPerMinute Tốc độ tự cuộn (ký tự mỗi phút) khi đang bật; `null` khi người đọc tự lật trang.
 */
internal data class ReadingPage(
    val chapterIndex: Int,
    val page: Int,
    val totalPages: Int,
    val isListening: Boolean,
    val autoCharactersPerMinute: Int? = null
)

/**
 * Ước lượng tốc độ đọc từ thời gian dừng ở mỗi trang, để cho biết còn bao lâu thì hết chương.
 *
 * @param charactersPerMinute Tốc độ đã biết từ các lần đọc trước.
 */
internal class ReadingPaceTracker(charactersPerMinute: Float) {
    /** Tốc độ hiện tại, tính bằng ký tự mỗi phút. */
    var charactersPerMinute: Float =
        charactersPerMinute.takeIf { it in PLAUSIBLE_PACE } ?: DEFAULT_CHARACTERS_PER_MINUTE
        private set

    private var current: ReadingPage? = null
    private var currentSinceMs = 0L

    /**
     * Ghi nhận trang đang hiện và học thêm tốc độ nếu người đọc vừa lật tới đúng một trang. Lướt nhanh, để máy đó hay
     * nhảy trang đều bị bỏ qua.
     *
     * @param page Trang đang hiện.
     * @param chapterCharacters Số ký tự đọc được của chương.
     * @param nowMs Giờ hiện tại theo đồng hồ chỉ tăng.
     * @return `true` nếu tốc độ vừa thay đổi.
     */
    fun onPage(page: ReadingPage, chapterCharacters: Int, nowMs: Long): Boolean {
        val previous = current
        if (previous == page) return false
        val minutes = (nowMs - currentSinceMs) / 60_000f
        current = page
        currentSinceMs = nowMs
        if (previous == null || page.isListening || page.autoCharactersPerMinute != null) return false
        if (previous.copy(page = previous.page + 1) != page) return false
        val pace = chapterCharacters.toFloat() / page.totalPages / minutes
        if (pace !in PLAUSIBLE_PACE) return false
        charactersPerMinute += (pace - charactersPerMinute) * LEARNING_RATE
        return true
    }

    /** Quên trang đang hiện khi người đọc rời app, để thời gian vắng mặt không tính là đang đọc. */
    fun leave() {
        current = null
    }

    /**
     * Ước lượng thời gian đọc từ đầu trang đang hiện tới hết chương.
     *
     * @param page Trang đang hiện.
     * @param chapterCharacters Số ký tự đọc được của chương.
     * @return Số phút làm tròn lên, hoặc `null` khi chưa đo xong trang, chương không có chữ hoặc đang nghe.
     */
    fun minutesLeft(page: ReadingPage, chapterCharacters: Int): Int? {
        if (page.isListening || page.totalPages <= UNKNOWN_TOTAL_PAGES || chapterCharacters == 0) return null
        val partLeft = (page.totalPages - page.page + 1).toFloat() / page.totalPages
        val pace = page.autoCharactersPerMinute?.toFloat() ?: charactersPerMinute
        return ceil(chapterCharacters * partLeft / pace).toInt().coerceAtLeast(1)
    }

    private companion object {
        /** Khoảng 250 tiếng mỗi phút, mức đọc thầm tiếng Việt thông thường. */
        const val DEFAULT_CHARACTERS_PER_MINUTE = 1_100f
        const val LEARNING_RATE = 0.15f
        val PLAUSIBLE_PACE = 200f..4_000f
    }
}

/**
 * Đếm ký tự người đọc nhìn thấy trong HTML của chương; mỗi khoảng trắng liền nhau tính là một.
 *
 * @param html HTML đang hiển thị.
 * @return Số ký tự, không gồm thẻ, `head`, `style` và `script`.
 */
internal fun countReadableCharacters(html: String): Int {
    var count = 0
    var index = 0
    var isAfterSpace = true
    while (index < html.length) {
        val character = html[index]
        when {
            character == '<' -> {
                val hidden = HIDDEN_ELEMENTS.firstOrNull { name ->
                    html.startsWith(name, index + 1, ignoreCase = true) &&
                        html.getOrNull(index + 1 + name.length)?.isLetterOrDigit() == false
                }
                val closing = hidden?.let { html.indexOf("</$it", index, ignoreCase = true) } ?: -1
                val end = html.indexOf('>', maxOf(index, closing))
                if (end < 0) return count
                index = end
            }
            !character.isWhitespace() -> {
                count++
                isAfterSpace = false
            }
            !isAfterSpace -> {
                count++
                isAfterSpace = true
            }
        }
        index++
    }
    return count
}

private val HIDDEN_ELEMENTS = listOf("head", "style", "script")
