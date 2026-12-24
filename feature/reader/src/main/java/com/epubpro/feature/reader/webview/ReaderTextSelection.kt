package com.epubpro.feature.reader.webview

import com.epubpro.domain.model.Highlight
import org.json.JSONArray
import org.json.JSONObject

private const val PARAGRAPH_LOCATOR_PREFIX = "epubpro:paragraph:"
private const val PARAGRAPH_FRACTION_SEPARATOR = '@'

/** Chỗ ngắt đoạn trong chữ được chọn; trang chèn cả dòng trống giữa hai đoạn. */
private val PARAGRAPH_BREAK = Regex("\\s*\\n\\s*")

/**
 * Một điểm trong chương, tính theo đoạn văn nên không phụ thuộc cỡ chữ hay cách chia trang.
 *
 * @property paragraphIndex Chỉ số đoạn, trùng với cách chia đoạn của TTS.
 * @property fraction Phần đoạn (`0f..1f`) đứng trước điểm này.
 */
data class ReaderTextPosition(val paragraphIndex: Int, val fraction: Float) {

    /**
     * Đổi sang locator lưu trong cơ sở dữ liệu, cùng dạng với dấu trang và vị trí đọc.
     *
     * @return Chuỗi `epubpro:paragraph:N@F`.
     */
    fun toLocator(): String = "$PARAGRAPH_LOCATOR_PREFIX$paragraphIndex$PARAGRAPH_FRACTION_SEPARATOR$fraction"

    companion object {
        /**
         * Đọc điểm từ locator đã lưu.
         *
         * @param locator Chuỗi `epubpro:paragraph:N` hoặc `epubpro:paragraph:N@F`.
         * @return Điểm tương ứng, hoặc `null` nếu chuỗi sai dạng.
         */
        fun fromLocator(locator: String): ReaderTextPosition? {
            if (!locator.startsWith(PARAGRAPH_LOCATOR_PREFIX)) return null
            val value = locator.removePrefix(PARAGRAPH_LOCATOR_PREFIX)
            val index = value.substringBefore(PARAGRAPH_FRACTION_SEPARATOR).toIntOrNull()
                ?.takeIf { it >= 0 } ?: return null
            val fraction = value.substringAfter(PARAGRAPH_FRACTION_SEPARATOR, "0").toFloatOrNull()
                ?.takeIf { it in 0f..1f } ?: return null
            return ReaderTextPosition(index, fraction)
        }
    }
}

/**
 * Đoạn chữ người đọc đang bôi đen.
 *
 * @property text Chữ được chọn, đã bỏ khoảng trắng hai đầu; mỗi đoạn một dòng.
 * @property start Chữ đầu tiên được chọn.
 * @property end Ngay sau chữ cuối cùng được chọn.
 */
data class ReaderTextSelection(
    val text: String,
    val start: ReaderTextPosition,
    val end: ReaderTextPosition
) {
    companion object {
        /**
         * Đọc kết quả của hàm JavaScript `epubproDescribeSelection`.
         *
         * @param json Chuỗi JSON do trang trả về; rỗng khi không chọn gì hoặc không định vị được.
         * @return Vùng chọn, hoặc `null` nếu không có hoặc dữ liệu không hợp lệ.
         */
        fun fromJson(json: String): ReaderTextSelection? = runCatching {
            val selection = JSONObject(json)
            ReaderTextSelection(
                text = selection.getString("text").trim().replace(PARAGRAPH_BREAK, "\n"),
                start = ReaderTextPosition(
                    selection.getInt("startParagraph"),
                    selection.getDouble("startFraction").toFloat()
                ),
                end = ReaderTextPosition(
                    selection.getInt("endParagraph"),
                    selection.getDouble("endFraction").toFloat()
                )
            )
        }.getOrNull()?.takeIf { it.text.isNotEmpty() }
    }
}

/**
 * Đổi các đoạn đã tô thành tham số cho hàm JavaScript `epubproSetHighlights`.
 *
 * @return Mảng JSON; đoạn nào có vị trí sai dạng thì bị bỏ qua.
 */
internal fun List<Highlight>.toHighlightsJson(): String {
    val items = JSONArray()
    forEach { highlight ->
        val start = ReaderTextPosition.fromLocator(highlight.startCfi) ?: return@forEach
        val end = ReaderTextPosition.fromLocator(highlight.endCfi) ?: start
        items.put(
            JSONObject()
                .put("id", highlight.id)
                .put("text", highlight.selectedText)
                .put("startParagraph", start.paragraphIndex)
                .put("startFraction", start.fraction.toDouble())
                .put("endParagraph", end.paragraphIndex)
        )
    }
    return items.toString()
}
