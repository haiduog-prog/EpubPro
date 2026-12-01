package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.core.webnovel.WebNovelUrls
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ghi nhớ nhịp tải phù hợp của từng trang truyện: trang báo quá tải (`429`) được tải chậm lại, trang chỉ đọc được
 * bằng trình duyệt thật thì không gọi ngầm nữa trong một thời gian.
 */
@Singleton
class WebNovelSitePaceStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("web_novel_site_pace", Context.MODE_PRIVATE)

    /**
     * Khoảng nghỉ giữa hai lần tải trang của site.
     *
     * @param url URL bất kỳ của site.
     * @return Mili giây.
     */
    fun delayMs(url: String): Long = prefs.getLong(key(DELAY_PREFIX, url), MIN_DELAY_MS).coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)

    /**
     * Site đang hạn chế tốc độ nên chỉ nên tải trước vài chương.
     *
     * @param url URL bất kỳ của site.
     * @return true nếu đã từng báo quá tải và chưa hồi phục.
     */
    fun isStrict(url: String): Boolean = delayMs(url) >= STRICT_DELAY_MS

    /**
     * Ghi nhận site vừa báo quá tải: nghỉ lâu gấp đôi ở các lần sau.
     *
     * @param url URL bất kỳ của site.
     */
    fun onRateLimited(url: String) = saveDelay(url, maxOf(delayMs(url) * 2, STRICT_DELAY_MS))

    /**
     * Ghi nhận một lượt tải trót lọt: rút dần khoảng nghỉ về mức bình thường.
     *
     * @param url URL bất kỳ của site.
     */
    fun onSuccess(url: String) {
        val current = delayMs(url)
        if (current > MIN_DELAY_MS) saveDelay(url, (current * 4 / 5).coerceAtLeast(MIN_DELAY_MS))
    }

    /**
     * Site chỉ trả nội dung cho trình duyệt thật nên không gọi ngầm.
     *
     * @param url URL bất kỳ của site.
     * @param now Thời điểm hiện tại (mili giây).
     * @return true nếu đã ghi nhận trong vòng một ngày.
     */
    fun needsBrowser(url: String, now: Long = System.currentTimeMillis()): Boolean =
        now - prefs.getLong(key(BROWSER_PREFIX, url), 0L) in 0 until BROWSER_MEMORY_MS

    /**
     * Ghi nhận site chỉ đọc được bằng trình duyệt thật.
     *
     * @param url URL bất kỳ của site.
     * @param now Thời điểm hiện tại (mili giây).
     */
    fun markNeedsBrowser(url: String, now: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(key(BROWSER_PREFIX, url), now).apply()
    }

    /**
     * Ghi khoảng nghỉ của site.
     *
     * @param url URL bất kỳ của site.
     * @param delayMs Khoảng nghỉ.
     */
    private fun saveDelay(url: String, delayMs: Long) {
        prefs.edit().putLong(key(DELAY_PREFIX, url), delayMs.coerceAtMost(MAX_DELAY_MS)).apply()
    }

    /**
     * Khóa lưu trữ theo tên miền.
     *
     * @param prefix Loại dữ liệu.
     * @param url URL bất kỳ của site.
     * @return Khóa SharedPreferences.
     */
    private fun key(prefix: String, url: String): String = prefix + WebNovelUrls.siteOf(url).orEmpty()

    private companion object {
        const val DELAY_PREFIX = "delay_"
        const val BROWSER_PREFIX = "browser_"
        const val MIN_DELAY_MS = 800L
        const val STRICT_DELAY_MS = 2_500L
        const val MAX_DELAY_MS = 10_000L
        const val BROWSER_MEMORY_MS = 24L * 60L * 60L * 1000L
    }
}
