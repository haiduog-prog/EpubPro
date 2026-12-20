package com.epubpro.core.storage.network

import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName

/**
 * Data Transfer Object biểu diễn cấu hình xác thực được trả về từ Backend API (`GET /api/auth/config`).
 *
 * @property mode Chế độ xác thực: `password` (tài khoản tự quản của backend) hoặc `local` (chỉ môi trường dev,
 *                không cần đăng nhập).
 * @property authRequired Cờ báo hiệu backend có bắt buộc xác thực hay không.
 */
data class AuthConfigDto(
    @SerializedName("mode") val mode: String = MODE_PASSWORD,
    @SerializedName("auth_required") val authRequired: Boolean = true
) {
    val isLocalMode: Boolean get() = mode.equals(MODE_LOCAL, ignoreCase = true)

    companion object {
        const val MODE_PASSWORD = "password"
        const val MODE_LOCAL = "local"
    }
}

/**
 * Request body cho `POST /api/auth/login`.
 *
 * @property email Email tài khoản do admin tạo.
 * @property password Mật khẩu, giữ nguyên ký tự người dùng nhập (không trim).
 */
data class AuthLoginRequestDto(
    @SerializedName("email") val email: String,
    @SerializedName("password") val password: String
)

/**
 * Request body cho `POST /api/auth/refresh` và `POST /api/auth/logout`.
 *
 * @property refreshToken Refresh token hiện tại của thiết bị.
 */
data class AuthRefreshTokenRequestDto(
    @SerializedName("refresh_token") val refreshToken: String
)

/**
 * Phiên đăng nhập do backend trả về từ `login`, `refresh` và `change-password`.
 *
 * @property accessToken Access token Bearer, sống 60 phút.
 * @property tokenType Loại token, luôn là `bearer`.
 * @property expiresIn Số giây access token còn hiệu lực.
 * @property expiresAt Mốc hết hạn của access token (Unix epoch giây).
 * @property refreshToken Refresh token mới; mỗi lần refresh server xoay vòng và token cũ hết hiệu lực sau 30 giây.
 * @property user Thông tin tài khoản.
 */
data class AuthSessionResponseDto(
    @SerializedName("access_token") val accessToken: String? = null,
    @SerializedName("token_type") val tokenType: String? = "bearer",
    @SerializedName("expires_in") val expiresIn: Long = 3600,
    @SerializedName("expires_at") val expiresAt: Long? = null,
    @SerializedName("refresh_token") val refreshToken: String? = null,
    @SerializedName("user") val user: AuthUserDto? = null
) {
    /**
     * Tính mốc hết hạn access token, ưu tiên `expires_at` của server.
     *
     * @param nowSeconds Thời điểm hiện tại (Unix epoch giây) dùng khi server không gửi `expires_at`.
     * @return Mốc hết hạn (Unix epoch giây).
     */
    fun resolveExpiresAt(nowSeconds: Long = System.currentTimeMillis() / 1000): Long {
        return expiresAt ?: (nowSeconds + expiresIn)
    }
}

/**
 * Thông tin tài khoản trong bảng `auth_accounts` của backend. `id` giữ nguyên UUID cũ của Supabase.
 *
 * @property id UUID người dùng.
 * @property email Email đăng nhập.
 * @property userMetadata Metadata bổ sung (tên hiển thị).
 */
data class AuthUserDto(
    @SerializedName("id") val id: String? = null,
    @SerializedName("email") val email: String? = null,
    @SerializedName("user_metadata") val userMetadata: AuthUserMetadataDto? = null
)

/**
 * Metadata của tài khoản.
 *
 * @property fullName Họ tên hiển thị do admin đặt, có thể rỗng.
 */
data class AuthUserMetadataDto(
    @SerializedName("full_name") val fullName: String? = null
)

/**
 * Body lỗi của `/api/auth/...`: `{"detail": "<thông báo tiếng Việt>"}`.
 * `detail` để dạng [JsonElement] vì lỗi validate của FastAPI (HTTP 422) trả `detail` là mảng.
 *
 * @property detail Thông báo lỗi do server gửi.
 */
data class AuthErrorDto(
    @SerializedName("detail") val detail: JsonElement? = null
) {
    /**
     * Lấy thông báo lỗi dạng chuỗi nếu `detail` là chuỗi không rỗng.
     *
     * @return Thông báo lỗi của server, hoặc `null` nếu không có hoặc không phải chuỗi.
     */
    fun detailText(): String? {
        val element = detail ?: return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return null
        return element.asString.trim().takeIf { it.isNotEmpty() }
    }
}
