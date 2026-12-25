package com.epubpro.feature.reader

import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsPlayerState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderFramePolicyTest {

    private val state = ReaderUiState(
        currentChapterIndex = 3,
        currentPageInChapter = 2,
        initialPageRequest = 2,
        totalPagesInChapter = 9
    )

    @Test
    fun `turning a page or reading the next sentence does not redraw the whole screen`() {
        val nextPage = state.copy(
            currentPageInChapter = 3,
            initialPageRequest = 3,
            totalPagesInChapter = 10,
            firstVisibleParagraphIndex = 8,
            firstVisibleParagraphFraction = 0.4f,
            currentCfi = "paragraph:8:0.4"
        )
        val nextSentence = state.copy(
            ttsPlayerState = TtsPlayerState.Playing(
                currentChunkIndex = 1,
                totalChunks = 5,
                currentChunk = TtsChunk(id = 1, paragraphIndex = 4, text = "Câu đang nghe.")
            )
        )

        assertTrue(ReaderFramePolicy.equivalent(state, nextPage))
        assertTrue(ReaderFramePolicy.equivalent(state, nextSentence))
    }

    @Test
    fun `any other change redraws the screen even when the page moves with it`() {
        val changes = listOf(
            state.copy(currentChapterIndex = 4),
            state.copy(showControls = false),
            state.copy(chapterReloadToken = 1),
            state.copy(settings = state.settings.copy(fontSizeSp = 22f)),
            state.copy(isTtsSpeaking = true),
            state.copy(showTtsPlayerScreen = true)
        )

        changes.forEach { changed ->
            assertFalse(ReaderFramePolicy.equivalent(state, changed))
            assertFalse(ReaderFramePolicy.equivalent(state, changed.copy(currentPageInChapter = 1)))
        }
    }

    /**
     * `uiState` trong `ReaderScreen` có thể giữ vị trí và câu nghe cũ, vì nó không đổi theo hai thứ đó. Đọc chúng qua
     * `uiState` thì màn hình hiện sai mà không báo lỗi, nên chặn ngay từ mã nguồn.
     */
    @Test
    fun `reader screen reads page and sentence only from the live state`() {
        val liveFields = "currentPageInChapter|initialPageRequest|totalPagesInChapter|firstVisibleParagraphIndex|" +
            "firstVisibleParagraphFraction|currentCfi|ttsPlayerState"
        val source = findSource("ReaderScreen.kt").readText()

        assertTrue(source.contains("derivedStateOf(ReaderFramePolicy)"))
        assertEquals(
            emptyList<String>(),
            Regex("""\buiState\.($liveFields)\b""").findAll(source).map { it.value }.toList()
        )
    }

    /**
     * Tìm một file mã nguồn của module Reader, dù test chạy từ thư mục gốc hay thư mục module.
     *
     * @param name Tên file trong gói `com.epubpro.feature.reader`.
     * @return File tìm thấy.
     */
    private fun findSource(name: String): File {
        val relativePath = "src/main/java/com/epubpro/feature/reader/$name"
        return generateSequence(File(System.getProperty("user.dir").orEmpty())) { it.parentFile }
            .flatMap { sequenceOf(File(it, relativePath), File(it, "feature/reader/$relativePath")) }
            .first(File::isFile)
    }
}
