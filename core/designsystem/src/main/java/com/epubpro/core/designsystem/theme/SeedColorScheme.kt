package com.epubpro.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils

/**
 * Sinh [ColorScheme] Material 3 từ một màu gốc bất kỳ, chuẩn bị cho việc người dùng tự chọn màu giao diện.
 *
 * Chỉ lấy sắc độ (hue) và độ đậm (chroma) của màu gốc, còn độ sáng (tone trong không gian HCT) được cố định
 * theo từng vai trò. Tương phản giữa hai màu phụ thuộc vào tone nên người dùng chọn màu nào chữ cũng đọc được.
 * Hàm thuần (không phải Composable); các màu `error*` giữ mặc định của Material.
 *
 * @param seed Màu gốc; kênh alpha bị bỏ qua (coi như màu đục).
 * @param darkTheme `true` để sinh bảng màu nền tối.
 * @return Bảng màu đầy đủ cho chế độ tương ứng.
 */
fun seedColorScheme(seed: Color, darkTheme: Boolean): ColorScheme {
    val palettes = SeedPalettes.from(seed)
    return if (darkTheme) darkSeedColorScheme(palettes) else lightSeedColorScheme(palettes)
}

/**
 * Tách sắc độ và độ đậm HCT của một màu, dùng cho bộ chọn màu.
 *
 * @param argb Màu dạng ARGB; kênh alpha bị bỏ qua.
 * @return Cặp (sắc độ tính bằng độ, độ đậm).
 */
fun accentHueChroma(argb: Int): Pair<Float, Float> {
    val hct = FloatArray(3)
    ColorUtils.colorToM3HCT(argb or OPAQUE_ALPHA, hct)
    return hct[0] to hct[1]
}

/**
 * Tạo màu gốc đục từ sắc độ và độ đậm, ở độ sáng giữa (tone 50).
 *
 * @param hue Sắc độ HCT, tính bằng độ.
 * @param chroma Độ đậm HCT mong muốn; bị thu hẹp nếu vượt gam sRGB.
 * @return Màu dạng ARGB đục.
 */
fun accentSeedArgb(hue: Float, chroma: Float): Int =
    ColorUtils.M3HCTToColor(hue, chroma, SEED_TONE) or OPAQUE_ALPHA

/** Độ sáng HCT của màu gốc do bộ chọn màu tạo ra. */
private const val SEED_TONE = 50f

/** Mặt nạ kênh alpha đục. */
private const val OPAQUE_ALPHA = 0xFF000000.toInt()

/**
 * Dải tone của một sắc độ cố định: đổi tone thì đổi độ sáng (và tương phản) nhưng vẫn giữ sắc.
 *
 * @param hue Sắc độ HCT, tính bằng độ.
 * @param chroma Độ đậm HCT mong muốn; bị thu hẹp nếu vượt gam sRGB ở tone đang lấy.
 */
private class TonalPalette(private val hue: Float, private val chroma: Float) {

    /**
     * Lấy màu của dải ở một độ sáng cho trước.
     *
     * @param tone Độ sáng HCT từ 0 (đen) đến 100 (trắng), quyết định tương phản.
     * @return Màu đục tương ứng.
     */
    fun tone(tone: Int): Color = Color(ColorUtils.M3HCTToColor(hue, chroma, tone.toFloat()))
}

/**
 * Các dải màu suy ra từ một màu gốc, cùng sắc độ nhưng khác độ đậm theo vai trò,
 * để nền gần trung tính và chỉ màu nhấn mới rực; tương phản vẫn do tone quyết định.
 *
 * @param primary Dải màu chính.
 * @param primaryContainer Dải của màu chính cho mảng nền lớn, giới hạn độ đậm để không chói.
 * @param secondary Dải màu phụ, nhạt hơn màu chính.
 * @param tertiary Dải màu bổ trợ.
 * @param neutral Dải gần xám cho nền và chữ.
 * @param neutralVariant Dải xám ngả màu cho bề mặt phụ và đường viền.
 */
private class SeedPalettes(
    val primary: TonalPalette,
    val primaryContainer: TonalPalette,
    val secondary: TonalPalette,
    val tertiary: TonalPalette,
    val neutral: TonalPalette,
    val neutralVariant: TonalPalette
) {
    companion object {
        /**
         * Tách sắc độ và độ đậm của màu gốc rồi dựng các dải theo vai trò.
         *
         * @param seed Màu gốc; alpha bị bỏ qua.
         * @return Bộ dải màu dùng chung cho cả bản sáng và tối.
         */
        fun from(seed: Color): SeedPalettes {
            val hct = FloatArray(3)
            ColorUtils.colorToM3HCT(seed.copy(alpha = 1f).toArgb(), hct)
            val hue = hct[0]
            val chroma = hct[1]
            return SeedPalettes(
                primary = TonalPalette(hue, chroma),
                primaryContainer = TonalPalette(hue, minOf(chroma, 20f)),
                secondary = TonalPalette(hue, minOf(chroma / 3f, 16f)),
                tertiary = TonalPalette(hue, minOf(chroma / 2f, 24f)),
                neutral = TonalPalette(hue, minOf(chroma / 12f, 4f)),
                neutralVariant = TonalPalette(hue, minOf(chroma / 6f, 8f))
            )
        }
    }
}

/**
 * Gán tone cho bản sáng: chữ tối (tone 10–40) trên nền sáng (tone 87–100) nên luôn đủ tương phản.
 *
 * @param p Các dải màu suy ra từ màu gốc.
 * @return Bảng màu nền sáng.
 */
private fun lightSeedColorScheme(p: SeedPalettes): ColorScheme = lightColorScheme(
    primary = p.primary.tone(40),
    onPrimary = p.primary.tone(100),
    primaryContainer = p.primaryContainer.tone(90),
    onPrimaryContainer = p.primary.tone(10),
    inversePrimary = p.primary.tone(80),
    secondary = p.secondary.tone(40),
    onSecondary = p.secondary.tone(100),
    secondaryContainer = p.secondary.tone(90),
    onSecondaryContainer = p.secondary.tone(10),
    tertiary = p.tertiary.tone(40),
    onTertiary = p.tertiary.tone(100),
    tertiaryContainer = p.tertiary.tone(90),
    onTertiaryContainer = p.tertiary.tone(10),
    background = p.neutral.tone(98),
    onBackground = p.neutral.tone(10),
    surface = p.neutral.tone(100),
    onSurface = p.neutral.tone(10),
    surfaceVariant = p.neutralVariant.tone(94),
    onSurfaceVariant = p.neutralVariant.tone(35),
    surfaceTint = p.primary.tone(40),
    inverseSurface = p.neutral.tone(20),
    inverseOnSurface = p.neutral.tone(95),
    outline = p.neutralVariant.tone(50),
    outlineVariant = p.neutralVariant.tone(88),
    surfaceBright = p.neutral.tone(98),
    surfaceDim = p.neutral.tone(87),
    surfaceContainerLowest = p.neutral.tone(100),
    surfaceContainerLow = p.neutral.tone(96),
    surfaceContainer = p.neutral.tone(94),
    surfaceContainerHigh = p.neutral.tone(92),
    surfaceContainerHighest = p.neutral.tone(90)
)

/**
 * Gán tone cho bản tối: chữ sáng (tone 75–90) trên nền tối (tone 4–30) nên luôn đủ tương phản.
 *
 * @param p Các dải màu suy ra từ màu gốc.
 * @return Bảng màu nền tối.
 */
private fun darkSeedColorScheme(p: SeedPalettes): ColorScheme = darkColorScheme(
    primary = p.primary.tone(80),
    onPrimary = p.primary.tone(20),
    primaryContainer = p.primaryContainer.tone(30),
    onPrimaryContainer = p.primary.tone(90),
    inversePrimary = p.primary.tone(40),
    secondary = p.secondary.tone(80),
    onSecondary = p.secondary.tone(20),
    secondaryContainer = p.secondary.tone(30),
    onSecondaryContainer = p.secondary.tone(90),
    tertiary = p.tertiary.tone(80),
    onTertiary = p.tertiary.tone(20),
    tertiaryContainer = p.tertiary.tone(30),
    onTertiaryContainer = p.tertiary.tone(90),
    background = p.neutral.tone(6),
    onBackground = p.neutral.tone(90),
    surface = p.neutral.tone(10),
    onSurface = p.neutral.tone(90),
    surfaceVariant = p.neutralVariant.tone(17),
    onSurfaceVariant = p.neutralVariant.tone(75),
    surfaceTint = p.primary.tone(80),
    inverseSurface = p.neutral.tone(90),
    inverseOnSurface = p.neutral.tone(20),
    outline = p.neutralVariant.tone(60),
    outlineVariant = p.neutralVariant.tone(30),
    surfaceBright = p.neutral.tone(24),
    surfaceDim = p.neutral.tone(6),
    surfaceContainerLowest = p.neutral.tone(4),
    surfaceContainerLow = p.neutral.tone(10),
    surfaceContainer = p.neutral.tone(12),
    surfaceContainerHigh = p.neutral.tone(17),
    surfaceContainerHighest = p.neutral.tone(22)
)
