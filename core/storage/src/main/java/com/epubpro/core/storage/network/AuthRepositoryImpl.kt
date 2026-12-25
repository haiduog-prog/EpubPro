package com.epubpro.core.storage.network

import android.content.Context
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.ServerPreferencesManager
import com.epubpro.domain.model.AuthException
import com.epubpro.domain.model.AuthFailureReason
import com.epubpro.domain.model.AuthProvider
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.User
import com.epubpro.domain.repository.AuthRepository
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Triển khai [AuthRepository] trên API xác thực tự quản của backend (`/api/auth/...`).
 *
 * Luồng chuẩn:
 * 1. `GET /api/auth/config` để biết server có ở chế độ `local` (dev, không cần đăng nhập) hay không.
 * 2. `POST /api/auth/login` lấy access token (60 phút) và refresh token (30 ngày, xoay vòng mỗi lần refresh).
 * 3. Lưu phiên mã hóa qua [AuthPreferencesManager]; [TokenRefreshManager] làm mới qua `POST /api/auth/refresh`.
 * 4. `POST /api/auth/logout` thu hồi refresh token rồi luôn xóa phiên trên máy.
 *
 * Không có đăng ký, quên mật khẩu hay OAuth: tài khoản do admin tạo.
 */
@Singleton
class AuthRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authPreferencesManager: AuthPreferencesManager,
    private val serverPreferencesManager: ServerPreferencesManager,
    private val backendAuthApiService: BackendAuthApiService,
    private val tokenRefreshManager: TokenRefreshManager,
    private val gson: Gson
) : AuthRepository {

    override val authState: Flow<AuthState> = authPreferencesManager.authStateFlow

    override val sessionExpiredEvents: Flow<Unit> = authPreferencesManager.sessionExpiredEvents

    private val emailPattern = "^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$".toRegex()

    override suspend fun getCurrentUser(): User? = withContext(Dispatchers.IO) {
        authPreferencesManager.getSavedUser()
    }

    override suspend fun login(email: String, password: String): Result<User> = withContext(Dispatchers.IO) {
        val trimmedEmail = email.trim()
        if (!isValidEmail(trimmedEmail)) {
            return@withContext Result.failure(AuthException(AuthFailureReason.INVALID_EMAIL))
        }

        try {
            val origin = serverPreferencesManager.getServerOrigin().trimEnd('/')
            val authConfig = fetchAuthConfig(origin)
            if (authConfig != null && authConfig.isLocalMode && !authConfig.authRequired) {
                return@withContext Result.success(createLocalDevSession(trimmedEmail))
            }

            logDebug("🚀 [AUTH] Đang gửi đăng nhập tới $origin/api/auth/login")
            val session = backendAuthApiService.login(
                url = "$origin/api/auth/login",
                body = AuthLoginRequestDto(email = trimmedEmail, password = password)
            )
            val accessToken = session.accessToken
            val refreshToken = session.refreshToken
            if (accessToken.isNullOrBlank() || refreshToken.isNullOrBlank()) {
                logError("❌ [AUTH] Phản hồi đăng nhập thiếu access_token hoặc refresh_token.")
                return@withContext Result.failure(AuthException(AuthFailureReason.UNKNOWN))
            }

            val existingUser = authPreferencesManager.getSavedUser()
            val accountEmail = session.user?.email?.takeIf { it.isNotBlank() } ?: trimmedEmail
            val userId = session.user?.id?.takeIf { it.isNotBlank() }
                ?: return@withContext Result.failure(AuthException(AuthFailureReason.UNKNOWN))
            val user = User(
                id = userId,
                email = accountEmail,
                displayName = session.user?.userMetadata?.fullName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: extractNameFromEmail(accountEmail),
                avatarUrl = existingUser?.avatarUrl,
                token = accessToken,
                refreshToken = refreshToken,
                provider = AuthProvider.EMAIL,
                membershipTier = context.getString(R.string.auth_profile_membership_badge),
                readingStreakDays = existingUser?.readingStreakDays ?: 1,
                totalReadBooks = existingUser?.totalReadBooks ?: 0,
                totalReadHours = existingUser?.totalReadHours ?: 0.0,
                joinedDate = existingUser?.joinedDate ?: getCurrentFormattedDate()
            )

            authPreferencesManager.saveSession(
                user = user,
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresAt = session.resolveExpiresAt()
            )
            logDebug("✅ [AUTH] Đăng nhập thành công!")
            Result.success(user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            logError("❌ [AUTH] Backend từ chối đăng nhập (HTTP ${e.code()})")
            Result.failure(e.toAuthException())
        } catch (e: IOException) {
            logError("❌ [AUTH] Lỗi mạng khi đăng nhập: ${e.javaClass.simpleName}")
            Result.failure(AuthException(AuthFailureReason.NETWORK, cause = e))
        } catch (e: Exception) {
            logError("❌ [AUTH] Lỗi đăng nhập: ${e.javaClass.simpleName}")
            Result.failure(AuthException(AuthFailureReason.UNKNOWN, cause = e))
        }
    }

    override suspend fun refreshToken(): Result<User> = withContext(Dispatchers.IO) {
        // Dùng chung khóa của TokenRefreshManager để không bao giờ gửi trùng một refresh token.
        when (tokenRefreshManager.refreshOn401(authPreferencesManager.getAuthToken())) {
            is TokenRefreshResult.Success -> authPreferencesManager.getSavedUser()
                ?.let { Result.success(it) }
                ?: Result.failure(AuthException(AuthFailureReason.INVALID_CREDENTIALS))
            TokenRefreshResult.AuthFailed -> Result.failure(AuthException(AuthFailureReason.INVALID_CREDENTIALS))
            TokenRefreshResult.TransientFailure -> Result.failure(AuthException(AuthFailureReason.NETWORK))
        }
    }

    override suspend fun logout(): Result<Unit> = withContext(Dispatchers.IO) {
        val refreshToken = authPreferencesManager.getRefreshToken()
        try {
            if (!refreshToken.isNullOrBlank()) {
                val origin = serverPreferencesManager.getServerOrigin().trimEnd('/')
                backendAuthApiService.logout(
                    url = "$origin/api/auth/logout",
                    body = AuthRefreshTokenRequestDto(refreshToken = refreshToken)
                )
            }
        } catch (e: CancellationException) {
            authPreferencesManager.clearSession()
            throw e
        } catch (e: Exception) {
            // Lỗi mạng khi logout không được giữ phiên lại trên máy.
            logError("⚠️ [AUTH] Không gọi được /api/auth/logout: ${e.javaClass.simpleName}")
        }
        authPreferencesManager.clearSession()
        Result.success(Unit)
    }

    override suspend fun updateProfile(
        displayName: String,
        avatarUrl: String?
    ): Result<User> = withContext(Dispatchers.IO) {
        val updated = authPreferencesManager.updateUser { current ->
            current.copy(
                displayName = displayName.trim().ifBlank { current.displayName },
                avatarUrl = avatarUrl ?: current.avatarUrl
            )
        }
        if (updated != null) {
            Result.success(updated)
        } else {
            Result.failure(IllegalStateException("No signed-in user"))
        }
    }

    /**
     * Tạo phiên giả cho server dev ở chế độ `{"mode":"local","auth_required":false}`, nơi backend không kiểm tra token.
     *
     * @param email Email người dùng đã nhập.
     * @return [User] cục bộ đã lưu vào [AuthPreferencesManager].
     */
    private fun createLocalDevSession(email: String): User {
        val existingUser = authPreferencesManager.getSavedUser()
        val displayName = if (existingUser != null && existingUser.email.equals(email, ignoreCase = true)) {
            existingUser.displayName
        } else {
            extractNameFromEmail(email)
        }
        val user = User(
            id = existingUser?.id ?: UUID.randomUUID().toString(),
            email = email,
            displayName = displayName,
            avatarUrl = existingUser?.avatarUrl,
            token = "local_jwt_${UUID.randomUUID()}",
            refreshToken = "local_refresh_${UUID.randomUUID()}",
            provider = AuthProvider.EMAIL,
            membershipTier = context.getString(R.string.auth_profile_membership_local),
            readingStreakDays = existingUser?.readingStreakDays ?: 1,
            totalReadBooks = existingUser?.totalReadBooks ?: 0,
            totalReadHours = existingUser?.totalReadHours ?: 0.0,
            joinedDate = existingUser?.joinedDate ?: getCurrentFormattedDate()
        )
        authPreferencesManager.saveUser(user)
        return user
    }

    /**
     * Lấy cấu hình xác thực `GET {origin}/api/auth/config` và lưu đệm theo origin.
     * Lỗi mạng hay HTTP (ví dụ `503`) không chặn đăng nhập: `POST /api/auth/login` sẽ trả lỗi cụ thể hơn.
     *
     * @param origin Origin backend hiện tại, không có `/` ở cuối.
     * @return [AuthConfigDto], cache cùng origin khi không gọi được, hoặc `null`.
     */
    private suspend fun fetchAuthConfig(origin: String): AuthConfigDto? {
        return try {
            backendAuthApiService.getAuthConfigFromUrl("$origin/api/auth/config").also {
                authPreferencesManager.saveAuthConfig(it, backendOrigin = origin)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logError("⚠️ [AUTH] Không lấy được /api/auth/config: ${e.javaClass.simpleName}")
            authPreferencesManager.getAuthConfig(expectedOrigin = origin)
        }
    }

    /**
     * Chuyển lỗi HTTP của `/api/auth/...` thành [AuthException], giữ `detail` của server để UI hiển thị.
     *
     * @return [AuthException] theo mã HTTP.
     */
    private fun HttpException.toAuthException(): AuthException {
        val detail = try {
            response()?.errorBody()?.string()
                ?.takeIf { it.isNotBlank() }
                ?.let { gson.fromJson(it, AuthErrorDto::class.java)?.detailText() }
        } catch (_: Exception) {
            null
        }
        val reason = when (code()) {
            401 -> AuthFailureReason.INVALID_CREDENTIALS
            429 -> AuthFailureReason.RATE_LIMITED
            503 -> AuthFailureReason.SERVER_NOT_CONFIGURED
            else -> AuthFailureReason.UNKNOWN
        }
        return AuthException(reason = reason, serverDetail = detail, cause = this)
    }

    /**
     * Ghi log chẩn đoán chỉ ở bản debug; không bao giờ đưa email, token hay mật khẩu vào message.
     *
     * @param msg Nội dung log.
     */
    private fun logDebug(msg: String) {
        if (!com.epubpro.core.storage.BuildConfig.DEBUG) return
        try {
            android.util.Log.d(TAG, msg)
        } catch (_: Throwable) {
            // Bỏ qua trong JVM unit test nơi android.util.Log không được mock.
        }
    }

    /**
     * Ghi log lỗi an toàn cho JVM unit test; message không chứa dữ liệu nhạy cảm.
     *
     * @param msg Nội dung log.
     */
    private fun logError(msg: String) {
        try {
            android.util.Log.e(TAG, msg)
        } catch (_: Throwable) {
            // Bỏ qua trong JVM unit test nơi android.util.Log không được mock.
        }
    }

    private fun isValidEmail(email: String): Boolean = emailPattern.matches(email)

    private fun extractNameFromEmail(email: String): String {
        val prefix = email.substringBefore("@")
        return prefix.split(".", "_", "-")
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                part.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
            }.ifBlank { context.getString(R.string.auth_default_display_name) }
    }

    private fun getCurrentFormattedDate(): String {
        return SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date())
    }

    private companion object {
        const val TAG = "API_HTTP"
    }
}
