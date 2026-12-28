package com.epubpro.core.storage.network

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.FakeTokenSecretStore
import com.epubpro.core.storage.ServerPreferencesManager
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.User
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit

/**
 * Kiểm thử đơn vị cho [TokenRefreshManager], `createBackendAuthInterceptor` và `createTokenAuthenticator`:
 * xác minh refresh qua `/api/auth/refresh` (một lần cho nhiều 401 đồng thời, lưu đè cả hai token), giới hạn host gắn Bearer token,
 * và xóa phiên + phát sự kiện hết phiên khi 401 không thể khôi phục.
 */
class TokenRefreshManagerTest {

    private val gson = Gson()
    private val storedData = mutableMapOf<String, Any?>()
    private lateinit var accessStore: FakeTokenSecretStore
    private lateinit var refreshStore: FakeTokenSecretStore
    private lateinit var authPreferencesManager: AuthPreferencesManager
    private lateinit var serverPreferencesManager: ServerPreferencesManager

    @Before
    fun setUp() {
        storedData.clear()
        accessStore = FakeTokenSecretStore()
        refreshStore = FakeTokenSecretStore()

        val mockContext: Context = mock()
        val mockPrefs: SharedPreferences = mock()
        val mockEditor: SharedPreferences.Editor = mock()
        whenever(mockContext.getSharedPreferences(any(), any())).thenReturn(mockPrefs)
        whenever(mockPrefs.getString(any(), anyOrNull())).thenAnswer { inv ->
            (storedData[inv.arguments[0] as String] as? String) ?: (inv.arguments[1] as? String)
        }
        whenever(mockPrefs.getBoolean(any(), any())).thenAnswer { inv ->
            (storedData[inv.arguments[0] as String] as? Boolean) ?: (inv.arguments[1] as Boolean)
        }
        whenever(mockPrefs.getLong(any(), any())).thenAnswer { inv ->
            (storedData[inv.arguments[0] as String] as? Long) ?: (inv.arguments[1] as Long)
        }
        whenever(mockPrefs.edit()).thenReturn(mockEditor)
        whenever(mockEditor.putString(any(), anyOrNull())).thenAnswer { inv ->
            storedData[inv.arguments[0] as String] = inv.arguments[1] as? String
            mockEditor
        }
        whenever(mockEditor.putBoolean(any(), any())).thenAnswer { inv ->
            storedData[inv.arguments[0] as String] = inv.arguments[1] as Boolean
            mockEditor
        }
        whenever(mockEditor.putLong(any(), any())).thenAnswer { inv ->
            storedData[inv.arguments[0] as String] = inv.arguments[1] as Long
            mockEditor
        }
        whenever(mockEditor.remove(any())).thenAnswer { inv ->
            storedData.remove(inv.arguments[0] as String)
            mockEditor
        }

        authPreferencesManager = AuthPreferencesManager(
            context = mockContext,
            gson = gson,
            accessTokenStore = accessStore,
            refreshTokenStore = refreshStore
        )

        serverPreferencesManager = mock()
        whenever(serverPreferencesManager.getBaseUrl()).thenReturn("https://truyenrpg.duckdns.org/api/v1/")
        whenever(serverPreferencesManager.getServerOrigin(any())).thenReturn("https://truyenrpg.duckdns.org")
        whenever(serverPreferencesManager.getServerOrigin()).thenReturn("https://truyenrpg.duckdns.org")
    }

    /**
     * Backend trả 401: TokenRefreshManager gọi `POST /api/auth/refresh` với refresh token hiện tại, lưu đè cả
     * access_token lẫn refresh_token mới rồi retry request 1 lần với Bearer mới.
     */
    @Test
    fun testAuthenticatorRefreshesOverwritesBothTokensAndRetriesOnce() {
        authPreferencesManager.saveSession(
            user = User(id = "u1", email = "ban@example.com", displayName = "Ban"),
            accessToken = "expired_access_token",
            refreshToken = "refresh_1",
            expiresAt = 1L
        )

        val calledUrls = mutableListOf<String>()
        val sentBodies = mutableListOf<String>()
        val fakeRawClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                calledUrls += req.url.toString()
                sentBodies += requestBodyText(req)
                assertNull("Không gửi Bearer cũ kèm request refresh", req.header("Authorization"))
                jsonResponse(req, 200, sessionJson("fresh_access_2", "rotated_refresh_2"))
            }
            .build()

        val manager = TokenRefreshManager(authPreferencesManager, serverPreferencesManager, gson, fakeRawClient)
        val authenticator = NetworkModule.createTokenAuthenticator(
            serverPreferencesManager,
            authPreferencesManager,
            manager
        )

        val failedRequest = Request.Builder()
            .url("https://truyenrpg.duckdns.org/api/v1/reader/me/state")
            .header("Authorization", "Bearer expired_access_token")
            .build()
        val retryRequest = authenticator.authenticate(null, jsonResponse(failedRequest, 401, "{}"))

        assertNotNull(retryRequest)
        assertEquals("Bearer fresh_access_2", retryRequest?.header("Authorization"))
        assertEquals("fresh_access_2", authPreferencesManager.getAuthToken())
        assertEquals("rotated_refresh_2", authPreferencesManager.getRefreshToken())
        assertEquals(1999999999L, authPreferencesManager.getExpiresAt())
        assertEquals(listOf("https://truyenrpg.duckdns.org/api/auth/refresh"), calledUrls)
        assertEquals(listOf("""{"refresh_token":"refresh_1"}"""), sentBodies)
    }

    /**
     * Nhiều request cùng bị 401 với cùng access token: chỉ được gửi đúng một request refresh (gửi lại refresh token
     * đã dùng sẽ khiến server thu hồi cả chuỗi phiên); mọi request đều retry bằng token mới.
     */
    @Test
    fun testConcurrent401sTriggerExactlyOneRefresh() {
        authPreferencesManager.saveSession(
            user = User(id = "u1", email = "ban@example.com", displayName = "Ban"),
            accessToken = "expired_access_token",
            refreshToken = "refresh_1",
            expiresAt = 1999999999L
        )

        val refreshCalls = AtomicInteger(0)
        val fakeRawClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val call = refreshCalls.incrementAndGet()
                // Giữ request refresh lâu một chút để các luồng khác chắc chắn chờ trên khóa.
                Thread.sleep(150)
                jsonResponse(chain.request(), 200, sessionJson("fresh_access_$call", "rotated_refresh_$call"))
            }
            .build()

        val manager = TokenRefreshManager(authPreferencesManager, serverPreferencesManager, gson, fakeRawClient)
        val authenticator = NetworkModule.createTokenAuthenticator(
            serverPreferencesManager,
            authPreferencesManager,
            manager
        )

        val threadCount = 8
        val startGate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(threadCount)
        val futures = (1..threadCount).map {
            pool.submit<String?> {
                startGate.await()
                val failedRequest = Request.Builder()
                    .url("https://truyenrpg.duckdns.org/api/v1/reader/me/state")
                    .header("Authorization", "Bearer expired_access_token")
                    .build()
                authenticator.authenticate(null, jsonResponse(failedRequest, 401, "{}"))?.header("Authorization")
            }
        }
        startGate.countDown()
        val retriedHeaders = futures.map { it.get(10, TimeUnit.SECONDS) }
        pool.shutdown()

        assertEquals("Chỉ được gọi /api/auth/refresh đúng 1 lần", 1, refreshCalls.get())
        assertEquals(List(threadCount) { "Bearer fresh_access_1" }, retriedHeaders)
        assertEquals("rotated_refresh_1", authPreferencesManager.getRefreshToken())
    }

    /**
     * Request đã gắn chủ sở hữu không được đi dưới token của tài khoản vừa đăng nhập: interceptor hủy, còn khi đang chạy
     * mà bị 401 thì authenticator không thử lại bằng token đó.
     */
    @Test
    fun testOwnedRequestNeverUsesAnotherAccountsToken() {
        val manager = TokenRefreshManager(authPreferencesManager, serverPreferencesManager, gson, OkHttpClient())
        val interceptor = NetworkModule.createBackendAuthInterceptor(
            serverPreferencesManager, authPreferencesManager, manager, includeBookBibleHeaders = false
        )
        val authenticator =
            NetworkModule.createTokenAuthenticator(serverPreferencesManager, authPreferencesManager, manager)
        val sent = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor(interceptor).addInterceptor { chain ->
            sent += chain.request()
            jsonResponse(chain.request(), 200, "{}")
        }.build()
        val request = Request.Builder().url("https://truyenrpg.duckdns.org/api/v1/reader/me/sync")
            .tag(SessionOwner::class.java, SessionOwner("a")).build()

        authPreferencesManager.saveSession(User(id = "a", email = "a@example.com", displayName = "A"), "token_a", "ra", 1999999999L)
        client.newCall(request).execute().close()
        assertEquals("Bearer token_a", sent.single().header("Authorization"))

        authPreferencesManager.saveSession(User(id = "b", email = "b@example.com", displayName = "B"), "token_b", "rb", 1999999999L)
        assertThrows(SessionOwnerChangedException::class.java) { client.newCall(request).execute() }
        assertEquals(1, sent.size)
        assertNull(authenticator.authenticate(null, jsonResponse(sent.single(), 401, "{}")))
        assertEquals("Phiên của B không bị ảnh hưởng", "token_b", authPreferencesManager.getAuthToken())
    }

    /**
     * Interceptor chủ động refresh khi access token còn dưới 60 giây; nếu refresh trả 401 thì xóa phiên,
     * không gắn Bearer cũ và phát sự kiện đưa về màn đăng nhập.
     */
    @Test
    fun testProactiveRefresh401LogsOut() = runBlocking {
        authPreferencesManager.saveSession(
            user = User(id = "u1", email = "ban@example.com", displayName = "Ban"),
            accessToken = "almost_expired_token",
            refreshToken = "reused_refresh",
            expiresAt = System.currentTimeMillis() / 1000 + 30
        )
        val fakeRawClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                jsonResponse(chain.request(), 401, """{"detail":"Phiên đăng nhập đã bị thu hồi."}""")
            }
            .build()
        val manager = TokenRefreshManager(authPreferencesManager, serverPreferencesManager, gson, fakeRawClient)
        val interceptor = NetworkModule.createBackendAuthInterceptor(
            serverPreferencesManager = serverPreferencesManager,
            authPreferencesManager = authPreferencesManager,
            tokenRefreshManager = manager,
            includeBookBibleHeaders = false
        )

        val sent = executeInterceptor(interceptor, "https://truyenrpg.duckdns.org/api/v1/reader/me/state")

        assertNull(sent.header("Authorization"))
        assertTrue(authPreferencesManager.authStateFlow.value is AuthState.Unauthenticated)
        val expiredEvent = withTimeoutOrNull(500) { authPreferencesManager.sessionExpiredEvents.first() }
        assertNotNull(expiredEvent)
    }

    /**
     * Khi `/api/auth/refresh` trả 401 (refresh token hết hạn hoặc bị thu hồi), phiên phải bị xóa và phát sự kiện
     * hết phiên để đưa về màn đăng nhập.
     */
    @Test
    fun testAuthenticatorClearsSessionAndEmitsExpiredEventOnInvalidRefreshToken() = runBlocking {
        authPreferencesManager.saveSession(
            user = User(id = "u1", email = "ban@example.com", displayName = "Ban"),
            accessToken = "expired_access_token",
            refreshToken = "revoked_refresh",
            expiresAt = 1L
        )

        val fakeRawClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                jsonResponse(chain.request(), 401, """{"detail":"Refresh token không hợp lệ."}""")
            }
            .build()

        val manager = TokenRefreshManager(authPreferencesManager, serverPreferencesManager, gson, fakeRawClient)
        val authenticator = NetworkModule.createTokenAuthenticator(
            serverPreferencesManager,
            authPreferencesManager,
            manager
        )

        val failedRequest = Request.Builder()
            .url("https://truyenrpg.duckdns.org/api/v1/rpg/sessions")
            .header("Authorization", "Bearer expired_access_token")
            .build()

        val retryRequest = authenticator.authenticate(null, jsonResponse(failedRequest, 401, "{}"))

        assertNull(retryRequest)
        assertTrue(authPreferencesManager.authStateFlow.value is AuthState.Unauthenticated)
        assertNull(authPreferencesManager.getAuthToken())
        val expiredEvent = withTimeoutOrNull(500) { authPreferencesManager.sessionExpiredEvents.first() }
        assertNotNull("Phải phát sự kiện phiên hết hạn để điều hướng về màn đăng nhập", expiredEvent)
    }

    /**
     * Nếu đã retry 1 lần sau khi refresh mà backend vẫn trả 401, phải dừng retry, xóa phiên và phát sự kiện hết phiên.
     */
    @Test
    fun testAuthenticatorStopsAfterSingleRetryAndNotifiesSessionExpired() = runBlocking {
        authPreferencesManager.saveSession(
            user = User(id = "u1", email = "ban@example.com", displayName = "Ban"),
            accessToken = "still_rejected_token",
            refreshToken = "refresh_1",
            expiresAt = 1999999999L
        )

        val fakeRawClient = OkHttpClient.Builder().build()
        val manager = TokenRefreshManager(authPreferencesManager, serverPreferencesManager, gson, fakeRawClient)
        val authenticator = NetworkModule.createTokenAuthenticator(
            serverPreferencesManager,
            authPreferencesManager,
            manager
        )

        val firstRequest = Request.Builder()
            .url("https://truyenrpg.duckdns.org/api/v1/rpg/sessions")
            .header("Authorization", "Bearer old_token")
            .build()
        val secondRequest = Request.Builder()
            .url("https://truyenrpg.duckdns.org/api/v1/rpg/sessions")
            .header("Authorization", "Bearer still_rejected_token")
            .build()
        val firstResponse = Response.Builder()
            .request(firstRequest)
            .protocol(Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .build()
        val secondResponse = Response.Builder()
            .request(secondRequest)
            .protocol(Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .body("{}".toResponseBody("application/json".toMediaType()))
            .priorResponse(firstResponse)
            .build()

        val retryRequest = authenticator.authenticate(null, secondResponse)

        assertNull(retryRequest)
        assertTrue(authPreferencesManager.authStateFlow.value is AuthState.Unauthenticated)
        val expiredEvent = withTimeoutOrNull(500) { authPreferencesManager.sessionExpiredEvents.first() }
        assertNotNull(expiredEvent)
    }

    /**
     * Lỗi mạng tạm thời (IOException) trong lúc refresh KHÔNG được xóa phiên đã lưu của người dùng.
     */
    @Test
    fun testTransientNetworkErrorDoesNotClearSession() = runBlocking {
        authPreferencesManager.saveSession(
            user = User(id = "u1", email = "ban@example.com", displayName = "Ban"),
            accessToken = "access_token_1",
            refreshToken = "refresh_1",
            expiresAt = 1L
        )

        val fakeRawClient = OkHttpClient.Builder()
            .addInterceptor { throw IOException("No internet") }
            .build()

        val manager = TokenRefreshManager(authPreferencesManager, serverPreferencesManager, gson, fakeRawClient)
        val authenticator = NetworkModule.createTokenAuthenticator(
            serverPreferencesManager,
            authPreferencesManager,
            manager
        )

        val failedRequest = Request.Builder()
            .url("https://truyenrpg.duckdns.org/api/v1/rpg/sessions")
            .header("Authorization", "Bearer access_token_1")
            .build()

        val retryRequest = authenticator.authenticate(null, jsonResponse(failedRequest, 401, "{}"))

        assertNull(retryRequest)
        assertTrue(authPreferencesManager.authStateFlow.value is AuthState.Authenticated)
        assertEquals("access_token_1", authPreferencesManager.getAuthToken())
    }

    /**
     * Auth interceptor chỉ được gắn Bearer token cho request đến đúng origin backend hiện tại,
     * không rò rỉ sang domain bên ngoài hay `/api/auth/config`.
     */
    @Test
    fun testBackendAuthInterceptorOnlyAttachesTokenToConfiguredBackend() {
        authPreferencesManager.saveSession(
            user = User(id = "u1", email = "ban@example.com", displayName = "Ban"),
            accessToken = "secret_jwt_token",
            refreshToken = "refresh_1",
            expiresAt = 1999999999L
        )
        val manager = TokenRefreshManager(authPreferencesManager, serverPreferencesManager, gson, OkHttpClient())
        val interceptor = NetworkModule.createBackendAuthInterceptor(
            serverPreferencesManager = serverPreferencesManager,
            authPreferencesManager = authPreferencesManager,
            tokenRefreshManager = manager,
            includeBookBibleHeaders = false
        )

        val backendReq = executeInterceptor(interceptor, "https://truyenrpg.duckdns.org/api/v1/rpg/sessions")
        assertEquals("Bearer secret_jwt_token", backendReq.header("Authorization"))

        val authConfigReq = executeInterceptor(interceptor, "https://truyenrpg.duckdns.org/api/auth/config")
        assertNull(authConfigReq.header("Authorization"))

        val externalImageReq = executeInterceptor(interceptor, "https://cdn.external.example/cover.jpg")
        assertNull(externalImageReq.header("Authorization"))
    }

    private fun executeInterceptor(interceptor: Interceptor, url: String): Request {
        val original = Request.Builder().url(url).build()
        lateinit var captured: Request
        val chain = object : Interceptor.Chain {
            override fun request(): Request = original
            override fun proceed(request: Request): Response {
                captured = request
                return jsonResponse(request, 200, "{}")
            }
            override fun connection(): Connection? = null
            override fun call(): Call = throw UnsupportedOperationException()
            override fun connectTimeoutMillis(): Int = 1000
            override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
            override fun readTimeoutMillis(): Int = 1000
            override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
            override fun writeTimeoutMillis(): Int = 1000
            override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        }
        interceptor.intercept(chain)
        return captured
    }

    private fun jsonResponse(request: Request, code: Int, json: String): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(json.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun sessionJson(accessToken: String, refreshToken: String): String =
        """{"access_token":"$accessToken","token_type":"bearer","expires_in":3600,"expires_at":1999999999,"refresh_token":"$refreshToken","user":{"id":"u1","email":"ban@example.com","user_metadata":{"full_name":"Ban"}}}"""

    private fun requestBodyText(request: Request): String {
        val buffer = Buffer()
        request.body?.writeTo(buffer)
        return buffer.readUtf8()
    }
}
