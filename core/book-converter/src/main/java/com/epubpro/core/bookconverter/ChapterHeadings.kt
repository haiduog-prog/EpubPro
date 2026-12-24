package com.epubpro.core.bookconverter

/**
 * Một dòng tiêu đề tìm thấy trong file `.txt`.
 *
 * @property line Vị trí dòng trong file.
 * @property title Tiêu đề đã bỏ ký tự trang trí.
 * @property bare `true` khi chỉ có số chương, chưa có tên ("Chương 12").
 */
internal data class ChapterHeading(val line: Int, val title: String, val bare: Boolean)

/**
 * Nhận ra dòng tiêu đề chương trong văn bản thuần.
 *
 * Hỗ trợ truyện Việt ("Chương 12: ...", "Hồi thứ nhất", "Quyển 1 - Chương 3"), truyện convert ("Đệ thập nhị chương")
 * và bản gốc tiếng Trung ("第十二章 ..."). Cách xếp quyển trên chương và loại các từ dễ nhầm ("第一部门") tham khảo ý tưởng
 * của kaf-cli (github.com/ystyle/kaf-cli); mẫu nhận diện được viết riêng cho truyện Việt.
 */
internal object ChapterHeadings {

    /** Loại tiêu đề. Các loại trước [VOLUME] xếp theo thứ tự ưu tiên làm đơn vị chương của cuốn sách. */
    private enum class Kind { CHAPTER, EPISODE, SECTION, VOLUME, NAMED }

    /**
     * Tìm các dòng dùng để tách chương.
     *
     * Chỉ một loại được chọn làm chương, nên "Phần 1" nằm trong "Chương 5" không bị tách. Tên quyển và các mục như
     * "Ngoại truyện" luôn được tính khi sách có chương.
     *
     * @param lines Các dòng của file.
     * @param requireBlankBefore `true` với file ngắt dòng cứng: tiêu đề phải đứng sau dòng trống, vì một câu bất kỳ
     *        cũng có thể bị ngắt đúng trước chữ "Chương".
     * @return Các tiêu đề theo thứ tự; rỗng nếu file không có tiêu đề nào.
     */
    fun find(lines: List<String>, requireBlankBefore: Boolean): List<ChapterHeading> {
        val found = lines.mapIndexedNotNull { index, line ->
            if (requireBlankBefore && index > 0 && lines[index - 1].isNotBlank()) null else match(index, line)
        }
        val counts = found.groupingBy { it.first }.eachCount()
        val units = listOf(Kind.CHAPTER, Kind.EPISODE, Kind.SECTION, Kind.VOLUME)
        val unit = units.firstOrNull { (counts[it] ?: 0) > 1 }
            ?: units.firstOrNull { it in counts }
            ?: return findNumbered(lines)
        return found.filter { it.first == unit || it.first == Kind.VOLUME || it.first == Kind.NAMED }.map { it.second }
    }

    /**
     * So một dòng với các mẫu tiêu đề.
     *
     * @param index Vị trí dòng.
     * @param line Nội dung dòng.
     * @return Loại và tiêu đề, hoặc `null` nếu là dòng văn thường.
     */
    private fun match(index: Int, line: String): Pair<Kind, ChapterHeading>? {
        if (line.isBlank() || line.length > MAX_LINE_LENGTH) return null
        val title = stripDecoration(line)
        val text = title.trimStart('[', '【', '《', '「')
        if (title.length > MAX_TITLE_LENGTH || !startsWithKeyword(text)) return null
        PATTERNS.forEach { (kind, pattern, strict) ->
            val rest = pattern.find(text)?.groupValues?.get(1) ?: return@forEach
            return if (isTitleRest(text, rest, strict)) kind to ChapterHeading(index, title, rest.none { it.isLetter() }) else null
        }
        return if (NAMED.matches(text)) Kind.NAMED to ChapterHeading(index, title, bare = false) else null
    }

    /**
     * Loại nhanh các dòng văn thường trước khi chạy biểu thức chính quy; truyện dài có hàng trăm nghìn dòng.
     *
     * @param text Dòng đã bỏ ký tự trang trí.
     * @return `true` nếu dòng mở đầu bằng một từ có thể là tiêu đề.
     */
    private fun startsWithKeyword(text: String): Boolean {
        val first = text.firstOrNull()?.lowercaseChar() ?: return false
        // "Q1 - Chương 5", "T.2 Chương 5"
        if ((first == 'q' || first == 't') && text.take(4).any { it.isDigit() }) return true
        return KEYWORDS[first]?.any { text.startsWith(it, ignoreCase = true) } == true
    }

    /**
     * Phân biệt tên chương với câu văn tình cờ mở đầu bằng "Chương 5 ...".
     *
     * @param text Cả dòng.
     * @param rest Phần sau số chương.
     * @param strict `true` với từ hay gặp trong câu văn ("phần", "tập", "hồi"): bắt buộc có dấu phân cách sau số.
     * @return `true` nếu [rest] trông như tên chương.
     */
    private fun isTitleRest(text: String, rest: String, strict: Boolean): Boolean {
        val name = rest.trim()
        if (name.isEmpty() || name.first() in DELIMITERS) return true
        return !strict && name.last() !in SENTENCE_ENDINGS && !text.first().isLowerCase()
    }

    /**
     * Tìm chương chỉ đánh số ("1", "2. Gặp gỡ") khi sách không có tiêu đề nào khác.
     *
     * Chỉ nhận dãy số tăng liên tục từ 0 hoặc 1 mà mỗi số có đủ nội dung bên dưới, để không nhầm với danh sách.
     *
     * @param lines Các dòng của file.
     * @return Các tiêu đề, hoặc rỗng nếu không có dãy số nào như vậy.
     */
    private fun findNumbered(lines: List<String>): List<ChapterHeading> {
        val headings = mutableListOf<ChapterHeading>()
        var expected = -1
        lines.forEachIndexed { index, line ->
            if (line.isBlank() || line.length > MAX_NUMBERED_LENGTH) return@forEachIndexed
            val match = NUMBERED.matchEntire(line.trim()) ?: return@forEachIndexed
            val number = match.groupValues[1].toInt()
            if (number == expected || (expected < 0 && number <= 1)) {
                headings += ChapterHeading(index, line.trim(), bare = match.groupValues[2].isBlank())
                expected = number + 1
            }
        }
        if (headings.size < MIN_NUMBERED_CHAPTERS) return emptyList()
        val withBody = headings.indices.count { position ->
            val end = headings.getOrNull(position + 1)?.line ?: lines.size
            (headings[position].line + 1 until end).sumOf { lines[it].length } >= MIN_NUMBERED_BODY
        }
        return if (withBody * 2 > headings.size) headings else emptyList()
    }

    /**
     * Bỏ ký tự trang trí quanh tiêu đề ("=== Chương 1 ===", "☆ Chương 1").
     *
     * Một dấu gạch đứng một mình ở đầu dòng là lời thoại nên được giữ lại.
     *
     * @param line Nội dung dòng.
     * @return Tiêu đề đã làm sạch.
     */
    private fun stripDecoration(line: String): String {
        val text = line.trim()
        val dashed = text.startsWith("--") || text.startsWith("——")
        val stripped = text.trim { it == ' ' || it in DECORATIONS || (dashed && it in DASHES) }
        return if (stripped.startsWith('[') && stripped.endsWith(']') || stripped.startsWith('【') && stripped.endsWith('】')) {
            stripped.substring(1, stripped.length - 1).trim()
        } else {
            stripped
        }
    }

    private const val DECORATIONS = "=_*#~+|•·☆★◆◇●○■□▪"
    private const val DASHES = "-–—"
    private const val DELIMITERS = ":.-–—：、．|])】》/&~("
    private const val SENTENCE_ENDINGS = ".,;:。，；"
    private const val MAX_LINE_LENGTH = 200
    private const val MAX_TITLE_LENGTH = 150
    private const val MAX_NUMBERED_LENGTH = 100
    private const val MIN_NUMBERED_CHAPTERS = 3
    private const val MIN_NUMBERED_BODY = 400

    private const val WORD =
        "(?:một|mốt|hai|ba|bốn|tư|năm|lăm|nhăm|sáu|bảy|bẩy|tám|chín|mười|mươi|trăm|nghìn|ngàn|linh|lẻ|nhất|nhì)"
    private const val HAN_VIET = "(?:nhất|nhị|tam|tứ|ngũ|lục|thất|bát|cửu|thập|bách|thiên|linh|lưỡng)"

    /** Số La Mã chỉ nhận chữ hoa, nếu không "Chương vi phạm" cũng thành chương 6. */
    private const val NUMBER = "(?:thứ\\s+)?(?:\\d{1,5}(?:[.,]\\d{1,2}|[a-c])?|(?-i:[IVXLCDM]{1,8})|$WORD(?:\\s+$WORD)*)" +
        "(?![\\p{L}\\p{N}])"
    private const val CHINESE_NUMBER = "\\s*[0-9０-９零〇一二两兩三四五六七八九十百千万]{1,12}\\s*"

    /** Mẫu theo thứ tự thử; phần sau số chương luôn là nhóm 1. Giá trị cuối cho biết có bắt buộc dấu phân cách không. */
    private val PATTERNS: List<Triple<Kind, Regex, Boolean>> = listOf(
        Triple(
            Kind.CHAPTER,
            "^(?:(?:chính văn|(?:quyển|tập|phần|vol|volume|q|t)\\.?\\s*$NUMBER)[\\s:.,\\-–—]*)?" +
                "(?:chương|chuong|chapter|chap)\\s*[.:]?\\s*(?:$NUMBER|(?:cuối|kết|mở đầu|đặc biệt)(?=\\s*(?:$|[.:\\-–—])))(.*)$",
            false
        ),
        Triple(Kind.CHAPTER, "^đệ\\s+(?:\\d{1,5}|$HAN_VIET(?:\\s+$HAN_VIET)*)\\s+chương(?!\\p{L})(.*)$", false),
        Triple(Kind.CHAPTER, "^(?:正文\\s*)?(?:第${CHINESE_NUMBER}卷.{0,20}?)?第${CHINESE_NUMBER}章(.*)$", false),
        Triple(Kind.EPISODE, "^(?:hồi|tiết)\\s+$NUMBER(.*)$", true),
        Triple(Kind.EPISODE, "^第${CHINESE_NUMBER}[回节節集幕](.*)$", false),
        Triple(Kind.SECTION, "^(?:phần|part)\\s+$NUMBER(.*)$", true),
        Triple(Kind.VOLUME, "^(?:quyển|tập|volume|vol\\.?)\\s*$NUMBER(.*)$", true),
        Triple(Kind.VOLUME, "^第${CHINESE_NUMBER}(?:卷|部(?![门門队隊属屬分件落]))(.*)$", false)
    ).map { (kind, pattern, strict) -> Triple(kind, Regex(pattern, RegexOption.IGNORE_CASE), strict) }

    /** Các mục không đánh số. */
    private val NAMES = listOf(
        "lời mở đầu", "lời nói đầu", "lời tựa", "lời dẫn", "lời giới thiệu", "lời kết", "lời bạt", "lời tác giả", "lời người dịch",
        "mở đầu", "giới thiệu truyện", "giới thiệu nội dung", "giới thiệu nhân vật", "giới thiệu", "văn án", "tiết tử",
        "khúc dạo đầu", "dẫn truyện", "ngoại truyện", "phiên ngoại", "phụ lục", "vĩ thanh", "hậu ký", "hậu truyện", "đoạn kết",
        "đại kết cục", "prologue", "epilogue", "楔子", "引子", "序章", "序", "番外", "尾声", "后记"
    )
    private val KEYWORDS: Map<Char, List<String>> = (
        NAMES + listOf(
            "chương", "chuong", "chap", "chính văn", "đệ ", "hồi", "tiết", "phần", "part", "quyển", "tập", "vol", "第", "正文"
        )
    ).groupBy { it.first() }
    private val NAMED = Regex(
        "^(?:${NAMES.joinToString("|")})(?:\\s*$NUMBER)?(?:\\s*[：:\\-–—].{0,80}|\\s*)$",
        RegexOption.IGNORE_CASE
    )
    private val NUMBERED = Regex("^(\\d{1,4})(?:\\s*[.:)\\-–—]\\s*(.*))?$")
}
