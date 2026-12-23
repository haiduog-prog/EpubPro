package com.epubpro.feature.profile

import android.content.Context
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.domain.model.AppAccentTheme
import com.epubpro.domain.model.AppThemeMode
import com.epubpro.domain.model.ReaderSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

class ReadingDefaultsViewModelTest {

    /** Đặt lại mặc định không được xoá giao diện app và tuỳ chọn tự mở sách. */
    @Test
    fun resetToDefault_keepsAppAppearanceAndAutoResume() {
        val prefs = InMemorySharedPreferences()
        val context = mock<Context> {
            on { getSharedPreferences(any(), any()) } doReturn prefs
        }
        val preferencesManager = ReaderPreferencesManager(context)
        preferencesManager.updateSettings {
            it.copy(
                fontSizeSp = 26f,
                appAccentTheme = AppAccentTheme.TERRACOTTA,
                appThemeMode = AppThemeMode.DARK,
                appCustomAccentArgb = 0xFF336699.toInt(),
                autoResumeLastBookOnStartup = true
            )
        }

        ReadingDefaultsViewModel(preferencesManager, mock()).resetToDefault()

        val saved = preferencesManager.getSettings()
        assertEquals(AppAccentTheme.TERRACOTTA, saved.appAccentTheme)
        assertEquals(AppThemeMode.DARK, saved.appThemeMode)
        assertEquals(0xFF336699.toInt(), saved.appCustomAccentArgb)
        assertTrue(saved.autoResumeLastBookOnStartup)
        assertEquals(ReaderSettings().fontSizeSp, saved.fontSizeSp, 0f)
    }
}
