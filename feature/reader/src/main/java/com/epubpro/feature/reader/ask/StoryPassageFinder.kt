package com.epubpro.feature.reader.ask

import com.epubpro.domain.model.IndexedChapter
import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.StoryPassage
import com.epubpro.domain.model.TtsChunk
import com.epubpro.feature.reader.recap.StoryRecapBuilder
import com.epubpro.feature.reader.suggest.JunkLineFinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Kết quả tìm trong phần đã đọc.
 *
 * @property passages Các đoạn khớp theo thứ tự hiển thị, đã có mã `S1`, `S2`…
 * @property isCoverageComplete `true` khi mọi chữ đứng trước đoạn sớm nhất đều đã đọc và đã được tìm.
 */
internal data class FoundPassages(val passages: List<StoryPassage>, val isCoverageComplete: Boolean)

/**
 * Tìm các đoạn truyện liên quan tới câu hỏi, chỉ trong những khoảng đã đọc.
 *
 * Việc lọc theo phần đã đọc làm **trước** khi chấm điểm và chọn đoạn, nên chữ chưa đọc không thể lọt vào kết quả hay
 * vào phần gửi cho AI.
 *
 * @param chapterTitle Tên chương để hiển thị.
 * @param loadSentences Câu đã lọc hiển thị của một chương, đúng bản đang đọc.
 * @param indexedChapters Chữ gốc đã lập chỉ mục của một khoảng chương; `null` khi chỉ mục không cùng ngôn ngữ với bản
 *        đang đọc, lúc đó phải nạp từng chương.
 */
internal class StoryPassageFinder(
    private val chapterTitle: (Int) -> String,
    private val loadSentences: suspend (Int) -> List<TtsChunk>,
    private val indexedChapters: ((IntRange) -> Flow<IndexedChapter>)?
) {
    /**
     * Tìm đoạn.
     *
     * @param query Câu hỏi đã phân tích.
     * @param read Phần đã đọc theo vị trí chương.
     * @param onProgress Số chương đã xem trên tổng số.
     * @return Các đoạn khớp, có thể rỗng.
     */
    suspend fun find(
        query: StoryQuery,
        read: Map<Int, ReadChapter>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): FoundPassages = withContext(Dispatchers.Default) {
        val chapters = read.values.filter { it.ranges.isNotEmpty() }.sortedBy { it.chapterIndex }
        var skippedAny = false
        val candidates: List<ReadChapter> = when {
            query.terms.isEmpty() -> chapters.takeLast(RECENT_CHAPTERS)
            indexedChapters != null -> rankByIndex(query, chapters, onProgress)
            else -> chapters
        }
        val order = if (indexedChapters == null && query.focus != QueryFocus.FIRST) candidates.asReversed() else candidates
        val passages = ArrayList<Scored>()
        var loaded = 0
        for (chapter in order) {
            if (indexedChapters == null && query.terms.isNotEmpty()) {
                if (loaded >= MAX_LOADED_CHAPTERS) {
                    skippedAny = true
                    break
                }
                onProgress(loaded, minOf(order.size, MAX_LOADED_CHAPTERS))
                val hits = passages.distinctBy { it.passage.chapterIndex }.size
                if (query.focus != QueryFocus.RELEVANT && hits >= FOCUS_CHAPTERS) break
            }
            loaded++
            try {
                passages += passagesIn(chapter, query)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Chương hỏng thì tìm tiếp ở chương khác, nhưng không được nói chắc là "lần đầu".
                skippedAny = true
            }
        }
        val chosen = choose(passages, query)
        val earliest = chosen.minWithOrNull(compareBy({ it.chapterIndex }, { it.paragraphIndex }, { it.fraction }))
        FoundPassages(
            passages = chosen.mapIndexed { index, passage -> passage.copy(id = "S${index + 1}") },
            isCoverageComplete = !skippedAny && earliest != null && isAllReadBefore(earliest, read)
        )
    }

    /**
     * Chọn chương đáng nạp nhờ chữ đã lập chỉ mục. Chương mới đọc một phần luôn được nạp, vì chỉ mục chứa cả phần
     * chưa đọc nên không dùng để chấm được.
     *
     * @param query Câu hỏi.
     * @param chapters Các chương đã đọc.
     * @param onProgress Tiến độ.
     * @return Các chương cần nạp theo thứ tự truyện.
     */
    private suspend fun rankByIndex(
        query: StoryQuery,
        chapters: List<ReadChapter>,
        onProgress: (Int, Int) -> Unit
    ): List<ReadChapter> {
        val whole = chapters.filter { it.isWhole }.associateBy { it.chapterIndex }
        if (whole.isEmpty()) return chapters
        val counts = LinkedHashMap<Int, IntArray>()
        val chaptersWith = IntArray(query.terms.size)
        var done = 0
        checkNotNull(indexedChapters).invoke(whole.keys.min()..whole.keys.max()).collect { chapter ->
            if (chapter.index !in whole) return@collect
            if (++done % PROGRESS_STEP == 0) onProgress(done, whole.size)
            val text = query.prepare(chapter.text)
            val found = IntArray(query.terms.size) { query.count(query.terms[it], text) }
            if (found.any { it > 0 }) {
                counts[chapter.index] = found
                found.forEachIndexed { term, count -> if (count > 0) chaptersWith[term]++ }
            }
        }
        val rarity = DoubleArray(query.terms.size) { ln(1.0 + whole.size.toDouble() / maxOf(1, chaptersWith[it])) }
        val key = query.terms.indexOf(query.keyTerm)
        val picked = when (query.focus) {
            QueryFocus.RELEVANT -> counts.entries.sortedByDescending { (_, found) ->
                found.indices.sumOf { query.terms[it].weight * rarity[it] * sqrt(found[it].toDouble()) }
            }.take(MAX_RANKED_CHAPTERS)
            QueryFocus.FIRST -> counts.entries.filter { it.value[key] > 0 }.sortedBy { it.key }.take(FOCUS_CHAPTERS)
            QueryFocus.LATEST -> counts.entries.filter { it.value[key] > 0 }.sortedByDescending { it.key }.take(FOCUS_CHAPTERS)
        }.mapTo(HashSet()) { it.key }
        return chapters.filter { !it.isWhole || it.chapterIndex in picked }
    }

    /**
     * Đoạn kèm điểm.
     *
     * @property passage Đoạn, chưa có mã.
     * @property score Điểm liên quan.
     */
    private class Scored(val passage: StoryPassage, val score: Double)

    /**
     * Lấy các đoạn khớp trong phần đã đọc của một chương.
     *
     * @param chapter Phần đã đọc của chương.
     * @param query Câu hỏi; không có từ cần tìm thì lấy những đoạn cuối của phần đã đọc.
     * @return Các đoạn kèm điểm.
     */
    private suspend fun passagesIn(chapter: ReadChapter, query: StoryQuery): List<Scored> {
        val title = chapterTitle(chapter.chapterIndex)
        val known = loadSentences(chapter.chapterIndex).filter { sentence ->
            sentence.text.isNotBlank() && chapter.covers(sentence)
        }
        val paragraphs = StoryRecapBuilder.storyParagraphs(known, title)
            .filterNot { sentences -> JunkLineFinder.isCertainJunk(sentences.joinToString(" ") { it.text }) }
        if (query.terms.isEmpty()) {
            return paragraphs.takeLast(RECENT_PARAGRAPHS).chunked(RECENT_PARAGRAPHS_PER_PASSAGE)
                .map { Scored(passageOf(chapter.chapterIndex, title, it.flatten()), 1.0) }
        }

        val matches = paragraphs.mapIndexedNotNull { index, sentences ->
            val text = sentences.joinToString(" ") { it.text }
            val isOnTopic = query.focus == QueryFocus.RELEVANT ||
                query.keyTerm?.let { query.count(it, query.prepare(text)) > 0 } == true
            val score = if (isOnTopic) score(text, query) else 0.0
            if (score > 0.0) index to score else null
        }.let { found ->
            when (query.focus) {
                QueryFocus.RELEVANT -> found.sortedByDescending { it.second }
                QueryFocus.FIRST -> found
                QueryFocus.LATEST -> found.asReversed()
            }
        }
        val used = HashSet<Int>()
        val result = ArrayList<Scored>()
        for ((index, score) in matches) {
            if (result.size >= MAX_PER_CHAPTER) break
            if (index in used) continue
            val range = widen(paragraphs, index)
            used += range
            val sentences = range.flatMap { paragraphs[it] }
            result += Scored(passageOf(chapter.chapterIndex, title, focusOn(sentences, query)), score)
        }
        return result
    }

    /**
     * Thêm các đoạn kề để người đọc và AI hiểu được một dòng thoại ngắn.
     *
     * @param paragraphs Các đoạn đã đọc của chương.
     * @param index Đoạn khớp.
     * @return Khoảng đoạn, chỉ gồm các đoạn thật sự liền nhau trong chương.
     */
    private fun widen(paragraphs: List<List<TtsChunk>>, index: Int): IntRange {
        fun length(range: IntRange) = range.sumOf { at -> paragraphs[at].sumOf { it.text.length } }
        fun adjacent(first: Int, second: Int) =
            paragraphs[second].first().paragraphIndex - paragraphs[first].last().paragraphIndex <= 1
        var range = index..index
        var grew = true
        while (grew && length(range) < TARGET_LENGTH) {
            grew = false
            if (range.last < paragraphs.lastIndex && adjacent(range.last, range.last + 1)) {
                range = range.first..range.last + 1
                grew = true
            }
            if (length(range) < TARGET_LENGTH && range.first > 0 && adjacent(range.first - 1, range.first)) {
                range = range.first - 1..range.last
                grew = true
            }
        }
        return range
    }

    /**
     * Cắt đoạn quá dài còn vài câu quanh câu khớp nhất.
     *
     * @param sentences Các câu của đoạn.
     * @param query Câu hỏi.
     * @return Các câu liền nhau, dài không quá [MAX_LENGTH] nếu câu khớp cho phép.
     */
    private fun focusOn(sentences: List<TtsChunk>, query: StoryQuery): List<TtsChunk> {
        if (sentences.sumOf { it.text.length } <= MAX_LENGTH) return sentences
        val best = sentences.indices.maxByOrNull { score(sentences[it].text, query) } ?: 0
        var first = best
        var last = best
        var length = sentences[best].text.length
        while (true) {
            val before = sentences.getOrNull(first - 1)?.text?.length ?: Int.MAX_VALUE
            val after = sentences.getOrNull(last + 1)?.text?.length ?: Int.MAX_VALUE
            when {
                last - best <= best - first && after < MAX_LENGTH - length -> length += sentences[++last].text.length
                before < MAX_LENGTH - length -> length += sentences[--first].text.length
                after < MAX_LENGTH - length -> length += sentences[++last].text.length
                else -> return sentences.subList(first, last + 1)
            }
        }
    }

    /**
     * Chấm một đoạn chữ.
     *
     * @param text Chữ truyện.
     * @param query Câu hỏi.
     * @return Điểm, `0` khi khớp quá ít so với câu hỏi.
     */
    private fun score(text: String, query: StoryQuery): Double {
        val prepared = query.prepare(text)
        var matched = 0.0
        var score = 0.0
        var hasName = false
        query.terms.forEach { term ->
            val count = query.count(term, prepared)
            if (count > 0) {
                matched += term.weight
                score += term.weight * (1.0 + ln(count.toDouble()) / 2)
                hasName = hasName || term.isName
            }
        }
        return if (hasName || matched >= query.totalWeight * MIN_MATCHED_SHARE) score else 0.0
    }

    /**
     * Dựng một đoạn từ các câu liền nhau.
     *
     * @param chapterIndex Vị trí chương.
     * @param title Tên chương.
     * @param sentences Các câu theo thứ tự.
     * @return Đoạn, chưa có mã.
     */
    private fun passageOf(chapterIndex: Int, title: String, sentences: List<TtsChunk>): StoryPassage {
        val text = sentences.groupBy { it.paragraphIndex }.values
            .joinToString("\n") { paragraph -> paragraph.joinToString(" ") { it.text.trim() } }
        val first = sentences.first()
        return StoryPassage("", chapterIndex, title, first.paragraphIndex, first.startFraction, text)
    }

    /**
     * Chọn và xếp các đoạn để hiển thị.
     *
     * @param passages Mọi đoạn khớp.
     * @param query Câu hỏi.
     * @return Tối đa [MAX_PASSAGES] đoạn: hỏi lần đầu thì sớm trước, hỏi gần đây thì muộn trước, còn lại khớp nhất trước.
     */
    private fun choose(passages: List<Scored>, query: StoryQuery): List<StoryPassage> {
        val byStory = compareBy<Scored>({ it.passage.chapterIndex }, { it.passage.paragraphIndex }, { it.passage.fraction })
        if (query.terms.isEmpty()) return passages.sortedWith(byStory).takeLast(MAX_PASSAGES).map { it.passage }
        val sorted = when (query.focus) {
            QueryFocus.RELEVANT -> passages.sortedWith(compareByDescending<Scored> { it.score }.then(byStory))
            QueryFocus.FIRST -> passages.sortedWith(byStory)
            QueryFocus.LATEST -> passages.sortedWith(byStory.reversed())
        }
        return sorted.take(MAX_PASSAGES).map { it.passage }
    }

    /**
     * Cho biết người đọc đã đọc hết mọi thứ đứng trước một đoạn chưa.
     *
     * @param passage Đoạn sớm nhất tìm được.
     * @param read Phần đã đọc.
     * @return `true` khi không còn chỗ nào chưa đọc ở phía trước.
     */
    private fun isAllReadBefore(passage: StoryPassage, read: Map<Int, ReadChapter>): Boolean =
        (0 until passage.chapterIndex).all { read[it]?.isWhole == true } &&
            read[passage.chapterIndex]?.covers(0.0, ReadRange.position(passage.paragraphIndex, passage.fraction)) == true

    companion object {
        /** Số đoạn tối đa cho một câu hỏi, cũng là số đoạn tối đa gửi cho AI. */
        const val MAX_PASSAGES = 12
        private const val MAX_PER_CHAPTER = 3
        private const val MAX_RANKED_CHAPTERS = 12
        private const val FOCUS_CHAPTERS = 5

        /** Bản Convert phải nạp và chuyển ngữ từng chương nên có giới hạn. */
        private const val MAX_LOADED_CHAPTERS = 200
        private const val RECENT_CHAPTERS = 2
        private const val RECENT_PARAGRAPHS = 12
        private const val RECENT_PARAGRAPHS_PER_PASSAGE = 3
        private const val TARGET_LENGTH = 220
        private const val MAX_LENGTH = 600
        private const val MIN_MATCHED_SHARE = 0.45
        private const val PROGRESS_STEP = 25
    }
}
