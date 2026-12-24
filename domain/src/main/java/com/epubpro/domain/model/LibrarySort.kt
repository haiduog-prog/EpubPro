package com.epubpro.domain.model

/** Thứ tự xếp sách trên kệ. Tên các giá trị được lưu trong cài đặt nên không được đổi. */
enum class LibrarySort {
    /** Sách mở gần đây nhất đứng đầu. */
    RECENTLY_READ,

    /** Sách mới thêm vào kệ đứng đầu. */
    RECENTLY_ADDED,

    /** Tên sách từ A đến Z. */
    TITLE,

    /** Tên tác giả từ A đến Z, sách chưa rõ tác giả đứng cuối. */
    AUTHOR
}
