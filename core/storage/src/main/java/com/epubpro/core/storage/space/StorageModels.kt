package com.epubpro.core.storage.space

/** Nhóm dữ liệu app đang giữ trên máy, chia theo việc có xóa được hay không. */
enum class StorageGroup {
    /** File sách và ảnh bìa. */
    BOOKS,

    /** Chương đã được AI viết lại; làm lại tốn lượt AI. */
    AI_CHAPTERS,

    /** Chương truyện online giữ sẵn để đọc và nghe khi mất mạng. */
    OFFLINE_CHAPTERS,

    /** Gói giọng VieNeu Nano, kể cả phần tải dở. */
    VOICE_NANO,

    /** Gói giọng VieNeu Turbo, kể cả phần tải dở. */
    VOICE_TURBO,

    /** Các giọng AI cơ bản. */
    VOICE_BASIC,

    /** Bộ nhận dạng chữ trong ảnh trang sách. */
    OCR_MODEL,

    /** File cài bản mới của app. */
    UPDATE,

    /** File đang tải dở, đang chờ nhập, quét hoặc tải lên. */
    TRANSFERS,

    /** Dữ liệu tạm tự tạo lại được. */
    CACHE,

    /** Ghi chú, tiến độ, cài đặt, từ điển và phần còn lại. */
    OTHER
}

/** Loại dữ liệu tạm. */
enum class CacheKind {
    /** Ảnh lấy từ mạng. */
    IMAGES,

    /** Trang web đã mở. */
    WEB,

    /** Bản dịch từng trang truyện tranh. */
    COMIC_TRANSLATION,

    /** Dữ liệu giúp mở sách nhanh. */
    QUICK_OPEN,

    /** File tạm khác. */
    TEMPORARY
}

/**
 * Dung lượng của một sách.
 *
 * @property bookId ID sách.
 * @property title Tên sách.
 * @property bookBytes File sách và ảnh bìa.
 * @property aiBytes Các chương AI viết lại.
 * @property cacheBytes Dữ liệu tạm của sách.
 */
data class BookStorage(
    val bookId: String,
    val title: String,
    val bookBytes: Long,
    val aiBytes: Long,
    val cacheBytes: Long
) {
    /** Tổng dung lượng của sách. */
    val totalBytes: Long get() = bookBytes + aiBytes + cacheBytes
}

/**
 * Kết quả đo dung lượng.
 *
 * @property groups Số byte của từng nhóm, nhóm trống thì không có.
 * @property clearableCache Số byte dọn được ngay của từng loại dữ liệu tạm; không gồm file vừa dùng.
 * @property books Các sách, lớn trước.
 * @property freeBytes Chỗ còn trống của máy.
 */
data class StorageReport(
    val groups: Map<StorageGroup, Long>,
    val clearableCache: Map<CacheKind, Long>,
    val books: List<BookStorage>,
    val freeBytes: Long
) {
    /** Tổng dung lượng app đang dùng. */
    val totalBytes: Long get() = groups.values.sum()

    /** Tổng dữ liệu tạm dọn được ngay. */
    val clearableBytes: Long get() = clearableCache.values.sum()
}
