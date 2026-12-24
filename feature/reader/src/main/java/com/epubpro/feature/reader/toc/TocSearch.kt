package com.epubpro.feature.reader.toc

import com.epubpro.core.reader.engine.EpubChapterHeader
import com.epubpro.domain.model.ChapterNumberNormalizer

/**
 * Số chương để hiện cho người đọc: lấy số ghi trong tên chương, để sách có trang bìa hay lời mở đầu không hiện
 * lệch so với tên chương.
 *
 * @param chapters Danh sách chương theo thứ tự trong sách.
 * @param index Vị trí chương trong [chapters].
 * @return Số trong tên chương, hoặc thứ tự trong sách nếu tên không ghi số.
 */
internal fun displayChapterNumber(chapters: List<EpubChapterHeader>, index: Int): Int =
    chapters.getOrNull(index)?.title?.let(ChapterNumberNormalizer::parseExplicitChapterNumber) ?: (index + 1)

/**
 * Bộ lọc mục lục theo tên hoặc số chương.
 *
 * Tên chương chỉ được chuẩn hóa khi người đọc bắt đầu tìm, vì truyện dài có hàng nghìn chương.
 *
 * @property chapters Danh sách chương theo thứ tự trong sách.
 */
internal class TocSearch(private val chapters: List<EpubChapterHeader>) {

    private data class Entry(val position: Int, val foldedTitle: String, val explicitNumber: Int?)

    private val entries by lazy {
        chapters.mapIndexed { position, chapter ->
            Entry(
                position = position,
                foldedTitle = ChapterNumberNormalizer.normalizeAscii(chapter.title),
                explicitNumber = ChapterNumberNormalizer.parseExplicitChapterNumber(chapter.title)
            )
        }
    }

    /**
     * Tìm chương khớp từ khóa.
     *
     * Từ khóa toàn chữ số được hiểu là số chương: chương đúng số đứng đầu, tiếp theo là các chương có số bắt
     * đầu bằng từ khóa. Số chương lấy từ tên chương; không tên nào khớp thì dùng thứ tự trong sách. Từ khóa
     * chữ được so không dấu, chương phải chứa đủ mọi từ.
     *
     * @param query Từ khóa người đọc nhập.
     * @return Vị trí các chương khớp trong [chapters]; toàn bộ chương khi từ khóa trống.
     */
    fun find(query: String): List<Int> {
        val folded = ChapterNumberNormalizer.normalizeAscii(query).trim()
        if (folded.isEmpty()) return chapters.indices.toList()
        if (folded.all { it in '0'..'9' }) return findByNumber(folded.trimStart('0').ifEmpty { "0" })

        val words = folded.split(WHITESPACE)
        return entries.filter { entry -> words.all { it in entry.foldedTitle } }.map { it.position }
    }

    /**
     * Tìm theo số chương. Số ghi trong tên chương được ưu tiên, để trang bìa hay lời mở đầu không chen vào
     * kết quả chỉ vì trùng thứ tự.
     *
     * @param digits Số chương cần tìm, đã bỏ số 0 ở đầu.
     * @return Vị trí chương đúng số trước, rồi tới chương có số bắt đầu bằng [digits].
     */
    private fun findByNumber(digits: String): List<Int> =
        matchNumber(digits) { it.explicitNumber }.ifEmpty { matchNumber(digits) { it.position + 1 } }

    /**
     * Lọc chương theo một cách đánh số.
     *
     * @param digits Các chữ số cần khớp.
     * @param numberOf Lấy số của một chương, `null` nếu chương không có số theo cách này.
     * @return Vị trí chương đúng số trước, rồi tới chương có số bắt đầu bằng [digits].
     */
    private fun matchNumber(digits: String, numberOf: (Entry) -> Int?): List<Int> {
        val (exact, others) = entries
            .filter { numberOf(it)?.toString()?.startsWith(digits) == true }
            .partition { numberOf(it).toString() == digits }
        return (exact + others).map { it.position }
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
