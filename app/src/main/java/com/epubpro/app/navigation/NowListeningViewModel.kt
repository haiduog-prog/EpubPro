package com.epubpro.app.navigation

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.reader.tts.NowListeningMonitor
import com.epubpro.core.reader.tts.TtsService
import com.epubpro.domain.model.NowListening
import com.epubpro.domain.repository.BookRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Cấp dữ liệu và lệnh cho thanh đang nghe ở các tab chính, nơi không giữ kết nối trực tiếp tới [TtsService].
 *
 * @param context Context của ứng dụng để gửi lệnh tới dịch vụ đọc.
 * @param nowListeningMonitor Nơi cho biết đang nghe gì.
 * @param bookRepository Kho sách, dùng để lấy tên sách đang nghe.
 */
// @Stable: phần công khai chỉ có StateFlow và lệnh, nên thanh đang nghe chỉ vẽ lại khi câu hoặc nút của nó đổi.
@Stable
@HiltViewModel
class NowListeningViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    nowListeningMonitor: NowListeningMonitor,
    bookRepository: BookRepository
) : ViewModel() {

    /** Phiên nghe đang mở, `null` khi không nghe gì. */
    val nowListening: StateFlow<NowListening?> = nowListeningMonitor.session
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    /** Tên sách đang nghe; rỗng khi không nghe gì. Truyện online chưa tải về không có trong thư viện. */
    val bookTitle: StateFlow<String> = combine(
        nowListening.map { it?.bookId }.distinctUntilChanged(),
        bookRepository.getAllBooks(),
        TtsService.sessionTitle
    ) { bookId, books, sessionTitle ->
        if (bookId == null) "" else books.firstOrNull { it.id == bookId }?.title ?: sessionTitle
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), "")

    /** Tạm dừng nếu đang đọc, ngược lại đọc tiếp. */
    fun togglePlayback() = TtsService.requestPlayPause(context)

    /** Kết thúc phiên nghe; chỗ đang nghe được dịch vụ lưu lại. */
    fun stop() = TtsService.requestStop(context)

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
