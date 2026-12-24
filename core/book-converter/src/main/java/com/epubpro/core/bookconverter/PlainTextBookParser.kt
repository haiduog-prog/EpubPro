package com.epubpro.core.bookconverter

import java.io.File

/**
 * Một chương tách từ file `.txt`.
 *
 * @property title Tiêu đề chương.
 * @property paragraphs Các đoạn văn theo thứ tự, luôn có ít nhất một đoạn.
 */
data class PlainTextChapter(val title: String, val paragraphs: List<String>)

/**
 * Cuốn sách dựng lại từ file `.txt`.
 *
 * @property title Tên sách.
 * @property author Tác giả, rỗng nếu file không ghi.
 * @property language Mã ngôn ngữ đoán được.
 * @property chapters Các chương theo thứ tự, luôn có ít nhất một chương.
 */
data class PlainTextBook(
    val title: String,
    val author: String,
    val language: String,
    val chapters: List<PlainTextChapter>
)

/**
 * Cách đặt tên cho những phần không có sẵn tiêu đề trong file.
 *
 * @property part Tên phần thứ n khi cả file không có tiêu đề chương nào.
 * @property chapterPart Tên một mảnh của chương quá dài: tên chương, mảnh thứ mấy, tổng số mảnh.
 */
class PlainTextLabels(
    val part: (index: Int) -> String,
    val chapterPart: (title: String, index: Int, total: Int) -> String
)

/**
 * Dựng sách có chương mục từ file truyện `.txt`.
 *
 * Không bỏ nội dung nào của file, trừ dòng kẻ trang trí, tiêu đề chương lặp lại, mục lục (các tiêu đề đã có chương thật
 * bên dưới) và dòng ghi tên sách, tác giả (đã thành thông tin sách), vì những thứ này chỉ làm giọng đọc đọc thừa.
 */
object PlainTextBookParser {

    /** Dung lượng tối đa: cả cuốn nằm trong bộ nhớ lúc chuyển đổi, và truyện 5.000 chương cũng chỉ khoảng 40 MB. */
    const val MAX_INPUT_BYTES: Long = 50L * 1024 * 1024

    /**
     * Đọc file và tách chương.
     *
     * @param file File văn bản.
     * @param fileName Tên gốc của file, dùng làm tên sách khi trong file không ghi.
     * @param labels Cách đặt tên cho phần không có tiêu đề.
     * @return Sách đã tách chương.
     * @throws BookConversionException Nếu file quá lớn, rỗng hoặc không phải văn bản.
     * @throws java.io.IOException Nếu không đọc được file.
     */
    fun parse(file: File, fileName: String, labels: PlainTextLabels): PlainTextBook {
        if (file.length() > MAX_INPUT_BYTES) throw BookConversionException(BookConversionErrorCode.FILE_TOO_LARGE)
        return parse(PlainTextDecoder.readLines(file), fileName, labels)
    }

    /**
     * Tách chương từ các dòng đã đọc.
     *
     * @param lines Các dòng đã làm sạch.
     * @param fileName Tên gốc của file.
     * @param labels Cách đặt tên cho phần không có tiêu đề.
     * @return Sách đã tách chương.
     * @throws BookConversionException Nếu không có chữ nào.
     */
    internal fun parse(lines: List<String>, fileName: String, labels: PlainTextLabels): PlainTextBook {
        val head = lines.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(METADATA_LINES).toList()
        val title = head.firstNotNullOfOrNull { TITLE_LINE.matchEntire(it)?.groupValues?.get(1)?.trim() }
            ?: titleFromFileName(fileName)
        val author = head.firstNotNullOfOrNull { AUTHOR_LINE.matchEntire(it)?.groupValues?.get(1)?.trim() }.orEmpty()

        val wrapped = isHardWrapped(lines)
        val sections = splitSections(lines, ChapterHeadings.find(lines, requireBlankBefore = wrapped), wrapped)
        val chapters = if (sections.none { it.title != null }) {
            splitUntitled(sections.flatMap { it.paragraphs }, title, labels)
        } else {
            val opening = Section(null, sections.first().paragraphs.filterNot { isBookInfo(it, title) })
            mergeEmptySections(listOf(opening) + sections.drop(1), title).flatMap { splitLongChapter(it, labels) }
        }
        if (chapters.isEmpty()) throw BookConversionException(BookConversionErrorCode.INVALID_OR_CORRUPTED_FILE)

        // Lấy mẫu ở giữa sách: phần đầu hay có tên trang chia sẻ, địa chỉ web làm đoán sai.
        val sample = StringBuilder()
        chapters.drop(chapters.size / 2).asSequence().flatMap { it.paragraphs }
            .takeWhile { sample.length < BookTextLanguage.SAMPLE_CHARS }
            .forEach { sample.append(it).append(' ') }
        return PlainTextBook(title, author, BookTextLanguage.guess(sample.toString()), chapters)
    }

    /** Phần văn bản nằm dưới một tiêu đề; [title] là `null` với phần trước tiêu đề đầu tiên. */
    private class Section(val title: String?, val paragraphs: List<String>)

    /**
     * Cắt file tại các tiêu đề.
     *
     * @param lines Các dòng của file.
     * @param headings Các tiêu đề theo thứ tự.
     * @param wrapped File có bị ngắt dòng cứng không.
     * @return Các phần theo thứ tự, kể cả phần chỉ có tiêu đề.
     */
    private fun splitSections(lines: List<String>, headings: List<ChapterHeading>, wrapped: Boolean): List<Section> {
        val opening = Section(null, buildParagraphs(lines.subList(0, headings.firstOrNull()?.line ?: lines.size), wrapped))
        val sections = headings.mapIndexed { index, heading ->
            val end = headings.getOrNull(index + 1)?.line ?: lines.size
            val paragraphs = buildParagraphs(lines.subList(heading.line + 1, end), wrapped)
            val subtitle = paragraphs.firstOrNull()?.takeIf { heading.bare && paragraphs.size > 1 && isSubtitle(it) }
            if (subtitle == null) Section(heading.title, paragraphs)
            else Section("${heading.title.trimEnd(':', '.', '-', ' ')}: $subtitle", paragraphs.drop(1))
        }
        return listOf(opening) + sections
    }

    /**
     * Nhận ra tên chương nằm ở dòng riêng dưới "Chương 12".
     *
     * @param text Đoạn đầu tiên của chương.
     * @return `true` nếu đoạn ngắn, viết hoa đầu và không kết thúc như một câu văn.
     */
    private fun isSubtitle(text: String): Boolean =
        text.length <= MAX_SUBTITLE_LENGTH && text.last() !in SENTENCE_ENDINGS && text.first().isLetterOrDigit() &&
            !text.first().isLowerCase() && METADATA_LINE.find(text) == null

    /**
     * Xử lý các tiêu đề không có nội dung: bỏ mục lục và tiêu đề lặp, giữ tên quyển làm đoạn mở đầu của chương sau nó.
     *
     * @param sections Các phần theo thứ tự.
     * @param bookTitle Tên sách, dùng làm tiêu đề cho phần trước chương đầu tiên.
     * @return Các chương có nội dung.
     */
    private fun mergeEmptySections(sections: List<Section>, bookTitle: String): List<PlainTextChapter> {
        val titlesWithBody = sections.filter { it.paragraphs.isNotEmpty() }.mapNotNullTo(HashSet()) { it.title?.let(::titleKey) }
        val chapters = mutableListOf<PlainTextChapter>()
        val waiting = mutableListOf<String>()
        sections.forEach { section ->
            when {
                section.paragraphs.isNotEmpty() -> {
                    chapters += PlainTextChapter(section.title ?: bookTitle, waiting + section.paragraphs)
                    waiting.clear()
                }
                section.title != null && titleKey(section.title) !in titlesWithBody -> waiting += section.title
            }
        }
        if (waiting.isNotEmpty()) {
            val last = chapters.removeLastOrNull() ?: PlainTextChapter(bookTitle, emptyList())
            chapters += last.copy(paragraphs = last.paragraphs + waiting)
        }
        return chapters
    }

    /**
     * Nhận ra dòng ở đầu file chỉ nhắc lại thông tin sách, để sách mở ra ở chương đầu chứ không phải một trang vài chữ.
     *
     * @param text Một đoạn trước chương đầu tiên.
     * @param bookTitle Tên sách.
     * @return `true` với dòng tên sách, tác giả hoặc chữ "Mục lục" đứng một mình.
     */
    private fun isBookInfo(text: String, bookTitle: String): Boolean =
        titleKey(text) == titleKey(bookTitle) || TITLE_LINE.matches(text) || AUTHOR_LINE.matches(text) || CONTENTS_LABEL.matches(text)

    /**
     * Khóa so sánh hai tiêu đề, bỏ qua khác biệt về dấu câu, khoảng trắng và chữ hoa.
     *
     * @param title Tiêu đề.
     * @return Chỉ gồm chữ và số viết thường.
     */
    private fun titleKey(title: String): String = title.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Chia văn bản không có tiêu đề chương thành các phần dài vừa phải, để mục lục và tiến độ đọc còn ý nghĩa.
     *
     * @param paragraphs Các đoạn của cả sách.
     * @param bookTitle Tên sách, dùng làm tiêu đề khi văn bản đủ ngắn để giữ một phần.
     * @param labels Cách đặt tên các phần.
     * @return Các phần; rỗng nếu không có đoạn nào.
     */
    private fun splitUntitled(paragraphs: List<String>, bookTitle: String, labels: PlainTextLabels): List<PlainTextChapter> {
        val parts = chunk(paragraphs, PART_CHARS)
        return if (parts.size == 1) listOf(PlainTextChapter(bookTitle, parts.single()))
        else parts.mapIndexed { index, part -> PlainTextChapter(labels.part(index + 1), part) }
    }

    /**
     * Chia chương dài bất thường (thường do các chương sau không có tiêu đề), vì trang đọc và giọng đọc nạp cả chương
     * một lần.
     *
     * @param chapter Chương cần xét.
     * @param labels Cách đặt tên các mảnh.
     * @return Chính chương đó, hoặc các mảnh theo thứ tự.
     */
    private fun splitLongChapter(chapter: PlainTextChapter, labels: PlainTextLabels): List<PlainTextChapter> {
        if (chapter.paragraphs.sumOf { it.length } <= MAX_CHAPTER_CHARS) return listOf(chapter)
        val parts = chunk(chapter.paragraphs, PART_CHARS)
        return parts.mapIndexed { index, part ->
            PlainTextChapter(labels.chapterPart(chapter.title, index + 1, parts.size), part)
        }
    }

    /**
     * Gom các đoạn liền nhau thành nhóm khoảng [size] ký tự, không cắt giữa đoạn.
     *
     * @param paragraphs Các đoạn văn.
     * @param size Độ dài mong muốn của mỗi nhóm.
     * @return Các nhóm theo thứ tự; nhóm cuối quá ngắn được nhập vào nhóm trước.
     */
    private fun chunk(paragraphs: List<String>, size: Int): List<List<String>> {
        val chunks = mutableListOf<MutableList<String>>()
        var length = size
        paragraphs.forEach { paragraph ->
            if (length >= size) {
                chunks += mutableListOf<String>()
                length = 0
            }
            chunks.last() += paragraph
            length += paragraph.length
        }
        if (chunks.size > 1 && length < size / 4) chunks.removeAt(chunks.lastIndex).let { chunks.last() += it }
        return chunks
    }

    /**
     * Dựng đoạn văn từ các dòng.
     *
     * @param lines Các dòng của một chương.
     * @param wrapped `true` nếu mỗi đoạn bị ngắt thành nhiều dòng; `false` nếu mỗi dòng là một đoạn.
     * @return Các đoạn không rỗng.
     */
    private fun buildParagraphs(lines: List<String>, wrapped: Boolean): List<String> {
        val paragraphs = mutableListOf<String>()
        val current = StringBuilder()
        var previousLength = 0
        lines.forEach { line ->
            val text = line.trim()
            if (text.isEmpty() || text.first() in RULE_CHARS && RULE_LINE.matches(text)) {
                flush(current, paragraphs)
                return@forEach
            }
            // Trong file ngắt dòng cứng, đoạn mới bắt đầu khi thụt đầu dòng, hoặc khi dòng trước hết câu mà còn thừa chỗ.
            val startsParagraph = !wrapped || line.startsWith("  ") || line.startsWith(' ') && text.first() in DIALOGUE_DASHES ||
                (current.isNotEmpty() && current.last() in PARAGRAPH_ENDINGS &&
                    (previousLength < SHORT_LINE_LENGTH || text.first() in DIALOGUE_DASHES))
            if (startsParagraph) flush(current, paragraphs)
            if (current.isNotEmpty() && current.last() != '-') current.append(' ')
            current.append(text)
            previousLength = text.length
        }
        flush(current, paragraphs)
        return paragraphs
    }

    /**
     * Đưa đoạn đang ghép vào danh sách; đoạn dài bất thường (file không xuống dòng) được cắt ở cuối câu.
     *
     * @param current Đoạn đang ghép, được xóa sau khi gọi.
     * @param paragraphs Danh sách nhận đoạn.
     */
    private fun flush(current: StringBuilder, paragraphs: MutableList<String>) {
        if (current.isEmpty()) return
        var start = 0
        while (current.length - start > MAX_PARAGRAPH_CHARS) {
            val from = start + SPLIT_PARAGRAPH_CHARS
            val limit = start + MAX_PARAGRAPH_CHARS
            val cut = (from until limit).firstOrNull { current[it] in SPLIT_ENDINGS && (current[it] == '。' || current[it + 1] == ' ') }
                ?: (from until limit).firstOrNull { current[it] == ' ' }
                ?: (limit - 1)
            paragraphs += current.substring(start, cut + 1).trim()
            start = cut + 1
        }
        current.substring(start).trim().takeIf { it.isNotEmpty() }?.let { paragraphs += it }
        current.clear()
    }

    /**
     * Nhận ra file bị ngắt dòng cứng ở một độ rộng cố định (kiểu Project Gutenberg, chép từ PDF).
     *
     * Ở file thường mỗi dòng là một đoạn nên hầu hết kết thúc bằng dấu câu; ở file ngắt cứng phần lớn dòng dừng giữa câu
     * và dài gần bằng nhau.
     *
     * @param lines Các dòng của file.
     * @return `true` nếu phải ghép dòng thành đoạn.
     */
    private fun isHardWrapped(lines: List<String>): Boolean {
        val lengths = mutableListOf<Int>()
        var unfinished = 0
        for (index in 0 until lines.size - 1) {
            if (lines[index].isBlank() || lines[index + 1].isBlank()) continue
            val text = lines[index].trim()
            lengths += text.length
            if (text.last() !in PARAGRAPH_ENDINGS) unfinished++
            if (lengths.size >= WRAP_SAMPLE_LINES) break
        }
        if (lengths.size < MIN_WRAP_LINES || unfinished < lengths.size * WRAP_UNFINISHED_RATIO) return false
        lengths.sort()
        return lengths[lengths.size / 2] >= MIN_WRAP_WIDTH && lengths[lengths.size * 19 / 20] <= MAX_WRAP_WIDTH
    }

    /**
     * Lấy tên sách từ tên file, ưu tiên phần trong ngoặc 《》.
     *
     * @param fileName Tên file gốc.
     * @return Tên sách đọc được.
     */
    private fun titleFromFileName(fileName: String): String {
        val name = fileName.substringAfterLast('/').replace(TEXT_EXTENSION, "")
        val quoted = QUOTED_TITLE.find(name)?.groupValues?.get(1)
        val words = (quoted ?: name).replace('_', ' ').let { if (' ' in it.trim()) it else it.replace('-', ' ') }
        return words.replace(SPACES, " ").trim().ifEmpty { fileName }
    }

    private const val METADATA_LINES = 40
    private const val METADATA_LABELS = "tác giả|tac gia|author|作者|tên truyện|tên sách|tựa truyện|tựa đề|truyện|tác phẩm|title|书名"
    private val AUTHOR_LINE = Regex("^(?:tác giả|tac gia|author|作者)\\s*[：:]\\s*(.{1,80})$", RegexOption.IGNORE_CASE)
    private val TITLE_LINE = Regex(
        "^(?:tên truyện|tên sách|tựa truyện|tựa đề|truyện|tác phẩm|title|书名)\\s*[：:]\\s*(.{1,150})$",
        RegexOption.IGNORE_CASE
    )
    private val METADATA_LINE = Regex("^(?:$METADATA_LABELS|nguồn|dịch|dịch giả|converter|edit|editor|biên)\\s*[：:]", RegexOption.IGNORE_CASE)
    private val CONTENTS_LABEL = Regex("^(?:mục lục|danh sách chương|目录)\\s*[：:]?$", RegexOption.IGNORE_CASE)
    private val TEXT_EXTENSION = Regex("\\.(?:txt|text)$", RegexOption.IGNORE_CASE)
    private val QUOTED_TITLE = Regex("《(.+?)》")
    private val SPACES = Regex("\\s+")

    /** Dòng kẻ trang trí; "***" và "......" được giữ vì là dấu ngắt cảnh và lời thoại im lặng. */
    private val RULE_LINE = Regex("^[=\\-_~#+—–\\s]{3,}$")
    private const val RULE_CHARS = "=-_~#+—–"

    private const val SENTENCE_ENDINGS = ".!?…:;,\"”»。！？”"
    private const val PARAGRAPH_ENDINGS = ".!?…:;\"”»’')]*。！？：；」』"
    private const val SPLIT_ENDINGS = ".!?…。！？"
    private const val DIALOGUE_DASHES = "-–—"
    private const val MAX_SUBTITLE_LENGTH = 80
    private const val MAX_CHAPTER_CHARS = 120_000
    private const val PART_CHARS = 20_000
    private const val MAX_PARAGRAPH_CHARS = 6_000
    private const val SPLIT_PARAGRAPH_CHARS = 1_000
    private const val SHORT_LINE_LENGTH = 45
    private const val WRAP_SAMPLE_LINES = 5_000
    private const val MIN_WRAP_LINES = 20
    private const val WRAP_UNFINISHED_RATIO = 0.4
    private const val MIN_WRAP_WIDTH = 45
    private const val MAX_WRAP_WIDTH = 130
}
