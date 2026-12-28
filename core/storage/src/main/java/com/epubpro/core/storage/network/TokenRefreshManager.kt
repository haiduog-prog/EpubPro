package com.epubpro.core.storage.network

import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.BuildConfig
import com.epubpro.core.storage.ServerPreferencesManager
import com.google.gson.Gson
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Kết quả của một lần làm mới Access Token qua `POST /api/auth/refresh`.
 */
sealed class TokenRefreshResult {
    /** Làm mới thành công và đã lưu cặp access_token + refresh_token mới. */
    data class Success(val accessToken: String) : TokenRefreshResult()

    /** Thất bại xác thực vĩnh viễn (thiếu/hết hạn refresh token hoặc bị backend từ chối 400/401/403). */
    object AuthFailed : TokenRefreshResult()

    /** Lỗi tạm thời do mạng hoặc máy chủ (IOException / HTTP 429 / 5xx), không xóa phiên đang lưu. */
    object TransientFailure : TokenRefreshResult()
}

/**
 * Trình quản lý làm mới Token xác thực tự động và an toàn đa luồng cho ứng dụng.
 *
 * Kiểm tra hạn sử dụng của Access Token và tự động gửi request làm mới tới backend
 * (`POST {origin}/api/auth/refresh`) khi token còn dưới 60 giây hoặc khi backend phản hồi HTTP 401.
 * Mọi lần refresh chạy tuần tự dưới một khóa và luôn lưu đè cả `access_token` lẫn `refresh_token` mới,
 * vì gửi lại refresh token đã dùng sau 30 giây sẽ khiến server thu hồi cả chuỗi phiên.
 */
@Singleton
class TokenRefreshManager internal constructor(
    private val authPreferencesManager: AuthPreferencesManager,
    private val serverPreferencesManager: ServerPreferencesManager,
    private val gson: Gson,
    private val rawHttpClient: OkHttpClient
) {
    @Inject
    constructor(
        authPreferencesManager: AuthPreferencesManager,
        serverPreferencesManager: ServerPreferencesManager,
        fallbackDns: FallbackDns,
        gson: Gson
    ) : this(
        authPreferencesManager = authPreferencesManager,
        serverPreferencesManager = serverPreferencesManager,
        gson = gson,
        // Client HTTP thuần không gắn authInterceptor/authenticator để tránh đệ quy khi refresh,
        // nhưng vẫn dùng FallbackDns để phân giải ổn định domain DuckDNS.
        rawHttpClient = OkHttpClient.Builder()
            .dns(fallbackDns)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    )

    private val lock = Any()

    /**
     * Lấy token xác thực hợp lệ. Tự động làm mới nếu token đã hết hạn hoặc sắp hết hạn (dưới 60 giây).
     *
     * @return Chuỗi Access Token hợp lệ hoặc `null` nếu chưa đăng nhập.
     */
    fun getValidAuthToken(): String? {
        synchronized(lock) {
            val token = authPreferencesManager.getAuthToken() ?: return null
            val expiresAt = authPreferencesManager.getExpiresAt()
            val nowSeconds = System.currentTimeMillis() / 1000

            // Nếu không có mốc hết hạn hoặc còn hạn trên 60s thì dùng luôn token hiện tại
            if (expiresAt == 0L || nowSeconds < expiresAt - REFRESH_LEAD_TIME_SECONDS) {
                return token
            }

            logDebug("⏳ [AUTH] Token sắp hoặc đã hết hạn (expiresAt=$expiresAt, now=$nowSeconds). Bắt đầu làm mới token...")
            return when (val result = performRefreshTokenLocked()) {
                is TokenRefreshResult.Success -> result.accessToken
                // Refresh token bị từ chối: phiên không thể khôi phục, đưa người dùng về màn đăng nhập.
                TokenRefreshResult.AuthFailed -> {
                    clearAndNotifyLocked(token)
                    authPreferencesManager.getAuthToken()
                }
                // Lỗi mạng tạm thời: vẫn gửi token cũ, nếu server trả 401 thì Authenticator xử lý tiếp.
                TokenRefreshResult.TransientFailure -> token
            }
        }
    }

    /**
     * Lấy token hợp lệ của đúng một tài khoản, làm mới trước nếu cần.
     *
     * @param owner Tài khoản của request.
     * @return Access Token, hoặc `null` khi phiên đang mở không phải của tài khoản đó.
     */
    fun getValidAuthTokenOf(owner: SessionOwner): String? =
        getValidAuthToken()?.takeIf { it == authPreferencesManager.getAuthTokenOf(owner.userId) }

    /**
     * Thực hiện làm mới token khi nhận phản hồi HTTP 401 Unauthorized từ backend.
     * Đồng bộ hóa để nhiều request bị 401 cùng lúc chỉ gửi đúng một lần refresh tới backend.
     *
     * @param failedToken Token đã gửi đi và bị server từ chối 401.
     * @return [TokenRefreshResult] cho biết có token mới, lỗi xác thực vĩnh viễn hay lỗi mạng tạm thời.
     */
    fun refreshOn401(failedToken: String?): TokenRefreshResult {
        synchronized(lock) {
            val currentToken = authPreferencesManager.getAuthToken()
            // Nếu một luồng khác đã hoàn tất refresh và cập nhật token mới hơn failedToken
            if (!currentToken.isNullOrBlank() && currentToken != failedToken) {
                logDebug("🔄 [AUTH] Đã có Token mới từ tiến trình trước, sử dụng lại ngay.")
                return TokenRefreshResult.Success(currentToken)
            }
            return performRefreshTokenLocked()
        }
    }

    /**
     * Xử lý trường hợp HTTP 401 không thể khôi phục (refresh thất bại hoặc retry sau refresh vẫn bị 401):
     * xóa phiên hiện tại nếu token vẫn khớp [failedToken] và phát sự kiện đưa người dùng về màn đăng nhập.
     *
     * @param failedToken Access token vừa bị backend từ chối HTTP 401.
     */
    fun handleUnrecoverable401(failedToken: String?) {
        synchronized(lock) {
            clearAndNotifyLocked(failedToken)
        }
    }

    /**
     * Xóa phiên nếu access token hiện tại vẫn là [failedToken] rồi phát sự kiện hết phiên. Gọi khi đang giữ [lock].
     *
     * @param failedToken Access token của phiên không thể khôi phục.
     */
    private fun clearAndNotifyLocked(failedToken: String?) {
        val cleared = authPreferencesManager.clearSessionIfTokenMatches(failedToken)
        if (cleared) {
            logDebug("🔒 [AUTH] Phiên đăng nhập hết hạn không thể làm mới, chuyển về màn đăng nhập.")
            authPreferencesManager.notifySessionExpired()
        }
    }

    /**
     * Gửi request đồng bộ `POST {origin}/api/auth/refresh` để lấy phiên mới. Phải gọi khi đang giữ [lock] để chỉ
     * một refresh chạy cùng lúc: server coi việc gửi lại refresh token đã dùng (quá 30 giây) là bị đánh cắp và thu
     * hồi cả chuỗi phiên.
     *
     * @return [TokenRefreshResult] phản ánh kết quả làm mới token.
     */
    private fun performRefreshTokenLocked(): TokenRefreshResult {
        val refreshToken = authPreferencesManager.getRefreshToken()
        if (refreshToken.isNullOrBlank()) {
            logDebug("⚠️ [AUTH] Không có Refresh Token để làm mới phiên.")
            return TokenRefreshResult.AuthFailed
        }

        return try {
            val origin = serverPreferencesManager.getServerOrigin().trimEnd('/')
            val requestBodyJson = gson.toJson(AuthRefreshTokenRequestDto(refreshToken = refreshToken))
            val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()

            val request = Request.Builder()
                .url("$origin/api/auth/refresh")
                .post(requestBodyJson.toRequestBody(mediaType))
                .build()

            rawHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    logDebug("❌ [AUTH] Yêu cầu làm mới Token thất bại: HTTP ${response.code}")
                    return when (response.code) {
                        400, 401, 403 -> TokenRefreshResult.AuthFailed
                        else -> TokenRefreshResult.TransientFailure
                    }
                }

                val session = response.body?.string()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { gson.fromJson(it, AuthSessionResponseDto::class.java) }
                val newAccessToken = session?.accessToken
                val newRefreshToken = session?.refreshToken
                if (newAccessToken.isNullOrBlank() || newRefreshToken.isNullOrBlank()) {
                    logDebug("❌ [AUTH] Phản hồi làm mới Token thiếu access_token hoặc refresh_token.")
                    return TokenRefreshResult.TransientFailure
                }

                val expiresAt = session.resolveExpiresAt()
                // Lưu đè cả hai token: refresh token cũ hết hiệu lực sau 30 giây.
                // Chỉ ghi nếu phiên vẫn khớp refresh token đã gửi để không ghi đè sau khi logout/đổi tài khoản.
                val stored = authPreferencesManager.replaceTokensIfCurrent(
                    expectedRefreshToken = refreshToken,
                    accessToken = newAccessToken,
                    refreshToken = newRefreshToken,
                    expiresAt = expiresAt
                )
                if (!stored) {
                    logDebug("⚠️ [AUTH] Bỏ token vừa làm mới vì phiên đã đăng xuất hoặc đổi tài khoản.")
                    return TokenRefreshResult.AuthFailed
                }
                logDebug("✅ [AUTH] Tự động làm mới Token thành công! (expiresAt=$expiresAt)")
                TokenRefreshResult.Success(newAccessToken)
            }
        } catch (e: IOException) {
            logDebug("❌ [AUTH] Lỗi mạng khi làm mới Token: ${e.message}")
            TokenRefreshResult.TransientFailure
        } catch (e: Exception) {
            logDebug("❌ [AUTH] Ngoại lệ khi làm mới Token: ${e.message}")
            TokenRefreshResult.TransientFailure
        }
    }

    /**
     * Ghi log chẩn đoán an toàn cho bản debug và môi trường unit test thuần JVM.
     */
    private fun logDebug(message: String) {
        if (!BuildConfig.DEBUG) return
        try {
            android.util.Log.d(TAG, message)
        } catch (_: Throwable) {
            // Bỏ qua trong JVM unit test nơi android.util.Log không được mock.
        }
    }

    companion object {
        private const val TAG = "API_HTTP"
        private const val REFRESH_LEAD_TIME_SECONDS = 60L
    }
}
