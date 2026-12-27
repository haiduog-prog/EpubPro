package com.epubpro.feature.reader.suggest

import com.epubpro.core.reader.filter.ContentSanitizer
import com.epubpro.core.reader.filter.WholeParagraphFilter
import com.epubpro.core.storage.DismissedSuggestion
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.isJavaScriptCompatibleRegex
import com.epubpro.feature.reader.recap.StoryRecapBuilder
import java.util.Locale
import kotlin.math.ceil

/** Vì sao một dòng bị coi là rác. */
enum class JunkKind { PROMO, REPEATED }

/**
 * Một dòng rác được gợi ý lọc.
 *
 * @property pattern Mẫu của quy tắc cả đoạn: chữ thường hoặc Regex.
 * @property isRegex `true` nếu [pattern] là Regex.
 * @property example Dòng đầu tiên gặp, để người đọc duyệt.
 * @property chapterCount Số chương đã quét có dòng này.
 * @property occurrences Số lần gặp.
 * @property kind Dấu hiệu nhận ra.
 */
data class JunkSuggestion(
    val pattern: String,
    val isRegex: Boolean,
    val example: String,
    val chapterCount: Int,
    val occurrences: Int,
    val kind: JunkKind
) {
    /** Khóa duy nhất trong danh sách gợi ý. */
    val key: String get() = "$isRegex:$pattern"
}

/**
 * Tìm dòng rác trong sách bằng quy tắc chữ: câu quảng cáo, link, kêu gọi ủng hộ, và đoạn lặp ở nhiều chương.
 *
 * Nạp từng chương bằng [addChapter] nên không giữ cả sách; chỉ đoạn ngắn mới được nhớ làm ứng viên. Chỉ gợi ý,
 * người đọc duyệt, nên khi không chắc thì bỏ qua. Không dùng chung giữa nhiều luồng.
 *
 * @param filterPreferences Quy tắc hiện có; dòng đã được xử lý thì không gợi ý.
 * @param dismissed Gợi ý người đọc đã bỏ qua của sách này.
 */
class JunkLineFinder(
    filterPreferences: ContentFilterPreferences,
    dismissed: List<DismissedSuggestion> = emptyList()
) {
    private val displayRules = filterPreferences.forDisplay()
    private val handledRules = if (displayRules.isFilterEnabled) {
        WholeParagraphFilter.compile(displayRules.rules)
    } else {
        emptyList()
    }
    private val dismissedRules = WholeParagraphFilter.compile(
        dismissed.filterNot { it.isReading }
            .map { ContentFilterRule(pattern = it.pattern, isRegex = it.isRegex, isWholeParagraph = true) }
    )
    private val groups = LinkedHashMap<String, Group>()

    /** Mã băm của dòng không quảng cáo và chương gặp lần đầu. */
    private val seenOnce = HashMap<Long, Int>()
    private var chapters = 0

    /**
     * Xét các đoạn của một chương.
     *
     * @param title Tên chương, để không gợi ý dòng ghi lại tên chương.
     * @param paragraphs Chữ từng đoạn như `TtsTextParser.paragraphTexts` trả về.
     */
    fun addChapter(title: String, paragraphs: List<String>) {
        chapters++
        paragraphs.forEach { paragraph ->
            val line = WholeParagraphFilter.normalize(paragraph)
            if (line.length > MAX_LINE_LENGTH || SEPARATOR.matches(line) ||
                StoryRecapBuilder.isHeading(line, title)
            ) {
                return@forEach
            }
            val isDialogue = DIALOGUE_START.containsMatchIn(line)
            val score = promoScore(line)
            val isCertain = isCertainPromo(line, score)
            val isPromo = isCertain || (score > 0 && !isUnlikelyPromo(line))
            if (!isPromo && !canBeRepeatedJunk(line, isDialogue)) return@forEach
            if (isHandled(line)) return@forEach
            if (isPromo) addPromo(line, isCertain) else addRepeated(line)
        }
    }

    /**
     * Gom các dòng đã gặp thành gợi ý.
     *
     * @return Gợi ý gặp ở nhiều chương nhất đứng trước, tối đa [MAX_SUGGESTIONS].
     */
    fun suggestions(): List<JunkSuggestion> {
        val minimumRepeats = maxOf(MIN_REPEATED_CHAPTERS, ceil(chapters * REPEATED_SHARE).toInt())
        return groups.values
            .filter {
                it.isCertain || it.chapterCount >= if (it.isPromo) MIN_REPEATED_CHAPTERS else minimumRepeats
            }
            .sortedWith(compareByDescending<Group> { it.chapterCount }.thenByDescending { it.occurrences })
            .take(MAX_SUGGESTIONS)
            .map { it.toSuggestion() }
    }

    /**
     * Ghi một dòng không có dấu hiệu quảng cáo. Dòng phải y hệt mới vào chung nhóm, vì câu truyện kiểu "nhận được
     * 10 điểm" cũng chỉ khác nhau ở số. Gần như mọi câu kể đều qua đây một lần, nên lần đầu chỉ nhớ mã băm.
     *
     * @param line Dòng đã chuẩn hóa.
     */
    private fun addRepeated(line: String) {
        val key = line.lowercase(Locale.ROOT)
        val hash = key.fold(FNV_OFFSET) { hash, char -> (hash xor char.code.toLong()) * FNV_PRIME }
        val firstChapter = seenOnce[hash]
        if (firstChapter == null) {
            seenOnce[hash] = chapters
            return
        }
        groups.getOrPut(key) {
            Group(line, emptyList(), isPromo = false).apply { count(firstChapter) }
        }.count(chapters)
    }

    /**
     * Ghi một dòng có dấu hiệu quảng cáo; các dòng chỉ khác số hoặc link vào chung nhóm.
     *
     * @param line Dòng đã chuẩn hóa.
     * @param isCertain Đủ chắc để gợi ý dù chỉ gặp một lần.
     */
    private fun addPromo(line: String, isCertain: Boolean) {
        val tokens = TOKEN.findAll(line).toList()
        val key = buildString {
            var last = 0
            tokens.forEach {
                append(line, last, it.range.first)
                append(if (it.groups[HOST_GROUP] == null) NUMBER_MARK else LINK_MARK)
                last = it.range.last + 1
            }
            append(line, last, line.length)
        }.lowercase(Locale.ROOT)
        val group = groups.getOrPut(key) { Group(line, tokens, isPromo = true) }
        group.isCertain = group.isCertain || isCertain
        group.count(chapters)
        tokens.forEachIndexed { index, token ->
            if (!token.value.equals(group.tokens[index].value, ignoreCase = true)) group.differing += index
            token.groups[HOST_GROUP]?.let {
                group.hosts.getOrPut(index) { LinkedHashSet() } += it.value.lowercase(Locale.ROOT)
            }
        }
    }

    /**
     * Cho biết một dòng không có dấu hiệu quảng cáo có đủ dài và không phải lời thoại để xét lặp lại hay không.
     *
     * @param line Dòng đã chuẩn hóa.
     * @param isDialogue Dòng mở đầu như lời thoại.
     * @return `true` khi được đếm để tìm dòng lặp.
     */
    private fun canBeRepeatedJunk(line: String, isDialogue: Boolean): Boolean =
        !isDialogue && line.length >= MIN_REPEATED_LENGTH && line.none { it in QUOTES } &&
            line.split(' ').size >= MIN_REPEATED_WORDS

    /**
     * Cho biết dòng đã bị quy tắc đang dùng xóa, hoặc đã được bỏ qua.
     *
     * @param line Dòng đã chuẩn hóa.
     * @return `true` khi không cần gợi ý nữa.
     */
    private fun isHandled(line: String): Boolean =
        WholeParagraphFilter.match(line, dismissedRules) != null ||
            WholeParagraphFilter.match(line, handledRules) != null ||
            ContentSanitizer.sanitize(line, displayRules).none { it.isLetterOrDigit() }

    /**
     * Các dòng gom chung.
     *
     * @property example Dòng đầu tiên gặp.
     * @property tokens Số và link của dòng đầu tiên.
     * @property isPromo Có dấu hiệu quảng cáo.
     */
    private class Group(val example: String, val tokens: List<MatchResult>, val isPromo: Boolean) {
        var occurrences = 0
        var chapterCount = 0
        private var lastChapter = 0

        /** Đủ chắc là quảng cáo để gợi ý dù chỉ gặp một lần. */
        var isCertain = false

        /** Vị trí các số, link có giá trị khác nhau giữa các dòng. */
        val differing = HashSet<Int>()

        /** Tên miền đã thấy ở từng vị trí link. */
        val hosts = HashMap<Int, LinkedHashSet<String>>()

        /**
         * Đếm thêm một lần gặp.
         *
         * @param chapter Số thứ tự chương đang quét.
         */
        fun count(chapter: Int) {
            occurrences++
            if (lastChapter != chapter) {
                lastChapter = chapter
                chapterCount++
            }
        }

        /**
         * Chuyển nhóm thành gợi ý. Chỉ chỗ thật sự khác nhau mới thành `\d+` hoặc mẫu link theo đúng tên miền đã
         * thấy, nên Regex không khớp rộng hơn các dòng đã gặp.
         *
         * @return Gợi ý chữ thường khi các dòng giống nhau, Regex khi khác số hoặc link.
         */
        fun toSuggestion(): JunkSuggestion {
            val regex = differing.takeIf { it.isNotEmpty() }?.let {
                buildString {
                    var last = 0
                    tokens.forEachIndexed { index, token ->
                        append(escape(example.substring(last, token.range.first)))
                        append(
                            when {
                                index !in differing -> escape(token.value)
                                token.groups[HOST_GROUP] == null -> "\\d+"
                                else -> linkPattern(hosts.getValue(index))
                            }
                        )
                        last = token.range.last + 1
                    }
                    append(escape(example.substring(last)))
                }
            }?.takeIf(::isJavaScriptCompatibleRegex)
            return JunkSuggestion(
                pattern = regex ?: example,
                isRegex = regex != null,
                example = example,
                chapterCount = chapterCount,
                occurrences = occurrences,
                kind = if (isPromo) JunkKind.PROMO else JunkKind.REPEATED
            )
        }
    }

    companion object {
        /** Số chương tối đa được quét; sách dài hơn thì lấy mẫu rải đều. */
        const val MAX_SCANNED_CHAPTERS = 200

        /**
         * Cho biết một đoạn chắc chắn không phải chữ truyện: dấu ngăn cảnh hoặc quảng cáo của trang đăng.
         *
         * @param paragraph Chữ của cả đoạn.
         * @return `true` khi không nên trích đoạn này làm nội dung truyện.
         */
        internal fun isCertainJunk(paragraph: String): Boolean {
            val line = WholeParagraphFilter.normalize(paragraph)
            return SEPARATOR.matches(line) || isCertainPromo(line, promoScore(line))
        }

        /**
         * Cho biết điểm quảng cáo có đủ chắc không; lời thoại và dòng dài cần thêm một dấu hiệu.
         *
         * @param line Dòng đã chuẩn hóa.
         * @param score Điểm từ [promoScore].
         * @return `true` khi đủ chắc dù chỉ gặp một lần.
         */
        private fun isCertainPromo(line: String, score: Int): Boolean =
            score >= if (isUnlikelyPromo(line)) CERTAIN_SCORE + 1 else CERTAIN_SCORE

        /**
         * Cho biết dòng khó là quảng cáo vì giống lời thoại hoặc quá dài.
         *
         * @param line Dòng đã chuẩn hóa.
         * @return `true` khi cần dấu hiệu chắc hơn.
         */
        private fun isUnlikelyPromo(line: String): Boolean =
            line.length > LONG_LINE_LENGTH || DIALOGUE_START.containsMatchIn(line)

        /**
         * Chấm điểm quảng cáo của dòng: dấu hiệu chắc 2 điểm, dấu hiệu yếu 1 điểm, giọng nói với người đọc thêm 1 điểm
         * khi đã có dấu hiệu khác.
         *
         * @param line Dòng đã chuẩn hóa.
         * @return Điểm; `0` khi không có dấu hiệu nào.
         */
        private fun promoScore(line: String): Int {
            val lower = line.lowercase(Locale.ROOT)
            val score = STRONG_SIGNALS.count { it.containsMatchIn(lower) } * CERTAIN_SCORE +
                WEAK_SIGNALS.count { it.containsMatchIn(lower) }
            return if (score == 0) 0 else score + READER_ADDRESS.count { it.containsMatchIn(lower) }
        }

        /**
         * Chọn các chương cần quét.
         *
         * @param chapterCount Số chương của sách.
         * @return Mọi chương, hoặc [MAX_SCANNED_CHAPTERS] chương rải đều gồm chương đầu và cuối.
         */
        fun sampleChapters(chapterCount: Int): List<Int> =
            if (chapterCount <= MAX_SCANNED_CHAPTERS) {
                List(chapterCount) { it }
            } else {
                List(MAX_SCANNED_CHAPTERS) {
                    (it.toLong() * (chapterCount - 1) / (MAX_SCANNED_CHAPTERS - 1)).toInt()
                }
            }

        /**
         * Thoát các ký tự đặc biệt của Regex theo cách cả Kotlin và JavaScript hiểu (không dùng `\Q…\E`).
         *
         * @param text Chữ nguyên văn.
         * @return Mẫu khớp đúng [text].
         */
        private fun escape(text: String): String = text.replace(REGEX_SYNTAX) { "\\" + it.value }

        /**
         * Mẫu link hẹp: chỉ các tên miền đã thấy, đường dẫn phía sau được phép khác.
         *
         * @param hosts Tên miền đã thấy.
         * @return Mẫu Regex của link.
         */
        private fun linkPattern(hosts: Set<String>): String {
            val names = hosts.joinToString("|", transform = ::escape)
            val host = if (hosts.size > 1) "(?:$names)" else names
            return "(?:https?://)?(?:www\\.)?$host(?:/[A-Za-z0-9_\\-./?=&%#~+]*)?"
        }

        private const val MAX_LINE_LENGTH = 400
        private const val LONG_LINE_LENGTH = 200
        private const val MIN_REPEATED_LENGTH = 30
        private const val MIN_REPEATED_WORDS = 5
        private const val MIN_REPEATED_CHAPTERS = 3
        private const val REPEATED_SHARE = 0.05
        private const val MAX_SUGGESTIONS = 100
        private const val HOST_GROUP = 1
        private const val CERTAIN_SCORE = 2
        private const val FNV_OFFSET = -3750763034362895579L
        private const val FNV_PRIME = 1099511628211L
        private const val LINE_START = "^[\\p{P}\\p{S} ]*"
        private const val NUMBER_MARK = '\u0001'
        private const val LINK_MARK = '\u0002'
        private const val QUOTES = "\"“”«»「」『』"

        private const val DOMAIN =
            "(?:[a-z0-9-]+\\.)+(?:com|net|vn|org|info|xyz|me|io|cc|vip|top|app|site|online|tv|biz|club)" +
                "(?![\\p{L}\\p{N}])"

        /** Link (nhóm 1 là tên miền) hoặc dãy số. */
        private val TOKEN = Regex(
            "(?<![\\p{L}\\p{N}])(?:https?://)?(?:www\\.)?($DOMAIN)" +
                "(?:/[A-Za-z0-9_\\-./?=&%#~+]*[A-Za-z0-9_\\-/=&%#~+])?|[0-9]+",
            RegexOption.IGNORE_CASE
        )

        private val REGEX_SYNTAX = Regex("""[\\.\[\]{}()*+?^$|]""")

        /** Dấu ngăn cảnh: không có chữ, hoặc chỉ gồm ký hiệu với o, 0, x. */
        private val SEPARATOR = Regex("""[^\p{L}]*|[\p{P}\p{S} 0oOxX]*""")

        private val DIALOGUE_START = Regex("""^(?:[-–—]\s*(?![-–—\s])|["“«「『‘'])""")

        /** Dấu hiệu đủ chắc để gợi ý ngay từ lần gặp đầu; mọi mẫu chạy trên chữ thường. */
        private val STRONG_SIGNALS = listOf(
            // Link, tên miền.
            """https?://|(?<![\p{L}\p{N}])(?:www\.|t\.me/|$DOMAIN)""",
            // Truyện được đăng ở nơi khác.
            """(truyện|chương|bản dịch)[^.!?]{0,40}(đăng|cập nhật|phát hành)[^.!?]{0,30} (tại|ở) (website|web|diễn đàn)""",
            """$LINE_START(tải|cài) (app|ứng dụng)[^.!?]{0,30}(đọc|truyện)""",
            // Ghi nguồn, người làm bản chữ.
            """${LINE_START}nguồn\s*[:：]""",
            """(?<![\p{L}\p{N}])(converter|convert(ed)? by|bản convert)(?![\p{L}\p{N}])|người (convert|dịch|biên tập|đăng)\s*[:：]""" +
                """|$LINE_START(convert|dịch giả|dịch|biên tập|editor|edit|beta|nhóm dịch|team dịch|poster)\s*[:：]""",
            // Số nhận tiền ủng hộ.
            """momo\s*[:：]|(?<![\p{L}\p{N}])(stk|số tài khoản)\s*[:：]|ủng hộ (cho )?(convert|nhóm dịch(?! chuyển))""",
            // Xin phiếu ngay đầu dòng, hoặc loại phiếu chỉ có ở trang đăng truyện.
            """nguyệt phiếu|$LINE_START(cầu|xin) (phiếu đề cử|đề cử|vote|like)(?!\p{L})""",
            """$LINE_START(fanpage|group|nhóm (zalo|facebook|fb|telegram|discord)|zalo|telegram)\s*[:：]\s*\S""",
            // Dấu cuối chương của trang đăng.
            """$LINE_START(chưa xong|chưa hết)[, ]*còn tiếp[\p{P}\p{S} ]*$"""
        ).map(::Regex)

        /** Dấu hiệu câu truyện cũng có thể có: cần thêm dấu hiệu khác, hoặc phải lặp ở nhiều chương. */
        private val WEAK_SIGNALS = listOf(
            """(truyện|chương|bản dịch)[^.!?]{0,40}(đăng|cập nhật|phát hành)[^.!?]{0,30}(tại|trên)(?!\p{L})""" +
                """|(đọc|xem) (truyện|chương|tiếp truyện|thêm truyện)[^.!?]{0,30}(tại|trên)(?!\p{L})""" +
                """|(tải|cài) (app|ứng dụng)[^.!?]{0,30}(đọc|truyện)""",
            """bản dịch (của|by|được thực hiện bởi)""",
            """(?<![\p{L}\p{N}])(donate|paypal)(?![\p{L}\p{N}])|(ví|qua) momo""" +
                """|ủng hộ[^.!?]{0,30}(tác giả|dịch giả|truyện|cà phê|cafe|ly trà)""",
            """kim phiếu|kim đậu|phiếu đề cử|(?<!yêu )(cầu|xin|nhớ|bấm|hãy)( mọi người| các bạn)? đề cử(?!\p{L})""" +
                """|đề cử cho (truyện|converter|bộ truyện)|(?<!yêu )(cầu|xin) (vote|phiếu|like)(?!\p{L})""" +
                """|(vote|đánh giá)[^.!?]{0,15}\d{1,2}\s*(sao|⭐)|đánh giá[^.!?]{0,30}điểm[^.!?]{0,20}cuối chương""",
            """(tham gia|vào|join|theo dõi|like|follow|ghé|mời)[^.!?]{0,30}(nhóm|group|fanpage|page|kênh)""" +
                """[^.!?]{0,20}(zalo|telegram|facebook|(?<!\p{L})fb(?!\p{L})|discord|youtube)""" +
                """|(theo dõi|like|follow) (fanpage|page)(?!\p{L})"""
        ).map(::Regex)

        /** Giọng nói với người đọc: tự nó không phải rác, chỉ làm dấu hiệu yếu chắc hơn. */
        private val READER_ADDRESS = listOf(
            """$LINE_START(nhớ|hãy|mời|xin|cầu|tham gia|theo dõi|ghé|ủng hộ|like|vote|follow|join|donate|đọc truyện)(?!\p{L})""",
            """(các bạn|các đạo hữu|mọi người|quý độc giả|bạn đọc|giúp mình|cho mình|để mình)(?!\p{L})""",
            """(ra|bạo|thêm|bỏ lỡ) chương|chương mới|nhóm dịch(?! chuyển)"""
        ).map(::Regex)
    }
}
