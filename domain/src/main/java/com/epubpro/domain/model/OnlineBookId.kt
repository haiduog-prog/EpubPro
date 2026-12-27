package com.epubpro.domain.model

/**
 * ID sách của phiên nghe truyện online chưa tải về máy.
 *
 * Dịch vụ đọc, thông báo và widget chỉ biết một ID sách; tiền tố giúp chúng phân biệt truyện trên server với sách
 * trong thư viện (ID là UUID nên không bao giờ trùng).
 */
object OnlineBookId {
    private const val PREFIX = "online:"

    /**
     * Tạo ID sách cho một truyện online.
     *
     * @param novelId Mã truyện trên server.
     * @return ID dùng cho phiên nghe.
     */
    fun of(novelId: String): String = PREFIX + novelId

    /**
     * Lấy mã truyện từ ID sách.
     *
     * @param bookId ID sách của phiên nghe.
     * @return Mã truyện trên server, hoặc `null` nếu đây là sách trong thư viện.
     */
    fun novelIdOrNull(bookId: String): String? =
        bookId.takeIf { it.startsWith(PREFIX) }?.substring(PREFIX.length)?.takeIf { it.isNotBlank() }
}
