package com.epubpro.core.reader.tts

import com.epubpro.domain.model.NowListening
import com.epubpro.domain.model.TtsPlayerState
import com.epubpro.domain.model.next
import com.epubpro.domain.repository.OpenListeningSession
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Đọc phiên nghe đang mở từ trạng thái phát của [TtsService]. */
class TtsOpenListeningSession @Inject constructor() : OpenListeningSession {
    override val isSpeaking: Flow<Boolean> = TtsService.playerState.map { session(it)?.isSpeaking == true }

    override fun bookId(): String? = session(TtsService.playerState.value)?.bookId

    /**
     * Ghép trạng thái phát với sách. Lúc nạp chương, trạng thái phát không kèm ID; dịch vụ vẫn biết đang nạp sách nào.
     *
     * @param state Trạng thái phát.
     * @return Phiên nghe, `null` khi không nghe gì.
     */
    private fun session(state: TtsPlayerState): NowListening? =
        NowListening(TtsService.sessionBookId, chapterIndex = null, state).next(state)?.takeIf { it.bookId.isNotBlank() }
}

/** Nối [OpenListeningSession] với dịch vụ đọc. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class OpenListeningSessionModule {
    /**
     * Dùng trạng thái của dịch vụ đọc.
     *
     * @param session Bản đọc từ [TtsService].
     * @return Nguồn dùng chung.
     */
    @Binds
    abstract fun bindOpenListeningSession(session: TtsOpenListeningSession): OpenListeningSession
}
