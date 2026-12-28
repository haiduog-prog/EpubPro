package com.epubpro.core.storage

import android.content.Context
import com.epubpro.core.storage.network.AuthConfigDto
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.User
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Giao diện lưu trữ bí mật đã mã hóa cho token xác thực, tách biệt khỏi [KeystoreSecretStore]
 * để hỗ trợ kiểm thử đơn vị thuần JVM mà không làm giảm mức bảo mật trên thiết bị thật.
 */
internal interface TokenSecretStore {
    /**
     * Mã hóa và lưu giá trị token mới.
     *
     * @param secret Chuỗi token cần lưu.
     */
    fun save(secret: String)

    /**
     * Đọc và giải mã token đã lưu.
     *
     * @return Chuỗi token hoặc `null` nếu chưa có hoặc giải mã thất bại.
     */
    fun load(): String?

    /**
     * Xóa token đã lưu nếu có.
     */
    fun clear()
}

/**
 * Triển khai [TokenSecretStore] bọc [KeystoreSecretStore] (AES-GCM, khóa nằm trong Android Keystore,
 * file lưu trong `noBackupFilesDir`).
 *
 * @param context Context ứng dụng.
 * @param fileName Tên file mã hóa riêng biệt cho từng loại token.
 * @param keyAlias Alias khóa AES trong Android Keystore.
 */
private class KeystoreTokenSecretStore(
    context: Context,
    fileName: String,
    keyAlias: String
) : TokenSecretStore {
    private val delegate by lazy { KeystoreSecretStore(context, fileName, keyAlias) }

    override fun save(secret: String) = delegate.save(secret)

    override fun load(): String? = delegate.load()

    override fun clear() = delegate.clear()
}

/**
 * Trình quản lý lưu trữ phiên đăng nhập, token đã mã hóa bằng Android Keystore và trạng thái tài khoản
 * người dùng.
 *
 * Access Token và Refresh Token được mã hóa AES-GCM lưu trong `noBackupFilesDir`, không ghi dạng thô vào
 * `SharedPreferences`. Cung cấp [authStateFlow] realtime và [sessionExpiredEvents] khi phiên hết hạn.
 */
@Singleton
class AuthPreferencesManager internal constructor(
    context: Context,
    private val gson: Gson,
    private val accessTokenStore: TokenSecretStore,
    private val refreshTokenStore: TokenSecretStore
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        gson: Gson
    ) : this(
        context = context,
        gson = gson,
        accessTokenStore = KeystoreTokenSecretStore(
            context = context,
            fileName = ACCESS_TOKEN_FILE_NAME,
            keyAlias = ACCESS_TOKEN_KEY_ALIAS
        ),
        refreshTokenStore = KeystoreTokenSecretStore(
            context = context,
            fileName = REFRESH_TOKEN_FILE_NAME,
            keyAlias = REFRESH_TOKEN_KEY_ALIAS
        )
    )

    private val preferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    // Khóa chung cho mọi thao tác đọc-ghi phiên, để lần làm mới token chạy trên luồng OkHttp không ghi
    // đè lên trạng thái vừa bị đăng xuất hoặc vừa chuyển sang tài khoản khác.
    private val sessionLock = Any()

    private var cachedAccessToken: String? = null
    private var accessTokenLoaded = false
    private var cachedRefreshToken: String? = null
    private var refreshTokenLoaded = false

    private val _authState = MutableStateFlow<AuthState>(readInitialAuthState())

    /**
     * Luồng phát ra trạng thái xác thực hiện tại của ứng dụng.
     */
    val authStateFlow: StateFlow<AuthState> = _authState.asStateFlow()

    private val _sessionExpiredEvents = Channel<Unit>(Channel.CONFLATED)

    /**
     * Luồng sự kiện một lần phát ra khi phiên đăng nhập không thể làm mới sau HTTP 401.
     * Dùng `Channel.CONFLATED` để không bỏ lỡ sự kiện khi Activity đang recreate và gom gọn nhiều lỗi 401 đồng thời.
     */
    val sessionExpiredEvents: Flow<Unit> = _sessionExpiredEvents.receiveAsFlow()

    /**
     * Kiểm tra ứng dụng hiện có phiên đăng nhập đang hoạt động hay không.
     *
     * @return `true` nếu người dùng đang đăng nhập.
     */
    fun isLoggedIn(): Boolean = synchronized(sessionLock) {
        preferences.getBoolean(KEY_IS_LOGGED_IN, false)
    }

    /**
     * Lấy thông tin người dùng đang lưu trong bộ nhớ nếu có, kèm theo bộ token giải mã từ Keystore.
     *
     * @return [User] nếu đã có phiên đăng nhập hợp lệ, hoặc `null` nếu chưa đăng nhập.
     */
    fun getSavedUser(): User? = synchronized(sessionLock) {
        readSavedUserLocked()
    }

    /**
     * Lưu trữ trọn bộ thông tin phiên đăng nhập (hồ sơ người dùng + bộ token mã hóa + hạn sử dụng)
     * một cách nguyên tử và phát ra [AuthState.Authenticated].
     *
     * @param user Thông tin người dùng đã xác thực.
     * @param accessToken Access Token nhận được từ `POST /api/auth/login`.
     * @param refreshToken Refresh Token dùng để làm mới phiên, hoặc `null` nếu không có.
     * @param expiresAt Thời điểm hết hạn của Access Token (Unix timestamp giây), hoặc `null`.
     */
    fun saveSession(
        user: User,
        accessToken: String?,
        refreshToken: String?,
        expiresAt: Long?
    ) = synchronized(sessionLock) {
        val hydratedUser = user.copy(
            token = accessToken,
            refreshToken = refreshToken
        )
        persistUserAndTokensLocked(
            user = hydratedUser,
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAt = expiresAt,
            updateExpiresAt = true
        )
    }

    /**
     * Lưu trữ thông tin tài khoản người dùng và phát ra trạng thái [AuthState.Authenticated].
     *
     * @param user Đối tượng [User] chứa thông tin tài khoản cần lưu.
     */
    fun saveUser(user: User) = synchronized(sessionLock) {
        persistUserAndTokensLocked(
            user = user,
            accessToken = user.token,
            refreshToken = user.refreshToken,
            expiresAt = null,
            updateExpiresAt = false
        )
    }

    /**
     * Lưu trữ bộ Token xác thực phiên đăng nhập (Access Token, Refresh Token, Expires At) cho phiên đang đăng nhập.
     * Bỏ qua nếu không còn phiên nào (đã đăng xuất), để token không "sống lại" sau khi người dùng đăng xuất.
     *
     * @param accessToken Token truy cập Bearer.
     * @param refreshToken Token làm mới phiên.
     * @param expiresAt Thời điểm hết hạn (Unix timestamp giây).
     * @return `true` nếu đã lưu; `false` nếu không còn phiên đăng nhập.
     */
    fun saveTokens(accessToken: String, refreshToken: String?, expiresAt: Long?): Boolean = synchronized(sessionLock) {
        if (!preferences.getBoolean(KEY_IS_LOGGED_IN, false)) return@synchronized false
        writeTokensLocked(accessToken, refreshToken, expiresAt)
        true
    }

    /**
     * Lưu token mới nhận từ một lần làm mới phiên, chỉ khi phiên vẫn là phiên đã dùng [expectedRefreshToken] để
     * làm mới. Lần làm mới chạy trên luồng mạng có thể kết thúc sau khi người dùng đăng xuất hoặc đăng nhập tài
     * khoản khác; khi đó kết quả cũ phải bị bỏ.
     *
     * @param expectedRefreshToken Refresh token đã gửi lên server cho lần làm mới này.
     * @param accessToken Access token mới.
     * @param refreshToken Refresh token mới, hoặc `null` nếu server không xoay vòng.
     * @param expiresAt Thời điểm hết hạn mới (Unix timestamp giây).
     * @return `true` nếu đã lưu; `false` nếu phiên đã đổi hoặc đã đăng xuất.
     */
    fun replaceTokensIfCurrent(
        expectedRefreshToken: String,
        accessToken: String,
        refreshToken: String?,
        expiresAt: Long?
    ): Boolean = synchronized(sessionLock) {
        if (!preferences.getBoolean(KEY_IS_LOGGED_IN, false)) return@synchronized false
        if (readRefreshTokenLocked() != expectedRefreshToken) return@synchronized false
        writeTokensLocked(accessToken, refreshToken, expiresAt)
        true
    }

    /**
     * Lưu cấu hình Auth nhận được từ Backend API (`GET /api/auth/config`) gắn kèm origin của máy chủ.
     *
     * @param config Đối tượng cấu hình [AuthConfigDto].
     * @param backendOrigin Origin máy chủ nguồn (ví dụ `https://truyenrpg.duckdns.org`), hoặc `null`.
     */
    fun saveAuthConfig(config: AuthConfigDto, backendOrigin: String? = null) = synchronized(sessionLock) {
        val configJson = gson.toJson(config)
        val editor = preferences.edit()
            .putString(KEY_AUTH_CONFIG, configJson)
        if (!backendOrigin.isNullOrBlank()) {
            editor.putString(KEY_AUTH_CONFIG_ORIGIN, normalizeOrigin(backendOrigin))
        } else {
            editor.remove(KEY_AUTH_CONFIG_ORIGIN)
        }
        editor.apply()
    }

    /**
     * Lấy cấu hình Auth đã lưu trữ trong bộ nhớ đệm nếu có và khớp với máy chủ hiện tại.
     *
     * @param expectedOrigin Origin máy chủ cần kiểm tra; truyền `null` để bỏ qua bước đối chiếu origin.
     * @return [AuthConfigDto] hợp lệ hoặc `null` nếu chưa có hoặc khác máy chủ.
     */
    fun getAuthConfig(expectedOrigin: String? = null): AuthConfigDto? = synchronized(sessionLock) {
        val configJson = preferences.getString(KEY_AUTH_CONFIG, null) ?: return@synchronized null
        if (!expectedOrigin.isNullOrBlank()) {
            val savedOrigin = preferences.getString(KEY_AUTH_CONFIG_ORIGIN, null)
            if (savedOrigin == null || !savedOrigin.equals(normalizeOrigin(expectedOrigin), ignoreCase = true)) {
                return@synchronized null
            }
        }
        try {
            gson.fromJson(configJson, AuthConfigDto::class.java)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Xóa sạch phiên đăng nhập hiện tại (bao gồm token mã hóa trong Keystore) và phát ra [AuthState.Unauthenticated].
     */
    fun clearSession() = synchronized(sessionLock) {
        clearSessionLocked()
    }

    /**
     * Xóa phiên đăng nhập chỉ khi phiên hiện tại vẫn đang dùng đúng [failedToken] bị backend từ chối 401.
     * Tránh race condition xóa nhầm phiên của người dùng vừa đăng nhập lại thành công trên luồng khác.
     *
     * @param failedToken Access token đã bị máy chủ từ chối HTTP 401.
     * @return `true` nếu phiên đang hoạt động khớp điều kiện và đã bị xóa; ngược lại `false`.
     */
    fun clearSessionIfTokenMatches(failedToken: String?): Boolean = synchronized(sessionLock) {
        if (!preferences.getBoolean(KEY_IS_LOGGED_IN, false)) return@synchronized false
        val currentToken = readAccessTokenLocked()
        if (!failedToken.isNullOrBlank() && !currentToken.isNullOrBlank() && currentToken != failedToken) {
            return@synchronized false
        }
        clearSessionLocked()
        true
    }

    /**
     * Phát tín hiệu phiên đăng nhập đã hết hạn để giao diện điều hướng người dùng về màn hình đăng nhập.
     */
    fun notifySessionExpired() {
        _sessionExpiredEvents.trySend(Unit)
    }

    /**
     * Cập nhật thông tin người dùng hiện tại thông qua hàm biến đổi.
     *
     * @param transform Hàm biến đổi nhận vào [User] hiện tại và trả về [User] mới.
     * @return [User] sau khi được cập nhật, hoặc `null` nếu chưa đăng nhập.
     */
    fun updateUser(transform: (User) -> User): User? = synchronized(sessionLock) {
        val currentUser = readSavedUserLocked() ?: return@synchronized null
        val updated = transform(currentUser)
        persistUserAndTokensLocked(
            user = updated,
            accessToken = updated.token,
            refreshToken = updated.refreshToken,
            expiresAt = null,
            updateExpiresAt = false
        )
        updated
    }

    /**
     * Lấy mã Access Token xác thực phiên đã được giải mã nếu có.
     *
     * @return Chuỗi token hoặc `null`.
     */
    fun getAuthToken(): String? = synchronized(sessionLock) {
        readAccessTokenLocked()
    }

    /**
     * Lấy Access Token chỉ khi phiên đang mở là của đúng tài khoản này; đọc tài khoản và token trong cùng một khóa.
     *
     * @param userId ID tài khoản.
     * @return Chuỗi token, `null` khi đã đăng xuất hoặc sang tài khoản khác.
     */
    fun getAuthTokenOf(userId: String): String? = synchronized(sessionLock) {
        val current = (_authState.value as? AuthState.Authenticated)?.user?.id
        if (current == userId) readAccessTokenLocked() else null
    }

    /**
     * Lấy mã Refresh Token đã được giải mã nếu có.
     *
     * @return Chuỗi refresh token hoặc `null`.
     */
    fun getRefreshToken(): String? = synchronized(sessionLock) {
        readRefreshTokenLocked()
    }

    /**
     * Lấy mốc thời gian hết hạn của Access Token (Unix timestamp giây).
     *
     * @return Thời điểm hết hạn hoặc `0` nếu không có.
     */
    fun getExpiresAt(): Long = synchronized(sessionLock) {
        preferences.getLong(KEY_EXPIRES_AT, 0L)
    }

    /**
     * Ghi thông tin user (đã lọc bỏ token thô khỏi JSON) vào SharedPreferences và lưu token vào kho mã hóa.
     * Caller phải giữ [sessionLock].
     */
    private fun persistUserAndTokensLocked(
        user: User,
        accessToken: String?,
        refreshToken: String?,
        expiresAt: Long?,
        updateExpiresAt: Boolean
    ) {
        val sanitizedUser = user.copy(token = null, refreshToken = null)
        val userJson = gson.toJson(sanitizedUser)

        val accessSavedEncrypted = persistSecretToken(accessTokenStore, accessToken)
        val refreshSavedEncrypted = persistSecretToken(refreshTokenStore, refreshToken)
        cachedAccessToken = accessToken?.takeIf { it.isNotBlank() }
        accessTokenLoaded = true
        cachedRefreshToken = refreshToken?.takeIf { it.isNotBlank() }
        refreshTokenLoaded = true

        val editor = preferences.edit()
            .putString(KEY_USER_DATA, userJson)
            .putBoolean(KEY_IS_LOGGED_IN, true)

        if (accessSavedEncrypted) {
            editor.remove(KEY_AUTH_TOKEN)
        } else if (cachedAccessToken != null) {
            editor.putString(KEY_AUTH_TOKEN, cachedAccessToken)
        } else {
            editor.remove(KEY_AUTH_TOKEN)
        }

        if (refreshSavedEncrypted) {
            editor.remove(KEY_REFRESH_TOKEN)
        } else if (cachedRefreshToken != null) {
            editor.putString(KEY_REFRESH_TOKEN, cachedRefreshToken)
        } else {
            editor.remove(KEY_REFRESH_TOKEN)
        }

        if (updateExpiresAt) {
            if (expiresAt != null) {
                editor.putLong(KEY_EXPIRES_AT, expiresAt)
            } else {
                editor.remove(KEY_EXPIRES_AT)
            }
        }
        editor.apply()

        _authState.value = AuthState.Authenticated(
            sanitizedUser.copy(
                token = cachedAccessToken,
                refreshToken = cachedRefreshToken
            )
        )
    }

    /**
     * Cập nhật token mới vào kho mã hóa và đồng bộ vào [AuthState]; caller phải giữ [sessionLock].
     */
    private fun writeTokensLocked(accessToken: String, refreshToken: String?, expiresAt: Long?) {
        val nextRefreshToken = refreshToken?.takeIf { it.isNotBlank() } ?: readRefreshTokenLocked()
        val accessSavedEncrypted = persistSecretToken(accessTokenStore, accessToken)
        val refreshSavedEncrypted = persistSecretToken(refreshTokenStore, nextRefreshToken)

        cachedAccessToken = accessToken
        accessTokenLoaded = true
        cachedRefreshToken = nextRefreshToken
        refreshTokenLoaded = true

        val editor = preferences.edit()
        if (accessSavedEncrypted) {
            editor.remove(KEY_AUTH_TOKEN)
        } else {
            editor.putString(KEY_AUTH_TOKEN, accessToken)
        }
        if (refreshSavedEncrypted) {
            editor.remove(KEY_REFRESH_TOKEN)
        } else if (nextRefreshToken != null) {
            editor.putString(KEY_REFRESH_TOKEN, nextRefreshToken)
        } else {
            editor.remove(KEY_REFRESH_TOKEN)
        }
        if (expiresAt != null) {
            editor.putLong(KEY_EXPIRES_AT, expiresAt)
        }
        editor.apply()

        val currentUser = readSavedUserLocked()
        if (currentUser != null) {
            val sanitizedUser = currentUser.copy(token = null, refreshToken = null)
            preferences.edit().putString(KEY_USER_DATA, gson.toJson(sanitizedUser)).apply()
            _authState.value = AuthState.Authenticated(
                sanitizedUser.copy(
                    token = cachedAccessToken,
                    refreshToken = cachedRefreshToken
                )
            )
        }
    }

    /**
     * Xóa sạch toàn bộ dữ liệu phiên trong bộ nhớ đệm, kho mã hóa và SharedPreferences; caller phải giữ [sessionLock].
     */
    private fun clearSessionLocked() {
        runCatching { accessTokenStore.clear() }
        runCatching { refreshTokenStore.clear() }
        cachedAccessToken = null
        accessTokenLoaded = true
        cachedRefreshToken = null
        refreshTokenLoaded = true

        preferences.edit()
            .remove(KEY_USER_DATA)
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_EXPIRES_AT)
            .putBoolean(KEY_IS_LOGGED_IN, false)
            .apply()
        _authState.value = AuthState.Unauthenticated
    }

    /**
     * Đọc hồ sơ người dùng từ SharedPreferences và tự động di chuyển token dạng thô (nếu còn từ bản cũ)
     * sang kho mã hóa; caller phải giữ [sessionLock].
     */
    private fun readSavedUserLocked(): User? {
        val userJson = preferences.getString(KEY_USER_DATA, null) ?: return null
        val storedUser = try {
            gson.fromJson(userJson, User::class.java)
        } catch (_: Exception) {
            return null
        } ?: return null

        var migratedLegacyUserJson = false
        val currentAccess = readAccessTokenLocked() ?: storedUser.token?.takeIf { it.isNotBlank() }?.also { legacyToken ->
            if (persistSecretToken(accessTokenStore, legacyToken)) {
                cachedAccessToken = legacyToken
                accessTokenLoaded = true
                migratedLegacyUserJson = true
            }
        }
        val currentRefresh = readRefreshTokenLocked() ?: storedUser.refreshToken?.takeIf { it.isNotBlank() }?.also { legacyRefresh ->
            if (persistSecretToken(refreshTokenStore, legacyRefresh)) {
                cachedRefreshToken = legacyRefresh
                refreshTokenLoaded = true
                migratedLegacyUserJson = true
            }
        }

        if (migratedLegacyUserJson && (storedUser.token != null || storedUser.refreshToken != null)) {
            val sanitized = storedUser.copy(token = null, refreshToken = null)
            preferences.edit().putString(KEY_USER_DATA, gson.toJson(sanitized)).apply()
        }

        return storedUser.copy(
            token = currentAccess,
            refreshToken = currentRefresh
        )
    }

    /**
     * Đọc Access Token từ bộ nhớ đệm hoặc kho mã hóa, tự động di chuyển bản thô cũ nếu tồn tại;
     * caller phải giữ [sessionLock].
     */
    private fun readAccessTokenLocked(): String? {
        if (accessTokenLoaded) return cachedAccessToken
        val legacy = preferences.getString(KEY_AUTH_TOKEN, null)?.takeIf { it.isNotBlank() }
        val resolved = if (legacy != null) {
            if (persistSecretToken(accessTokenStore, legacy)) {
                preferences.edit().remove(KEY_AUTH_TOKEN).apply()
            }
            legacy
        } else {
            runCatching { accessTokenStore.load() }.getOrNull()
        }
        cachedAccessToken = resolved
        accessTokenLoaded = true
        return resolved
    }

    /**
     * Đọc Refresh Token từ bộ nhớ đệm hoặc kho mã hóa, tự động di chuyển bản thô cũ nếu tồn tại;
     * caller phải giữ [sessionLock].
     */
    private fun readRefreshTokenLocked(): String? {
        if (refreshTokenLoaded) return cachedRefreshToken
        val legacy = preferences.getString(KEY_REFRESH_TOKEN, null)?.takeIf { it.isNotBlank() }
        val resolved = if (legacy != null) {
            if (persistSecretToken(refreshTokenStore, legacy)) {
                preferences.edit().remove(KEY_REFRESH_TOKEN).apply()
            }
            legacy
        } else {
            runCatching { refreshTokenStore.load() }.getOrNull()
        }
        cachedRefreshToken = resolved
        refreshTokenLoaded = true
        return resolved
    }

    /**
     * Ghi hoặc xóa token trong [store], trả về `true` nếu thao tác với kho mã hóa thành công.
     */
    private fun persistSecretToken(store: TokenSecretStore, token: String?): Boolean {
        val value = token?.takeIf { it.isNotBlank() }
        return runCatching {
            if (value == null) store.clear() else store.save(value)
        }.isSuccess
    }

    /**
     * Đọc trạng thái xác thực ban đầu khi khởi tạo đối tượng.
     *
     * @return [AuthState] tương ứng với dữ liệu đã lưu.
     */
    private fun readInitialAuthState(): AuthState = synchronized(sessionLock) {
        val isLoggedIn = preferences.getBoolean(KEY_IS_LOGGED_IN, false)
        if (!isLoggedIn) {
            return@synchronized AuthState.Unauthenticated
        }
        val user = readSavedUserLocked()
        if (user != null) {
            AuthState.Authenticated(user)
        } else {
            AuthState.Unauthenticated
        }
    }

    private fun normalizeOrigin(origin: String): String = origin.trim().trimEnd('/')

    companion object {
        private const val PREF_NAME = "epubpro_auth_prefs"
        private const val KEY_USER_DATA = "auth_user_data_json"
        private const val KEY_AUTH_TOKEN = "auth_session_token"
        private const val KEY_REFRESH_TOKEN = "auth_refresh_token"
        private const val KEY_EXPIRES_AT = "auth_token_expires_at"
        private const val KEY_AUTH_CONFIG = "auth_config_json"
        private const val KEY_AUTH_CONFIG_ORIGIN = "auth_config_origin"
        private const val KEY_IS_LOGGED_IN = "auth_is_logged_in"

        private const val ACCESS_TOKEN_FILE_NAME = "auth_access_token"
        private const val ACCESS_TOKEN_KEY_ALIAS = "epubpro_auth_access_token"
        private const val REFRESH_TOKEN_FILE_NAME = "auth_refresh_token"
        private const val REFRESH_TOKEN_KEY_ALIAS = "epubpro_auth_refresh_token"
    }
}
