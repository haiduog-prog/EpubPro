package com.epubpro.feature.reader.check

import com.epubpro.domain.model.IndexedChapter
import com.epubpro.domain.model.IssueConfidence
import com.epubpro.domain.model.StoryIssue
import com.epubpro.domain.model.StoryIssueType
import com.epubpro.feature.reader.suggest.JunkLineFinder

/**
 * Soát lỗi file truyện bằng quy tắc: chương trống, trùng, nhảy số, đảo số, còn chữ Hán, quảng cáo và ngắn bất thường.
 *
 * Nạp lần lượt từng chương bằng [add] nên không giữ chữ của cả sách. Chỉ báo để người đọc xem, không sửa gì. Không dùng
 * chung giữa nhiều luồng.
 */
internal class StoryChecker {
    /**
     * Những gì cần nhớ về một chương sau khi đã xem chữ.
     *
     * @property index Vị trí chương.
     * @property title Tên chương.
     * @property hash Mã băm của phần thân, đổi khi nội dung đổi.
     * @property length Số chữ cái và chữ số của phần thân.
     * @property number Số chương; `null` khi không đánh số.
     * @property isWeakNumber `true` khi số có thể không phải của truyện: tên do app tự đặt hoặc trang thông báo.
     * @property volume Số quyển ghi trong tên.
     * @property isPart Là một phần của chương chia nhỏ.
     * @property isSpecial Ngoại truyện, lời tác giả, thông báo.
     * @property isCut Hết giữa câu.
     * @property hanCount Số chữ Hán.
     * @property hanRun Đoạn chữ Hán liền nhau dài nhất.
     * @property excerpt Chữ đầu chương.
     * @property hanExcerpt Chữ quanh đoạn Hán dài nhất.
     */
    private class Chapter(
        val index: Int,
        val title: String,
        val hash: Long,
        val length: Int,
        val number: Int?,
        val isWeakNumber: Boolean,
        val volume: Int?,
        val isPart: Boolean,
        val isSpecial: Boolean,
        val isCut: Boolean,
        val hanCount: Int,
        val hanRun: Int,
        val excerpt: String,
        val hanExcerpt: String
    )

    /**
     * Một dòng quảng cáo gặp ở nhiều chương.
     *
     * @property chapter Chương gặp đầu tiên.
     * @property line Dòng nguyên văn.
     */
    private class Ad(val chapter: Chapter, val line: String) {
        /** Số chương có dòng này. */
        var chapters = 1
        var lastIndex = chapter.index
    }

    /** Dãy số chương liền mạch; quyển mới hoặc đánh số lại từ đầu thì mở dãy mới. */
    private class Sequence {
        val first = LinkedHashMap<Int, Chapter>()
        val partNumbers = HashSet<Int>()
        var previous: Int? = null
    }

    private val chapters = ArrayList<Chapter>()
    private val byText = HashMap<Long, Chapter>()
    private val byOpening = HashMap<Long, Chapter>()
    private val ads = LinkedHashMap<String, Ad>()
    private val issues = ArrayList<StoryIssue>()

    /** Chương trùng chữ đã báo, để không báo thêm là trùng số. */
    private val duplicated = HashSet<Int>()

    /**
     * Xem một chương. Phải gọi theo thứ tự truyện.
     *
     * @param source Tên và chữ của chương, các đoạn nối nhau bằng dấu cách.
     */
    fun add(source: IndexedChapter) {
        val title = source.title.trim()
        val body = bodyOf(title, source.text.trim())
        val key = StringBuilder(body.length)
        var hanCount = 0
        var run = 0
        var bestRun = 0
        var bestEnd = 0
        body.forEachIndexed { at, char ->
            if (char.isLetterOrDigit()) key.append(char.lowercaseChar())
            if (Character.isIdeographic(char.code)) {
                hanCount++
                if (++run > bestRun) {
                    bestRun = run
                    bestEnd = at + 1
                }
            } else if (!char.isWhitespace() && char !in HAN_PUNCTUATION) {
                run = 0
            }
        }
        // Mục lục không ghi tên thì chỉ mục tự đặt "Chương N" theo vị trí.
        val isAutoTitle = title == "Chương ${source.index + 1}" && !source.text.trimStart().startsWith(title)
        val opening = source.text.take(OPENING_LENGTH)
        val chapter = Chapter(
            index = source.index,
            title = title,
            hash = hash(key, key.length),
            length = key.length,
            number = ChapterNumbers.numberOf(title, opening, source.index + 1),
            isWeakNumber = isAutoTitle || ChapterNumbers.isSpecial(title),
            volume = ChapterNumbers.volumeOf(title),
            isPart = ChapterNumbers.isPart(title),
            isSpecial = ChapterNumbers.isSpecial(title),
            isCut = body.trimEnd().lastOrNull()?.let { it.isLetterOrDigit() || it in OPEN_ENDS } == true,
            hanCount = hanCount,
            hanRun = bestRun,
            excerpt = excerpt(body, 0),
            hanExcerpt = if (hanCount > 0) excerpt(body, bestEnd - bestRun) else ""
        )
        chapters += chapter
        checkDuplicate(chapter, key)
        collectAds(chapter, body)
    }

    /**
     * Kết thúc và xếp các phát hiện.
     *
     * @return Các chỗ có vẻ lỗi theo thứ tự truyện, tối đa [MAX_ISSUES].
     */
    fun finish(): List<StoryIssue> {
        checkLengths()
        checkNumbers()
        checkHan()
        ads.values.take(MAX_ADS).forEach { ad ->
            issues += issue(
                StoryIssueType.AD, ad.chapter, IssueConfidence.HIGH, excerpt = ad.line, first = ad.chapters,
                key = "AD:${hash(adKey(ad.line), Int.MAX_VALUE)}"
            )
        }
        return issues.sortedWith(compareBy({ it.chapterIndex }, { it.type })).take(MAX_ISSUES)
    }

    /**
     * So nội dung với các chương trước.
     *
     * @param chapter Chương đang xem.
     * @param key Chữ cái và chữ số của phần thân.
     */
    private fun checkDuplicate(chapter: Chapter, key: CharSequence) {
        if (key.length < MIN_DUPLICATE_LENGTH) return
        val same = byText.putIfAbsent(chapter.hash, chapter)?.takeIf { it.length == chapter.length }
        val opening = hash(key, DUPLICATE_PREFIX)
        // Ngắn hơn đoạn đầu dùng để so thì đã so trọn chữ ở trên.
        val similar = if (key.length > DUPLICATE_PREFIX) byOpening.putIfAbsent(opening, chapter) else null
        val original = same ?: similar ?: return
        duplicated += chapter.index
        issues += issue(
            StoryIssueType.DUPLICATE_TEXT, chapter,
            if (same != null) IssueConfidence.HIGH else IssueConfidence.MEDIUM,
            first = original.index + 1, related = original.index
        )
    }

    /**
     * Gom câu quảng cáo của trang đăng; câu giống nhau chỉ báo một lần.
     *
     * @param chapter Chương đang xem.
     * @param body Phần thân.
     */
    private fun collectAds(chapter: Chapter, body: String) {
        splitLines(body).forEach { line ->
            if (line.none { it.isLetter() } || !JunkLineFinder.isCertainJunk(line)) return@forEach
            val ad = ads[adKey(line)]
            if (ad == null) {
                ads[adKey(line)] = Ad(chapter, line.take(EXCERPT_LENGTH))
            } else if (ad.lastIndex != chapter.index) {
                ad.lastIndex = chapter.index
                ad.chapters++
            }
        }
    }

    /** Báo chương trống và chương ngắn hẳn so với các chương quanh nó. */
    private fun checkLengths() {
        val regular = chapters.filter { !it.isSpecial && !it.isPart && it.length > 0 }
        // Trang bìa lẫn vào sách có tên chương thì bỏ qua; sách không ghi tên chương nào thì vẫn phải soát.
        val skipsUntitled = chapters.count(::isUntitled) * 2 < chapters.size
        val places = regular.withIndex().associate { it.value.index to it.index }
        chapters.filterNot { skipsUntitled && isUntitled(it) }.forEach { chapter ->
            if (chapter.length == 0) {
                // Mục không có số thường là bìa hoặc trang ngăn quyển.
                if (chapter.number != null && !chapter.isSpecial) {
                    issues += issue(StoryIssueType.EMPTY, chapter, IssueConfidence.HIGH, excerpt = "")
                }
                return@forEach
            }
            val place = places[chapter.index] ?: return@forEach
            if (chapter.number == null) return@forEach
            val around = (maxOf(0, place - NEIGHBORS)..minOf(regular.lastIndex, place + NEIGHBORS))
                .filter { it != place }.map { regular[it].length }.sorted()
            if (around.size < MIN_NEIGHBORS) return@forEach
            val median = around[around.size / 2]
            if (median < MIN_MEDIAN || chapter.length >= median * SHORT_SHARE) return@forEach
            issues += issue(
                StoryIssueType.SHORT, chapter,
                when {
                    chapter.isCut -> IssueConfidence.HIGH
                    chapter.length < median * VERY_SHORT_SHARE -> IssueConfidence.MEDIUM
                    else -> IssueConfidence.LOW
                },
                first = chapter.length, second = median
            )
        }
    }

    /**
     * @param chapter Chương cần xét.
     * @return `true` khi tên chương do app tự đặt nên số chương không nói lên điều gì.
     */
    private fun isUntitled(chapter: Chapter): Boolean = chapter.isWeakNumber && !chapter.isSpecial

    /** Báo số chương thiếu, trùng hoặc đảo. */
    private fun checkNumbers() {
        val numbered = chapters.count { it.number != null && !it.isWeakNumber }
        // Sách chỉ có vài mục mang số thì con số đó không phải thứ tự chương.
        val isReliable = numbered * 2 >= chapters.count { !it.isSpecial }
        val sequences = ArrayList<Sequence>()
        var sequence: Sequence? = null
        var volume: Int? = null
        chapters.forEach { chapter ->
            if (chapter.volume != null && chapter.volume != volume) {
                volume = chapter.volume
                sequence = null
            }
            val number = chapter.number ?: return@forEach
            val before = sequence?.previous
            if (before != null && number <= 1 && before > 1) sequence = null
            val current = sequence ?: Sequence().also {
                sequence = it
                sequences += it
            }
            val existing = current.first[number]
            if (existing != null) {
                when {
                    chapter.isPart || number in current.partNumbers -> current.partNumbers += number
                    chapter.isWeakNumber || existing.isWeakNumber || chapter.index in duplicated -> Unit
                    else -> issues += issue(
                        StoryIssueType.DUPLICATE_NUMBER, chapter, IssueConfidence.MEDIUM,
                        first = number, related = existing.index
                    )
                }
                return@forEach
            }
            val previous = current.previous
            if (previous != null && number < previous && !chapter.isWeakNumber) {
                issues += issue(
                    StoryIssueType.OUT_OF_ORDER, chapter,
                    if (isReliable) IssueConfidence.MEDIUM else IssueConfidence.LOW,
                    first = number, second = previous
                )
            }
            if (chapter.isPart) current.partNumbers += number
            current.first[number] = chapter
            current.previous = number
        }
        sequences.forEach { checkGaps(it, isReliable) }
    }

    /**
     * Báo các số chương không có trong một dãy.
     *
     * @param sequence Dãy số.
     * @param isReliable `false` khi phần lớn chương không có số.
     */
    private fun checkGaps(sequence: Sequence, isReliable: Boolean) {
        sequence.first.keys.sorted().zipWithNext { low, high ->
            val missing = high - low - 1
            if (missing <= 0) return@zipWithNext
            val chapter = sequence.first.getValue(low)
            val next = sequence.first.getValue(high)
            // Chương không số nằm giữa có thể chính là chương "thiếu".
            val unnumbered = chapters.count { it.index in (chapter.index + 1)..<next.index && it.number == null }
            issues += issue(
                StoryIssueType.GAP, chapter,
                when {
                    !isReliable || unnumbered >= missing -> IssueConfidence.LOW
                    missing > MANY_MISSING || chapter.isWeakNumber || next.isWeakNumber -> IssueConfidence.MEDIUM
                    else -> IssueConfidence.HIGH
                },
                first = low + 1, second = high - 1, related = next.index
            )
        }
    }

    /** Báo chương còn nhiều chữ Hán, trừ sách vốn viết bằng chữ Hán. */
    private fun checkHan() {
        val letters = chapters.sumOf { it.length.toLong() }
        val han = chapters.sumOf { it.hanCount.toLong() }
        if (letters == 0L || han > letters * MOSTLY_HAN_SHARE) return
        chapters.forEach { chapter ->
            if (chapter.hanRun < MIN_HAN_RUN && chapter.hanCount < MIN_HAN_COUNT) return@forEach
            issues += issue(
                StoryIssueType.HAN_TEXT, chapter,
                when {
                    chapter.hanCount > chapter.length * HIGH_HAN_SHARE -> IssueConfidence.HIGH
                    chapter.hanRun >= MIN_HAN_RUN -> IssueConfidence.MEDIUM
                    else -> IssueConfidence.LOW
                },
                excerpt = chapter.hanExcerpt, first = chapter.hanCount
            )
        }
    }

    /**
     * Dựng một phát hiện.
     *
     * @param type Loại lỗi.
     * @param chapter Chương để mở xem.
     * @param confidence Mức chắc chắn.
     * @param excerpt Chữ trích.
     * @param first Số thứ nhất của lý do.
     * @param second Số thứ hai của lý do.
     * @param related Chương liên quan.
     * @param key Khóa; mặc định gồm nội dung chương nên chương được sửa thì lần bỏ qua cũ hết hiệu lực.
     * @return Phát hiện.
     */
    private fun issue(
        type: StoryIssueType,
        chapter: Chapter,
        confidence: IssueConfidence,
        excerpt: String = chapter.excerpt,
        first: Int = 0,
        second: Int = 0,
        related: Int? = null,
        key: String = "$type:${hash(chapter.title, Int.MAX_VALUE)}:${chapter.hash}:" + when (type) {
            // Vị trí và độ dài xung quanh đổi khi thêm chương, không phải nội dung chương này đổi.
            StoryIssueType.GAP, StoryIssueType.DUPLICATE_NUMBER, StoryIssueType.OUT_OF_ORDER -> "$first:$second"
            else -> ""
        }
    ) = StoryIssue(
        key = key,
        type = type,
        chapterIndex = chapter.index,
        chapterTitle = chapter.title,
        excerpt = excerpt,
        first = first,
        second = second,
        relatedChapterIndex = related,
        confidence = confidence
    )

    companion object {
        /** Số phát hiện tối đa giữ lại cho một sách. */
        const val MAX_ISSUES = 200
        private const val MAX_ADS = 30
        private const val OPENING_LENGTH = 80
        private const val EXCERPT_LENGTH = 160
        private const val EXCERPT_LEAD = 30
        private const val MIN_DUPLICATE_LENGTH = 200
        private const val DUPLICATE_PREFIX = 400
        private const val NEIGHBORS = 5
        private const val MIN_NEIGHBORS = 4
        private const val MIN_MEDIAN = 1_000
        private const val SHORT_SHARE = 0.35
        private const val VERY_SHORT_SHARE = 0.2
        private const val MANY_MISSING = 50
        private const val MIN_HAN_RUN = 8
        private const val MIN_HAN_COUNT = 30
        private const val HIGH_HAN_SHARE = 0.05
        private const val MOSTLY_HAN_SHARE = 0.3
        private const val MAX_TITLE_EXTRA = 30
        private const val HAN_PUNCTUATION = "，。！？、；：“”‘’「」『』《》…—·"
        private const val OPEN_ENDS = ",;:，；："
        private val LINE_END = Regex("""(?<=[.!?…。！？”"])\s+""")

        /** Hệ số của phép băm FNV-1a 64 bit. */
        private const val FNV_OFFSET = -3750763034362895579L
        private const val FNV_PRIME = 1099511628211L

        /**
         * Bỏ tên chương lặp lại ở đầu nội dung.
         *
         * @param title Tên chương.
         * @param text Chữ của chương.
         * @return Phần thân.
         */
        private fun bodyOf(title: String, text: String): String {
            if (title.isEmpty()) return text
            var body = text
            // Trang hay ghi tên hai lần: trong thẻ tiêu đề và ở đầu nội dung.
            repeat(2) { if (body.startsWith(title, ignoreCase = true)) body = body.substring(title.length).trimStart() }
            val isTitleOnly = body.length <= title.length + MAX_TITLE_EXTRA && title.contains(body, ignoreCase = true)
            return if (isTitleOnly) "" else body
        }

        /**
         * Tách câu và dòng, giữ nguyên địa chỉ web.
         *
         * @param body Phần thân.
         * @return Các câu.
         */
        private fun splitLines(body: String): List<String> = body.split(LINE_END)

        /**
         * @param line Dòng quảng cáo.
         * @return Khóa gom nhóm: các dòng chỉ khác số hoặc dấu câu là một.
         */
        private fun adKey(line: String): String = ChapterNumbers.fold(line).filter { it.isLetter() }

        /**
         * Trích chữ quanh một chỗ, không cắt giữa từ.
         *
         * @param text Chữ của chương.
         * @param at Chỗ cần thấy.
         * @return Đoạn trích nguyên văn, dài tối đa [EXCERPT_LENGTH].
         */
        private fun excerpt(text: String, at: Int): String {
            var start = maxOf(0, at - EXCERPT_LEAD)
            while (start in 1..<at && text[start - 1] != ' ') start++
            return text.substring(start, minOf(text.length, start + EXCERPT_LENGTH)).trim()
        }

        /**
         * Băm FNV-1a.
         *
         * @param text Chữ cần băm.
         * @param length Số ký tự đầu được băm.
         * @return Mã băm 64 bit.
         */
        private fun hash(text: CharSequence, length: Int): Long {
            var hash = FNV_OFFSET
            for (at in 0 until minOf(length, text.length)) hash = (hash xor text[at].code.toLong()) * FNV_PRIME
            return hash
        }
    }
}
