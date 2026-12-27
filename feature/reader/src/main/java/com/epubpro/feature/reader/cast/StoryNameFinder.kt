package com.epubpro.feature.reader.cast

import com.epubpro.core.reader.tts.SpeechPlanner
import java.text.Normalizer
import java.util.Locale

/**
 * Một tên nhân vật gợi ý.
 *
 * @property name Tên như viết trong truyện.
 * @property speechCount Số lần làm chủ ngữ của mệnh đề nói.
 * @property mentionCount Số lần được nhắc.
 */
data class NameCandidate(val name: String, val speechCount: Int, val mentionCount: Int)

/**
 * Tìm tên nhân vật trong chữ truyện bằng quy tắc: cụm viết hoa hay làm chủ ngữ của câu nói hoặc lặp nhiều. Kết quả
 * chỉ là gợi ý để người đọc chọn, nên không cần đúng tuyệt đối.
 */
object StoryNameFinder {

    /**
     * Gợi ý tên nhân vật từ chữ đã đọc.
     *
     * @param paragraphs Các đoạn theo thứ tự truyện, mỗi đoạn là các câu chữ hiển thị.
     * @return Tối đa [MAX_NAMES] tên, người nói nhiều trước rồi tới người được nhắc nhiều.
     */
    fun find(paragraphs: List<List<String>>): List<NameCandidate> {
        val mentions = HashMap<String, Int>()
        val inSentence = HashSet<String>()
        val speeches = HashMap<String, Int>()
        val normalized = paragraphs.map { Normalizer.normalize(it.joinToString(" "), Normalizer.Form.NFC) }
        val knownRuns = knownRuns(normalized)
        normalized.forEach { paragraph ->
            CAPITALIZED_RUN.findAll(paragraph).forEach { match ->
                if (isKindOfBeing(paragraph, match)) return@forEach
                val name = nameIn(match.value, knownRuns) ?: return@forEach
                mentions.merge(name, 1, Int::plus)
                // Bỏ được từ đầu cụm thì tên không còn đứng đầu câu.
                if (!match.value.startsWith(name) || !startsSentence(paragraph, match.range.first)) inSentence += name
            }
            SpeechPlanner.speechClauses(paragraph).forEach { clause ->
                speakerIn(clause, knownRuns)?.let { speeches.merge(it, 1, Int::plus) }
            }
        }
        return mentions.mapNotNull { (name, count) ->
            val spoken = speeches[name] ?: 0
            val words = name.split(' ')
            // Một từ chỉ đứng đầu câu thì có thể chỉ là chữ thường được viết hoa.
            val isProperNoun = words.size > 1 || name in inSentence
            val isCandidate = isProperNoun && (spoken > 0 || count >= MIN_MENTIONS) && !isExcluded(words, spoken)
            NameCandidate(name, spoken, count).takeIf { isCandidate }
        }.sortedWith(
            compareByDescending<NameCandidate> { it.speechCount }
                .thenByDescending { it.mentionCount }
                .thenBy { it.name }
        ).take(MAX_NAMES)
    }

    /**
     * Gom các cụm viết hoa chắc chắn không dính từ thường ở đầu câu: đứng giữa câu, hoặc mở đầu bằng từ không nằm
     * trong [NAME_OR_WORD].
     *
     * @param paragraphs Các đoạn đã chuẩn hóa NFC.
     * @return Các cụm đã bỏ từ thường đứng đầu.
     */
    private fun knownRuns(paragraphs: List<String>): Set<String> {
        val runs = HashSet<String>()
        paragraphs.forEach { paragraph ->
            CAPITALIZED_RUN.findAll(paragraph).forEach { match ->
                val run = withoutLeadingWords(match.value)
                val isSure = !match.value.startsWith(run) || !startsSentence(paragraph, match.range.first) ||
                    run.substringBefore(' ').lowercase(Locale.ROOT) !in NAME_OR_WORD
                if (run.isNotEmpty() && isSure) runs += run
            }
        }
        return runs
    }

    /**
     * Cho biết vị trí có phải đầu câu hay không, nơi từ thường cũng được viết hoa.
     *
     * @param paragraph Cả đoạn.
     * @param position Vị trí cần xét.
     * @return `true` khi ở đầu đoạn hoặc ngay sau dấu kết câu, dấu mở lời thoại.
     */
    private fun startsSentence(paragraph: String, position: Int): Boolean {
        val before = paragraph.substring(0, position).trimEnd()
        return before.isEmpty() || before.last() in SENTENCE_BREAKS
    }

    /**
     * Bỏ các từ không bao giờ mở đầu tên ("Nhưng Lâm Phong") khỏi một cụm viết hoa.
     *
     * @param run Cụm các từ viết hoa liền nhau.
     * @return Phần còn lại, có thể rỗng.
     */
    private fun withoutLeadingWords(run: String): String =
        run.split(' ').dropWhile { it.lowercase(Locale.ROOT) in LEADING_WORDS }.joinToString(" ")

    /**
     * Lấy phần là tên trong một cụm viết hoa. Từ vừa có thể là từ thường vừa có thể mở đầu tên ("Thanh Vân", "Từ
     * Lâm Phong") chỉ bị cắt khi phần còn lại đã đứng riêng ở chỗ khác, còn cả cụm thì chưa.
     *
     * @param run Cụm các từ viết hoa liền nhau.
     * @param knownRuns Kết quả của [knownRuns].
     * @return Tên, hoặc `null` khi không còn gì hay quá dài.
     */
    private fun nameIn(run: String, knownRuns: Set<String>): String? {
        val full = withoutLeadingWords(run)
        val words = full.split(' ')
        val isAmbiguous = words.first().lowercase(Locale.ROOT) in NAME_OR_WORD
        if (isAmbiguous && words.size == 1) return full.takeIf { it in knownRuns }
        val rest = withoutLeadingWords(full.substringAfter(' ', ""))
        val name = if (isAmbiguous && full !in knownRuns && rest in knownRuns) rest else full
        return name.takeIf { it.isNotEmpty() && it.split(' ').size <= MAX_WORDS }
    }

    /**
     * Lấy tên đứng ở vị trí chủ ngữ của một mệnh đề nói.
     *
     * @param clause Mệnh đề giữ chữ hoa thường.
     * @param knownRuns Kết quả của [knownRuns].
     * @return Tên, hoặc `null` khi chủ ngữ không phải tên riêng.
     */
    private fun speakerIn(clause: String, knownRuns: Set<String>): String? {
        val lower = clause.lowercase(Locale.ROOT)
        if (lower.length != clause.length) return null
        return SpeechPlanner.subjectStarts(lower).firstNotNullOfOrNull { start ->
            CAPITALIZED_RUN.matchAt(clause, start)
                ?.takeUnless { isKindOfBeing(clause, it) }
                ?.let { nameIn(it.value, knownRuns) }
        }
    }

    /**
     * Cho biết cụm viết hoa chỉ là phần đầu của tên loài hoặc đồ vật: "Hồ tộc", "Thực nhân ma", "Tượng đá".
     *
     * @param text Chữ chứa cụm.
     * @param run Cụm viết hoa.
     * @return `true` khi cụm ngắn đứng ngay trước một từ chỉ loài.
     */
    private fun isKindOfBeing(text: String, run: MatchResult): Boolean {
        val next = NEXT_WORD.matchAt(text, run.range.last + 1)?.groupValues?.get(1) ?: return false
        return when (run.value.count { it == ' ' }) {
            0 -> next in KIND_TAILS || next in KIND_OR_VERB
            1 -> next in CLEAR_KIND_TAILS
            else -> false
        }
    }

    /**
     * Loại đại từ, chức danh đứng một mình, địa danh và môn phái.
     *
     * @param words Các từ của tên.
     * @param speechCount Số lần làm người nói; địa danh và môn phái không nói nên người có đuôi trùng vẫn được giữ.
     * @return `true` khi không phải tên người.
     */
    private fun isExcluded(words: List<String>, speechCount: Int): Boolean {
        val lower = words.map { it.lowercase(Locale.ROOT) }
        if (lower.all { it in TITLE_WORDS || it in LEADING_WORDS }) return true
        if (lower.first() in HEADING_WORDS) return true
        return speechCount == 0 && lower.size > 1 && (lower.last() in PLACE_ENDINGS || lower.first() in PLACE_STARTS)
    }

    private const val MAX_NAMES = 20
    private const val MAX_WORDS = 4
    private const val MIN_MENTIONS = 3
    private const val SENTENCE_BREAKS = ".!?…:\"“”«»「」『』-–—"

    private val CAPITALIZED_RUN = Regex(
        """(?<![\p{L}\p{M}\p{N}])\p{Lu}[\p{Ll}\p{M}]*(?![\p{L}\p{N}])(?: \p{Lu}[\p{Ll}\p{M}]*(?![\p{L}\p{N}]))*"""
    )

    private val NEXT_WORD = Regex(""" ([\p{Ll}\p{M}]+)""")

    private val KIND_TAILS = setOf("tộc", "quái", "nữ", "thú", "tinh", "quy")

    /** Chỉ những từ này đủ rõ để loại cả cụm hai từ; "Lâm Phong thú nhận", "tinh nghịch" vẫn là người. */
    private val CLEAR_KIND_TAILS = setOf("tộc", "quái", "nữ")

    /** Cũng là từ thường hay đứng sau tên ("Lâm Phong nhân lúc", "yêu nàng", "đá hắn"), nên chỉ xét cụm một từ. */
    private val KIND_OR_VERB = setOf("nhân", "yêu", "đá")

    private val LEADING_WORDS = setOf(
        "à", "ai", "anh", "ầm", "bà", "bấy", "bên", "bị", "bỗng", "bởi", "các", "cái", "càng", "chỉ", "cho",
        "chưa", "chàng", "chẳng", "có", "còn", "cô", "cùng", "cũng", "cả", "cười", "chúng", "do", "dù", "dứt", "đã",
        "đang", "đây", "đến", "đều", "đi", "điều", "đó", "được", "đột", "đúng", "gã", "giờ", "gì", "hai", "hắn",
        "hay", "hơn", "họ", "hỏi", "không", "khi", "kẻ", "là", "lại", "lão", "lên", "lúc", "lời", "mà", "mặc",
        "một", "mọi", "mình", "mỗi", "muốn", "nào", "nàng", "này", "nên", "nếu", "ngay", "ngươi", "người", "nghe",
        "nhưng", "những", "nhìn", "nói", "nó", "nữa", "ông", "phải", "qua", "quả", "ra", "rằng", "rất", "rồi",
        "sau", "sắc", "sao", "sẽ", "ta", "tại", "tất", "thì", "thế", "theo", "thấy", "thật", "tôi",
        "trên", "trong", "trước", "tuy", "tới", "và", "vào", "vẫn", "vậy", "về", "vì", "việc", "với", "vừa",
        "xem", "xuống", "bây", "liền", "chợt", "tiếng", "giọng", "chậm", "khẽ", "quay", "vốn", "đối", "ngược", "thoáng", "im", "vâng", "ừ", "ồ", "hừ", "ha", "chết"
    )

    /** Từ thường hay đứng đầu câu nhưng cũng là họ hoặc chữ đầu của tên: Thanh Vân, Vô Kỵ, Từ Phượng Niên. */
    private val NAME_OR_WORD = setOf(
        "chính", "hóa", "lập", "nhất", "như", "sở", "thanh", "thực", "toàn", "từ", "vô", "y", "đương"
    )

    private val TITLE_WORDS = setOf(
        "trưởng", "lão", "sư", "phụ", "huynh", "tỷ", "đệ", "muội", "tôn", "nương", "công", "tử", "tiểu", "thư",
        "cô", "thiếu", "gia", "chủ", "tông", "môn", "chưởng", "bang", "giáo", "đại", "nhân", "tiền", "bối", "đạo",
        "hữu", "niên", "nữ", "vương", "hoàng", "thượng", "đế", "điện", "hạ", "phu", "mẫu", "thân"
    )

    private val HEADING_WORDS = setOf("chương", "quyển", "hồi", "tiết")

    /** Không có "phong": đó cũng là tên người rất hay gặp. */
    private val PLACE_ENDINGS = setOf(
        "tông", "môn", "sơn", "thành", "các", "cung", "phái", "cốc", "điện", "phủ", "đảo", "giới", "vực", "trấn",
        "thôn", "quốc", "châu", "lâu", "viện", "đường", "bang", "giáo"
    )

    private val PLACE_STARTS = setOf("núi", "sông", "hồ", "thành")
}
