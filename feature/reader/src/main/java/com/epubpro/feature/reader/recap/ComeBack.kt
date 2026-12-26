package com.epubpro.feature.reader.recap

/** Nghỉ từ chừng này ngày thì mời xem lại phần đã đọc. */
private const val COME_BACK_DAYS = 2L
private const val DAY_MILLIS = 24L * 60 * 60 * 1000

/**
 * Quyết định có hiện thẻ nhắc khi người đọc quay lại sách sau một thời gian hay không.
 *
 * @param lastReadAt Lần mở sách trước, `0` nếu chưa có.
 * @param progressUpdatedAt Lần lưu tiến độ gần nhất, `0` nếu chưa có.
 * @param now Thời điểm hiện tại.
 * @param openedAtRequestedPlace `true` khi sách được mở tới một chỗ chỉ định.
 * @param isAtBookStart `true` khi đang ở đầu sách.
 * @return Số ngày đã nghỉ, hoặc `null` khi không hiện thẻ.
 */
internal fun daysAwayForComeBack(
    lastReadAt: Long,
    progressUpdatedAt: Long,
    now: Long,
    openedAtRequestedPlace: Boolean,
    isAtBookStart: Boolean
): Int? {
    val last = maxOf(lastReadAt, progressUpdatedAt)
    if (openedAtRequestedPlace || isAtBookStart || last <= 0L) return null
    val days = (now - last) / DAY_MILLIS
    return days.takeIf { it >= COME_BACK_DAYS }?.toInt()
}
