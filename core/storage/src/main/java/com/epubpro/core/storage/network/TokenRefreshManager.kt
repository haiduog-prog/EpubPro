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
 * Kết quả của một lần làm mới Access Token với Supabase Auth.
 */
sealed class TokenRefreshResult {
    /** Làm mới thành công và đã lưu cặp access_token + refresh_token mới. */
    data class Success(val accessToken: String) : TokenRefreshResult()

    /** Thất bại xác thực vĩnh viễn (thiếu/hết hạn refresh token hoặc bị Supabase từ chối 400/401/403). */
    object AuthFailed : TokenRefreshResult()

    /** Lỗi tạm thời do mạng hoặc máy chủ (IOException / HTTP 5xx), không xóa phiên đang lưu. */
    object TransientFailure : TokenRefreshResult()
}

/**
 * Trình quản lý làm mới Token xác thực tự động và an toàn đa luồng cho ứng dụng.
 *
 * Kiểm tra hạn sử dụng của Access Token và tự động gửi request làm mới tới Supabase Auth
 * (`POST {supabase_url}/auth/v1/token?grant_type=refresh_token`) trước khi gửi request hoặc khi backend
 * phản hồi mã lỗi HTTP 401 Unauthorized. Lưu đầy đủ cả `refresh_token` mới vì token cũ chỉ dùng một lần.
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
        // nhưng vẫn dùng FallbackDns để phân giải ổn định các domain DuckDNS và Supabase.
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
                else -> token
            }
        }
    }

    /**
     * Thực hiện làm mới token khi nhận phản hồi HTTP 401 Unauthorized từ backend.
     * Đồng bộ hóa để nhiều request bị 401 cùng lúc chỉ gửi đúng một lần refresh tới Supabase.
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
            val cleared = authPreferencesManager.clearSessionIfTokenMatches(failedToken)
            if (cleared) {
                logDebug("🔒 [AUTH] Phiên đăng nhập hết hạn không thể làm mới, chuyển về màn đăng nhập.")
                authPreferencesManager.notifySessionExpired()
            }
        }
    }

    /**
     * Gửi request đồng bộ tới Supabase Auth endpoint để lấy bộ token mới.
     * Tự động tải lại `/api/auth/config` nếu bộ nhớ đệm chưa có cấu hình khớp với server hiện tại.
     *
     * @return [TokenRefreshResult] phản ánh kết quả làm mới token.
     */
    private fun performRefreshTokenLocked(): TokenRefreshResult {
        val refreshToken = authPreferencesManager.getRefreshToken()
        if (refreshToken.isNullOrBlank()) {
            logDebug("⚠️ [AUTH] Không có Refresh Token để làm mới phiên.")
            return TokenRefreshResult.AuthFailed
        }

        val authConfig = resolveAuthConfigLocked() ?: return TokenRefreshResult.TransientFailure
        if (!authConfig.isSupabaseMode ||
            authConfig.supabaseUrl.isNullOrBlank() ||
            authConfig.supabasePublishableKey.isNullOrBlank()
        ) {
            logDebug("⚠️ [AUTH] Cấu hình Supabase Auth không đầy đủ để làm mới token.")
            return TokenRefreshResult.AuthFailed
        }

        return try {
            val supabaseUrl = authConfig.supabaseUrl.trimEnd('/')
            val endpoint = "$supabaseUrl/auth/v1/token?grant_type=refresh_token"
            val requestBodyJson = gson.toJson(mapOf("refresh_token" to refreshToken))
            val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()

            val request = Request.Builder()
                .url(endpoint)
                .addHeader("apikey", authConfig.supabasePublishableKey)
                .addHeader("Content-Type", "application/json")
                .post(requestBodyJson.toRequestBody(mediaType))
                .build()

            rawHttpClient.newCall(request).execute().use { response ->
                val body = response.body
                if (response.isSuccessful && body != null) {
                    val responseBodyStr = body.string()
                    val tokenResponse = gson.fromJson(responseBodyStr, SupabaseTokenResponseDto::class.java)

                    if (tokenResponse != null && tokenResponse.accessToken.isNotBlank()) {
                        val expiresAt = tokenResponse.expiresAt
                            ?: (System.currentTimeMillis() / 1000 + tokenResponse.expiresIn)

                        // Bắt buộc lưu cả refresh_token mới vì refresh_token cũ của Supabase chỉ dùng được một lần.
                        // Chỉ ghi nếu phiên vẫn khớp expectedRefreshToken để tránh ghi đè sau khi logout/đổi tài khoản.
                        val stored = authPreferencesManager.replaceTokensIfCurrent(
                            expectedRefreshToken = refreshToken,
                            accessToken = tokenResponse.accessToken,
                            refreshToken = tokenResponse.refreshToken ?: refreshToken,
                            expiresAt = expiresAt
                        )
                        if (!stored) {
                            logDebug("⚠️ [AUTH] Bỏ token vừa làm mới vì phiên đã đăng xuất hoặc đổi tài khoản.")
                            return TokenRefreshResult.AuthFailed
                        }
                        logDebug("✅ [AUTH] Tự động làm mới Token thành công! (expiresAt=$expiresAt)")
                        return TokenRefreshResult.Success(tokenResponse.accessToken)
                    }
                    return TokenRefreshResult.AuthFailed
                }

                logDebug("❌ [AUTH] Yêu cầu làm mới Token thất bại: HTTP ${response.code}")
                when (response.code) {
                    400, 401, 403 -> TokenRefreshResult.AuthFailed
                    else -> TokenRefreshResult.TransientFailure
                }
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
     * Lấy cấu hình auth khớp origin backend hiện tại từ cache hoặc gọi trực tiếp `GET {origin}/api/auth/config`.
     *
     * @return [AuthConfigDto] nếu lấy được, hoặc `null` nếu lỗi mạng tạm thời.
     */
    private fun resolveAuthConfigLocked(): AuthConfigDto? {
        val origin = serverPreferencesManager.getServerOrigin()
        authPreferencesManager.getAuthConfig(expectedOrigin = origin)?.let { return it }

        return try {
            val request = Request.Builder()
                .url("$origin/api/auth/config")
                .get()
                .build()
            rawHttpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string()
                if (response.isSuccessful && !bodyStr.isNullOrBlank()) {
                    val config = gson.fromJson(bodyStr, AuthConfigDto::class.java)
                    if (config != null) {
                        authPreferencesManager.saveAuthConfig(config, origin)
                        return config
                    }
                }
                null
            }
        } catch (e: Exception) {
            logDebug("❌ [AUTH] Không thể tải /api/auth/config trong lúc làm mới token: ${e.message}")
            null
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
