package com.epubpro.domain.model

/**
 * Cặp màu nền và chữ của trang đọc, là nguồn duy nhất cho CSS trang đọc, nền màn đọc và các ô chọn nền.
 *
 * @property backgroundArgb Màu nền trang (ARGB, đục).
 * @property textArgb Màu chữ trang (ARGB, đục).
 */
data class ReaderPageColors(
    val backgroundArgb: Int,
    val textArgb: Int
)

/**
 * Lấy cặp màu nền/chữ trang đọc tương ứng với chế độ nền.
 *
 * @return [ReaderPageColors] của chế độ nền hiện tại.
 */
fun ReaderThemeMode.pageColors(): ReaderPageColors = when (this) {
    ReaderThemeMode.LIGHT -> ReaderPageColors(0xFFFFFFFF.toInt(), 0xFF0F172A.toInt())
    ReaderThemeMode.DARK -> ReaderPageColors(0xFF0F172A.toInt(), 0xFFF8FAFC.toInt())
    ReaderThemeMode.SEPIA -> ReaderPageColors(0xFFFBF0D9.toInt(), 0xFF4A3B32.toInt())
    ReaderThemeMode.PAPER -> ReaderPageColors(0xFFF5F0E8.toInt(), 0xFF3C3530.toInt())
    ReaderThemeMode.MIDNIGHT -> ReaderPageColors(0xFF000000.toInt(), 0xFFAAAAAA.toInt())
}
