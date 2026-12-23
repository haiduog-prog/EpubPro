package com.epubpro.feature.profile

import android.content.Context
import com.epubpro.core.designsystem.theme.EpubProAccentPalette
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.domain.model.AppAccentTheme
import com.epubpro.domain.model.AppThemeMode
import com.epubpro.domain.model.DEFAULT_CUSTOM_ACCENT_ARGB
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

class AppAppearanceTest {

    private val prefs = InMemorySharedPreferences()
    private val context = mock<Context> {
        on { getSharedPreferences(any(), any()) } doReturn prefs
    }

    /** Màu chủ đạo và chế độ đã lưu phải đọc lại đúng ở lần khởi tạo sau. */
    @Test
    fun appearance_isRestoredByNewPreferencesManager() {
        val manager = ReaderPreferencesManager(context)
        manager.setAppAccentTheme(AppAccentTheme.TERRACOTTA)
        manager.setAppThemeMode(AppThemeMode.DARK)

        val restored = ReaderPreferencesManager(context).getSettings()

        assertEquals(AppAccentTheme.TERRACOTTA, restored.appAccentTheme)
        assertEquals(AppThemeMode.DARK, restored.appThemeMode)
    }

    /** Giá trị lạ trong bộ nhớ quay về mặc định thay vì gây lỗi. */
    @Test
    fun appearance_unknownStoredValues_fallBackToDefaults() {
        prefs.edit()
            .putString("app_accent_theme", "NEON")
            .putString("app_theme_mode", "AMOLED")
            .apply()

        val restored = ReaderPreferencesManager(context).getSettings()

        assertEquals(AppAccentTheme.WARM_PAPER, restored.appAccentTheme)
        assertEquals(AppThemeMode.LIGHT, restored.appThemeMode)
    }

    /** Tên này được lưu trong cài đặt và so khớp ở designsystem, đổi tên là mất màu người dùng đã chọn. */
    @Test
    fun customAccentName_isStable() {
        assertEquals("CUSTOM", AppAccentTheme.CUSTOM.name)
    }

    /** Màu tự chọn lưu cùng chủ đề CUSTOM, đọc lại đúng và luôn đục. */
    @Test
    fun customAccent_isRestoredAsOpaque() {
        val manager = ReaderPreferencesManager(context)
        manager.setAppCustomAccent(0x00336699)

        assertEquals(0xFF336699.toInt(), manager.getSettings().appCustomAccentArgb)
        val restored = ReaderPreferencesManager(context).getSettings()
        assertEquals(AppAccentTheme.CUSTOM, restored.appAccentTheme)
        assertEquals(0xFF336699.toInt(), restored.appCustomAccentArgb)
    }

    /** Giá trị trong bộ nhớ thiếu alpha vẫn đọc ra màu đục. */
    @Test
    fun customAccent_storedWithoutAlpha_isReadAsOpaque() {
        prefs.edit().putInt("app_custom_accent_argb", 0x00336699).apply()

        assertEquals(0xFF336699.toInt(), ReaderPreferencesManager(context).getSettings().appCustomAccentArgb)
    }

    /** Chọn bộ màu có sẵn không xoá màu tự chọn đã lưu. */
    @Test
    fun selectingPreset_keepsCustomAccent() {
        val manager = ReaderPreferencesManager(context)
        manager.setAppCustomAccent(0xFF336699.toInt())
        manager.setAppAccentTheme(AppAccentTheme.PURE_INK)

        val restored = ReaderPreferencesManager(context).getSettings()

        assertEquals(AppAccentTheme.PURE_INK, restored.appAccentTheme)
        assertEquals(0xFF336699.toInt(), restored.appCustomAccentArgb)
    }

    /** Cài đặt cũ chưa có khoá màu tự chọn giữ nguyên bộ màu và nhận màu gốc mặc định. */
    @Test
    fun settingsWithoutCustomAccentKey_useDefaultAndKeepAccent() {
        prefs.edit().putString("app_accent_theme", "TERRACOTTA").apply()

        val restored = ReaderPreferencesManager(context).getSettings()

        assertEquals(AppAccentTheme.TERRACOTTA, restored.appAccentTheme)
        assertEquals(DEFAULT_CUSTOM_ACCENT_ARGB, restored.appCustomAccentArgb)
    }

    /** Mỗi màu chủ đạo dựng sẵn ở domain phải có bộ màu cùng tên ở design system. */
    @Test
    fun everyAccentTheme_hasPaletteWithSameName() {
        AppAccentTheme.entries.filter { it != AppAccentTheme.CUSTOM }.forEach { accent ->
            assertEquals(accent.name, EpubProAccentPalette.fromName(accent.name).name)
        }
    }
}
