package com.epubpro.feature.reader

import com.epubpro.domain.model.AppAccentTheme
import com.epubpro.domain.model.ReaderEngineType
import com.epubpro.domain.model.ReaderSettings
import com.epubpro.domain.model.ReaderThemeMode
import com.epubpro.domain.model.TapZoneAction
import com.epubpro.feature.reader.webview.contentReloadKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ReaderContentReloadKeyTest {
    private companion object {
        /** Màu nhấn cố định khi chỉ kiểm tra ảnh hưởng của cài đặt. */
        val ACCENT = 0xFF2B2623.toInt()
    }

    /** Kiểm tra đổi màu nhấn thật thì khóa đổi để WebView nạp lại CSS. */
    @Test
    fun accentColorChangeReloadsChapterHtml() {
        val base = ReaderSettings()

        assertNotEquals(base.contentReloadKey(ACCENT), base.contentReloadKey(0xFF1E88E5.toInt()))
    }

    @Test
    fun runtimeOnlySettingsDoNotReloadChapterHtml() {
        val base = ReaderSettings()
        val expectedKey = base.contentReloadKey(ACCENT)
        val runtimeVariants = listOf(
            base.copy(engineType = ReaderEngineType.READIUM),
            base.copy(pageTurnSpeedMs = 450),
            base.copy(enablePageAnimation = false),
            base.copy(enableKeyboardNavigation = false),
            base.copy(enableVolumeKeyNavigation = true),
            base.copy(showStatusBar = false),
            base.copy(keepScreenOn = true),
            base.copy(tapZoneActions = List(9) { TapZoneAction.NEXT_PAGE }),
            base.copy(brightness = 0.85f),
            base.copy(brightness = 0.1f),
            base.copy(appAccentTheme = AppAccentTheme.TERRACOTTA)
        )

        runtimeVariants.forEach { settings ->
            assertEquals(expectedKey, settings.contentReloadKey(ACCENT))
        }
    }

    @Test
    fun renderingSettingsReloadChapterHtml() {
        val base = ReaderSettings()
        val expectedKey = base.contentReloadKey(ACCENT)
        val renderingVariants = listOf(
            base.copy(fontSizeSp = 22f),
            base.copy(fontFamily = "sans-serif"),
            base.copy(themeMode = ReaderThemeMode.DARK),
            base.copy(marginLeftDp = 32),
            base.copy(paragraphSpacingDp = 16),
            base.copy(isHorizontalPagination = false),
            base.copy(showScrollBar = true)
        )

        renderingVariants.forEach { settings ->
            assertNotEquals(expectedKey, settings.contentReloadKey(ACCENT))
        }
    }
}
