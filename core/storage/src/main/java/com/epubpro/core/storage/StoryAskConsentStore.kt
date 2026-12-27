package com.epubpro.core.storage

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lưu việc người đọc cho phép gửi các đoạn truyện đã đọc cho AI khi hỏi đáp, theo từng sách. Mặc định là không.
 *
 * @param context Context ứng dụng để mở SharedPreferences.
 */
@Singleton
class StoryAskConsentStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("story_ask_consent", Context.MODE_PRIVATE)

    /**
     * @param bookId ID sách.
     * @return `true` khi người đọc đã bật AI cho phần hỏi đáp của sách này.
     */
    fun isAllowed(bookId: String): Boolean = prefs.getBoolean(bookId, false)

    /**
     * Ghi lựa chọn của người đọc.
     *
     * @param bookId ID sách.
     * @param isAllowed `true` để cho phép gửi.
     */
    fun setAllowed(bookId: String, isAllowed: Boolean) {
        prefs.edit().apply { if (isAllowed) putBoolean(bookId, true) else remove(bookId) }.apply()
    }
}
