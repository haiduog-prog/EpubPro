package com.epubpro.core.reader.tts

import com.epubpro.core.reader.filter.SpokenTextCleaner
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.TtsSpeechPart
import java.text.Normalizer
import java.util.Locale

/**
 * Chia một câu thành các phần lời dẫn và lời thoại để đọc bằng giọng khác nhau, kèm thẻ cảm xúc của VieNeu.
 *
 * Nhận biết hoàn toàn bằng quy tắc chữ trên cả đoạn (ngoặc có thể mở ở câu này, đóng ở câu sau). Không chắc thì chọn
 * phía an toàn: không rõ có phải lời thoại thì đọc bằng giọng người dẫn, không rõ nam nữ thì dùng giọng thoại chung.
 * Dùng cả lúc nghe sách lẫn lúc nghe thử trong Cài đặt âm thanh.
 */
object SpeechPlanner {

    /**
     * Cho biết với cài đặt này có gì khác cách đọc thường hay không, để khỏi phải xét đoạn văn khi không cần.
     *
     * @param settings Cài đặt đọc đang dùng.
     * @return `true` khi đang dùng giọng VieNeu và có giọng lời thoại dùng được hoặc đã bật đọc có cảm xúc.
     */
    fun isNeeded(settings: TtsSettings): Boolean =
        isVieNeu(settings) && (
            settings.readsWithEmotion ||
                settings.playableDialogueVoice(settings.dialogueVoiceId) != null ||
                settings.playableDialogueVoice(settings.femaleDialogueVoiceId) != null
            )

    /**
     * Tìm những câu có lời thoại trong một đoạn, theo cùng quy tắc dùng khi đọc.
     *
     * @param sentences Các câu của đoạn theo thứ tự.
     * @return Vị trí các câu chứa ít nhất một phần lời thoại.
     */
    fun dialogueSentences(sentences: List<String>): Set<Int> {
        val dialogue = dialogueRanges(sentences.joinToString(" "))
        var start = 0
        return sentences.indices.filterTo(HashSet()) { index ->
            val from = start
            val to = from + sentences[index].length
            start = to + 1
            dialogue.any { it.first < to && it.last >= from }
        }
    }

    /**
     * Chia câu cần đọc thành các phần theo giọng và cảm xúc.
     *
     * @param sentences Các câu của đoạn, đã qua bộ lọc hiển thị và phát âm, chưa qua `SpokenTextCleaner`.
     * @param index Vị trí câu cần đọc trong [sentences].
     * @param previousParagraph Các câu của đoạn liền trước; dùng khi đoạn đó dẫn vào lời thoại bằng dấu `:`.
     * @param settings Cài đặt đọc đang dùng.
     * @return Các phần theo thứ tự đọc, hoặc danh sách rỗng khi câu được đọc như thường.
     */
    fun plan(
        sentences: List<String>,
        index: Int,
        previousParagraph: List<String>,
        settings: TtsSettings
    ): List<TtsSpeechPart> {
        if (!isNeeded(settings) || index !in sentences.indices) return emptyList()
        val paragraph = sentences.joinToString(" ")
        val dialogue = dialogueRanges(paragraph)
        if (dialogue.isEmpty()) return emptyList()

        val sentenceStart = sentences.take(index).sumOf { it.length + 1 }
        val sentenceEnd = sentenceStart + sentences[index].length
        val narration = narrationOf(paragraph, dialogue, previousParagraph)
        val leadsDialogue = paragraph.substring(0, dialogue.first().first).any { it.isLetter() } ||
            segments(paragraph.length, dialogue).none { segment ->
                !segment.isDialogue && paragraph.substring(segment.start, segment.end).any { it.isLetter() }
            }
        val femaleVoice = settings.playableDialogueVoice(settings.femaleDialogueVoiceId)
        val commonVoice = settings.playableDialogueVoice(settings.dialogueVoiceId)
        val dialogueVoice = if (isFemaleSpeaker(narration, leadsDialogue)) femaleVoice ?: commonVoice else commonVoice
        val emotion = if (settings.readsWithEmotion) emotionTag(narration) else null

        val parts = ArrayList<TtsSpeechPart>()
        var isSpecial = false
        segments(paragraph.length, dialogue).forEach { segment ->
            val from = maxOf(segment.start, sentenceStart)
            val to = minOf(segment.end, sentenceEnd)
            if (from >= to) return@forEach
            var raw = paragraph.substring(from, to).trim()
            if (segment.followsDialogue) raw = raw.replaceFirst(LEADING_PUNCTUATION, "")
            val cleaned = SpokenTextCleaner.clean(raw)
            if (cleaned.isEmpty()) return@forEach

            val tag = emotion.takeIf { segment.start == dialogue.first().first && segment.start >= sentenceStart }
            val voiceId = dialogueVoice.takeIf { segment.isDialogue }
            if (voiceId != null || tag != null) isSpecial = true
            val previous = parts.lastOrNull()
            if (previous != null && tag == null && previous.voiceId == voiceId) {
                parts[parts.lastIndex] = previous.copy(text = "${previous.text} $cleaned")
            } else {
                parts += TtsSpeechPart(if (tag == null) cleaned else "$tag $cleaned", voiceId)
            }
        }
        return if (isSpecial) parts else emptyList()
    }

    /**
     * Một khúc liên tục của đoạn.
     *
     * @property start Vị trí bắt đầu trong đoạn.
     * @property end Vị trí ngay sau ký tự cuối.
     * @property isDialogue `true` nếu là lời thoại.
     * @property followsDialogue `true` nếu là lời dẫn nằm ngay sau lời thoại.
     */
    private class Segment(val start: Int, val end: Int, val isDialogue: Boolean, val followsDialogue: Boolean = false)

    /**
     * Kiểm tra giọng đang chọn có phải VieNeu hay không.
     *
     * @param settings Cài đặt đọc.
     * @return `true` với giọng VieNeu Nano hoặc Turbo.
     */
    private fun isVieNeu(settings: TtsSettings): Boolean = settings.isAiVoice &&
        (TtsSettings.isVieNeuVoiceId(settings.voiceId) || TtsSettings.isVieNeuTurboVoiceId(settings.voiceId))

    /**
     * Phủ kín đoạn bằng các khúc lời dẫn và lời thoại xen nhau.
     *
     * @param length Độ dài đoạn.
     * @param dialogue Các khoảng lời thoại theo thứ tự, không chồng nhau.
     * @return Các khúc theo thứ tự trong đoạn.
     */
    private fun segments(length: Int, dialogue: List<IntRange>): List<Segment> {
        val result = ArrayList<Segment>()
        var position = 0
        dialogue.forEach { range ->
            if (range.first > position) {
                result += Segment(position, range.first, isDialogue = false, followsDialogue = position > 0)
            }
            result += Segment(range.first, range.last + 1, isDialogue = true)
            position = range.last + 1
        }
        if (position < length) {
            result += Segment(position, length, isDialogue = false, followsDialogue = true)
        }
        return result
    }

    /**
     * Tìm lời thoại của đoạn, ưu tiên ngoặc rồi tới gạch đầu dòng.
     *
     * @param paragraph Cả đoạn.
     * @return Các khoảng lời thoại theo thứ tự.
     */
    private fun dialogueRanges(paragraph: String): List<IntRange> =
        quotedDialogue(paragraph).ifEmpty { dashDialogue(paragraph) }

    /**
     * Tìm lời thoại nằm trong ngoặc.
     *
     * @param paragraph Cả đoạn.
     * @return Các khoảng lời thoại, tính cả dấu ngoặc.
     */
    private fun quotedDialogue(paragraph: String): List<IntRange> {
        val result = ArrayList<IntRange>()
        var position = 0
        while (position < paragraph.length) {
            val closer = QUOTES[paragraph[position]]
            if (closer == null) {
                position++
                continue
            }
            val before = paragraph.substring(0, position).trimEnd()
            val close = closingQuote(paragraph, position, closer)
            if (close < 0) {
                if (before.isEmpty() || before.endsWith(':')) {
                    result += position until paragraph.length
                    break
                }
                position++
                continue
            }
            val inner = paragraph.substring(position + 1, close).trimEnd()
            val isDialogue = before.endsWith(':') ||
                (inner.isNotEmpty() && inner.last() in QUOTE_ENDINGS) ||
                (before.isEmpty() && wordCount(inner) >= 3)
            if (isDialogue) result += position..close
            position = close + 1
        }
        return result
    }

    /**
     * Tìm dấu đóng của một dấu ngoặc mở, tính cả ngoặc cùng loại lồng nhau.
     *
     * @param paragraph Cả đoạn.
     * @param open Vị trí dấu mở.
     * @param closer Dấu đóng tương ứng.
     * @return Vị trí dấu đóng, hoặc `-1` nếu ngoặc không đóng.
     */
    private fun closingQuote(paragraph: String, open: Int, closer: Char): Int {
        val opener = paragraph[open]
        if (opener == closer) return paragraph.indexOf(closer, open + 1)
        var depth = 0
        for (position in open + 1 until paragraph.length) {
            when (paragraph[position]) {
                opener -> depth++
                closer -> if (depth == 0) return position else depth--
            }
        }
        return -1
    }

    /**
     * Tìm lời thoại mở bằng gạch đầu dòng; trong đoạn, gạch đứng sau dấu câu chuyển qua lại giữa lời thoại và lời dẫn.
     *
     * @param paragraph Cả đoạn.
     * @return Các khoảng lời thoại, rỗng khi đoạn không phải lời thoại kiểu gạch đầu dòng.
     */
    private fun dashDialogue(paragraph: String): List<IntRange> {
        val trimmed = paragraph.trim()
        if (trimmed.isEmpty() || trimmed.first() !in DASHES || trimmed.last() !in SENTENCE_ENDINGS) return emptyList()

        val result = ArrayList<IntRange>()
        var start = paragraph.indexOfFirst { !it.isWhitespace() }
        var isDialogue = true
        DASH_TURN.findAll(paragraph, start + 1).forEach { match ->
            val dash = match.groups[1]!!.range.first
            if (isDialogue) result += start until dash
            start = dash
            isDialogue = !isDialogue
        }
        if (isDialogue) result += start until paragraph.length
        return result
    }

    /**
     * Lấy phần lời dẫn dùng để đoán người nói và cảm xúc.
     *
     * @param paragraph Cả đoạn.
     * @param dialogue Các khoảng lời thoại của đoạn.
     * @param previousParagraph Các câu của đoạn liền trước.
     * @return Lời dẫn trong đoạn; đoạn không có thì câu cuối của đoạn trước nếu đoạn đó kết thúc bằng `:`.
     *   Đã chuẩn hóa NFC và chữ thường.
     */
    private fun narrationOf(paragraph: String, dialogue: List<IntRange>, previousParagraph: List<String>): String {
        var narration = segments(paragraph.length, dialogue)
            .filterNot { it.isDialogue }
            .joinToString("\n") { paragraph.substring(it.start, it.end) }
        if (narration.none { it.isLetter() }) {
            val lead = previousParagraph.lastOrNull { it.isNotBlank() }?.trimEnd()
            narration = lead?.takeIf { it.endsWith(':') }.orEmpty()
        }
        return Normalizer.normalize(narration, Normalizer.Form.NFC).lowercase(Locale.ROOT)
    }

    /**
     * Đoán người nói là nữ qua chủ ngữ của mệnh đề có động từ nói gần lời thoại nhất. Đại từ đứng sau tên riêng hoặc
     * sau động từ ("Lâm Phong nói với nàng") là người nghe nên không tính.
     *
     * @param narration Lời dẫn đã chuẩn hóa, mỗi khúc một dòng.
     * @param leadsDialogue `true` khi khúc đầu đứng trước lời thoại.
     * @return `true` khi lời dẫn cho biết rõ là nữ.
     */
    private fun isFemaleSpeaker(narration: String, leadsDialogue: Boolean): Boolean {
        if (leadsDialogue) {
            val lead = narration.substringBefore('\n')
            if (SPEECH_VERB.containsMatchIn(lead)) return isFemaleLead(lead)
        }
        val clause = narration.split(CLAUSE_BREAK)
            .firstOrNull { SPEECH_VERB.containsMatchIn(it) && !LISTENING_CLAUSE.containsMatchIn(it) }
        return clause != null && FEMALE_SUBJECT.containsMatchIn(clause)
    }

    /**
     * Đoán người nói từ lời dẫn đứng trước lời thoại, đi ngược từ mệnh đề sát lời thoại.
     * Mệnh đề không có chủ ngữ ("nàng bước tới, cười nói") lấy chủ ngữ của mệnh đề ngay trước.
     *
     * @param lead Lời dẫn đứng trước lời thoại, đã chuẩn hóa và có động từ nói.
     * @return `true` khi chủ ngữ là nữ.
     */
    private fun isFemaleLead(lead: String): Boolean {
        val clauses = lead.split(CLAUSE_BREAK).filter { clause -> clause.any { it.isLetter() } }
        var position = clauses.indexOfLast { SPEECH_VERB.containsMatchIn(it) && !LISTENING_CLAUSE.containsMatchIn(it) }
        while (position > 0 && SUBJECTLESS_SPEECH.containsMatchIn(clauses[position])) position--
        return position >= 0 && !LISTENING_CLAUSE.containsMatchIn(clauses[position]) &&
            FEMALE_SUBJECT.containsMatchIn(clauses[position])
    }

    /**
     * Chọn thẻ cảm xúc theo dấu hiệu xuất hiện sớm nhất trong lời dẫn.
     *
     * @param narration Lời dẫn đã chuẩn hóa.
     * @return `[cười]`, `[thở dài]`, `[hắng giọng]`, hoặc `null` khi không có dấu hiệu.
     */
    private fun emotionTag(narration: String): String? = EMOTION_CUES
        .mapNotNull { cue ->
            val match = cue.pattern.findAll(narration).firstOrNull { match ->
                val before = WORD_BEFORE.find(narration.substring(0, match.range.first))?.groupValues?.get(1)
                before !in cue.negations
            }
            match?.let { it.range.first to cue.tag }
        }
        .minByOrNull { it.first }
        ?.second

    /**
     * Đếm số từ có chữ hoặc số.
     *
     * @param text Chữ cần đếm.
     * @return Số từ.
     */
    private fun wordCount(text: String): Int =
        text.split(WHITESPACE).count { word -> word.any { it.isLetterOrDigit() } }

    /**
     * Dấu hiệu của một thẻ cảm xúc.
     *
     * @property tag Thẻ VieNeu.
     * @property pattern Cụm từ cho thấy cảm xúc.
     * @property negations Từ đứng ngay trước làm dấu hiệu mất hiệu lực.
     */
    private class EmotionCue(val tag: String, val pattern: Regex, val negations: Set<String> = emptySet())

    /**
     * Tạo regex khớp một trong các cụm từ theo ranh giới từ Unicode.
     *
     * @param phrases Các cụm từ viết thường, ngăn bằng `|`; cụm dài đứng trước.
     * @return Regex đã gắn ranh giới từ.
     */
    private fun words(phrases: String): Regex =
        Regex("""(?<![\p{L}\p{M}\p{N}])(?:$phrases)(?![\p{L}\p{M}\p{N}])""")

    private val QUOTES = mapOf('“' to '”', '«' to '»', '「' to '」', '『' to '』', '"' to '"')
    private const val QUOTE_ENDINGS = ".!?…,~—"
    private const val SENTENCE_ENDINGS = ".!?…"
    private const val DASHES = "-–—"

    private val DASH_TURN = Regex("""(?<=[.,!?…:])\s+([-–—])\s+""")
    private val LEADING_PUNCTUATION = Regex("""^[\s.,;:!?…~\-–—]+""")
    private val CLAUSE_BREAK = Regex("""[.!?…;:,\n]+""")
    /** "Nghe nàng nói, hắn đáp": mệnh đề đầu nhắc người vừa nói xong, không phải người sắp nói. */
    private val LISTENING_CLAUSE = Regex("""^\s*(?:nghe|thấy|khi|lúc|đợi|chờ|sau khi)(?![\p{L}\p{M}])""")
    private val WHITESPACE = Regex("""\s+""")
    private val WORD_BEFORE = Regex("""([\p{L}\p{M}]+)\s+$""")

    private const val SPEECH_VERBS =
        "nói|hỏi|đáp|trả lời|kêu|gọi|quát|hét|thì thầm|lẩm bẩm|cười|than|thở dài|mắng|bảo|lên tiếng|" +
            """đạo(?!\s+(?:lữ|hữu|trưởng|sĩ|nhân|quán|cô|pháp|tâm))"""
    private val SPEECH_VERB = words(SPEECH_VERBS)
    /** Mệnh đề mở đầu ngay bằng động từ nói, chủ ngữ nằm ở mệnh đề trước. */
    private val SUBJECTLESS_SPEECH = Regex(
        """^\s*(?:(?:rồi|liền|khẽ|lại|mới|và|bèn|đột nhiên|bỗng|nhẹ nhàng|lạnh lùng)\s+)*""" +
            """(?:$SPEECH_VERBS)(?![\p{L}\p{M}\p{N}])"""
    )
    private val FEMALE_SUBJECT = Regex(
        """^[^\p{L}]*(?:(?:rồi|và|nhưng|còn|một|vị)\s+)?""" +
            """(?:nàng|cô ta|cô ấy|cô gái|cô|bà ta|bà|thiếu nữ|nữ tử)(?![\p{L}\p{M}\p{N}])"""
    )

    private val EMOTION_CUES = listOf(
        EmotionCue(
            tag = "[cười]",
            pattern = words("cười"),
            negations = setOf(
                "mỉm", "nụ", "buồn", "nực", "chê", "trò", "nhịn", "không", "chẳng", "đừng", "đáng", "tươi"
            )
        ),
        EmotionCue(
            tag = "[thở dài]",
            pattern = words("thở dài|than thở"),
            negations = setOf("không", "chẳng", "đừng")
        ),
        EmotionCue(tag = "[hắng giọng]", pattern = words("hắng giọng|ho khan|ho nhẹ"))
    )
}
