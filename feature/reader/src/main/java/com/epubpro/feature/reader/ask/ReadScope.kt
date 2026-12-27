package com.epubpro.feature.reader.ask

import com.epubpro.domain.model.ReadChapter

/**
 * Ghép phần đã đọc đã lưu với mục lục hiện tại. File sách có thể đã được thay bằng bản khác: chương chuyển chỗ thì
 * dời theo tên, không còn nhận ra được thì bỏ, thà thiếu còn hơn coi nhầm chương chưa đọc là đã đọc.
 *
 * @param saved Phần đã đọc đã lưu.
 * @param titles Tên chương hiện tại theo vị trí.
 * @return Phần đã đọc theo vị trí chương hiện tại.
 */
internal fun alignWithChapters(saved: Map<Int, ReadChapter>, titles: List<String>): Map<Int, ReadChapter> {
    val byTitle by lazy {
        titles.withIndex().filter { it.value.isNotBlank() }.groupBy({ it.value }, { it.index })
    }
    val result = HashMap<Int, ReadChapter>()
    saved.values.forEach { chapter ->
        val index = when {
            chapter.chapterTitle.isBlank() || titles.getOrNull(chapter.chapterIndex) == chapter.chapterTitle ->
                chapter.chapterIndex
            else -> byTitle[chapter.chapterTitle]?.singleOrNull()
        }
        if (index != null && index in titles.indices) result.putIfAbsent(index, chapter.copy(chapterIndex = index))
    }
    return result
}
