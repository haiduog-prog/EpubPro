package com.epubpro.core.reader.tts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.MutableState
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.TtsChunk

/**
 * Sách đang mở ở một màn đọc, đủ để vẽ màn nghe.
 *
 * @property id ID của phiên nghe.
 * @property title Tên sách.
 * @property author Tác giả, rỗng khi chưa rõ.
 * @property coverPath Đường dẫn hoặc URL ảnh bìa, `null` khi không có.
 * @property chapterTitles Tên các chương theo thứ tự; rỗng khi chưa biết.
 */
data class ListeningBook(
    val id: String,
    val title: String,
    val author: String,
    val coverPath: String?,
    val chapterTitles: List<String>
)

/**
 * Chỗ trong chương mà người đọc muốn nghe từ đó.
 *
 * @property chapterIndex Chỉ số chương, đếm từ 0.
 * @property chapterTitle Tên chương.
 * @property chunks Nội dung chương đã tách để đọc.
 * @property paragraphIndex Đoạn bắt đầu.
 * @property paragraphFraction Phần của đoạn đã trôi qua đầu trang (`0f..1f`).
 */
class ListeningStart(
    val chapterIndex: Int,
    val chapterTitle: String,
    val chunks: List<TtsChunk>,
    val paragraphIndex: Int,
    val paragraphFraction: Float
)

/** Nghe thử cách phát âm từ một màn đọc ở module khác. */
interface ReadingTrial {
    /**
     * Đọc riêng cách phát âm đang nhập.
     *
     * @param reading Cách đọc.
     */
    fun listen(reading: String)

    /**
     * Đọc cả câu trong truyện.
     *
     * @param sample Câu cần đọc.
     * @param preferences Quy tắc cần thử, không được lưu.
     */
    fun listen(sample: ReadingSample, preferences: ContentFilterPreferences)

    /** Thôi thử và nghe tiếp sách nếu trước đó đang nghe. */
    fun end()
}

/**
 * Nối một màn đọc với phần nghe vẽ ở module khác: màn đọc nói muốn nghe từ đâu, phần nghe lo chọn giọng và phát.
 *
 * @param playerOpen Màn nghe đầy đủ đang mở hay không, được giữ qua xoay màn hình.
 */
@Stable
class ListeningPanelState internal constructor(playerOpen: MutableState<Boolean>) {

    /** Sách đang mở, `null` khi chưa tải xong thông tin. */
    var book: ListeningBook? by mutableStateOf(null)
        internal set

    /** Chỗ đang chờ phát; phần nghe đặt lại `null` khi đã nhận. */
    var pendingStart: ListeningStart? by mutableStateOf(null)
        private set

    /** Màn nghe đầy đủ đang mở. */
    var isPlayerOpen: Boolean by playerOpen

    /** Khởi phát chương hiện tại từ màn đọc, dùng khi bấm Phát lại trên màn nghe lúc đã dừng hẳn. */
    var onRequestStartCurrentChapter: (() -> Unit)? = null

    /** Đọc thử cách phát âm; phần nghe đặt khi đã gắn vào màn đọc. */
    var readingTrial: ReadingTrial? = null

    /**
     * Cập nhật thông tin sách khi màn đọc tải xong hoặc đổi chương.
     *
     * @param book Sách đang mở, `null` khi chưa tải xong.
     */
    fun updateBook(book: ListeningBook?) {
        this.book = book
    }

    /**
     * Yêu cầu nghe từ một chỗ trong chương.
     *
     * @param start Chỗ bắt đầu.
     */
    fun listenFrom(start: ListeningStart) {
        pendingStart = start
    }

    /** Báo phần nghe đã nhận [pendingStart]. */
    fun onStartTaken() {
        pendingStart = null
    }
}

/**
 * Tạo và giữ [ListeningPanelState] theo vòng đời màn đọc.
 *
 * @param book Sách đang mở, `null` khi chưa tải xong.
 * @param isPlayerOpenInitially `true` để mở luôn màn nghe đầy đủ, dùng khi vào từ thông báo phát.
 * @return Trạng thái dùng chung cho màn đọc và phần nghe.
 */
@Composable
fun rememberListeningPanelState(book: ListeningBook?, isPlayerOpenInitially: Boolean = false): ListeningPanelState {
    val playerOpen = rememberSaveable { mutableStateOf(isPlayerOpenInitially) }
    // Chỉ đặt lúc tạo: màn đọc cập nhật tên, bìa, chương sau đó, không được ghi đè lại bằng thông tin ban đầu.
    return remember { ListeningPanelState(playerOpen).also { it.book = book } }
}
