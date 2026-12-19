package com.epubpro.domain.model

/**
 * Mốc đoạn của vị trí đọc trong một chương, theo API `/api/v1/reader/me/progress`:
 * `paragraph_index` (đoạn đang nằm ở dòng đọc) và `paragraph_offset` (phần của đoạn đã trôi qua dòng đọc).
 *
 * Mốc bám theo nội dung nên vẫn đúng khi đổi cỡ chữ, giãn dòng hay đổi thiết bị, khác với `scroll_top`.
 *
 * @property index Chỉ số đoạn đếm từ 0 theo cách tách đoạn của web ([ReaderParagraphSegmenter]).
 * @property offset Phần đoạn đã trôi qua dòng đọc, từ `0f` (đầu đoạn) đến `1f` (cuối đoạn).
 */
data class ReadingParagraphAnchor(
    val index: Int,
    val offset: Float
) {
    companion object {
        /** Mốc đầu chương: đoạn 0, offset 0. */
        val START = ReadingParagraphAnchor(index = 0, offset = 0f)

        /** Giới hạn trên của `paragraph_index` mà server chấp nhận. */
        const val MAX_INDEX = 1_000_000

        /**
         * Tạo mốc đoạn từ cặp giá trị nullable (server, kho cục bộ), chỉ hợp lệ khi có `paragraph_index`.
         * Thiếu offset thì coi như đầu đoạn, giống cách server xử lý.
         *
         * @param index Giá trị `paragraph_index`, có thể `null`.
         * @param offset Giá trị `paragraph_offset`, có thể `null`.
         * @return Mốc đã kẹp vào miền hợp lệ, hoặc `null` nếu không có `paragraph_index` hợp lệ.
         */
        fun fromNullable(index: Int?, offset: Float?): ReadingParagraphAnchor? {
            if (index == null || index < 0) return null
            val safeOffset = offset?.takeIf { !it.isNaN() } ?: 0f
            return ReadingParagraphAnchor(
                index = index.coerceAtMost(MAX_INDEX),
                offset = safeOffset.coerceIn(0f, 1f)
            )
        }
    }
}

/**
 * Một khối văn bản của chương sau khi tách theo dòng trống.
 *
 * @property text Nội dung khối đã cắt khoảng trắng hai đầu (giữ nguyên xuống dòng đơn bên trong).
 * @property paragraphIndex Chỉ số đoạn dùng cho mốc đọc, hoặc `null` nếu khối chỉ gồm khoảng trắng/emoji
 *           và không được tính là một đoạn (vẫn có thể hiển thị).
 */
data class ReaderTextBlock(
    val text: String,
    val paragraphIndex: Int?
)

/**
 * Tách nội dung chương thành đoạn đúng như web Reader (`segmentText` trong `reader-tts.js`),
 * để mốc `paragraph_index` khớp giữa web, app và các thiết bị khác.
 *
 * Quy tắc: chuẩn hóa `\r\n`/`\r` thành `\n`, cắt khoảng trắng hai đầu, tách tại một hay nhiều dòng trống
 * (`\n\s*\n`), bỏ khỏi bộ đếm các đoạn chỉ gồm khoảng trắng hoặc emoji/ký hiệu trong dải
 * `U+1F300–U+1FAFF` và `U+2600–U+27BF`. Đoạn như `***` vẫn được tính.
 */
object ReaderParagraphSegmenter {

    /**
     * Lớp ký tự khoảng trắng giống `\s` của JavaScript, viết tường minh vì cờ `(?U)` không chạy
     * trên engine regex ICU của Android (crash `PatternSyntaxException`), còn `\s` của JVM chỉ khớp ASCII.
     */
    const val WHITESPACE_CLASS =
        "\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"

    private val blankLineSplitter = Regex("\\n[$WHITESPACE_CLASS]*\\n")
    private val ignorableOnly = Regex("^[$WHITESPACE_CLASS\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}]*$")

    /**
     * Tách nội dung chương thành các khối hiển thị, đánh chỉ số đoạn cho khối được tính.
     *
     * @param content Nội dung chương (`content` từ API chương).
     * @return Danh sách khối theo đúng thứ tự trong chương; rỗng nếu nội dung trống.
     */
    fun splitBlocks(content: String): List<ReaderTextBlock> {
        val normalized = content.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (normalized.isEmpty()) return emptyList()
        var nextIndex = 0
        return normalized.split(blankLineSplitter).mapNotNull { raw ->
            val text = raw.trim()
            if (text.isEmpty()) return@mapNotNull null
            ReaderTextBlock(text = text, paragraphIndex = if (countsAsParagraph(text)) nextIndex++ else null)
        }
    }

    /**
     * Kiểm tra một đoạn có được web tính là đoạn hay không (không chỉ gồm khoảng trắng/emoji).
     *
     * @param text Nội dung đoạn.
     * @return `true` nếu đoạn được đếm vào `paragraph_index`.
     */
    fun countsAsParagraph(text: String): Boolean = !ignorableOnly.matches(text)

    /**
     * Tách nội dung chương thành danh sách đoạn được tính mốc (đã bỏ đoạn chỉ có khoảng trắng/emoji).
     *
     * @param content Nội dung chương.
     * @return Danh sách đoạn; phần tử thứ `i` ứng với `paragraph_index = i`.
     */
    fun splitParagraphs(content: String): List<String> =
        splitBlocks(content).filter { it.paragraphIndex != null }.map { it.text }
}

/**
 * Vị trí dọc của một đoạn trong vùng cuộn (pixel, cùng hệ toạ độ với vị trí cuộn).
 *
 * @property top Cạnh trên của đoạn.
 * @property height Chiều cao đoạn (`> 0` mới được dùng).
 */
data class ParagraphBounds(
    val top: Float,
    val height: Float
) {
    /** Cạnh dưới của đoạn. */
    val bottom: Float get() = top + height
}

/**
 * Tính và khôi phục mốc đoạn từ vị trí các đoạn trên màn hình, theo công thức của web:
 *
 * ```
 * đoạn i = đoạn đầu tiên có cạnh dưới > dòng đọc
 * offset = (dòng đọc - cạnh trên đoạn i) / chiều cao đoạn i, kẹp 0..1
 * ```
 */
object ReadingParagraphAnchorCalculator {

    /**
     * Tính mốc đoạn tại dòng đọc.
     *
     * @param readingLine Toạ độ dòng đọc trong vùng cuộn (vị trí cuộn + khoảng lệch dòng đọc).
     * @param bounds Vị trí từng đoạn theo chỉ số đoạn (phần tử `i` ứng với đoạn `i`).
     * @return Mốc đoạn; [ReadingParagraphAnchor.START] nếu đoạn 0 còn nằm dưới dòng đọc, đoạn cuối với
     *         offset 1 nếu đã qua hết mọi đoạn, hoặc `null` nếu chưa có số đo đoạn nào.
     */
    fun computeAnchor(readingLine: Float, bounds: List<ParagraphBounds>): ReadingParagraphAnchor? {
        if (bounds.isEmpty()) return null
        val first = bounds.first()
        if (readingLine <= first.top) return ReadingParagraphAnchor.START
        val index = bounds.indexOfFirst { it.bottom > readingLine }
        if (index < 0) return ReadingParagraphAnchor(index = bounds.lastIndex, offset = 1f)
        val target = bounds[index]
        val offset = if (target.height > 0f) (readingLine - target.top) / target.height else 0f
        return ReadingParagraphAnchor(index = index, offset = offset.coerceIn(0f, 1f))
    }

    /**
     * Tính vị trí cuộn cần đặt để khôi phục mốc đoạn: điểm `cạnh trên + offset × chiều cao` của đoạn
     * nằm đúng dòng đọc. Mốc đầu chương cuộn về 0 để tiêu đề vẫn hiện; đoạn không còn tồn tại thì về
     * cuối đoạn cuối cùng.
     *
     * @param anchor Mốc đoạn cần khôi phục.
     * @param bounds Vị trí từng đoạn theo chỉ số đoạn.
     * @param readingLineOffset Khoảng cách từ mép trên vùng cuộn tới dòng đọc.
     * @return Vị trí cuộn (chưa kẹp theo giới hạn cuộn tối đa), hoặc `null` nếu chưa có số đo đoạn.
     */
    fun resolveScrollTarget(
        anchor: ReadingParagraphAnchor,
        bounds: List<ParagraphBounds>,
        readingLineOffset: Float
    ): Float? {
        if (bounds.isEmpty()) return null
        if (anchor.index == 0 && anchor.offset == 0f) return 0f
        val point = if (anchor.index > bounds.lastIndex) {
            bounds.last().bottom
        } else {
            val target = bounds[anchor.index]
            target.top + anchor.offset.coerceIn(0f, 1f) * target.height
        }
        return (point - readingLineOffset).coerceAtLeast(0f)
    }
}
