package com.epubpro.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Kiểm tra bộ sinh [seedColorScheme] và độ tương phản của các bộ màu dựng sẵn. */
class SeedColorSchemeTest {

    /** Mọi cặp chữ/nền của bảng màu sinh ra phải đạt WCAG AA cho chữ thường. */
    @Test
    fun `seedColorScheme keeps text pairs readable for any seed`() {
        assertContrast(minimum = 4.5, group = "text") { s ->
            val containers = listOf(
                "surfaceContainerLowest" to s.surfaceContainerLowest,
                "surfaceContainerLow" to s.surfaceContainerLow,
                "surfaceContainer" to s.surfaceContainer,
                "surfaceContainerHigh" to s.surfaceContainerHigh,
                "surfaceContainerHighest" to s.surfaceContainerHighest
            )
            listOf(
                Pair("onPrimary/primary", s.onPrimary to s.primary),
                Pair("onPrimaryContainer/primaryContainer", s.onPrimaryContainer to s.primaryContainer),
                Pair("onSecondary/secondary", s.onSecondary to s.secondary),
                Pair("onSecondaryContainer/secondaryContainer", s.onSecondaryContainer to s.secondaryContainer),
                Pair("onTertiary/tertiary", s.onTertiary to s.tertiary),
                Pair("onTertiaryContainer/tertiaryContainer", s.onTertiaryContainer to s.tertiaryContainer),
                Pair("onBackground/background", s.onBackground to s.background),
                Pair("onSurface/surface", s.onSurface to s.surface),
                Pair("onSurfaceVariant/surfaceVariant", s.onSurfaceVariant to s.surfaceVariant),
                Pair("primary/background", s.primary to s.background),
                Pair("primary/surface", s.primary to s.surface),
                Pair("primary/surfaceVariant", s.primary to s.surfaceVariant)
            ) + containers.flatMap { (name, container) ->
                listOf(
                    "primary/$name" to (s.primary to container),
                    "onSurface/$name" to (s.onSurface to container),
                    "onSurfaceVariant/$name" to (s.onSurfaceVariant to container)
                )
            }
        }
    }

    /** Chữ và nút trên thanh thông báo phải đọc được ở mọi bộ màu dựng sẵn. */
    @Test
    fun `preset snackbars are readable`() {
        EpubProAccentPalette.entries.forEach { palette ->
            listOf(palette.colors.lightColorScheme, palette.colors.darkColorScheme).forEach { scheme ->
                listOf(scheme.inverseOnSurface, scheme.inversePrimary).forEach { text ->
                    val ratio = ColorUtils.calculateContrast(text.toArgb(), scheme.inverseSurface.toArgb())
                    assertTrue("${palette.name}: $ratio", ratio >= 4.5)
                }
            }
        }
    }

    /** Màu chính dùng làm liên kết/nhấn trên các nền trang đọc phải đọc được. */
    @Test
    fun `seedColorScheme primary is readable on reader page backgrounds`() {
        val lightPages = listOf(0xFFFFFFFF, 0xFFFBF0D9, 0xFFF5F0E8).map { Color(it) }
        val darkPages = listOf(0xFF0F172A, 0xFF000000).map { Color(it) }
        var lowest = Double.MAX_VALUE
        seeds.forEach { seed ->
            listOf(false to lightPages, true to darkPages).forEach { (dark, pages) ->
                val primary = seedColorScheme(seed, dark).primary
                pages.forEach { page ->
                    val ratio = contrast(primary, page)
                    lowest = minOf(lowest, ratio)
                    assertTrue(
                        "seed=${hex(seed)} dark=$dark primary/${hex(page)} = $ratio",
                        ratio >= 4.5
                    )
                }
            }
        }
        println("Tương phản thấp nhất [reader]: $lowest")
    }

    /** Đường viền phải thấy được trên nền theo WCAG cho thành phần giao diện (3:1). */
    @Test
    fun `seedColorScheme outline is visible on surface and background`() {
        assertContrast(minimum = 3.0, group = "outline") { s ->
            listOf(
                "outline/surface" to (s.outline to s.surface),
                "outline/background" to (s.outline to s.background)
            )
        }
    }

    /** Hằng [PrimaryLight] (ghi literal trong Theme.kt) phải khớp với giá trị bộ sinh tạo ra. */
    @Test
    fun `PrimaryLight matches generated primary of TerracottaSeed`() {
        val generated = seedColorScheme(TerracottaSeed, darkTheme = false).primary
        assertEquals("primary sinh ra = ${hex(generated)}", hex(generated), hex(PrimaryLight))
        assertEquals(PrimaryLight, EpubProAccentPalette.TERRACOTTA.previewSwatches.first())
    }

    /** Chữ trên màu chính của mọi bộ màu dựng sẵn phải đọc được ở cả hai chế độ. */
    @Test
    fun `accent palettes keep onPrimary readable`() {
        var lowest = Double.MAX_VALUE
        EpubProAccentPalette.entries.forEach { palette ->
            listOf("light" to palette.lightColorScheme, "dark" to palette.darkColorScheme)
                .forEach { (mode, scheme) ->
                    val ratio = contrast(scheme.onPrimary, scheme.primary)
                    lowest = minOf(lowest, ratio)
                    assertTrue("${palette.name} $mode onPrimary/primary = $ratio", ratio >= 4.5)
                }
        }
        println("Tương phản thấp nhất [palette]: $lowest")
    }

    /** Màu gốc xám không được tự sinh ra màu chính có sắc rõ. */
    @Test
    fun `seedColorScheme keeps gray seed neutral`() {
        listOf(Color.Black, Color.White, Color(0xFF808080)).forEach { seed ->
            listOf(false, true).forEach { dark ->
                val chroma = hct(seedColorScheme(seed, dark).primary)[1]
                assertTrue("seed=${hex(seed)} dark=$dark chroma=$chroma", chroma < 5f)
            }
        }
    }

    /** Màu gốc có sắc thì màu chính phải giữ đúng sắc đó. */
    @Test
    fun `seedColorScheme keeps hue of orange and blue seeds`() {
        listOf(TerracottaSeed, Color(0xFF1E88E5)).forEach { seed ->
            listOf(false, true).forEach { dark ->
                val difference = abs(hct(seed)[0] - hct(seedColorScheme(seed, dark).primary)[0])
                val distance = minOf(difference, 360f - difference)
                assertTrue("seed=${hex(seed)} dark=$dark lệch hue $distance", distance < 3f)
            }
        }
    }

    /** Chủ đề tự chọn phải sinh bảng màu từ đúng màu gốc cho cả sáng và tối. */
    @Test
    fun `resolveAccentColors generates custom schemes from seed`() {
        val argb = 0xFF1E88E5.toInt()
        val colors = resolveAccentColors("CUSTOM", argb)

        assertEquals(seedColorScheme(Color(argb), false).primary, colors.lightColorScheme.primary)
        assertEquals(seedColorScheme(Color(argb), true).primary, colors.darkColorScheme.primary)
    }

    /** Bộ dựng sẵn và tên lạ phải trả về đúng instance có sẵn. */
    @Test
    fun `resolveAccentColors returns the preset instance`() {
        EpubProAccentPalette.entries.forEach { palette ->
            assertSame(palette.colors, resolveAccentColors(palette.name, 0xFF1E88E5.toInt()))
        }
        assertSame(EpubProAccentPalette.WARM_PAPER.colors, resolveAccentColors("NEON", 0))
    }

    /** Sắc độ và độ đậm đi một vòng qua màu gốc thì vẫn giữ sắc. */
    @Test
    fun `accentSeedArgb keeps hue of chromatic colors`() {
        var checked = 0
        seeds.forEach { seed ->
            val (hue, chroma) = accentHueChroma(seed.toArgb())
            if (chroma < 20f) return@forEach
            val argb = accentSeedArgb(hue, chroma)
            val difference = abs(hue - accentHueChroma(argb).first)
            val distance = minOf(difference, 360f - difference)
            assertEquals(0xFF, argb ushr 24)
            assertTrue("seed=${hex(seed)} lệch hue $distance", distance < 3f)
            checked++
        }
        assertTrue("Không có màu có sắc nào để kiểm tra", checked > 0)
    }

    /** Quét vòng màu mỗi 15 độ với vài mức đậm/nhạt, kèm các màu cực trị. */
    private val seeds: List<Color> = buildList {
        for (hue in 0 until 360 step 15) {
            listOf(0.15f, 0.5f, 1f).forEach { saturation ->
                listOf(0.3f, 0.65f, 1f).forEach { value ->
                    add(Color.hsv(hue.toFloat(), saturation, value))
                }
            }
        }
        add(Color.Black)
        add(Color.White)
        add(Color(0xFF808080))
        add(Color(0xFFFFEB3B))
        add(TerracottaSeed)
    }

    /**
     * Kiểm tra tương phản tối thiểu cho các cặp màu trên mọi seed và cả hai chế độ.
     *
     * @param minimum Tỉ lệ tương phản tối thiểu.
     * @param group Tên nhóm để in giá trị thấp nhất đo được.
     * @param pairs Hàm trả về danh sách (tên cặp, (màu trước, màu nền)) của một bảng màu.
     */
    private fun assertContrast(
        minimum: Double,
        group: String,
        pairs: (ColorScheme) -> List<Pair<String, Pair<Color, Color>>>
    ) {
        var lowest = Double.MAX_VALUE
        var lowestCase = ""
        val failures = mutableListOf<String>()
        seeds.forEach { seed ->
            listOf(false, true).forEach { dark ->
                pairs(seedColorScheme(seed, dark)).forEach { (name, colors) ->
                    val ratio = contrast(colors.first, colors.second)
                    val case = "seed=${hex(seed)} dark=$dark $name = $ratio"
                    if (ratio < lowest) {
                        lowest = ratio
                        lowestCase = case
                    }
                    if (ratio < minimum) failures += case
                }
            }
        }
        println("Tương phản thấp nhất [$group]: $lowestCase")
        assertTrue(
            "${failures.size} cặp dưới $minimum:\n${failures.take(40).joinToString("\n")}",
            failures.isEmpty()
        )
    }

    /**
     * Tính tỉ lệ tương phản theo công thức WCAG.
     *
     * @param a Màu thứ nhất.
     * @param b Màu thứ hai.
     * @return Tỉ lệ từ 1 đến 21.
     */
    private fun contrast(a: Color, b: Color): Double {
        val x = a.luminance().toDouble()
        val y = b.luminance().toDouble()
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /**
     * @param color Màu cần phân tích.
     * @return Mảng (hue, chroma, tone) trong không gian HCT.
     */
    private fun hct(color: Color): FloatArray =
        FloatArray(3).also { ColorUtils.colorToM3HCT(color.toArgb(), it) }

    /**
     * @param color Màu cần in.
     * @return Chuỗi dạng `#AARRGGBB`.
     */
    private fun hex(color: Color): String = "#%08X".format(color.toArgb())
}
