package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Cách tải tiếp các chương của truyện web khi đang đọc. */
enum class WebNovelContinueMode {
    /** Chỉ tải khi người dùng bấm "Tải thêm chương". */
    MANUAL,

    /** Tự tải một đợt khi đọc gần hết các chương đã có. */
    NEAR_END,

    /** Mở truyện là tự tải tới chương mới nhất. */
    ALL
}

/**
 * Cài đặt tải truyện web.
 *
 * @property mode Cách tải tiếp chương.
 * @property batchSize Số chương mỗi đợt tải (áp dụng cho tải tay và tự tải khi gần hết).
 */
data class WebNovelPreferences(
    val mode: WebNovelContinueMode = WebNovelContinueMode.NEAR_END,
    val batchSize: Int = DEFAULT_BATCH_SIZE
) {
    companion object {
        const val DEFAULT_BATCH_SIZE = 20

        /** Các lựa chọn số chương mỗi đợt. */
        val BATCH_SIZES = listOf(10, 20, 50, 100)
    }
}

/**
 * Lưu cài đặt tải tiếp chương truyện web, dùng chung cho trình duyệt, Reader và màn hình cài đặt.
 */
@Singleton
class WebNovelPreferencesStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("web_novel_prefs", Context.MODE_PRIVATE)
    private val _preferences = MutableStateFlow(read())

    /** Cài đặt hiện tại. */
    val preferences: StateFlow<WebNovelPreferences> = _preferences.asStateFlow()

    /**
     * Chọn cách tải tiếp chương.
     *
     * @param mode Chế độ mới.
     */
    fun setMode(mode: WebNovelContinueMode) = save(_preferences.value.copy(mode = mode))

    /**
     * Chọn số chương mỗi đợt tải; giá trị ngoài [WebNovelPreferences.BATCH_SIZES] bị bỏ qua.
     *
     * @param size Số chương.
     */
    fun setBatchSize(size: Int) {
        if (size in WebNovelPreferences.BATCH_SIZES) save(_preferences.value.copy(batchSize = size))
    }

    /** Đưa cài đặt về mặc định. */
    fun reset() = save(WebNovelPreferences())

    /**
     * Ghi cài đặt và phát cho các màn hình đang theo dõi.
     *
     * @param value Cài đặt mới.
     */
    private fun save(value: WebNovelPreferences) {
        _preferences.value = value
        prefs.edit().putString(KEY_MODE, value.mode.name).putInt(KEY_BATCH_SIZE, value.batchSize).apply()
    }

    /**
     * Đọc cài đặt đã lưu, dùng mặc định cho giá trị thiếu hoặc không hợp lệ.
     *
     * @return Cài đặt.
     */
    private fun read(): WebNovelPreferences {
        val mode = prefs.getString(KEY_MODE, null)
            ?.let { name -> WebNovelContinueMode.entries.firstOrNull { it.name == name } }
            ?: WebNovelContinueMode.NEAR_END
        val batchSize = prefs.getInt(KEY_BATCH_SIZE, WebNovelPreferences.DEFAULT_BATCH_SIZE)
            .takeIf { it in WebNovelPreferences.BATCH_SIZES } ?: WebNovelPreferences.DEFAULT_BATCH_SIZE
        return WebNovelPreferences(mode, batchSize)
    }

    private companion object {
        const val KEY_MODE = "continue_mode"
        const val KEY_BATCH_SIZE = "batch_size"
    }
}
