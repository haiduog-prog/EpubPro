package com.epubpro.core.storage.sync

import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Nhớ các dòng sổ không chắc mốc bằng [SharedPreferences]; chỉ giữ mã băm, không giữ nội dung.
 *
 * @param prefs Nơi lưu.
 */
internal class DoubtfulItemPreferences(private val prefs: SharedPreferences) : DoubtfulItemStore {
    override fun doubtfulOf(ownerId: String): Set<DoubtfulItem>? =
        prefs.getStringSet(KEY_PREFIX + ownerId, null)?.mapNotNullTo(HashSet(), ::decode)

    override fun saveDoubtful(ownerId: String, items: Set<DoubtfulItem>) = prefs.edit {
        putStringSet(KEY_PREFIX + ownerId, items.mapTo(HashSet()) { "${it.kind}|${it.baseHash}|${it.itemId}" })
    }

    private companion object {
        const val KEY_PREFIX = "doubtful_"

        /** Mã mục đứng cuối vì là phần duy nhất có thể chứa ký tự bất kỳ. */
        const val PART_COUNT = 3

        /**
         * Đọc lại một dòng đã lưu.
         *
         * @param line Các phần cách nhau bằng `|`.
         * @return Dòng đáng ngờ, `null` khi hỏng.
         */
        fun decode(line: String): DoubtfulItem? = line.split('|', limit = PART_COUNT)
            .takeIf { it.size == PART_COUNT }
            ?.let { (kind, hash, itemId) -> DoubtfulItem(kind, itemId, hash) }
    }
}
