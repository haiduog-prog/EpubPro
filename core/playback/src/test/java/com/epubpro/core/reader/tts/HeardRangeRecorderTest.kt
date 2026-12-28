package com.epubpro.core.reader.tts

import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.repository.ReadRangeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử việc gom các câu đã nghe thành khoảng đã đọc. */
class HeardRangeRecorderTest {
    private val saved = HashMap<Int, List<ReadRange>>()
    private val recorder = HeardRangeRecorder(
        object : ReadRangeRepository {
            override suspend fun add(bookId: String, chapterIndex: Int, chapterTitle: String, range: ReadRange) {
                saved[chapterIndex] = ReadChapter.merge(saved[chapterIndex].orEmpty(), range)
            }
            override suspend fun markWhole(bookId: String, chapterTitles: Map<Int, String>) = Unit
            override suspend fun get(bookId: String): Map<Int, ReadChapter> = emptyMap()
            override suspend fun replace(bookId: String, chapters: List<ReadChapter>) = Unit
            override suspend fun mergeIn(bookId: String, chapters: List<ReadChapter>) = Unit
        },
        CoroutineScope(Dispatchers.Unconfined)
    )

    /**
     * Nghe một câu là cả một đoạn.
     *
     * @param paragraph Số thứ tự đoạn.
     * @param count Số đoạn của chương.
     * @param continues Nối ngay sau câu trước.
     * @param chapter Chương.
     */
    private fun hear(paragraph: Int, count: Int = 100, continues: Boolean = true, chapter: Int = 0) =
        recorder.onSentenceHeard(
            "b", chapter, "", TtsChunk(paragraph, paragraph, "x"), paragraph == 0, paragraph == count - 1, continues
        )

    @Test
    fun `hearing every sentence is a whole chapter`() {
        repeat(21) { hear(it, count = 21, continues = it > 0) }

        assertEquals(listOf(ReadRange.WHOLE_CHAPTER), saved[0])
    }

    @Test
    fun `a jump leaves the skipped part unread`() {
        hear(2, continues = false)
        hear(3)
        hear(30, continues = false)
        recorder.flush()

        assertEquals(listOf(ReadRange(2.0, 4.0), ReadRange(30.0, 31.0)), saved[0])
    }

    @Test
    fun `lines the voice skips between two heard sentences count as heard`() {
        hear(2, continues = false)
        hear(5)
        recorder.flush()

        assertEquals(listOf(ReadRange(2.0, 6.0)), saved[0])
    }

    @Test
    fun `chapters are kept apart`() {
        hear(4, count = 5, continues = false)
        hear(0, chapter = 1)
        recorder.flush()

        assertEquals(listOf(ReadRange(4.0, ReadRange.CHAPTER_END)), saved[0])
        assertEquals(listOf(ReadRange(0.0, 1.0)), saved[1])
    }
}
