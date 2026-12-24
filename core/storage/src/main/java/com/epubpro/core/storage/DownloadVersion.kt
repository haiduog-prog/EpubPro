package com.epubpro.core.storage

/**
 * Dấu hiệu nhận biết phiên bản của một file trên server, dùng để không nối hai phiên bản khác nhau khi tải tiếp.
 *
 * @property validator `ETag`, hoặc `Last-Modified` nếu server không gửi `ETag`; null khi không có cả hai.
 * @property totalBytes Tổng dung lượng file; null khi server không cho biết.
 */
internal data class DownloadVersion(val validator: String?, val totalBytes: Long?) {

    /**
     * Kiểm tra hai phiên bản có chắc chắn khác nhau không. Thông tin mà một bên không có thì bỏ qua.
     *
     * @param other Phiên bản cần so sánh.
     * @return true nếu file trên server đã đổi.
     */
    fun conflictsWith(other: DownloadVersion): Boolean =
        (validator != null && other.validator != null && validator != other.validator) ||
            (totalBytes != null && other.totalBytes != null && totalBytes != other.totalBytes)

    /**
     * Chuyển thành văn bản để lưu cạnh file tải dở.
     *
     * @return Hai dòng: validator và tổng dung lượng, để trống khi không có.
     */
    fun encode(): String = "${validator.orEmpty()}\n${totalBytes ?: ""}"

    companion object {
        /**
         * Đọc lại phiên bản đã lưu bằng [encode].
         *
         * @param text Nội dung đã lưu.
         * @return Phiên bản tương ứng.
         */
        fun decode(text: String): DownloadVersion {
            val lines = text.split('\n')
            return DownloadVersion(
                validator = lines.first().takeIf { it.isNotBlank() },
                totalBytes = lines.getOrNull(1)?.toLongOrNull()
            )
        }

        /**
         * Tạo phiên bản từ header phản hồi. Bỏ tiền tố `W/` vì proxy có thể đổi ETag mạnh thành yếu khi nén.
         *
         * @param etag Giá trị header `ETag`.
         * @param lastModified Giá trị header `Last-Modified`.
         * @param totalBytes Tổng dung lượng file.
         * @return Phiên bản của file trên server.
         */
        fun of(etag: String?, lastModified: String?, totalBytes: Long?): DownloadVersion = DownloadVersion(
            validator = etag?.trim()?.removePrefix("W/")?.takeIf { it.isNotEmpty() }
                ?: lastModified?.trim()?.takeIf { it.isNotEmpty() },
            totalBytes = totalBytes
        )
    }
}
