package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.domain.model.LibrarySort
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Lưu cách người dùng muốn xem kệ sách, giữ nguyên qua các lần mở app. */
@Singleton
class LibraryPreferencesStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("library_prefs", Context.MODE_PRIVATE)
    private val _sort = MutableStateFlow(readSort())

    /** Thứ tự xếp sách đang dùng. */
    val sort: StateFlow<LibrarySort> = _sort.asStateFlow()

    /**
     * Đổi thứ tự xếp sách.
     *
     * @param sort Thứ tự mới.
     */
    fun setSort(sort: LibrarySort) {
        prefs.edit().putString(KEY_SORT, sort.name).apply()
        _sort.value = sort
    }

    /**
     * Đọc thứ tự đã lưu.
     *
     * @return Thứ tự đã lưu; chưa có hoặc không nhận ra thì xếp theo lần đọc gần nhất.
     */
    private fun readSort(): LibrarySort =
        LibrarySort.entries.firstOrNull { it.name == prefs.getString(KEY_SORT, null) } ?: LibrarySort.RECENTLY_READ

    private companion object {
        const val KEY_SORT = "sort"
    }
}
