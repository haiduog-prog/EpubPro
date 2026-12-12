package com.epubpro.domain.model

import java.text.Normalizer
import java.util.Locale

/**
 * Mô tả tối giản của một mục chương trong file EPUB phục vụ chuẩn hóa chỉ số chương giữa 0-based EPUB
 * và 1-based canonical chapter number của backend/web.
 *
 * @property index Chỉ số chương 0-based trong spine/TOC của EPUB.
 * @property title Tiêu đề chương hiển thị.
 * @property entryName Đường dẫn entry XHTML/HTML bên trong gói EPUB.
 */
data class ChapterDescriptor(
    val index: Int,
    val title: String,
    val entryName: String = ""
)

/**
 * Bộ chuẩn hóa số chương hai chiều giữa chỉ số 0-based trong EPUB (có thể kèm trang bìa, trang giới thiệu,
 * mục lục ở đầu file) và số chương 1-based chuẩn của backend/web.
 */
object ChapterNumberNormalizer {

    // Khớp các mẫu tiêu đề chương phổ biến (Việt, Anh, Trung):
    // "Chương 12: ...", "Chuong 12", "Ch. 12", "Chapter 12", "Hồi 12", "第12章", "Quyển 2 - Chương 120"
    private val EXPLICIT_CHAPTER_PATTERNS = listOf(
        Regex("""(?:^|[\s\-–—:|/(\[])(?:chuong|ch\.?|chapter|hoi)\s*0*([1-9]\d{0,5})\b"""),
        Regex("""第\s*0*([1-9]\d{0,5})\s*[章回话节]""")
    )

    // Từ khóa nhận diện các trang mở đầu (front-matter) không phải chương nội dung
    private val FRONT_MATTER_ENTRY_KEYWORDS = setOf(
        "cover", "titlepage", "title_page", "title-page", "toc", "nav", "navigation",
        "copyright", "colophon", "frontmatter", "front_matter", "info", "intro",
        "bia", "muc_luc", "mucluc", "gioi_thieu", "gioithieu"
    )

    private val FRONT_MATTER_TITLE_KEYWORDS = setOf(
        "cover", "bia", "trang bia", "title page", "trang tieu de",
        "table of contents", "contents", "muc luc", "copyright", "ban quyen",
        "gioi thieu", "thong tin sach", "thong tin truyen", "introduction", "preface", "loi mo dau"
    )

    /**
     * Đếm số lượng mục mở đầu (bìa, mục lục, giới thiệu...) đứng liên tiếp ngay đầu sách EPUB
     * trước khi bước vào chương nội dung đầu tiên.
     *
     * @param chapters Danh sách chương 0-based của EPUB.
     * @return Số lượng mục front-matter ở đầu danh sách (không vượt quá `chapters.size`).
     */
    fun countLeadingFrontMatter(chapters: List<ChapterDescriptor>): Int {
        var count = 0
        for (chapter in chapters) {
            if (parseExplicitChapterNumber(chapter.title) != null) {
                break
            }
            if (isFrontMatter(chapter)) {
                count++
            } else {
                break
            }
        }
        return count
    }

    /**
     * Chuyển đổi chỉ số chương 0-based trong EPUB sang số chương 1-based chuẩn dùng để đồng bộ với backend/web.
     *
     * Ưu tiên:
     * 1. Số chương tường minh trích từ tiêu đề (nếu có và hợp lệ).
     * 2. Vị trí tương đối sau khi trừ số trang bìa/mục lục mở đầu (`frontMatterCount`).
     * 3. Fallback `chapterIndex + 1`.
     *
     * @param chapters Danh sách mô tả chương 0-based của sách EPUB.
     * @param epubChapterIndex Chỉ số chương 0-based hiện tại trong EPUB.
     * @return Số chương 1-based chuẩn (luôn >= 1).
     */
    fun toCanonicalChapterNumber(
        chapters: List<ChapterDescriptor>,
        epubChapterIndex: Int
    ): Int {
        val safeIndex = epubChapterIndex.coerceAtLeast(0)
        val current = chapters.getOrNull(safeIndex)
        if (current != null) {
            parseExplicitChapterNumber(current.title)?.let { return it }
        }
        val frontMatterCount = countLeadingFrontMatter(chapters)
        return (safeIndex - frontMatterCount + 1).coerceAtLeast(1)
    }

    /**
     * Tính tổng số chương nội dung thực tế (đã loại bỏ các mục bìa/mục lục ở đầu EPUB).
     *
     * @param chapters Danh sách mô tả chương của EPUB.
     * @return Tổng số chương nội dung (ít nhất là `chapters.size` nếu toàn bộ không phân loại được).
     */
    fun countContentChapters(chapters: List<ChapterDescriptor>): Int {
        if (chapters.isEmpty()) return 0
        val frontMatterCount = countLeadingFrontMatter(chapters)
        return (chapters.size - frontMatterCount).coerceAtLeast(1)
    }

    /**
     * Chuyển đổi ngược từ số chương 1-based (nhận từ server/app khác) về chỉ số 0-based tương ứng trong EPUB.
     *
     * @param chapters Danh sách mô tả chương của EPUB.
     * @param canonicalChapterNumber Số chương 1-based nhận từ backend/app khác.
     * @return Chỉ số 0-based hợp lệ trong `chapters.indices`, hoặc `0` nếu danh sách rỗng.
     */
    fun toEpubChapterIndex(
        chapters: List<ChapterDescriptor>,
        canonicalChapterNumber: Int
    ): Int {
        if (chapters.isEmpty()) return 0
        val target = canonicalChapterNumber.coerceAtLeast(1)

        // Ưu tiên khớp chính xác tiêu đề có số chương tường minh
        chapters.firstOrNull { parseExplicitChapterNumber(it.title) == target }?.let {
            return it.index.coerceIn(0, chapters.lastIndex)
        }

        // Nếu tiêu đề không ghi số chương, cộng lại offset bìa/mục lục ở đầu sách
        val frontMatterCount = countLeadingFrontMatter(chapters)
        return (frontMatterCount + target - 1).coerceIn(0, chapters.lastIndex)
    }

    /**
     * Chuẩn hóa số chương từ trình đọc online (vốn đã 1-based) để đảm bảo luôn >= 1.
     *
     * @param onlineChapterIndex Chỉ số chương nhận từ API truyện online.
     * @return Số chương 1-based hợp lệ (>= 1).
     */
    fun fromOnlineChapterIndex(onlineChapterIndex: Int): Int = onlineChapterIndex.coerceAtLeast(1)

    /**
     * Trích xuất số chương nguyên dương từ tiêu đề chương nếu tiêu đề tuân theo định dạng chuẩn.
     *
     * @param title Tiêu đề chương gốc.
     * @return Số chương 1-based hoặc `null` nếu không tìm thấy.
     */
    fun parseExplicitChapterNumber(title: String): Int? {
        if (title.isBlank()) return null
        val normalizedLatin = normalizeAscii(title)
        EXPLICIT_CHAPTER_PATTERNS[0].find(normalizedLatin)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it
        }
        EXPLICIT_CHAPTER_PATTERNS[1].find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it
        }
        return null
    }

    /**
     * Trích đoạn text ngắn gọn (tối đa 80 ký tự) từ một đoạn văn bản thuần làm điểm neo đồng bộ vị trí
     * giữa các app có cách render/chia trang khác nhau.
     *
     * @param rawParagraph Đoạn văn bản tại vị trí đang đọc.
     * @return Chuỗi anchor đã chuẩn hóa khoảng trắng hoặc `null` nếu rỗng.
     */
    fun buildAnchorText(rawParagraph: String?): String? {
        if (rawParagraph.isNullOrBlank()) return null
        val collapsed = rawParagraph.replace(Regex("\\s+"), " ").trim()
        if (collapsed.isBlank()) return null
        return if (collapsed.length <= MAX_ANCHOR_LENGTH) {
            collapsed
        } else {
            collapsed.substring(0, MAX_ANCHOR_LENGTH).trimEnd()
        }
    }

    private fun isFrontMatter(chapter: ChapterDescriptor): Boolean {
        val normalizedTitle = normalizeAscii(chapter.title).trim()
        if (normalizedTitle.isNotEmpty() && FRONT_MATTER_TITLE_KEYWORDS.any { kw ->
                normalizedTitle == kw || normalizedTitle.startsWith("$kw ") || normalizedTitle.startsWith("$kw:")
            }
        ) {
            return true
        }
        val fileBaseName = chapter.entryName
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .lowercase(Locale.ROOT)
        if (fileBaseName.isNotEmpty() && FRONT_MATTER_ENTRY_KEYWORDS.any { kw ->
                fileBaseName == kw || fileBaseName.startsWith("${kw}_") || fileBaseName.startsWith("${kw}-")
            }
        ) {
            return true
        }
        return false
    }

    private fun normalizeAscii(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
            .lowercase(Locale.ROOT)
    }

    private const val MAX_ANCHOR_LENGTH = 80
}
