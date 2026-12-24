package com.epubpro.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Cặp bảng màu sáng/tối của một màu chủ đạo, có thể là bộ dựng sẵn hoặc sinh từ màu người dùng tự chọn.
 *
 * @param lightColorScheme Bảng màu nền sáng.
 * @param darkColorScheme Bảng màu nền tối.
 */
@Immutable
class EpubProAccentColors(
    val lightColorScheme: ColorScheme,
    val darkColorScheme: ColorScheme
)

/**
 * Các bộ màu nhận diện được chọn sẵn cho ứng dụng, lưu theo tên khớp với `AppAccentTheme` ở tầng domain.
 * Tách riêng enum tại `core:designsystem` để không tạo thêm phụ thuộc Gradle vào `:domain`.
 */
enum class EpubProAccentPalette(
    val lightColorScheme: ColorScheme,
    val darkColorScheme: ColorScheme,
    val previewSwatches: List<Color>
) {
    /** Đen–nâu nhẹ trên nền trắng ngà ấm (kiểu Kindle / Sách giấy). */
    WARM_PAPER(
        lightColorScheme = WarmPaperLightColorScheme,
        darkColorScheme = WarmPaperDarkColorScheme,
        previewSwatches = listOf(
            Color(0xFF2B2623),
            Color(0xFF5C554F),
            Color(0xFFEFECE6),
            Color(0xFFF9F8F5),
            Color(0xFF12100E)
        )
    ),

    /** Đen mực trung tính trên nền trắng dịu (kiểu Apple Books / Medium). */
    PURE_INK(
        lightColorScheme = PureInkLightColorScheme,
        darkColorScheme = PureInkDarkColorScheme,
        previewSwatches = listOf(
            Color(0xFF18181B),
            Color(0xFF52525B),
            Color(0xFFEFEFF1),
            Color(0xFFFAFAFA),
            Color(0xFF101012)
        )
    ),

    /** Xám chì sắc sảo pha ánh lạnh nhẹ (kiểu Notion / Linear). */
    CRISP_GRAPHITE(
        lightColorScheme = CrispGraphiteLightColorScheme,
        darkColorScheme = CrispGraphiteDarkColorScheme,
        previewSwatches = listOf(
            Color(0xFF1E242B),
            Color(0xFF525C68),
            Color(0xFFECEFF3),
            Color(0xFFF8F9FA),
            Color(0xFF0F1216)
        )
    ),

    /**
     * Tông cam đất cổ điển, gốc [TerracottaSeed] (#D97757), đủ slot M3 để không rò màu tím mặc định.
     * Màu chính bản sáng là [PrimaryLight], đậm hơn màu gốc để chữ đủ tương phản; bản tối giữ nguyên.
     */
    TERRACOTTA(
        lightColorScheme = TerracottaLightColorScheme,
        darkColorScheme = TerracottaDarkColorScheme,
        previewSwatches = listOf(
            PrimaryLight,
            Color(0xFF7B6359),
            Color(0xFFFFF7F2),
            Color(0xFFFCF9F8),
            Color(0xFF141110)
        )
    );

    /** Cặp bảng màu của bộ này; tạo một lần nên mỗi lần đọc trả về cùng một instance. */
    val colors: EpubProAccentColors = EpubProAccentColors(
        lightColorScheme = lightColorScheme.withInverseOf(darkColorScheme),
        darkColorScheme = darkColorScheme.withInverseOf(lightColorScheme)
    )

    companion object {
        /**
         * Ánh xạ tên enum từ tầng domain sang [EpubProAccentPalette], trả về [WARM_PAPER] nếu không khớp.
         *
         * @param name Tên enum cần ánh xạ.
         * @return Bộ màu tương ứng.
         */
        fun fromName(name: String?): EpubProAccentPalette =
            entries.firstOrNull { it.name == name } ?: WARM_PAPER
    }
}

/**
 * Đặt màu cho thanh thông báo (snackbar) theo bảng màu ở chế độ sáng/tối ngược lại, thay cho màu tím mặc định của
 * Material.
 *
 * @receiver Bảng màu cần hoàn thiện.
 * @param opposite Bảng màu cùng bộ ở chế độ ngược lại.
 * @return Bảng màu có đủ các màu `inverse*`.
 */
private fun ColorScheme.withInverseOf(opposite: ColorScheme): ColorScheme = copy(
    inverseSurface = opposite.surfaceContainerHigh,
    inverseOnSurface = opposite.onSurface,
    inversePrimary = opposite.primary
)

// --- Warm Paper Ink (Mặc định) ---
private val WarmPaperLightColorScheme = lightColorScheme(
    primary = Color(0xFF2B2623),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEFECE6),
    onPrimaryContainer = Color(0xFF2B2623),
    secondary = Color(0xFF5C554F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF1EEE9),
    onSecondaryContainer = Color(0xFF332E2A),
    tertiary = Color(0xFF4A433D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE8E3DC),
    onTertiaryContainer = Color(0xFF2B2623),
    background = Color(0xFFF9F8F5),
    onBackground = Color(0xFF1F1B18),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1F1B18),
    surfaceVariant = Color(0xFFF1EFEA),
    onSurfaceVariant = Color(0xFF5E5750),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F3EE),
    surfaceContainer = Color(0xFFF1EFEA),
    surfaceContainerHigh = Color(0xFFEBE8E2),
    surfaceContainerHighest = Color(0xFFE4E0D9),
    outline = Color(0xFF9E968E),
    outlineVariant = Color(0xFFE3DFD7)
)

private val WarmPaperDarkColorScheme = darkColorScheme(
    primary = Color(0xFFF2EDE6),
    onPrimary = Color(0xFF1B1816),
    primaryContainer = Color(0xFF322C28),
    onPrimaryContainer = Color(0xFFF2EDE6),
    secondary = Color(0xFFB2AAA2),
    onSecondary = Color(0xFF221E1B),
    secondaryContainer = Color(0xFF292421),
    onSecondaryContainer = Color(0xFFE8E2DA),
    tertiary = Color(0xFFD9D0C5),
    onTertiary = Color(0xFF24201C),
    tertiaryContainer = Color(0xFF38312C),
    onTertiaryContainer = Color(0xFFF2EDE6),
    background = Color(0xFF12100E),
    onBackground = Color(0xFFF2EDE6),
    surface = Color(0xFF1A1715),
    onSurface = Color(0xFFF2EDE6),
    surfaceVariant = Color(0xFF26221F),
    onSurfaceVariant = Color(0xFFA8A098),
    surfaceContainerLowest = Color(0xFF0E0C0B),
    surfaceContainerLow = Color(0xFF181513),
    surfaceContainer = Color(0xFF1E1A18),
    surfaceContainerHigh = Color(0xFF26221F),
    surfaceContainerHighest = Color(0xFF302B27),
    outline = Color(0xFF6B635B),
    outlineVariant = Color(0xFF332D29)
)

// --- Pure Ink ---
private val PureInkLightColorScheme = lightColorScheme(
    primary = Color(0xFF18181B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEFEFF1),
    onPrimaryContainer = Color(0xFF18181B),
    secondary = Color(0xFF52525B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF2F2F4),
    onSecondaryContainer = Color(0xFF27272A),
    tertiary = Color(0xFF3F3F46),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE8E8EC),
    onTertiaryContainer = Color(0xFF18181B),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF141416),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF141416),
    surfaceVariant = Color(0xFFF2F2F4),
    onSurfaceVariant = Color(0xFF52525B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F6F7),
    surfaceContainer = Color(0xFFF2F2F4),
    surfaceContainerHigh = Color(0xFFECECEF),
    surfaceContainerHighest = Color(0xFFE4E4E7),
    outline = Color(0xFF9F9FA6),
    outlineVariant = Color(0xFFE4E4E7)
)

private val PureInkDarkColorScheme = darkColorScheme(
    primary = Color(0xFFF4F4F5),
    onPrimary = Color(0xFF141416),
    primaryContainer = Color(0xFF2B2B30),
    onPrimaryContainer = Color(0xFFF4F4F5),
    secondary = Color(0xFFA1A1AA),
    onSecondary = Color(0xFF1B1B1F),
    secondaryContainer = Color(0xFF232327),
    onSecondaryContainer = Color(0xFFE4E4E7),
    tertiary = Color(0xFFD4D4D8),
    onTertiary = Color(0xFF1D1D21),
    tertiaryContainer = Color(0xFF303036),
    onTertiaryContainer = Color(0xFFF4F4F5),
    background = Color(0xFF101012),
    onBackground = Color(0xFFF4F4F5),
    surface = Color(0xFF18181B),
    onSurface = Color(0xFFF4F4F5),
    surfaceVariant = Color(0xFF232327),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF0C0C0E),
    surfaceContainerLow = Color(0xFF161619),
    surfaceContainer = Color(0xFF1C1C20),
    surfaceContainerHigh = Color(0xFF232327),
    surfaceContainerHighest = Color(0xFF2C2C32),
    outline = Color(0xFF63636B),
    outlineVariant = Color(0xFF2E2E33)
)

// --- Crisp Graphite ---
private val CrispGraphiteLightColorScheme = lightColorScheme(
    primary = Color(0xFF1E242B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFECEFF3),
    onPrimaryContainer = Color(0xFF1E242B),
    secondary = Color(0xFF525C68),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF0F2F5),
    onSecondaryContainer = Color(0xFF262D36),
    tertiary = Color(0xFF3B444F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE5E9EE),
    onTertiaryContainer = Color(0xFF1E242B),
    background = Color(0xFFF8F9FA),
    onBackground = Color(0xFF15191E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF15191E),
    surfaceVariant = Color(0xFFEFF1F4),
    onSurfaceVariant = Color(0xFF535D68),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F6F8),
    surfaceContainer = Color(0xFFEFF1F4),
    surfaceContainerHigh = Color(0xFFE9ECEF),
    surfaceContainerHighest = Color(0xFFE1E5EA),
    outline = Color(0xFF9AA3AD),
    outlineVariant = Color(0xFFE1E5EA)
)

private val CrispGraphiteDarkColorScheme = darkColorScheme(
    primary = Color(0xFFF1F4F8),
    onPrimary = Color(0xFF13171C),
    primaryContainer = Color(0xFF293038),
    onPrimaryContainer = Color(0xFFF1F4F8),
    secondary = Color(0xFF9CA6B2),
    onSecondary = Color(0xFF181D23),
    secondaryContainer = Color(0xFF21272E),
    onSecondaryContainer = Color(0xFFE1E6EC),
    tertiary = Color(0xFFCDD4DD),
    onTertiary = Color(0xFF1B2027),
    tertiaryContainer = Color(0xFF2E3640),
    onTertiaryContainer = Color(0xFFF1F4F8),
    background = Color(0xFF0F1216),
    onBackground = Color(0xFFF1F4F8),
    surface = Color(0xFF161B21),
    onSurface = Color(0xFFF1F4F8),
    surfaceVariant = Color(0xFF222830),
    onSurfaceVariant = Color(0xFF98A2AE),
    surfaceContainerLowest = Color(0xFF0B0E11),
    surfaceContainerLow = Color(0xFF14181E),
    surfaceContainer = Color(0xFF1B2128),
    surfaceContainerHigh = Color(0xFF222830),
    surfaceContainerHighest = Color(0xFF2B323C),
    outline = Color(0xFF5E6874),
    outlineVariant = Color(0xFF2C333D)
)

// --- Terracotta (Cam đất cũ) ---
/** Màu gốc của bộ Cam đất; dùng để sinh [PrimaryLight], không dùng trực tiếp làm nền chữ trắng. */
val TerracottaSeed = Color(0xFFD97757)

// Bằng seedColorScheme(TerracottaSeed, false).primary; ghi literal để nạp enum không cần android.graphics.
val PrimaryLight = Color(0xFF99462A)
val OnPrimaryLight = Color(0xFFFFFFFF)
val PrimaryContainerLight = Color(0xFFFFF7F2)
val OnPrimaryContainerLight = Color(0xFFB55638)
val BackgroundLight = Color(0xFFFCF9F8)
val SurfaceLight = Color(0xFFFFFFFF)
val OnSurfaceLight = Color(0xFF211C1A)
val SurfaceVariantLight = Color(0xFFF6F1EE)
val OnSurfaceVariantLight = Color(0xFF5C4F4A)

val PrimaryDark = Color(0xFFE88A6A)
val OnPrimaryDark = Color(0xFF26140E)
val PrimaryContainerDark = Color(0xFF5A3125)
val OnPrimaryContainerDark = Color(0xFFFFECE5)
val BackgroundDark = Color(0xFF141110)
val SurfaceDark = Color(0xFF1E1A18)
val OnSurfaceDark = Color(0xFFECE4E0)
val SurfaceVariantDark = Color(0xFF2D2724)
val OnSurfaceVariantDark = Color(0xFFB2A49E)

private val TerracottaLightColorScheme = lightColorScheme(
    primary = PrimaryLight,
    onPrimary = OnPrimaryLight,
    primaryContainer = PrimaryContainerLight,
    onPrimaryContainer = OnPrimaryContainerLight,
    secondary = Color(0xFF7B6359),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF2E8E4),
    onSecondaryContainer = Color(0xFF3A2B25),
    tertiary = Color(0xFF8C6D46),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF7EFE4),
    onTertiaryContainer = Color(0xFF3C2B14),
    background = BackgroundLight,
    onBackground = OnSurfaceLight,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = OnSurfaceVariantLight,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAF5F2),
    surfaceContainer = Color(0xFFF6F1EE),
    surfaceContainerHigh = Color(0xFFF0EAE6),
    surfaceContainerHighest = Color(0xFFE9E2DD),
    outline = Color(0xFFA89A94),
    outlineVariant = Color(0xFFE6DDD8)
)

private val TerracottaDarkColorScheme = darkColorScheme(
    primary = PrimaryDark,
    onPrimary = OnPrimaryDark,
    primaryContainer = PrimaryContainerDark,
    onPrimaryContainer = OnPrimaryContainerDark,
    secondary = Color(0xFFCBB8B0),
    onSecondary = Color(0xFF2E221D),
    secondaryContainer = Color(0xFF3B302C),
    onSecondaryContainer = Color(0xFFF0E4DF),
    tertiary = Color(0xFFD8BE99),
    onTertiary = Color(0xFF332612),
    tertiaryContainer = Color(0xFF473720),
    onTertiaryContainer = Color(0xFFF8EBD7),
    background = BackgroundDark,
    onBackground = OnSurfaceDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = OnSurfaceVariantDark,
    surfaceContainerLowest = Color(0xFF0F0D0C),
    surfaceContainerLow = Color(0xFF1A1615),
    surfaceContainer = Color(0xFF211C1A),
    surfaceContainerHigh = Color(0xFF2B2522),
    surfaceContainerHighest = Color(0xFF352E2A),
    outline = Color(0xFF70645E),
    outlineVariant = Color(0xFF3B332F)
)

val SepiaBackground = Color(0xFFFBF0D9)
val SepiaSurface = Color(0xFFF3E5AB)
val SepiaOnSurface = Color(0xFF4A3B32)
val SepiaPrimary = Color(0xFF4A3B32)

val SepiaColorScheme = lightColorScheme(
    primary = SepiaPrimary,
    onPrimary = Color.White,
    primaryContainer = SepiaSurface,
    onPrimaryContainer = SepiaOnSurface,
    secondary = Color(0xFF6B584A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEFE3C8),
    onSecondaryContainer = SepiaOnSurface,
    background = SepiaBackground,
    onBackground = SepiaOnSurface,
    surface = SepiaSurface,
    onSurface = SepiaOnSurface,
    surfaceVariant = SepiaSurface,
    onSurfaceVariant = SepiaOnSurface,
    outlineVariant = Color(0xFFDECFA9)
)

/** Tên chủ đề tự chọn, khớp với `AppAccentTheme.CUSTOM` ở tầng domain. */
private const val CUSTOM_ACCENT_NAME = "CUSTOM"

/** Bảng màu tự chọn sinh gần nhất, để lúc mở app và các cửa sổ nổi không phải tính lại cùng một màu. */
@Volatile
private var lastCustomAccentColors: Pair<Int, EpubProAccentColors>? = null

/**
 * Lấy cặp bảng màu ứng với chủ đề màu đang lưu trong cài đặt.
 *
 * @param accentName Tên enum chủ đề màu ở tầng domain.
 * @param customSeedArgb Màu gốc người dùng tự chọn, chỉ dùng khi [accentName] là `CUSTOM`.
 * @return Bảng màu sinh từ màu gốc nếu là `CUSTOM`; còn lại là instance sẵn của [EpubProAccentPalette],
 *         tên lạ rơi về [EpubProAccentPalette.WARM_PAPER].
 */
fun resolveAccentColors(accentName: String, customSeedArgb: Int): EpubProAccentColors =
    if (accentName == CUSTOM_ACCENT_NAME) {
        lastCustomAccentColors?.takeIf { it.first == customSeedArgb }?.second ?: run {
            val seed = Color(customSeedArgb)
            EpubProAccentColors(
                lightColorScheme = seedColorScheme(seed, darkTheme = false),
                darkColorScheme = seedColorScheme(seed, darkTheme = true)
            ).also { lastCustomAccentColors = customSeedArgb to it }
        }
    } else {
        EpubProAccentPalette.fromName(accentName).colors
    }

/**
 * Bộ màu nhận diện của [EpubProTheme] đang bao ngoài, cho các màn cần dựng scheme sáng/tối
 * riêng (trang đọc, trình đọc truyện nền đen) mà vẫn giữ đúng màu chủ đạo người dùng chọn.
 */
val LocalEpubProAccentColors = staticCompositionLocalOf { EpubProAccentPalette.WARM_PAPER.colors }

/**
 * Chủ đề Material 3 cho toàn bộ ứng dụng EpubPro, hỗ trợ đổi màu chủ đạo và chế độ sáng/tối ngay trong runtime.
 *
 * @param darkTheme `true` khi hiển thị nền tối.
 * @param sepiaTheme `true` khi ép dùng bảng màu Sepia.
 * @param accentColors Cặp bảng màu nhận diện đang chọn (mặc định của [EpubProAccentPalette.WARM_PAPER]).
 * @param content Nội dung Compose bên trong theme.
 */
@Composable
fun EpubProTheme(
    darkTheme: Boolean = false,
    sepiaTheme: Boolean = false,
    accentColors: EpubProAccentColors = EpubProAccentPalette.WARM_PAPER.colors,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        sepiaTheme -> SepiaColorScheme
        darkTheme -> accentColors.darkColorScheme
        else -> accentColors.lightColorScheme
    }

    CompositionLocalProvider(LocalEpubProAccentColors provides accentColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
