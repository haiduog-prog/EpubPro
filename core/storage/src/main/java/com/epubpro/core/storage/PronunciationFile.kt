package com.epubpro.core.storage

import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.isJavaScriptCompatibleRegex
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Các quy tắc đọc được từ một file từ điển phát âm.
 *
 * @property rules Quy tắc dùng được.
 * @property skipped Số dòng hoặc mục bị bỏ vì hỏng, quá dài hoặc thuộc sách không có trên máy.
 */
data class PronunciationImport(val rules: List<ContentFilterRule>, val skipped: Int)

/**
 * File từ điển phát âm. App xuất ra JSON để giữ đủ tùy chọn; khi nhập còn nhận file chữ mỗi dòng `từ gốc=cách đọc`,
 * để tự soạn bằng tay được.
 */
object PronunciationFile {
    /** Giới hạn chung cho cả lúc xuất và lúc nhập, để file đã xuất được thì chắc chắn nhập lại được. */
    const val MAX_BYTES = 8 * 1024 * 1024

    private const val MARK = "epubpro-pronunciation"
    private const val MAX_RULES = 5_000
    private const val MAX_TEXT = 500
    private const val COMMENT = '#'

    /**
     * Ghi các cách phát âm.
     *
     * @param rules Quy tắc; quy tắc không phải phát âm bị bỏ qua.
     * @return Nội dung file, `null` khi vượt [MAX_BYTES] nên không nhập lại được.
     */
    fun encode(rules: List<ContentFilterRule>): ByteArray? {
        val items = JSONArray()
        rules.filter { it.isSpeechOnly }.forEach { rule ->
            items.put(
                JSONObject()
                    .put("word", rule.pattern)
                    .put("reading", rule.replacement)
                    .put("on", rule.isEnabled)
                    .apply {
                        if (rule.isRegex) put("regex", true)
                        if (rule.isCaseSensitive) put("case", true)
                        if (rule.isWholeParagraph) put("whole", true)
                    }
                    .putOpt("book", rule.bookId)
            )
        }
        return JSONObject().put("format", MARK).put("version", 1).put("rules", items).toString(2)
            .toByteArray().takeIf { it.size <= MAX_BYTES }
    }

    /**
     * Đọc một file từ điển phát âm. File do app xuất được nhận đủ mọi quy tắc vì chúng vốn đang dùng trong app; chỉ file chữ
     * tự soạn mới giới hạn số dòng và độ dài, phòng khi chọn nhầm file.
     *
     * @param text Nội dung file.
     * @param isKnownBook Kiểm tra sách của quy tắc riêng có trên máy này không.
     * @return Quy tắc dùng được, `null` khi file không phải từ điển phát âm.
     */
    fun decode(text: String, isKnownBook: (bookId: String) -> Boolean): PronunciationImport? {
        val content = text.removePrefix("\uFEFF").trim()
        val isOwnFile = content.startsWith("{")
        val candidates = if (isOwnFile) readJson(content) else readLines(content)
        if (candidates == null || candidates.isEmpty()) return null
        val rules = candidates.asSequence().filterNotNull().filter { rule ->
            rule.pattern.isNotBlank() &&
                (isOwnFile || rule.pattern.length <= MAX_TEXT && rule.replacement.length <= MAX_TEXT) &&
                (!rule.isRegex || isJavaScriptCompatibleRegex(rule.pattern)) &&
                (rule.bookId?.let(isKnownBook) ?: true)
        }.take(if (isOwnFile) Int.MAX_VALUE else MAX_RULES).toList()
        return PronunciationImport(rules, candidates.size - rules.size)
    }

    /**
     * Đọc file JSON do app xuất.
     *
     * @param content Nội dung file.
     * @return Các quy tắc, `null` ở mục hỏng; `null` khi không phải file của app.
     */
    private fun readJson(content: String): List<ContentFilterRule?>? {
        val root = try {
            JSONObject(content)
        } catch (_: JSONException) {
            return null
        }
        if (root.optString("format") != MARK) return null
        val items = root.optJSONArray("rules") ?: return emptyList()
        return List(items.length()) { index ->
            items.optJSONObject(index)?.let { item ->
                ContentFilterRule(
                    pattern = item.optString("word"),
                    replacement = item.optString("reading"),
                    isRegex = item.optBoolean("regex"),
                    isEnabled = item.optBoolean("on", true),
                    isSpeechOnly = true,
                    isCaseSensitive = item.optBoolean("case"),
                    isWholeParagraph = item.optBoolean("whole"),
                    bookId = item.optString("book").ifEmpty { null }
                )
            }
        }
    }

    /**
     * Đọc file chữ mỗi dòng một từ, ngăn bằng dấu `=` hoặc tab; dòng trống và dòng bắt đầu bằng `#` được bỏ qua.
     *
     * @param content Nội dung file.
     * @return Các quy tắc, `null` ở dòng không có dấu ngăn; `null` khi không dòng nào đọc được.
     */
    private fun readLines(content: String): List<ContentFilterRule?>? =
        content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && it[0] != COMMENT }.map { line ->
            val at = line.indexOfFirst { it == '=' || it == '\t' }
            // Bỏ trống cách đọc trong file tự soạn thường là quên điền, không phải muốn bỏ qua từ đó.
            if (at <= 0 || line.substring(at + 1).isBlank()) null
            else ContentFilterRule(
                pattern = line.substring(0, at).trim(),
                replacement = line.substring(at + 1).trim(),
                isSpeechOnly = true
            )
        }.toList().takeIf { rules -> rules.any { it != null } }
}
