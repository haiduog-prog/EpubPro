package com.epubpro.domain.repository

import kotlinx.coroutines.flow.Flow

/**
 * Tình trạng dùng chung phần đã đọc của một sách giữa các máy cùng tài khoản.
 *
 * @property isShared `true` khi đang dùng chung.
 * @property isSyncReady `false` khi chưa đăng nhập hoặc đồng bộ đang tắt, nên các máy chưa nhận được của nhau.
 * @property unmatchedChapters Số chương đọc ở máy khác mà nội dung khác bản trên máy này nên chưa ghép được.
 */
data class SharedReadHistory(
    val isShared: Boolean = false,
    val isSyncReady: Boolean = true,
    val unmatchedChapters: Int = 0
)

/** Dùng chung phần đã đọc giữa các máy, để hỏi về truyện trên máy này được trả lời từ cả phần đọc ở máy kia. */
interface ReadHistorySharing {
    /**
     * Theo dõi tình trạng dùng chung của một sách; phát lại mỗi khi có phần đã đọc từ máy khác về.
     *
     * @param bookId ID sách.
     * @return Tình trạng, `null` khi sách này không nhận ra được trên máy khác.
     */
    fun observe(bookId: String): Flow<SharedReadHistory?>

    /**
     * Bật hoặc tắt dùng chung ở mọi máy của tài khoản. Tắt thì phần đã ghép trên từng máy vẫn được giữ.
     *
     * @param bookId ID sách.
     * @param isShared Lựa chọn mới.
     */
    suspend fun setShared(bookId: String, isShared: Boolean)
}
