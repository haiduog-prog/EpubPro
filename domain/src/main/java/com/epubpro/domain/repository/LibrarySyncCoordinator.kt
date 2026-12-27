package com.epubpro.domain.repository

import com.epubpro.domain.model.ListeningPlace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Tình trạng đồng bộ dữ liệu riêng giữa các máy của một tài khoản. */
sealed interface LibrarySyncStatus {
    /** Người dùng đã tắt. */
    data object Off : LibrarySyncStatus

    /** Chưa đăng nhập. */
    data object SignedOut : LibrarySyncStatus

    /** Dữ liệu trên máy đang gắn với tài khoản khác nên không gửi, chờ người dùng quyết định. */
    data object OtherAccount : LibrarySyncStatus

    /** Máy chủ chưa có phần đồng bộ này. */
    data object Unsupported : LibrarySyncStatus

    /** Đang đồng bộ. */
    data object Syncing : LibrarySyncStatus

    /**
     * Không có gì đang chạy.
     *
     * @property lastSyncAt Lần đồng bộ xong gần nhất (epoch ms), `0` khi chưa lần nào.
     * @property isFailed `true` khi lần thử gần nhất không tới được máy chủ; sẽ tự thử lại.
     */
    data class Idle(val lastSyncAt: Long, val isFailed: Boolean) : LibrarySyncStatus
}

/**
 * Chỗ nghe trên một máy khác, chưa áp dụng vì máy này đang nghe sách đó hoặc cũng vừa nghe tới chỗ khác.
 *
 * @property place Chỗ nghe, đã đổi sang chương của sách trên máy này.
 * @property deviceName Tên máy kia, rỗng khi không rõ.
 */
data class ListeningOffer(val place: ListeningPlace, val deviceName: String)

/**
 * Giữ chỗ nghe, giọng đọc và các dữ liệu riêng khác giống nhau trên các máy cùng tài khoản.
 *
 * Dữ liệu trên máy luôn là bản đúng của máy đó: mất mạng thì vẫn dùng bình thường, có mạng lại thì tự gửi phần đã đổi.
 */
interface LibrarySyncCoordinator {
    /** Tình trạng hiện tại, để hiện ở tab Cá nhân. */
    val status: StateFlow<LibrarySyncStatus>

    /** ID các sách vừa nhận chỗ nghe mới từ máy khác, để màn đang mở sách đó hỏi lại chỗ nghe. */
    val arrivedPlaces: SharedFlow<String>

    /** Bắt đầu theo dõi thay đổi trên máy. Gọi một lần lúc mở app. */
    fun start()

    /**
     * Đồng bộ ngay ở nền.
     *
     * @param isUserRequest `true` khi người dùng bấm: bỏ qua thời gian chờ giữa hai lần.
     */
    fun requestSync(isUserRequest: Boolean = false)

    /**
     * Bật hoặc tắt đồng bộ. Tắt không xóa gì trên máy hay máy chủ.
     *
     * @param isEnabled `true` để bật.
     */
    fun setEnabled(isEnabled: Boolean)

    /** Gắn dữ liệu trên máy với tài khoản đang đăng nhập, gộp với dữ liệu tài khoản đó đã có. */
    fun useDataForCurrentAccount()

    /**
     * Theo dõi chỗ nghe ở máy khác đang chờ người dùng chọn.
     *
     * @param bookId ID sách, hoặc ID phiên nghe truyện online.
     * @return Chỗ nghe đang chờ, `null` khi không có.
     */
    fun observeOffer(bookId: String): Flow<ListeningOffer?>

    /**
     * Bỏ chỗ nghe đang chờ, khi người dùng đã chọn hoặc đóng thẻ.
     *
     * @param bookId ID sách.
     */
    fun dismissOffer(bookId: String)
}

/** Cho biết phiên nghe đang mở là của sách nào, để đồng bộ không tự dời chỗ dưới tay người nghe. */
interface OpenListeningSession {
    /** `true` khi giọng đọc đang phát hoặc sắp phát; `false` khi tạm dừng hoặc không nghe. */
    val isSpeaking: Flow<Boolean>

    /**
     * Lấy sách của phiên nghe đang mở, kể cả đang tạm dừng.
     *
     * @return ID sách, hoặc `null` khi không nghe gì.
     */
    fun bookId(): String?
}
