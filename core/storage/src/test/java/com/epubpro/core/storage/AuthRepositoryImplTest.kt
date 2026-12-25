package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.core.storage.network.*
import com.epubpro.domain.model.AuthException
import com.epubpro.domain.model.AuthFailureReason
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.User
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.*
import retrofit2.HttpException
import retrofit2.Response

/**
 * Kho bí mật giả lập trong bộ nhớ dùng cho unit test thuần JVM.
 */
internal class FakeTokenSecretStore : TokenSecretStore {
    var value: String? = null
        private set

    override fun save(secret: String) {
        value = secret
    }

    override fun load(): String? = value

    override fun clear() {
        value = null
    }
}

/**
 * Kiểm thử đơn vị cho [AuthRepositoryImpl] và [AuthPreferencesManager] với domain mới,
 * kho lưu trữ token mã hóa và luồng API auth tự quản của backend (`/api/auth/...`).
 */
class AuthRepositoryImplTest {

    private lateinit var mockContext: Context
    private lateinit var mockPrefs: SharedPreferences
    private lateinit var mockEditor: SharedPreferences.Editor
    private lateinit var mockServerPreferencesManager: ServerPreferencesManager
    private lateinit var mockBackendAuthApiService: BackendAuthApiService
    private lateinit var accessTokenStore: FakeTokenSecretStore
    private lateinit var refreshTokenStore: FakeTokenSecretStore
    private val gson = Gson()

    private val storedData = mutableMapOf<String, Any?>()

    private lateinit var authPreferencesManager: AuthPreferencesManager
    private lateinit var authRepository: AuthRepositoryImpl

    private val passwordConfig = AuthConfigDto(mode = "password", authRequired = true)

    private val localConfig = AuthConfigDto(mode = "local", authRequired = false)

    /** Client HTTP thô giả lập cho [TokenRefreshManager]; mặc định trả 404 cho mọi request. */
    private var rawClientHandler: (okhttp3.Request) -> okhttp3.Response = { req -> rawResponse(req, 404, "{}") }

    @Before
    fun setUp() {
        mockContext = mock()
        mockPrefs = mock()
        mockEditor = mock()
        mockServerPreferencesManager = mock()
        mockBackendAuthApiService = mock()
        accessTokenStore = FakeTokenSecretStore()
        refreshTokenStore = FakeTokenSecretStore()
        storedData.clear()

        whenever(mockServerPreferencesManager.getBaseUrl()).thenReturn("https://truyenrpg.duckdns.org/api/v1/")
        whenever(mockServerPreferencesManager.getServerOrigin(any())).thenReturn("https://truyenrpg.duckdns.org")
        whenever(mockServerPreferencesManager.getServerOrigin()).thenReturn("https://truyenrpg.duckdns.org")

        whenever(mockContext.getSharedPreferences(any(), any())).thenReturn(mockPrefs)

        whenever(mockPrefs.getString(any(), anyOrNull())).thenAnswer { invocation ->
            val key = invocation.arguments[0] as String
            val default = invocation.arguments[1] as? String
            (storedData[key] as? String) ?: default
        }

        whenever(mockPrefs.getBoolean(any(), any())).thenAnswer { invocation ->
            val key = invocation.arguments[0] as String
            val default = invocation.arguments[1] as Boolean
            (storedData[key] as? Boolean) ?: default
        }

        whenever(mockPrefs.getLong(any(), any())).thenAnswer { invocation ->
            val key = invocation.arguments[0] as String
            val default = invocation.arguments[1] as Long
            (storedData[key] as? Long) ?: default
        }

        whenever(mockPrefs.edit()).thenReturn(mockEditor)
        whenever(mockEditor.putString(any(), anyOrNull())).thenAnswer { invocation ->
            val key = invocation.arguments[0] as String
            val value = invocation.arguments[1] as? String
            storedData[key] = value
            mockEditor
        }
        whenever(mockEditor.putBoolean(any(), any())).thenAnswer { invocation ->
            val key = invocation.arguments[0] as String
            val value = invocation.arguments[1] as Boolean
            storedData[key] = value
            mockEditor
        }
        whenever(mockEditor.putLong(any(), any())).thenAnswer { invocation ->
            val key = invocation.arguments[0] as String
            val value = invocation.arguments[1] as Long
            storedData[key] = value
            mockEditor
        }
        whenever(mockEditor.remove(any())).thenAnswer { invocation ->
            val key = invocation.arguments[0] as String
            storedData.remove(key)
            mockEditor
        }

        authPreferencesManager = AuthPreferencesManager(
            context = mockContext,
            gson = gson,
            accessTokenStore = accessTokenStore,
            refreshTokenStore = refreshTokenStore
        )
        val rawClient = OkHttpClient.Builder()
            .addInterceptor { chain -> rawClientHandler(chain.request()) }
            .build()
        authRepository = AuthRepositoryImpl(
            context = contextWithRealStrings(),
            authPreferencesManager = authPreferencesManager,
            serverPreferencesManager = mockServerPreferencesManager,
            backendAuthApiService = mockBackendAuthApiService,
            tokenRefreshManager = TokenRefreshManager(authPreferencesManager, mockServerPreferencesManager, gson, rawClient),
            gson = gson
        )

        runBlocking {
            whenever(mockBackendAuthApiService.getAuthConfigFromUrl(any(), any())).thenReturn(passwordConfig)
        }
    }

    @Test
    fun testInitialStateIsUnauthenticated(): Unit = runBlocking {
        val state = authRepository.authState.first()
        assertTrue("Trạng thái khởi tạo phải là Unauthenticated", state is AuthState.Unauthenticated)
        assertNull("Không có user khi chưa đăng nhập", authRepository.getCurrentUser())
    }

    /**
     * Đăng nhập gọi `POST /api/auth/login`, giữ UUID cũ, lấy `full_name` làm tên hiển thị và chỉ lưu token vào kho mã hóa.
     */
    @Test
    fun testLoginSuccessStoresTokensInEncryptedStoreOnly(): Unit = runBlocking {
        val session = AuthSessionResponseDto(
            accessToken = "backend_access_token_xyz",
            tokenType = "bearer",
            expiresIn = 3600,
            expiresAt = 1765190000L,
            refreshToken = "backend_refresh_token_123",
            user = AuthUserDto(
                id = "8f2b6c1e-0000-4000-8000-000000000001",
                email = "reader@epubpro.app",
                userMetadata = AuthUserMetadataDto(fullName = "Nguyễn Văn A")
            )
        )
        whenever(
            mockBackendAuthApiService.login(
                url = eq("https://truyenrpg.duckdns.org/api/auth/login"),
                body = eq(AuthLoginRequestDto("reader@epubpro.app", " secret123 ")),
                skipDynamic = eq("true")
            )
        ).thenReturn(session)

        val result = authRepository.login("  reader@epubpro.app ", " secret123 ")
        assertTrue("Đăng nhập thành công", result.isSuccess)

        verify(mockBackendAuthApiService).getAuthConfigFromUrl(
            url = eq("https://truyenrpg.duckdns.org/api/auth/config"),
            skipDynamic = eq("true")
        )

        val user = result.getOrNull()
        assertNotNull(user)
        assertEquals("8f2b6c1e-0000-4000-8000-000000000001", user?.id)
        assertEquals("reader@epubpro.app", user?.email)
        assertEquals("Nguyễn Văn A", user?.displayName)

        // Token phải nằm trong kho mã hóa, KHÔNG lưu dạng thô trong SharedPreferences
        assertEquals("backend_access_token_xyz", accessTokenStore.value)
        assertEquals("backend_refresh_token_123", refreshTokenStore.value)
        assertNull(storedData["auth_session_token"])
        assertNull(storedData["auth_refresh_token"])
        val rawUserJson = storedData["auth_user_data_json"] as String
        assertFalse(rawUserJson.contains("backend_access_token_xyz"))
        assertFalse(rawUserJson.contains("backend_refresh_token_123"))

        assertEquals("backend_access_token_xyz", authPreferencesManager.getAuthToken())
        assertEquals("backend_refresh_token_123", authPreferencesManager.getRefreshToken())
        assertEquals(1765190000L, authPreferencesManager.getExpiresAt())
        assertTrue(authRepository.authState.first() is AuthState.Authenticated)
    }

    /**
     * HTTP 401 của login được map thành [AuthFailureReason.INVALID_CREDENTIALS] và giữ nguyên `detail` của server.
     */
    @Test
    fun testLogin401KeepsServerDetail(): Unit = runBlocking {
        whenever(mockBackendAuthApiService.login(any(), any(), any()))
            .thenThrow(httpError(401, """{"detail":"Email hoặc mật khẩu không đúng."}"""))

        val error = authRepository.login("reader@epubpro.app", "wrong_password").exceptionOrNull() as AuthException
        assertEquals(AuthFailureReason.INVALID_CREDENTIALS, error.reason)
        assertEquals("Email hoặc mật khẩu không đúng.", error.serverDetail)
        assertFalse(authPreferencesManager.isLoggedIn())
    }

    /**
     * HTTP 429 và 503 không có `detail` dạng chuỗi vẫn được phân loại để UI chọn string resource.
     */
    @Test
    fun testLogin429And503AreClassified(): Unit = runBlocking {
        whenever(mockBackendAuthApiService.login(any(), any(), any()))
            .thenThrow(httpError(429, "{}"))
            .thenThrow(httpError(503, """{"detail":[{"msg":"x"}]}"""))

        val rateLimited = authRepository.login("reader@epubpro.app", "pw").exceptionOrNull() as AuthException
        assertEquals(AuthFailureReason.RATE_LIMITED, rateLimited.reason)
        assertNull(rateLimited.serverDetail)

        val notConfigured = authRepository.login("reader@epubpro.app", "pw").exceptionOrNull() as AuthException
        assertEquals(AuthFailureReason.SERVER_NOT_CONFIGURED, notConfigured.reason)
        assertNull(notConfigured.serverDetail)
    }

    /**
     * Email sai định dạng bị chặn trước khi gọi mạng.
     */
    @Test
    fun testLoginRejectsInvalidEmailWithoutNetwork(): Unit = runBlocking {
        val error = authRepository.login("not-an-email", "pw").exceptionOrNull() as AuthException
        assertEquals(AuthFailureReason.INVALID_EMAIL, error.reason)
        verify(mockBackendAuthApiService, never()).login(any(), any(), any())
    }

    /**
     * Kiểm tra migration tự động chuyển token dạng thô từ SharedPreferences cũ sang kho mã hóa.
     */
    @Test
    fun testLegacyPlaintextTokensMigrateToEncryptedStoreOnFirstRead() {
        val legacyUser = User(
            id = "u_legacy",
            email = "legacy@test.com",
            displayName = "Legacy",
            token = "legacy_access",
            refreshToken = "legacy_refresh"
        )
        storedData["auth_is_logged_in"] = true
        storedData["auth_user_data_json"] = gson.toJson(legacyUser)
        storedData["auth_session_token"] = "legacy_access"
        storedData["auth_refresh_token"] = "legacy_refresh"

        val migratedManager = AuthPreferencesManager(
            context = mockContext,
            gson = gson,
            accessTokenStore = accessTokenStore,
            refreshTokenStore = refreshTokenStore
        )

        assertEquals("legacy_access", migratedManager.getAuthToken())
        assertEquals("legacy_refresh", migratedManager.getRefreshToken())
        assertEquals("legacy_access", accessTokenStore.value)
        assertEquals("legacy_refresh", refreshTokenStore.value)
        assertNull(storedData["auth_session_token"])
        assertNull(storedData["auth_refresh_token"])
    }

    /**
     * Kiểm tra cache cấu hình auth từ domain cũ bị bỏ qua khi đổi sang domain mới.
     */
    @Test
    fun testCachedAuthConfigIgnoresDifferentOrigin() {
        authPreferencesManager.saveAuthConfig(passwordConfig, backendOrigin = "https://epubbackend.onrender.com")
        assertNull(authPreferencesManager.getAuthConfig(expectedOrigin = "https://truyenrpg.duckdns.org"))
        assertNotNull(authPreferencesManager.getAuthConfig(expectedOrigin = "https://epubbackend.onrender.com"))
    }

    @Test
    fun testLoginLocalModeFallback(): Unit = runBlocking {
        whenever(mockBackendAuthApiService.getAuthConfigFromUrl(any(), any())).thenReturn(localConfig)

        val result = authRepository.login("localuser@epubpro.app", "secret123")
        assertTrue("Đăng nhập local dev thành công", result.isSuccess)
        assertEquals("localuser@epubpro.app", result.getOrNull()?.email)
        assertNotNull(result.getOrNull()?.token)
        verify(mockBackendAuthApiService, never()).login(any(), any(), any())
    }

    /**
     * `refreshToken()` của repository đi qua [TokenRefreshManager] (`POST /api/auth/refresh`) và lưu đè cả hai token.
     */
    @Test
    fun testRefreshTokenSuccess(): Unit = runBlocking {
        authPreferencesManager.saveSession(
            user = User(id = "user_1", email = "user@test.com", displayName = "User"),
            accessToken = "old_access_token",
            refreshToken = "old_refresh_token",
            expiresAt = 1L
        )
        rawClientHandler = { req ->
            assertEquals("https://truyenrpg.duckdns.org/api/auth/refresh", req.url.toString())
            rawResponse(
                req,
                200,
                """{"access_token":"new_access_token","token_type":"bearer","expires_in":3600,"expires_at":1999999999,"refresh_token":"new_refresh_token","user":{"id":"user_1","email":"user@test.com"}}"""
            )
        }

        val result = authRepository.refreshToken()
        assertTrue("Làm mới token thành công", result.isSuccess)
        assertEquals("new_access_token", accessTokenStore.value)
        assertEquals("new_refresh_token", refreshTokenStore.value)
        assertEquals(1999999999L, authPreferencesManager.getExpiresAt())
    }

    /**
     * Kiểm tra token làm mới về sau khi đã đăng xuất không được ghi lại vào phiên.
     */
    @Test
    fun testRefreshedTokensAreDroppedAfterLogout() {
        authPreferencesManager.saveUser(
            User(
                id = "user_1",
                email = "user@test.com",
                displayName = "User",
                token = "old_access_token",
                refreshToken = "old_refresh_token"
            )
        )
        authPreferencesManager.clearSession()

        val stored = authPreferencesManager.replaceTokensIfCurrent(
            expectedRefreshToken = "old_refresh_token",
            accessToken = "late_access_token",
            refreshToken = "late_refresh_token",
            expiresAt = 1L
        )

        assertFalse(stored)
        assertFalse(authPreferencesManager.saveTokens("late_access_token", "late_refresh_token", 1L))
        assertNull(authPreferencesManager.getAuthToken())
        assertNull(authPreferencesManager.getRefreshToken())
    }

    /**
     * Kiểm tra token làm mới của tài khoản cũ không ghi đè phiên của tài khoản vừa đăng nhập.
     */
    @Test
    fun testRefreshedTokensAreDroppedAfterAccountSwitch() {
        authPreferencesManager.saveUser(
            User(id = "user_1", email = "a@test.com", displayName = "A", token = "a_access", refreshToken = "a_refresh")
        )
        authPreferencesManager.saveUser(
            User(id = "user_2", email = "b@test.com", displayName = "B", token = "b_access", refreshToken = "b_refresh")
        )

        val stored = authPreferencesManager.replaceTokensIfCurrent(
            expectedRefreshToken = "a_refresh",
            accessToken = "a_new_access",
            refreshToken = "a_new_refresh",
            expiresAt = 1L
        )

        assertFalse(stored)
        assertEquals("b_access", authPreferencesManager.getAuthToken())
        assertEquals("b_refresh", authPreferencesManager.getRefreshToken())
        assertTrue(
            authPreferencesManager.replaceTokensIfCurrent("b_refresh", "b_new_access", null, 1L)
        )
        assertEquals("b_new_access", authPreferencesManager.getAuthToken())
        assertEquals("b_refresh", authPreferencesManager.getRefreshToken())
    }

    /**
     * Đăng xuất gửi refresh token tới `POST /api/auth/logout` rồi xóa sạch phiên.
     */
    @Test
    fun testLogoutCallsBackendAndClearsEncryptedStores(): Unit = runBlocking {
        authPreferencesManager.saveSession(
            user = User(id = "user_1", email = "user@test.com", displayName = "User"),
            accessToken = "valid_access_token",
            refreshToken = "valid_refresh_token",
            expiresAt = 1765190000L
        )
        whenever(mockBackendAuthApiService.logout(any(), any(), any()))
            .thenReturn(Response.success(204, "".toResponseBody(null)))

        assertTrue(authRepository.logout().isSuccess)

        verify(mockBackendAuthApiService).logout(
            url = eq("https://truyenrpg.duckdns.org/api/auth/logout"),
            body = eq(AuthRefreshTokenRequestDto("valid_refresh_token")),
            skipDynamic = eq("true")
        )
        assertTrue(authRepository.authState.first() is AuthState.Unauthenticated)
        assertNull(accessTokenStore.value)
        assertNull(refreshTokenStore.value)
        assertNull(authPreferencesManager.getSavedUser())
    }

    /**
     * Lỗi mạng khi gọi logout vẫn phải xóa phiên trên máy.
     */
    @Test
    fun testLogoutClearsSessionEvenWhenNetworkFails(): Unit = runBlocking {
        authPreferencesManager.saveSession(
            user = User(id = "user_1", email = "user@test.com", displayName = "User"),
            accessToken = "valid_access_token",
            refreshToken = "valid_refresh_token",
            expiresAt = 1765190000L
        )
        whenever(mockBackendAuthApiService.logout(any(), any(), any())).thenAnswer { throw java.io.IOException("offline") }

        assertTrue(authRepository.logout().isSuccess)
        assertNull(authPreferencesManager.getAuthToken())
        assertFalse(authPreferencesManager.isLoggedIn())
    }

    private fun httpError(code: Int, json: String): HttpException {
        val body = json.toResponseBody("application/json".toMediaTypeOrNull())
        return HttpException(Response.error<ResponseBody>(code, body))
    }

    private fun rawResponse(request: okhttp3.Request, code: Int, json: String): okhttp3.Response {
        return okhttp3.Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(json.toResponseBody("application/json".toMediaType()))
            .build()
    }
}
