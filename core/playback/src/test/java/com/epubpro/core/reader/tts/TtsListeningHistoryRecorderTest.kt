package com.epubpro.core.reader.tts

import com.epubpro.domain.model.ListeningMark
import com.epubpro.domain.model.TtsChunk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử nhịp ghi lịch sử nghe. */
class TtsListeningHistoryRecorderTest {
    private var time = 1_000_000L
    private var result = CompletableDeferred(true)
    private val saved = mutableListOf<Pair<String, ListeningMark>>()
    private val recorder = TtsListeningHistoryRecorder({ book, mark ->
        saved += book to mark
        result
    }, { time })

    /**
     * Tạo một câu thử.
     *
     * @param paragraph Đoạn chứa câu.
     * @return Câu để đọc.
     */
    private fun sentence(paragraph: Int) = TtsChunk(id = paragraph, paragraphIndex = paragraph, text = "Câu $paragraph")

    @Test
    fun recordsTheStartThenEveryFiveMinutes() {
        for (second in 0..900 step 10) {
            time = 1_000_000L + second * 1_000L
            recorder.onSentenceStarted("a", 0, sentence(second))
        }

        assertEquals(listOf(0, 300, 600, 900), saved.map { it.second.paragraphIndex })
    }

    @Test
    fun recordsAtOnceWhenTheBookChangesOrTheClockGoesBack() {
        recorder.onSentenceStarted("a", 0, sentence(1))
        recorder.onSentenceStarted("b", 0, sentence(2))
        time -= 60_000
        recorder.onSentenceStarted("b", 0, sentence(3))

        assertEquals(listOf("a" to 1, "b" to 2, "b" to 3), saved.map { it.first to it.second.paragraphIndex })
    }

    @Test
    fun headsetMarkWaitsForTheFileAndRetriesAfterAFailure() = runBlocking {
        result = CompletableDeferred()
        val first = async { recorder.recordAndWait("a", 3, sentence(1)) }
        val second = async { recorder.recordAndWait("a", 3, sentence(1)) }
        yield()
        assertFalse("Chưa ghi xong thì chưa báo gì", first.isCompleted || second.isCompleted)
        assertEquals("Bấm hai lần chỉ ghi một lần", 1, saved.size)
        result.complete(false)
        assertFalse(first.await() || second.await())

        result = CompletableDeferred(true)
        assertTrue(recorder.recordAndWait("a", 3, sentence(1)))
        assertEquals("Lần trước hỏng nên phải ghi lại", 2, saved.size)
    }

    @Test
    fun remembersThePlaceBeforeAJumpOnlyOnce() {
        recorder.onSentenceStarted("a", 3, sentence(1))
        recorder.recordNow("a", 3, sentence(1))
        recorder.recordNow("a", 3, sentence(2))
        recorder.recordNow("a", 4, sentence(2))

        assertEquals(listOf(3 to 1, 3 to 2, 4 to 2), saved.map { it.second.chapterIndex to it.second.paragraphIndex })
    }
}
