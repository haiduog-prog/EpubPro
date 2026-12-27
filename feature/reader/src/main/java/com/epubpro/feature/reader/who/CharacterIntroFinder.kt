package com.epubpro.feature.reader.who

import com.epubpro.core.reader.filter.ContentSanitizer
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.IndexedChapter
import com.epubpro.domain.model.TtsChunk
import com.epubpro.feature.reader.recap.StoryRecapBuilder
import com.epubpro.feature.reader.webview.ReaderTextPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Bản đang đọc, quyết định cách tìm chương có tên. */
internal enum class CharacterSearchMode { ORIGINAL, AI, CONVERTED }

/**
 * Tìm các chương đã đọc có tên nhân vật rồi dựng phần giới thiệu. Không bao giờ nạp chương đang đọc trở đi.
 *
 * @param chapterTitle Tên chương theo vị trí.
 * @param loadSentences Câu đã lọc hiển thị của một chương, đúng bản đang đọc.
 * @param indexedChapters Chữ bản gốc đã lập chỉ mục của một khoảng chương.
 */
internal class CharacterIntroFinder(
    private val chapterTitle: (Int) -> String,
    private val loadSentences: suspend (Int) -> List<TtsChunk>,
    private val indexedChapters: (IntRange) -> Flow<IndexedChapter>
) {

    /**
     * Tra một tên trong phần đã đọc.
     *
     * Bản gốc và AI dùng chỉ mục để biết chương nào có tên. Bản Convert không dùng được chỉ mục (chữ gốc) nên đọc
     * xuôi từ đầu tới khi đủ vài chương có tên, rồi đọc ngược từ chương ngay trước tới khi gặp tên.
     *
     * @param matcher Tên cần tìm.
     * @param mode Bản đang đọc.
     * @param currentIndex Chương đang đọc.
     * @param currentSentences Toàn bộ câu của chương đang đọc; hàm tự cắt tại [mark].
     * @param mark Mốc chặn lộ truyện: từ đây trở đi không được lấy.
     * @param displayRules Bộ lọc hiển thị.
     * @param onProgress Số chương đã xem trên tổng số, chỉ báo với bản Convert.
     * @return Phần giới thiệu, hoặc `null` khi tên chưa xuất hiện trước [mark].
     * @throws Exception Lỗi nạp chương đầu tiên gặp phải, khi có chương không đọc được mà các chương còn lại không
     *         có tên: lúc đó không thể nói tên chưa từng xuất hiện.
     */
    suspend fun find(
        matcher: StoryNameMatcher,
        mode: CharacterSearchMode,
        currentIndex: Int,
        currentSentences: List<TtsChunk>,
        mark: ReaderTextPosition,
        displayRules: ContentFilterPreferences,
        onProgress: (scanned: Int, total: Int) -> Unit = { _, _ -> }
    ): CharacterIntro? {
        val current = withContext(Dispatchers.Default) {
            val passed = StoryRecapBuilder.sentencesBeforePage(currentSentences, mark.paragraphIndex, mark.fraction)
            IntroChapter(currentIndex, chapterTitle(currentIndex), passed)
                .takeIf { CharacterIntroBuilder.hasMention(it, matcher) }
        }
        val candidates = if (mode == CharacterSearchMode.CONVERTED) {
            (0 until currentIndex).toList()
        } else {
            indexedCandidates(matcher, currentIndex, displayRules)
        }
        var examined = 0
        var loadError: Exception? = null

        /**
         * @param index Chương trước chương đang đọc.
         * @return Chương nếu bản đang đọc còn chứa tên, ngược lại `null`. Chương hỏng thì bỏ qua để tìm tiếp.
         */
        suspend fun named(index: Int): IntroChapter? {
            val sentences = try {
                loadSentences(index)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                loadError = loadError ?: error
                emptyList()
            }
            val chapter = IntroChapter(index, chapterTitle(index), sentences)
            if (mode == CharacterSearchMode.CONVERTED) onProgress(++examined, currentIndex)
            return withContext(Dispatchers.Default) { chapter.takeIf { CharacterIntroBuilder.hasMention(it, matcher) } }
        }

        val opening = ArrayList<IntroChapter>()
        var next = 0
        while (opening.size < OPENING_CHAPTERS && next < candidates.size) {
            named(candidates[next++])?.let(opening::add)
        }
        var latest = current
        var previous = candidates.lastIndex
        while (latest == null && previous >= next) {
            latest = named(candidates[previous--])
        }
        if (opening.size < OPENING_CHAPTERS && current != null) opening += current
        val chapterCount = if (mode == CharacterSearchMode.ORIGINAL) {
            candidates.size + if (current != null) 1 else 0
        } else {
            null
        }
        val intro = withContext(Dispatchers.Default) {
            CharacterIntroBuilder.build(matcher, opening, latest, chapterCount)
        }
        if (intro == null) loadError?.let { throw it }
        return intro
    }

    /**
     * Tìm trong chỉ mục các chương trước chương đang đọc có tên, ở chữ gốc hoặc sau khi qua bộ lọc hiển thị.
     *
     * Phải xét cả chữ gốc vì chỉ mục gộp cả chương thành một dòng: quy tắc như `Nguồn:.*` xóa luôn phần còn lại của
     * chương, trong khi trên trang nó chỉ xóa một đoạn.
     *
     * @param matcher Tên cần tìm.
     * @param currentIndex Chương đang đọc.
     * @param displayRules Bộ lọc hiển thị.
     * @return Vị trí các chương theo thứ tự truyện.
     */
    private suspend fun indexedCandidates(
        matcher: StoryNameMatcher,
        currentIndex: Int,
        displayRules: ContentFilterPreferences
    ): List<Int> = withContext(Dispatchers.Default) {
        val found = ArrayList<Int>()
        indexedChapters(0 until currentIndex).collect { chapter ->
            if (chapter.index < currentIndex &&
                (matcher.isIn(chapter.text) ||
                    matcher.isIn(ContentSanitizer.sanitize(chapter.text, displayRules)))
            ) {
                found += chapter.index
            }
        }
        found
    }

    private companion object {
        /** Số chương đầu có tên dùng để chọn câu giới thiệu. */
        const val OPENING_CHAPTERS = 3
    }
}
