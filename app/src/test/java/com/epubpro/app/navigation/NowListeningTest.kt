package com.epubpro.app.navigation

import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsPlayerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NowListeningTest {

    private val chunk = TtsChunk(id = 0, text = "Câu một.", paragraphIndex = 0)
    private val playing = TtsPlayerState.Playing(
        bookId = "sach-a",
        chapterIndex = 4,
        currentChunkIndex = 0,
        totalChunks = 1,
        currentChunk = chunk
    )

    /** Lúc sang chương dịch vụ không báo sách nào, thanh đang nghe phải giữ sách cũ. */
    @Test
    fun loadingKeepsBook() {
        val listening = (null as NowListening?).next(playing).next(TtsPlayerState.Loading)

        assertEquals("sach-a", listening?.bookId)
        assertEquals(4, listening?.chapterIndex)
        assertEquals(TtsPlayerState.Loading, listening?.playerState)
    }

    /** Chưa nghe gì mà dịch vụ đang nạp thì chưa có sách để hiện. */
    @Test
    fun loadingWithoutSessionShowsNothing() {
        assertNull((null as NowListening?).next(TtsPlayerState.Loading))
    }

    /** Lỗi của đúng sách đang nghe giữ chương; lỗi của sách khác không mượn chương cũ. */
    @Test
    fun errorKeepsChapterOfSameBookOnly() {
        val listening = (null as NowListening?).next(playing)

        assertEquals(4, listening.next(TtsPlayerState.Error("lỗi", "sach-a"))?.chapterIndex)
        assertNull(listening.next(TtsPlayerState.Error("lỗi", "sach-b"))?.chapterIndex)
        assertNull(listening.next(TtsPlayerState.Error("lỗi")))
    }

    /** Dừng hẳn hoặc nghe hết sách thì ẩn thanh. */
    @Test
    fun finishedSessionIsHidden() {
        val listening = (null as NowListening?).next(playing)

        assertNull(listening.next(TtsPlayerState.Idle))
        assertNull(listening.next(TtsPlayerState.Completed("sach-a", 4)))
    }
}
