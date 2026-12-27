package com.epubpro.core.reader.engine

import java.net.URLDecoder
import java.util.Locale

/**
 * Đích điều hướng sau khi phân giải một liên kết `<a href="...">` trong sách EPUB.
 */
sealed class EpubLinkTarget {
    /**
     * Liên kết dẫn tới một chương trong spine của sách hiện tại.
     *
     * @property chapterIndex Chỉ số chương đích (đếm từ 0).
     * @property fragment Tên neo `#fragment` đã giải mã URL (không kèm dấu `#`), `null` nếu không có.
     */
    data class InternalChapter(val chapterIndex: Int, val fragment: String? = null) : EpubLinkTarget()

    /**
     * Liên kết dẫn tới một neo `#fragment` nằm trong chính chương đang đọc.
     *
     * @property fragment Tên neo đã giải mã URL (không kèm dấu `#`).
     */
    data class SameChapterFragment(val fragment: String) : EpubLinkTarget()

    /**
     * Liên kết ngoài với giao thức `http://` hoặc `https://`.
     *
     * @property url URL đầy đủ để mở bằng trình duyệt ngoài.
     */
    data class ExternalUrl(val url: String) : EpubLinkTarget()
}

/**
 * Phân giải thuộc tính `href` của thẻ `<a>` trong một chương EPUB thành chương đích, neo nội bộ hoặc URL ngoài.
 *
 * Chỉ chấp nhận liên kết tương đối tới chương có trong spine, neo `#fragment`, hoặc URL `http`/`https`.
 * Mọi scheme nguy hiểm (`javascript:`, `file:`, `content:`, `intent:`, `data:`, ...) đều trả về `null`.
 */
object EpubInternalLinkResolver {

    private val SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")

    /**
     * Phân giải `href` tương đối so với chương hiện tại trong danh sách chương EPUB.
     *
     * @param href Giá trị thuộc tính `href` thô từ HTML của chương.
     * @param currentEntryName Đường dẫn entry của chương đang mở trong gói ZIP (ví dụ `OEBPS/Text/ch01.xhtml`).
     * @param chapters Danh sách chương theo thứ tự spine của sách.
     * @return [EpubLinkTarget] tương ứng, hoặc `null` nếu liên kết không hợp lệ hay không tìm thấy chương đích.
     */
    fun resolve(
        href: String,
        currentEntryName: String,
        chapters: List<EpubChapterHeader>
    ): EpubLinkTarget? {
        val trimmed = href.trim()
        if (trimmed.isEmpty()) return null

        val schemeMatch = SCHEME_REGEX.find(trimmed)
        if (schemeMatch != null) {
            val scheme = schemeMatch.value.dropLast(1).lowercase(Locale.ROOT)
            return if (scheme == "http" || scheme == "https") {
                EpubLinkTarget.ExternalUrl(trimmed)
            } else {
                null
            }
        }

        val beforeFragment = trimmed.substringBefore('#')
        val rawFragment = trimmed.substringAfter('#', "").takeIf { it.isNotEmpty() }
        val decodedFragment = rawFragment?.let(::safeUrlDecode)?.takeIf { it.isNotBlank() }

        val rawPath = beforeFragment.substringBefore('?').trim()
        if (rawPath.isEmpty()) {
            return decodedFragment?.let { EpubLinkTarget.SameChapterFragment(it) }
        }

        if (chapters.isEmpty()) return null

        val decodedPath = safeUrlDecode(rawPath).replace('\\', '/')
        val resolvedPath = resolveRelativePath(currentEntryName, decodedPath)
        val matchedIndex = findMatchingChapterIndex(resolvedPath, decodedPath, chapters) ?: return null
        return EpubLinkTarget.InternalChapter(chapterIndex = matchedIndex, fragment = decodedFragment)
    }

    /**
     * Nối và chuẩn hóa đường dẫn tương đối theo thư mục của [currentEntryName], xử lý `.` và `..`.
     *
     * @param currentEntryName Đường dẫn entry của chương đang mở.
     * @param targetPath Đường dẫn đích đã giải mã.
     * @return Đường dẫn chuẩn hóa trong gói ZIP (không có dấu `/` đầu).
     */
    internal fun resolveRelativePath(currentEntryName: String, targetPath: String): String {
        val normalizedCurrent = currentEntryName.replace('\\', '/').trimStart('/')
        val combined = if (targetPath.startsWith("/")) {
            targetPath.trimStart('/')
        } else {
            val baseDir = normalizedCurrent.substringBeforeLast('/', "")
            if (baseDir.isEmpty()) targetPath else "$baseDir/$targetPath"
        }

        val stack = ArrayDeque<String>()
        combined.split('/').forEach { segment ->
            when {
                segment.isEmpty() || segment == "." -> Unit
                segment == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(segment)
            }
        }
        return stack.joinToString("/")
    }

    /**
     * Tìm chỉ số chương khớp nhất trong danh sách spine theo thứ tự ưu tiên:
     * khớp chính xác -> không phân biệt hoa thường -> khớp hậu tố đường dẫn -> khớp duy nhất theo tên file.
     *
     * @param resolvedPath Đường dẫn tương đối đã chuẩn hóa.
     * @param rawDecodedPath Đường dẫn đích gốc đã giải mã (không cộng thư mục hiện tại).
     * @param chapters Danh sách chương trong spine.
     * @return Chỉ số chương khớp, hoặc `null` nếu không tìm thấy.
     */
    private fun findMatchingChapterIndex(
        resolvedPath: String,
        rawDecodedPath: String,
        chapters: List<EpubChapterHeader>
    ): Int? {
        val normalizedEntries = chapters.map { entry ->
            val clean = entry.entryName.replace('\\', '/').trimStart('/')
            clean to safeUrlDecode(clean)
        }

        // 1. Khớp chính xác đường dẫn chuẩn hóa
        normalizedEntries.indexOfFirst { (raw, decoded) ->
            raw == resolvedPath || decoded == resolvedPath
        }.takeIf { it >= 0 }?.let { return it }

        // 2. Khớp không phân biệt hoa thường
        normalizedEntries.indexOfFirst { (raw, decoded) ->
            raw.equals(resolvedPath, ignoreCase = true) || decoded.equals(resolvedPath, ignoreCase = true)
        }.takeIf { it >= 0 }?.let { return it }

        // 3. Khớp với đường dẫn gốc không cộng thư mục (phòng EPUB viết href từ gốc gói)
        val cleanRaw = rawDecodedPath.trimStart('/').removePrefix("./")
        if (cleanRaw.isNotEmpty()) {
            normalizedEntries.indexOfFirst { (raw, decoded) ->
                raw.equals(cleanRaw, ignoreCase = true) || decoded.equals(cleanRaw, ignoreCase = true)
            }.takeIf { it >= 0 }?.let { return it }

            // 4. Khớp hậu tố đường dẫn (chỉ khi duy nhất để tránh nhảy nhầm chương)
            val suffix = "/$cleanRaw"
            val suffixMatches = normalizedEntries.indices.filter { index ->
                val (raw, decoded) = normalizedEntries[index]
                raw.endsWith(suffix, ignoreCase = true) || decoded.endsWith(suffix, ignoreCase = true)
            }
            if (suffixMatches.size == 1) return suffixMatches.first()
        }

        // 5. Dự phòng theo tên tệp cuối cùng nếu là duy nhất trong toàn bộ sách
        val targetFileName = resolvedPath.substringAfterLast('/')
        if (targetFileName.isNotEmpty()) {
            val fileMatches = normalizedEntries.indices.filter { index ->
                val (raw, decoded) = normalizedEntries[index]
                raw.substringAfterLast('/').equals(targetFileName, ignoreCase = true) ||
                    decoded.substringAfterLast('/').equals(targetFileName, ignoreCase = true)
            }
            if (fileMatches.size == 1) return fileMatches.first()
        }

        return null
    }

    /**
     * Giải mã chuỗi URL phần trăm (`%20`, UTF-8) an toàn; giữ nguyên dấu `+` vì là ký tự hợp lệ trong tên file ZIP.
     *
     * @param value Chuỗi thô cần giải mã.
     * @return Chuỗi đã giải mã, hoặc chuỗi gốc nếu chứa chuỗi `%` hỏng.
     */
    private fun safeUrlDecode(value: String): String = runCatching {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(value)
}
