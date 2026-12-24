package com.epubpro.domain.model

/**
 * Nguồn phát sinh sự kiện cập nhật tiến độ đọc để phân biệt giữa các trình đọc trong ứng dụng.
 */
enum class ReadingProgressSource {
    /** Trình đọc EPUB/sách chữ cục bộ ([ReaderViewModel]). */
    EPUB_READER,

    /** Trình phát TTS đọc nền ([TtsChapterPlaybackCoordinator]). */
    TTS_PLAYBACK,

    /** Trình đọc trực tuyến từng chương từ server ([OnlineChapterReaderViewModel]). */
    ONLINE_CHAPTER_READER
}

/**
 * Mức độ ưu tiên đẩy tiến độ đọc lên backend.
 */
enum class ReadingProgressSyncTrigger {
    /** Gom nhóm bằng debounce dài (mặc định 6 giây) khi người dùng đang lật trang/cuộn trong cùng chương. */
    DEBOUNCED,

    /** Đẩy ngay lập tức (khi đổi chương, thoát màn hình đọc, vào nền hoặc dừng TTS). */
    IMMEDIATE
}

/**
 * Bản ghi tiến độ đọc đã chuẩn hóa sẵn sàng gửi lên API đồng bộ giữa nhiều app/thiết bị.
 *
 * @property syncKey Khóa duy nhất đại diện cho đầu sách (`online:{onlineNovelId}` hoặc `local:{localBookId}`).
 * @property localBookId ID sách cục bộ trong Room (nếu có).
 * @property onlineNovelId Định danh/slug truyện trên backend (nếu có).
 * @property bookTitle Tên sách (phục vụ backend đối chiếu nếu sách nhập local).
 * @property bookAuthor Tên tác giả (phục vụ backend đối chiếu nếu sách nhập local).
 * @property chapterNumber Số chương chuẩn hóa 1-based (đã khử lệch bìa/mục lục của EPUB).
 * @property scrollTop Vị trí cuộn dạng pixel nguyên không âm (`>= 0`) theo schema backend `ReaderProgressUpdatePayload`.
 * @property chapterProgress Tỷ lệ tiến độ trong chương hiện tại (`0.0` đến `1.0`).
 * @property overallProgress Tỷ lệ tiến độ toàn cuốn sách (`0.0` đến `1.0`).
 * @property totalChapters Tổng số chương nội dung của sách.
 * @property paragraphIndex Chỉ số đoạn văn bản đầu tiên đang hiển thị trong chương (nếu có). Chỉ được gửi lên
 *           server làm `paragraph_index` khi có kèm [paragraphOffset] (tức đã đếm đoạn đúng như web).
 * @property paragraphOffset Phần của đoạn [paragraphIndex] đã trôi qua dòng đọc (`0f..1f`), gửi làm
 *           `paragraph_offset`; `null` nếu nguồn đọc không tính được mốc đoạn theo chuẩn web.
 * @property anchorText Trích đoạn văn bản ngắn đầu đoạn đang đọc giúp app khác định vị chính xác.
 * @property updatedAt Thời điểm cập nhật (UTC epoch millis).
 * @property source Nguồn phát sinh cập nhật trong ứng dụng.
 * @property ownerUserId ID tài khoản đang đăng nhập khi ghi bản ghi; `null` nếu ghi lúc chưa đăng nhập.
 */
data class ReadingProgressSyncPayload(
    val syncKey: String,
    val localBookId: String? = null,
    val onlineNovelId: String? = null,
    val bookTitle: String? = null,
    val bookAuthor: String? = null,
    val chapterNumber: Int,
    val scrollTop: Int = 0,
    val chapterProgress: Float,
    val overallProgress: Float,
    val totalChapters: Int = 0,
    val paragraphIndex: Int? = null,
    val paragraphOffset: Float? = null,
    val anchorText: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    val source: ReadingProgressSource = ReadingProgressSource.EPUB_READER,
    val ownerUserId: String? = null
)

/**
 * Tiến độ đọc của một bộ truyện online lưu cục bộ khi người dùng đọc trực tuyến mà chưa tải file EPUB.
 *
 * @property novelId Mã định danh truyện trên backend.
 * @property chapterNumber Số chương đang đọc (1-based).
 * @property scrollTop Vị trí cuộn pixel (`>= 0`) để khớp trực tiếp với `scroll_top` của backend/web.
 * @property chapterProgress Tỷ lệ cuộn trong chương hiện tại (`0.0` đến `1.0`).
 * @property totalChapters Tổng số chương của bộ truyện (nếu đã biết).
 * @property anchorText Đoạn chữ ngắn tại vị trí đọc gần nhất (nếu có).
 * @property paragraphIndex Mốc đoạn `paragraph_index` (đếm từ 0) tại dòng đọc, `null` nếu chưa có.
 * @property paragraphOffset Mốc `paragraph_offset` (`0f..1f`) đi cùng [paragraphIndex], `null` nếu chưa có.
 * @property updatedAt Mốc thời gian cập nhật gần nhất (UTC epoch millis).
 */
data class OnlineReadingProgress(
    val novelId: String,
    val chapterNumber: Int,
    val scrollTop: Int = 0,
    val chapterProgress: Float = 0f,
    val totalChapters: Int = 0,
    val anchorText: String? = null,
    val paragraphIndex: Int? = null,
    val paragraphOffset: Float? = null,
    val updatedAt: Long = System.currentTimeMillis()
) {
    /**
     * Đổi sang dạng tiến độ server để đối chiếu với tiến độ của sách đã tải.
     *
     * @return Cùng vị trí đọc, giữ nguyên mốc thời gian.
     */
    fun toRemoteReadingProgress(): RemoteReadingProgress = RemoteReadingProgress(
        onlineNovelId = novelId,
        chapterNumber = chapterNumber,
        scrollTop = scrollTop,
        chapterProgress = chapterProgress,
        anchorText = anchorText,
        paragraphIndex = paragraphIndex,
        paragraphOffset = paragraphOffset,
        updatedAt = updatedAt
    )
}

/**
 * Tiến độ đọc kéo về từ backend (từ web hoặc thiết bị khác) để đối chiếu và gợi ý tiếp tục đọc.
 *
 * @property onlineNovelId Mã định danh truyện trên backend.
 * @property chapterNumber Số chương đang đọc trên server (1-based).
 * @property scrollTop Vị trí cuộn pixel (`>= 0`) trả về từ trường `scroll_top` của server.
 * @property chapterProgress Tỷ lệ tiến độ trong chương (`0.0` đến `1.0`).
 * @property overallProgress Tỷ lệ tiến độ toàn truyện (`0.0` đến `1.0`).
 * @property anchorText Trích đoạn văn bản mốc vị trí đọc nếu backend có lưu.
 * @property paragraphIndex Mốc `paragraph_index` từ server, `null` với bản ghi lưu trước khi có mốc đoạn.
 * @property paragraphOffset Mốc `paragraph_offset` (`0f..1f`) từ server, cùng có hoặc cùng `null` với [paragraphIndex].
 * @property updatedAt Thời điểm cập nhật trên server (UTC epoch millis).
 * @property sourceApp Tên app/client đã ghi bản tiến độ này (ví dụ `web`, `epubpro-android`).
 */
data class RemoteReadingProgress(
    val onlineNovelId: String,
    val chapterNumber: Int,
    val scrollTop: Int = 0,
    val chapterProgress: Float = 0f,
    val overallProgress: Float = 0f,
    val anchorText: String? = null,
    val paragraphIndex: Int? = null,
    val paragraphOffset: Float? = null,
    val updatedAt: Long = 0L,
    val sourceApp: String? = null
)
