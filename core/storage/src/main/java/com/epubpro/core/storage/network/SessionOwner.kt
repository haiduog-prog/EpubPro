package com.epubpro.core.storage.network

import java.io.IOException

/**
 * Tài khoản mà một request phải được gửi dưới tên. Gắn vào request bằng `@Tag`; tầng mạng không gửi đi khi máy đã sang
 * tài khoản khác, thay vì lấy token của tài khoản mới cho dữ liệu của tài khoản cũ.
 *
 * @property userId ID tài khoản.
 */
data class SessionOwner(val userId: String)

/** Request bị giữ lại vì phiên đăng nhập không còn là của [SessionOwner]. */
class SessionOwnerChangedException : IOException("Phiên đăng nhập đã đổi")
