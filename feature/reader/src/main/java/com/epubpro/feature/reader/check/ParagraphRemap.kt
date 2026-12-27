package com.epubpro.feature.reader.check

import com.epubpro.core.reader.tts.EpubParagraphPosition

/**
 * Ánh xạ vị trí khi nội dung một chương được thay: đoạn còn nguyên chữ thì theo đúng đoạn đó, đoạn đã sửa thì theo
 * khoảng cách tới đoạn còn nguyên gần nhất phía trước.
 *
 * @param old Chữ từng đoạn của bản cũ.
 * @param new Chữ từng đoạn của bản mới.
 */
internal class ParagraphRemap(old: List<String>, private val new: List<String>) {
    private val targets: IntArray
    private val isExact: BooleanArray

    init {
        val places = HashMap<String, MutableList<Int>>()
        new.forEachIndexed { index, text -> places.getOrPut(text.trim()) { ArrayList() } += index }
        targets = IntArray(old.size)
        isExact = BooleanArray(old.size)
        var shift = 0
        old.forEachIndexed { index, text ->
            val expected = index + shift
            // Câu ngắn lặp lại nhiều lần nên chọn chỗ gần vị trí dự kiến nhất.
            val match = places[text.trim()]?.minByOrNull { kotlin.math.abs(it - expected) }
            isExact[index] = match != null
            targets[index] = match ?: expected.coerceIn(0, maxOf(0, new.lastIndex))
            if (match != null) shift = match - index
        }
    }

    /**
     * Đổi một vị trí của bản cũ sang bản mới.
     *
     * @param position Vị trí cũ.
     * @return Vị trí mới; đoạn đã sửa thì về đầu đoạn tương ứng.
     */
    fun map(position: EpubParagraphPosition): EpubParagraphPosition {
        val target = targets.getOrNull(position.index)
            ?: return EpubParagraphPosition(position.index.coerceIn(0, maxOf(0, new.lastIndex)), 0f)
        return EpubParagraphPosition(target, if (isExact[position.index]) position.fraction else 0f)
    }

    /**
     * Đổi một locator đã lưu.
     *
     * @param locator Chuỗi `epubpro:paragraph:N@F`.
     * @return Locator mới, hoặc chính [locator] khi không phải dạng đoạn.
     */
    fun map(locator: String): String {
        val mapped = EpubParagraphPosition.fromLocator(locator)?.let(::map) ?: return locator
        return "epubpro:paragraph:${mapped.index}" + if (mapped.fraction > 0f) "@${mapped.fraction}" else ""
    }
}
