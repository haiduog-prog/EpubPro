package com.epubpro.core.reader.tts

import com.epubpro.core.reader.filter.SpokenTextCleaner
import com.epubpro.domain.model.CharacterVoice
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
     * @param cast Bảng giọng nhân vật của sách đang đọc.
     * @return `true` khi đang dùng giọng VieNeu và có giọng lời thoại hoặc giọng nhân vật dùng được, hoặc đã bật đọc
     *   có cảm xúc.
     */
    fun isNeeded(settings: TtsSettings, cast: List<CharacterVoice> = emptyList()): Boolean =
        isVieNeu(settings) && (
            settings.readsWithEmotion ||
                cast.any { settings.playableDialogueVoice(it.voiceId) != null } ||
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
     * @param cast Bảng giọng nhân vật; người nói được nhận ra thì giọng của người đó được ưu tiên.
     * @param displaySentences Cùng các câu của đoạn nhưng là chữ hiển thị (chưa qua quy tắc phát âm), để tìm tên
     *   đúng như trong truyện.
     * @param previousDisplayParagraph Chữ hiển thị của đoạn liền trước.
     * @return Các phần theo thứ tự đọc, hoặc danh sách rỗng khi câu được đọc như thường.
     */
    fun plan(
        sentences: List<String>,
        index: Int,
        previousParagraph: List<String>,
        settings: TtsSettings,
        cast: List<CharacterVoice> = emptyList(),
        displaySentences: List<String> = sentences,
        previousDisplayParagraph: List<String> = previousParagraph
    ): List<TtsSpeechPart> {
        if (!isNeeded(settings, cast) || index !in sentences.indices) return emptyList()
        val paragraph = sentences.joinToString(" ")
        val dialogue = dialogueRanges(paragraph)
        if (dialogue.isEmpty()) return emptyList()

        val sentenceStart = sentences.take(index).sumOf { it.length + 1 }
        val sentenceEnd = sentenceStart + sentences[index].length
        val narration = narrationOf(paragraph, dialogue, previousParagraph)
        val leadsDialogue = leadsDialogue(paragraph, dialogue)
        val femaleVoice = settings.playableDialogueVoice(settings.femaleDialogueVoiceId)
        val commonVoice = settings.playableDialogueVoice(settings.dialogueVoiceId)
        val characterVoice = characterVoice(displaySentences, previousDisplayParagraph, cast, settings)
        val dialogueVoice = characterVoice
            ?: if (isFemaleSpeaker(narration, leadsDialogue)) femaleVoice ?: commonVoice else commonVoice
        val emotions = if (settings.readsWithEmotion) {
            emotionTags(paragraph, dialogue, previousParagraph)
        } else {
            emptyMap()
        }

        val parts = ArrayList<TtsSpeechPart>()
        var isSpecial = false
        segments(paragraph.length, dialogue).forEach { segment ->
            val from = maxOf(segment.start, sentenceStart)
            val to = minOf(segment.end, sentenceEnd)
            if (from >= to) return@forEach
            var raw = paragraph.substring(from, to).trim()
            if (segment.followsDialogue) raw = raw.replaceFirst(LEADING_PUNCTUATION, "")
            val opensDialogue = segment.isDialogue && segment.start >= sentenceStart
            val sound = if (settings.readsWithEmotion && opensDialogue) writtenSound(raw) else null
            val cleaned = SpokenTextCleaner.clean(sound?.second ?: raw)
            val tag = sound?.first ?: emotions[segment.start].takeIf { opensDialogue && cleaned.isNotEmpty() }
            if (cleaned.isEmpty() && tag == null) return@forEach

            val voiceId = dialogueVoice.takeIf { segment.isDialogue }
            if (voiceId != null || tag != null) isSpecial = true
            val previous = parts.lastOrNull()
            if (previous != null && tag == null && previous.voiceId == voiceId) {
                parts[parts.lastIndex] = previous.copy(text = "${previous.text} $cleaned")
            } else {
                parts += TtsSpeechPart(listOfNotNull(tag, cleaned.ifEmpty { null }).joinToString(" "), voiceId)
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
    private fun narrationOf(paragraph: String, dialogue: List<IntRange>, previousParagraph: List<String>): String =
        casedNarrationOf(paragraph, dialogue, previousParagraph).lowercase(Locale.ROOT)

    /**
     * Như [narrationOf] nhưng giữ chữ hoa thường, để tìm tên riêng.
     *
     * @param paragraph Cả đoạn.
     * @param dialogue Các khoảng lời thoại của đoạn.
     * @param previousParagraph Các câu của đoạn liền trước.
     * @return Lời dẫn đã chuẩn hóa NFC, mỗi khúc một dòng.
     */
    private fun casedNarrationOf(paragraph: String, dialogue: List<IntRange>, previousParagraph: List<String>): String {
        var narration = segments(paragraph.length, dialogue)
            .filterNot { it.isDialogue }
            .joinToString("\n") { paragraph.substring(it.start, it.end) }
        if (narration.none { it.isLetter() }) {
            val lead = previousParagraph.lastOrNull { it.isNotBlank() }?.trimEnd()
            narration = lead?.takeIf { it.endsWith(':') }.orEmpty()
        }
        return Normalizer.normalize(narration, Normalizer.Form.NFC)
    }

    /**
     * Cho biết khúc lời dẫn đầu tiên có đứng trước lời thoại hay không.
     *
     * @param paragraph Cả đoạn.
     * @param dialogue Các khoảng lời thoại, không rỗng.
     * @return `true` khi có chữ trước lời thoại đầu, hoặc cả đoạn không có lời dẫn (lời dẫn lấy từ đoạn trước).
     */
    private fun leadsDialogue(paragraph: String, dialogue: List<IntRange>): Boolean =
        paragraph.substring(0, dialogue.first().first).any { it.isLetter() } ||
            segments(paragraph.length, dialogue).none { segment ->
                !segment.isDialogue && paragraph.substring(segment.start, segment.end).any { it.isLetter() }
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
     * Mệnh đề mang chủ ngữ của từng động từ nói trong lời dẫn một đoạn, bỏ phần trong lời thoại và mệnh đề chỉ kể
     * việc nghe. Mệnh đề nói không có chủ ngữ thì lấy mệnh đề trước nó. Dùng khi tìm tên nhân vật.
     *
     * @param paragraph Cả đoạn.
     * @return Các mệnh đề đã chuẩn hóa NFC, giữ chữ hoa thường.
     */
    fun speechClauses(paragraph: String): List<String> {
        val normalized = Normalizer.normalize(paragraph, Normalizer.Form.NFC)
        return casedNarrationOf(normalized, dialogueRanges(normalized), emptyList())
            .split('\n')
            .flatMap { line ->
                val clauses = line.split(CLAUSE_BREAK).filter { clause -> clause.any { it.isLetter() } }
                clauses.indices.filter { isSpeechClause(clauses[it]) }.mapNotNull { subjectClause(clauses, it) }
            }
    }

    /**
     * Những vị trí chủ ngữ có thể bắt đầu trong một mệnh đề: sau từ nối, rồi sau từng danh xưng đứng trước tên.
     *
     * @param lowerClause Mệnh đề đã viết thường.
     * @return Các vị trí theo thứ tự từ trái sang.
     */
    fun subjectStarts(lowerClause: String): List<Int> {
        var position = SUBJECT_PREFIX.find(lowerClause)?.value?.length ?: 0
        val starts = mutableListOf(position)
        while (true) {
            position += TITLE.matchAt(lowerClause, position)?.value?.length ?: break
            starts += position
        }
        return starts
    }

    /**
     * Tìm giọng của nhân vật đang nói trong đoạn. Thà bỏ sót còn hơn gán nhầm người: tên phải là chủ ngữ của mệnh đề
     * nói sát lời thoại, và đoạn không có dấu hiệu nào cho thấy còn người nói khác.
     *
     * @param sentences Chữ hiển thị các câu của đoạn.
     * @param previousParagraph Chữ hiển thị của đoạn liền trước.
     * @param cast Bảng giọng nhân vật.
     * @param settings Cài đặt đọc đang dùng.
     * @return Giọng của người nói, hoặc `null` khi không chắc hay người đó chưa được gán giọng dùng được.
     */
    private fun characterVoice(
        sentences: List<String>,
        previousParagraph: List<String>,
        cast: List<CharacterVoice>,
        settings: TtsSettings
    ): String? {
        val names = cast.mapNotNull { person ->
            settings.playableDialogueVoice(person.voiceId)?.let { voice -> person.allNames to voice }
        }.flatMap { (all, voice) ->
            all.map { Normalizer.normalize(it.trim(), Normalizer.Form.NFC) to voice }
        }.filter { it.first.isNotEmpty() }.sortedByDescending { it.first.length }
        if (names.isEmpty()) return null

        val paragraph = Normalizer.normalize(sentences.joinToString(" "), Normalizer.Form.NFC)
        val dialogue = dialogueRanges(paragraph)
        if (dialogue.isEmpty()) return null
        val narration = casedNarrationOf(paragraph, dialogue, previousParagraph)
        if (SHARED_SPEECH.containsMatchIn(narration.lowercase(Locale.ROOT))) return null
        val lines = narration.split('\n').map { line ->
            line.trim() to line.split(CLAUSE_BREAK).filter { clause -> clause.any { it.isLetter() } }
        }

        val leads = leadsDialogue(paragraph, dialogue)
        val lead = lines.first()
        val leadSpeaks = leads && lead.second.any { isSpeechClause(it) }
        // "Tô Nhi lắc đầu:" dẫn vào lời của người ở đầu câu, không phải của người được nhắc sau đó.
        if (leads && !leadSpeaks && lead.first.endsWith(':')) return null
        val speaker = if (leadSpeaks && (lead.first.endsWith(':') || lead.first.endsWith(','))) {
            subjectClause(lead.second, lead.second.indexOfLast { isSpeechClause(it) })
        } else {
            val trailing = if (leadSpeaks) lines.drop(1) else lines
            val line = trailing.firstOrNull { (_, clauses) -> clauses.any { isSpeechClause(it) } } ?: return null
            val clauses = line.second
            val position = clauses.indexOfFirst { isSpeechClause(it) }
            // "“…” Lâm Phong nghe vậy, đáp" là đáp lại lời vừa nghe, lời trong ngoặc là của người khác.
            if (clauses.take(position + 1).any { HEARING.containsMatchIn(it.lowercase(Locale.ROOT)) }) return null
            // "“…” Lâm Phong cười nói:" mở ra lời thoại kế tiếp, lời đứng trước có thể là của người khác.
            if (line.first.endsWith(':')) return null
            subjectClause(clauses, position)
        } ?: return null

        val voice = subjectVoice(speaker, names) ?: return null
        if (dialogue.size > 1 && lines.any { (_, clauses) -> clauses.any { hasOtherSpeaker(it, names, voice) } }) {
            return null
        }
        return voice.second
    }

    /**
     * Cho biết mệnh đề có động từ nói của người đang nói hay không.
     *
     * @param clause Mệnh đề giữ chữ hoa thường.
     * @return `true` khi có động từ nói và không phải mệnh đề kể việc nghe.
     */
    private fun isSpeechClause(clause: String): Boolean {
        val lower = clause.lowercase(Locale.ROOT)
        return SPEECH_VERB.containsMatchIn(lower) && !LISTENING_CLAUSE.containsMatchIn(lower)
    }

    /**
     * Lùi từ mệnh đề nói không có chủ ngữ tới mệnh đề mang chủ ngữ của nó.
     *
     * @param clauses Các mệnh đề của một khúc lời dẫn.
     * @param speech Vị trí mệnh đề nói; âm nếu không có.
     * @return Mệnh đề chứa chủ ngữ, hoặc `null` khi không có.
     */
    private fun subjectClause(clauses: List<String>, speech: Int): String? {
        var position = speech
        while (position > 0 && SUBJECTLESS_SPEECH.containsMatchIn(clauses[position].lowercase(Locale.ROOT))) position--
        return clauses.getOrNull(position)?.takeUnless { LISTENING_CLAUSE.containsMatchIn(it.lowercase(Locale.ROOT)) }
    }

    /**
     * Tìm trong bảng tên người làm chủ ngữ của mệnh đề. Tên dài được xét trước; tên đứng liền một từ viết hoa khác,
     * đi kèm người thứ hai, hay chỉ là người bị nhắc tới thì không tính.
     *
     * @param clause Mệnh đề giữ chữ hoa thường, đã chuẩn hóa NFC.
     * @param names Tên kèm giọng, tên dài trước.
     * @return Tên và giọng của chủ ngữ, hoặc `null` khi không chắc.
     */
    private fun subjectVoice(clause: String, names: List<Pair<String, String>>): Pair<String, String>? {
        val lower = clause.lowercase(Locale.ROOT)
        if (lower.length != clause.length) return null
        subjectStarts(lower).forEach { start ->
            val found = names.firstOrNull { (name, _) ->
                clause.startsWith(name, start) && clause.getOrNull(start + name.length)?.isWordPart() != true
            } ?: return@forEach
            val end = start + found.first.length
            val rest = lower.substring(end)
            if (clause.substring(end).trimStart().firstOrNull()?.isUpperCase() == true) return null
            if (NOT_THE_SUBJECT.containsMatchIn(rest)) return null
            val verb = SPEECH_VERB.find(rest)?.range?.first ?: 0
            if (OTHER_ACTOR.containsMatchIn(rest.substring(0, verb))) return null
            val between = clause.substring(end, end + verb).split(WHITESPACE)
            return found.takeUnless { between.any { word -> word.firstOrNull()?.isUpperCase() == true } }
        }
        return null
    }

    /**
     * Trong đoạn có nhiều lời thoại, cho biết mệnh đề này có dấu hiệu của một người nói khác hay không.
     *
     * @param clause Mệnh đề lời dẫn giữ chữ hoa thường.
     * @param names Tên kèm giọng, tên dài trước.
     * @param speaker Tên và giọng của người nói đã nhận ra.
     * @return `true` khi mệnh đề có chủ ngữ khác, hoặc kể việc người đang xét nghe người khác.
     */
    private fun hasOtherSpeaker(
        clause: String,
        names: List<Pair<String, String>>,
        speaker: Pair<String, String>
    ): Boolean {
        val lower = clause.lowercase(Locale.ROOT)
        if (HEARING.containsMatchIn(lower)) return true
        if (SUBJECTLESS_SPEECH.containsMatchIn(lower)) return false
        val first = clause.firstOrNull { it.isLetter() } ?: return false
        if (!first.isUpperCase() && !SPEECH_VERB.containsMatchIn(lower) && !PRONOUN_SUBJECT.containsMatchIn(lower)) {
            return false
        }
        // Cách gọi khác của cùng người có cùng giọng nên vẫn là người đó.
        return subjectVoice(clause, names)?.second != speaker.second
    }

    /**
     * Cho biết ký tự có thuộc một từ hay không.
     *
     * @return `true` với chữ, số và dấu ghép.
     */
    private fun Char.isWordPart(): Boolean =
        isLetterOrDigit() || Character.getType(this) == Character.NON_SPACING_MARK.toInt()

    /**
     * Chọn thẻ cảm xúc cho từng lời thoại, chỉ theo lời dẫn nói về chính người nói câu đó. Không chắc thì bỏ qua.
     *
     * Lời dẫn đứng sau thuộc về lời thoại ngay trước nó ("“…” Hắn cười."), trừ khi nó kết thúc bằng `:` để mở ra lời
     * thoại kế tiếp.
     *
     * @param paragraph Cả đoạn.
     * @param dialogue Các khoảng lời thoại của đoạn, không rỗng.
     * @param previousParagraph Các câu của đoạn liền trước.
     * @return Thẻ theo vị trí bắt đầu của lời thoại.
     */
    private fun emotionTags(
        paragraph: String,
        dialogue: List<IntRange>,
        previousParagraph: List<String>
    ): Map<Int, String> {
        val narrationBetween = { from: Int, to: Int ->
            Normalizer.normalize(paragraph.substring(from, to), Normalizer.Form.NFC).lowercase(Locale.ROOT).trim()
        }
        val hasNarration = segments(paragraph.length, dialogue).any { segment ->
            !segment.isDialogue && paragraph.substring(segment.start, segment.end).any { it.isLetter() }
        }
        val result = HashMap<Int, String>()
        dialogue.forEachIndexed { position, range ->
            val before = if (hasNarration) {
                narrationBetween(if (position == 0) 0 else dialogue[position - 1].last + 1, range.first)
            } else if (position == 0) {
                narrationOf(paragraph, dialogue, previousParagraph).trim()
            } else {
                ""
            }
            val after = narrationBetween(
                range.last + 1,
                dialogue.getOrNull(position + 1)?.first ?: paragraph.length
            )
            val trailing = trailingSentence(after)
            val leads = before.endsWith(':') ||
                (position == 0 && (before.endsWith(',') || trailing == null || !SPEECH_VERB.containsMatchIn(trailing)))
            val tag = if (leads && before.any { it.isLetter() }) {
                speakerEmotion(before.split(SENTENCE_BREAK).last { part -> part.any { it.isLetter() } }, isLead = true)
            } else {
                trailing?.let { speakerEmotion(it, isLead = false) }
            }
            if (tag != null) result[range.first] = tag
        }
        return result
    }

    /**
     * Lấy câu lời dẫn nói về lời thoại đứng ngay trước nó.
     *
     * @param narration Lời dẫn sau lời thoại, đã chuẩn hóa.
     * @return Câu đầu của lời dẫn, hoặc `null` khi không có hoặc câu đó mở ra lời thoại kế tiếp.
     */
    private fun trailingSentence(narration: String): String? {
        val sentences = narration.split(SENTENCE_BREAK).filter { part -> part.any { it.isLetter() } }
        return sentences.firstOrNull()?.takeUnless { sentences.size == 1 && narration.endsWith(':') }
    }

    /**
     * Tìm cảm xúc của người nói trong một câu lời dẫn. Chỉ xét mệnh đề nói sát lời thoại cùng những mệnh đề chắc chắn
     * chung chủ ngữ với nó, để tiếng cười của người khác không rơi vào lời thoại này.
     *
     * @param sentence Một câu lời dẫn đã chuẩn hóa.
     * @param isLead `true` khi câu đứng trước lời thoại.
     * @return Thẻ cảm xúc, hoặc `null` khi không có hay không chắc.
     */
    private fun speakerEmotion(sentence: String, isLead: Boolean): String? {
        val clauses = sentence.split(CLAUSE_BREAK)
            .map { it.replace(LEADING_PUNCTUATION, "") }
            .filter { clause -> clause.any { it.isLetter() } }
        val isVoiced = { clause: String ->
            !LISTENING_CLAUSE.containsMatchIn(clause) &&
                (SPEECH_VERB.containsMatchIn(clause) || EMOTION_CUES.any { it.pattern.containsMatchIn(clause) })
        }
        val speech = if (isLead) clauses.indexOfLast(isVoiced) else clauses.indexOfFirst(isVoiced)
        if (speech < 0) return null
        if (isLead) {
            if (!clauses.drop(speech + 1).all(::keepsSubject)) return null
        } else if (clauses.take(speech).any { HEARING.containsMatchIn(it) }) {
            // "“…” Nghe vậy, nàng cười": người cười là người nghe.
            return null
        }
        var first = speech
        while (first > 0 && keepsSubject(clauses[first])) first--
        var last = speech
        while (last < clauses.lastIndex && keepsSubject(clauses[last + 1])) last++
        return clauses.subList(first, last + 1).firstNotNullOfOrNull(::emotionTag)
    }

    /**
     * Cho biết mệnh đề có chắc chắn dùng lại chủ ngữ của mệnh đề trước hay không ("hắn thở dài, lắc đầu nói").
     *
     * @param clause Mệnh đề đã chuẩn hóa.
     * @return `true` khi mệnh đề mở đầu ngay bằng động từ nói hoặc cử chỉ quen thuộc.
     */
    private fun keepsSubject(clause: String): Boolean =
        SUBJECTLESS_SPEECH.containsMatchIn(clause) || SUBJECTLESS_GESTURE.containsMatchIn(clause)

    /**
     * Đọc cảm xúc của một mệnh đề, bỏ câu phủ định và kiểu cười không thành tiếng vui như "cười lạnh".
     *
     * @param clause Mệnh đề đã chuẩn hóa.
     * @return Thẻ cảm xúc, hoặc `null` khi không có.
     */
    private fun emotionTag(clause: String): String? {
        if (LISTENING_CLAUSE.containsMatchIn(clause)) return null
        // "không khỏi thở dài" là có thở dài, phải bỏ đi trước khi xét chữ "không".
        val text = clause.replace(COULD_NOT_HELP, " ")
        return EMOTION_CUES.firstOrNull { cue ->
            val match = cue.pattern.find(text) ?: return@firstOrNull false
            val before = text.substring(0, match.range.first)
            val after = text.substring(match.range.last + 1)
            !OTHER_ACTOR.containsMatchIn(before) &&
                !STOPPED.containsMatchIn(before) &&
                cue.notBefore?.containsMatchIn(before) != true &&
                cue.notAfter?.containsMatchIn(after) != true
        }?.tag
    }

    /**
     * Đổi tiếng cười, thở dài, ho viết thành chữ ở đầu lời thoại ("Ha ha, tốt lắm") sang thẻ cảm xúc.
     *
     * @param speech Phần lời thoại, tính từ dấu mở.
     * @return Thẻ kèm phần còn lại đã bỏ chữ mô phỏng, hoặc `null` khi lời thoại không mở đầu như vậy.
     */
    private fun writtenSound(speech: String): Pair<String, String>? {
        val normalized = Normalizer.normalize(speech, Normalizer.Form.NFC)
        return WRITTEN_SOUNDS.firstNotNullOfOrNull { (pattern, tag) ->
            pattern.find(normalized)?.let { tag to normalized.substring(it.range.last + 1) }
        }
    }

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
     * @property notBefore Nếu khớp phần mệnh đề đứng trước thì dấu hiệu mất hiệu lực.
     * @property notAfter Nếu khớp phần mệnh đề đứng sau thì dấu hiệu mất hiệu lực.
     */
    private class EmotionCue(
        val tag: String,
        val pattern: Regex,
        val notBefore: Regex? = null,
        val notAfter: Regex? = null
    )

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

    private const val SPEECH_VERBS =
        "nói|hỏi|đáp|trả lời|kêu|gọi|quát|hét|thì thầm|lẩm bẩm|cười|than|thở dài|mắng|bảo|lên tiếng|" +
            """đạo(?!\s+(?:lữ|hữu|trưởng|sĩ|nhân|quán|cô|pháp|tâm))"""
    private val SPEECH_VERB = words(SPEECH_VERBS)
    /** Từ nối đứng trước chủ ngữ. */
    private val SUBJECT_PREFIX = Regex("""^[^\p{L}]*(?:(?:rồi|và|nhưng|còn|thì|một|vị)\s+)*""")
    /** Danh xưng thường đứng ngay trước tên. */
    private val TITLE = Regex(
        """(?:trưởng lão|sư huynh|sư tỷ|sư đệ|sư muội|công tử|tiểu thư|cô nương|thiếu gia|thiếu chủ|""" +
            """lão|tiểu|đại|cậu|chú|bác|anh|chị|ông|bà|cô)\s+"""
    )
    /** Sau tên mà có những từ này thì người nói là người khác, hoặc nhiều người cùng nói. */
    private val NOT_THE_SUBJECT = Regex(
        """^\s+(?:và|cùng|với|của|phụ thân|mẫu thân|phụ mẫu|cha|mẹ|sư phụ|sư tôn|sư nương|gia gia|nãi nãi|""" +
            """ca ca|tỷ tỷ|đệ đệ|muội muội|phu nhân|thê tử|phu quân|con trai|con gái|thúc thúc|nhị thúc|tam thúc|""" +
            """đại bá|nữ nhi|nhi tử|đồ đệ|đồ nhi|đệ tử|sư huynh|sư tỷ|sư đệ|sư muội|thủ hạ|thuộc hạ|thị nữ|""" +
            """nha hoàn|bên cạnh|sau lưng|đối diện|trước mặt|trước người)(?![\p{L}\p{M}\p{N}])"""
    )
    /** Đứng giữa tên và động từ nói thì động từ đó không chắc là của người này. */
    private val OTHER_ACTOR = words(
        "nghe|thấy|để|khiến|làm cho|bị|được|chờ|đợi|chưa|không|chẳng|định|toan|muốn|sai|nhớ|từng|truyền|vang|" +
            "giọng|tiếng|tai|thì|có người"
    )
    private val SHARED_SPEECH = words("đồng thanh|đồng loạt|cùng nói|cùng hỏi|cả hai|hai người|mọi người")
    private val HEARING = words("nghe|thấy")
    private val PRONOUN_SUBJECT = Regex(
        """^[^\p{L}]*(?:(?:rồi|và|nhưng|còn)\s+)?(?:hắn|nàng|y|gã|chàng|lão|cô|anh|ông|bà|nó|họ|người)""" +
            """(?![\p{L}\p{M}\p{N}])"""
    )
    /** Mệnh đề mở đầu ngay bằng động từ nói, chủ ngữ nằm ở mệnh đề trước. */
    private val SUBJECTLESS_SPEECH = Regex(
        """^\s*(?:(?:rồi|liền|khẽ|lại|mới|và|bèn|đột nhiên|bỗng|nhẹ nhàng|lạnh lùng)\s+)*""" +
            """(?:$SPEECH_VERBS)(?![\p{L}\p{M}\p{N}])"""
    )
    private val FEMALE_SUBJECT = Regex(
        """^[^\p{L}]*(?:(?:rồi|và|nhưng|còn|một|vị)\s+)?""" +
            """(?:nàng|cô ta|cô ấy|cô gái|cô|bà ta|bà|thiếu nữ|nữ tử)(?![\p{L}\p{M}\p{N}])"""
    )

    private val SENTENCE_BREAK = Regex("""[.!?…\n]+""")
    /** Cử chỉ mở đầu mệnh đề khi chủ ngữ đã nêu ở mệnh đề trước. */
    private val SUBJECTLESS_GESTURE = Regex(
        """^\s*(?:(?:rồi|liền|khẽ|lại|mới|và|bèn|đột nhiên|bỗng|nhẹ nhàng|lạnh lùng)\s+)*""" +
            """(?:lắc đầu|gật đầu|cúi đầu|ngẩng đầu|quay|xoay|nhìn|bước|đưa tay|giơ tay|xua tay|phất tay|khoát tay|""" +
            """chắp tay|vỗ|nhún vai|đứng dậy|ngồi xuống|thấp giọng|trầm giọng|nhẹ giọng|nghiêm giọng|cao giọng|""" +
            """hắng giọng|ho)(?![\p{L}\p{M}\p{N}])"""
    )
    private val COULD_NOT_HELP = words(
        "không khỏi|không nhịn được|nhịn không được|không nhịn nổi|nhịn không nổi|không kìm được|không nén được|" +
            "không kiềm được"
    )
    private val STOPPED = words("đừng|thu|tắt|ngừng|dừng|ngưng|nín|nhịn|thôi|hết")
    /** Tiếng cười, thở dài, ho viết thành chữ. Âm lặp phải viết thường để không nhầm với tên như "Hà Hà". */
    private val WRITTEN_SOUNDS = listOf(
        """(?:[Hh]a(?:[\s,.…!~-]*ha)+|[Hh]à(?:[\s,.…!~-]*hà)+|[Hh]e(?:[\s,.…!~-]*he)+|[Hh]ì(?:[\s,.…!~-]*hì)+|""" +
            """[Hh]i(?:[\s,.…!~-]*hi)+|[Kk]hà(?:[\s,.…!~-]*khà)+)""" to "[cười]",
        """[Hh]a+i*z+""" to "[thở dài]",
        """[Kk]hụ(?:[\s,.…!~-]*khụ)*""" to "[hắng giọng]"
    ).map { (sound, tag) ->
        Regex("""^[\s\p{P}]*$sound(?![\p{L}\p{M}\p{N}])[\s,.…!?~-]*""") to tag
    }

    private val EMOTION_CUES = listOf(
        EmotionCue(
            tag = "[cười]",
            pattern = words("cười"),
            notBefore = Regex(
                """(?<![\p{L}\p{M}])(?:mỉm|nụ|buồn|nực|chê|trò|đáng|tươi|lạnh|khổ|nhạt|gượng|vẻ|nét|ý|như|mép|môi)\s+$"""
            ),
            notAfter = words(
                "lạnh|lạnh lùng|khổ|gằn|nhạt|nhạo|gượng|mỉa|khẩy|khinh|chua|chát|đắng|buồn|thảm|trừ|thầm|tươi|tủm|" +
                    "mỉm|tà|gian|âm hiểm|nham hiểm|quỷ dị|dữ tợn|không nổi|không ra|không được"
            )
        ),
        EmotionCue(tag = "[thở dài]", pattern = words("thở dài|than thở|thở ra một hơi")),
        EmotionCue(tag = "[hắng giọng]", pattern = words("hắng giọng|ho khan|ho nhẹ|ho khụ khụ|ho khù khụ"))
    )
}
