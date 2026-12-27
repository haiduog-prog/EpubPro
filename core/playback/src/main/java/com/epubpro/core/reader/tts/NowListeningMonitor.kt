package com.epubpro.core.reader.tts

import com.epubpro.domain.model.NowListening
import com.epubpro.domain.model.next
import com.epubpro.domain.model.withoutClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.runningFold
import javax.inject.Inject

/** Cho các màn không nối trực tiếp với [TtsService] biết app đang nghe gì. */
class NowListeningMonitor @Inject constructor() {

    /**
     * Phiên nghe đang mở, `null` khi không nghe gì. Không kèm đồng hồ nên chỉ phát khi sang câu khác hoặc khi phát,
     * tạm dừng.
     */
    val session: Flow<NowListening?> = TtsService.playerState
        .runningFold(null as NowListening?) { previous, state -> previous.next(state.withoutClock()) }
        .distinctUntilChanged()
}
