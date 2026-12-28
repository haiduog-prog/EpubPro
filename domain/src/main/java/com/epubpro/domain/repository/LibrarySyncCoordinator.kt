package com.epubpro.domain.repository

import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.ReadingProgress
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
 * Loại dữ liệu được đồng bộ, theo cách người dùng gọi tên.
 *
 * @property kind Tên loại trên máy chủ.
 */
enum class SyncDataType(val kind: String) {
    LISTENING_PLACE("listening"),
    READING_PLACE("reading"),
    VOICE("voice"),
    CHARACTER_VOICES("cast"),
    BOOKMARK("bookmark"),
    HIGHLIGHT("highlight"),
    TEXT_RULE("rule"),
    AI_RULE("airule"),
    NAMES("names"),
    SETTINGS("settings"),
    LISTENING_MARKS("heard"),
    READ_SHARING("readshare"),
    READ_HISTORY("readrange"),
    SHELF("shelf");

    companion object {
        /**
         * Tìm loại theo tên trên máy chủ.
         *
         * @param kind Tên loại.
         * @return Loại, `null` khi app chưa biết tên này.
         */
        fun of(kind: String): SyncDataType? = entries.firstOrNull { it.kind == kind }
    }
}

/** Lý do máy chủ không nhận một mục. */
enum class SyncRefusal {
    /** Nội dung của mục quá dài. */
    TOO_LARGE,

    /** Tài khoản đã hết chỗ cho mục mới. */
    TOO_MANY,

    /** Máy chủ không nói rõ. */
    UNKNOWN
}

/**
 * Một mục máy chủ không nhận; bản trên máy này vẫn còn nguyên.
 *
 * @property type Loại dữ liệu.
 * @property bookTitle Tên sách, `null` khi mục không gắn với sách nào trên kệ.
 * @property refusal Lý do.
 */
data class RefusedSyncItem(val type: SyncDataType, val bookTitle: String?, val refusal: SyncRefusal)

/**
 * Những gì chưa sang được máy chủ sau lượt đồng bộ gần nhất.
 *
 * @property waiting Số mục đang chờ gửi theo loại; app tự gửi khi có mạng.
 * @property refused Các mục máy chủ không nhận; phải sửa thì mới gửi lại.
 * @property unreadable Các loại không đọc hay ghi được trên máy này.
 */
data class LibrarySyncReport(
    val waiting: Map<SyncDataType, Int> = emptyMap(),
    val refused: List<RefusedSyncItem> = emptyList(),
    val unreadable: Set<SyncDataType> = emptySet()
) {
    /** `true` khi không còn gì phải báo. */
    val isClear: Boolean get() = waiting.isEmpty() && refused.isEmpty() && unreadable.isEmpty()
}

/**
 * Chỗ nghe trên một máy khác, chưa áp dụng vì máy này đang nghe sách đó hoặc cũng vừa nghe tới chỗ khác.
 *
 * @property place Chỗ nghe, đã đổi sang chương của sách trên máy này.
 * @property deviceName Tên máy kia, rỗng khi không rõ.
 */
data class ListeningOffer(val place: ListeningPlace, val deviceName: String)

/**
 * Sách có trên kệ của máy khác mà máy này chưa có.
 *
 * @property key Khóa chung giữa các máy.
 * @property title Tên sách.
 * @property author Tác giả, rỗng khi không rõ.
 * @property deviceNames Tên các máy đang có sách.
 * @property onlineNovelId Mã truyện trên máy chủ, `null` khi không phải truyện trên máy chủ.
 * @property webUrl Trang nguồn của truyện lưu từ web, `null` khi không có.
 */
data class OtherDeviceBook(
    val key: String,
    val title: String,
    val author: String,
    val deviceNames: List<String>,
    val onlineNovelId: String?,
    val webUrl: String?
)

/**
 * Giữ chỗ nghe, giọng đọc và các dữ liệu riêng khác giống nhau trên các máy cùng tài khoản.
 *
 * Dữ liệu trên máy luôn là bản đúng của máy đó: mất mạng thì vẫn dùng bình thường, có mạng lại thì tự gửi phần đã đổi.
 */
interface LibrarySyncCoordinator {
    /** Tình trạng hiện tại, để hiện ở tab Cá nhân. */
    val status: StateFlow<LibrarySyncStatus>

    /** Những gì chưa sang được máy chủ, tính lại sau mỗi lượt đồng bộ. */
    val report: StateFlow<LibrarySyncReport>

    /** ID các sách vừa nhận chỗ nghe mới từ máy khác, để màn đang mở sách đó hỏi lại chỗ nghe. */
    val arrivedPlaces: SharedFlow<String>

    /** Chỗ đọc vừa nhận từ máy khác của sách riêng và truyện lưu từ web, để màn đang mở sách đó hỏi người đọc. */
    val arrivedReading: SharedFlow<ReadingProgress>

    /** Sách đang có ở máy khác mà máy này chưa có; rỗng khi chưa đăng nhập hoặc đã tắt đồng bộ. */
    val otherDeviceBooks: Flow<List<OtherDeviceBook>>

    /** Bắt đầu theo dõi thay đổi trên máy. Gọi một lần lúc mở app. */
    fun start()

    /**
     * Đồng bộ ngay ở nền.
     *
     * @param isUserRequest `true` khi người dùng bấm: bỏ qua thời gian chờ giữa hai lần.
     */
    fun requestSync(isUserRequest: Boolean = false)

    /** Gửi ngay ở nền những gì trên máy vừa đổi, dùng khi rời app; không có gì đổi thì không dùng mạng. */
    fun sendPendingChanges()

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
