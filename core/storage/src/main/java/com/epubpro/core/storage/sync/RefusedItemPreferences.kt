package com.epubpro.core.storage.sync

import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Nhớ các bản bị máy chủ từ chối bằng [SharedPreferences]; chỉ giữ mã băm, không giữ nội dung.
 *
 * @param prefs Nơi lưu.
 */
internal class RefusedItemPreferences(private val prefs: SharedPreferences) : RefusedItemStore {
    override fun refusedOf(ownerId: String): Set<RefusedItem> =
        prefs.getStringSet(KEY_PREFIX + ownerId, null).orEmpty().mapNotNullTo(HashSet(), ::decode)

    override fun saveRefused(ownerId: String, items: Set<RefusedItem>) = prefs.edit {
        if (items.isEmpty()) remove(KEY_PREFIX + ownerId)
        else putStringSet(KEY_PREFIX + ownerId, items.mapTo(HashSet(), ::encode))
    }

    private companion object {
        const val KEY_PREFIX = "refused_"

        /** Mã mục đứng cuối vì là phần duy nhất có thể chứa ký tự bất kỳ. */
        const val PART_COUNT = 4

        /**
         * Ghi một bản thành một dòng.
         *
         * @param item Bản bị từ chối.
         * @return Các phần cách nhau bằng `|`.
         */
        fun encode(item: RefusedItem): String =
            listOf(item.kind, item.reason.replace('|', ' '), item.valueHash, item.itemId).joinToString("|")

        /**
         * Đọc lại dòng của [encode].
         *
         * @param line Dòng đã lưu.
         * @return Bản bị từ chối, `null` khi dòng hỏng.
         */
        fun decode(line: String): RefusedItem? = line.split('|', limit = PART_COUNT)
            .takeIf { it.size == PART_COUNT }
            ?.let { (kind, reason, hash, itemId) -> RefusedItem(kind, itemId, reason, hash) }
    }
}
