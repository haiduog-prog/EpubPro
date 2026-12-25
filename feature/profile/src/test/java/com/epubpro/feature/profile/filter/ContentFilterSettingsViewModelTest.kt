package com.epubpro.feature.profile.filter

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.ReaderPreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

@OptIn(ExperimentalCoroutinesApi::class)
class ContentFilterSettingsViewModelTest {

    private lateinit var preferencesManager: ReaderPreferencesManager

    /** Tạo bộ nhớ riêng và điều phối coroutine trên luồng kiểm thử. */
    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val prefs = InMemorySharedPreferences()
        val context = mock<Context> {
            on { getSharedPreferences(any(), any()) } doReturn prefs
        }
        preferencesManager = ReaderPreferencesManager(context)
    }

    /** Khôi phục Main dispatcher để tránh ảnh hưởng ca kiểm thử khác. */
    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** Kiểm tra quy tắc mới bật bộ lọc trong cả dữ liệu đã lưu và trạng thái màn hình. */
    @Test
    fun onAddRule_turnsOnMasterFilterSoNewRuleTakesEffect() {
        assertFalse(preferencesManager.getFilterPreferences().isFilterEnabled)
        val viewModel = ContentFilterSettingsViewModel(preferencesManager, mock())

        viewModel.onPatternInputChanged("hạc")
        viewModel.onReplacementInputChanged("sếu")
        viewModel.onAddRule()

        val saved = preferencesManager.getFilterPreferences()
        assertTrue(saved.isFilterEnabled)
        assertEquals(listOf("hạc"), saved.rules.map { it.pattern })
        assertEquals("sếu", saved.rules.single().replacement)
        assertTrue(viewModel.uiState.value.preferences.isFilterEnabled)
    }

    /** Đảm bảo mẫu trống không thay đổi cấu hình lọc. */
    @Test
    fun onAddRule_blankPattern_keepsMasterFilterOff() {
        val context = mock<Context> {
            on { getString(R.string.content_filter_empty_pattern) } doReturn "Từ khóa trống"
        }
        val viewModel = ContentFilterSettingsViewModel(preferencesManager, context)

        viewModel.onPatternInputChanged("   ")
        viewModel.onAddRule()

        val saved = preferencesManager.getFilterPreferences()
        assertFalse(saved.isFilterEnabled)
        assertTrue(saved.rules.isEmpty())
        assertEquals("Từ khóa trống", viewModel.uiState.value.errorMessage)
    }

    /**
     * SharedPreferences lưu trong bộ nhớ, đủ cho [ReaderPreferencesManager] đọc/ghi trong unit test JVM.
     */
    private class InMemorySharedPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            values[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun edit(): SharedPreferences.Editor = Editor()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class Editor : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending[key] = REMOVED }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) values.clear()
                pending.forEach { (key, value) -> if (value === REMOVED) values.remove(key) else values[key] = value }
                pending.clear()
            }
        }

        private companion object {
            val REMOVED = Any()
        }
    }
}
