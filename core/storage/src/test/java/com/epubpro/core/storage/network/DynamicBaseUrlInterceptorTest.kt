package com.epubpro.core.storage.network

import com.epubpro.core.storage.ServerPreferencesManager
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import java.util.concurrent.TimeUnit

class DynamicBaseUrlInterceptorTest {

    @Test
    fun testInterceptReplacesBaseUrlAndPreservesPathAndQueryParams() {
        val serverPreferencesManager = mock(ServerPreferencesManager::class.java)
        `when`(serverPreferencesManager.getBaseUrl()).thenReturn("https://truyenrpg.duckdns.org/api/v1/")

        val interceptor = DynamicBaseUrlInterceptor(serverPreferencesManager)

        val originalRequest = Request.Builder()
            .url("http://10.0.2.2:8000/api/v1/library/novels/pham-nhan-tu-tien/chapters/1/content?version=translated")
            .build()

        var executedRequest: Request? = null

        val fakeChain = object : Interceptor.Chain {
            override fun request(): Request = originalRequest
            override fun proceed(request: Request): Response {
                executedRequest = request
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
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

        interceptor.intercept(fakeChain)

        val expectedUrl = "https://truyenrpg.duckdns.org/api/v1/library/novels/pham-nhan-tu-tien/chapters/1/content?version=translated"
        assertEquals(expectedUrl, executedRequest?.url.toString())
    }

    /**
     * Xác minh Base URL override chỉ áp dụng cho request hiện tại và không đọc cấu hình đã lưu.
     */
    @Test
    fun testInterceptUsesRequestOverrideWithoutLeakingHeader() {
        val serverPreferencesManager = mock(ServerPreferencesManager::class.java)
        val interceptor = DynamicBaseUrlInterceptor(serverPreferencesManager)
        val originalRequest = Request.Builder()
            .url("https://default.example/api/v1/library/novels")
            .header(
                DynamicBaseUrlInterceptor.BASE_URL_OVERRIDE_HEADER,
                "http://192.168.1.10:8000/api/v1/"
            )
            .build()
        var executedRequest: Request? = null
        val fakeChain = object : Interceptor.Chain {
            override fun request(): Request = originalRequest

            override fun proceed(request: Request): Response {
                executedRequest = request
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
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

        interceptor.intercept(fakeChain)

        assertEquals(
            "http://192.168.1.10:8000/api/v1/library/novels",
            executedRequest?.url.toString()
        )
        assertEquals(null, executedRequest?.header(DynamicBaseUrlInterceptor.BASE_URL_OVERRIDE_HEADER))
        org.mockito.Mockito.verifyNoInteractions(serverPreferencesManager)
    }

    /**
     * Xác minh request đánh dấu SKIP_DYNAMIC_BASE_URL_HEADER giữ nguyên tuyệt đối host/path
     * (ví dụ testServerConnection gọi `/api/auth/config` trên server ứng viên hoặc custom Supabase domain).
     */
    @Test
    fun testSkipHeaderPreservesExplicitAbsoluteUrl() {
        val serverPreferencesManager = mock(ServerPreferencesManager::class.java)
        `when`(serverPreferencesManager.getBaseUrl()).thenReturn("https://truyenrpg.duckdns.org/api/v1/")
        val interceptor = DynamicBaseUrlInterceptor(serverPreferencesManager)
        val originalRequest = Request.Builder()
            .url("https://staging.example.com/api/auth/config")
            .header(DynamicBaseUrlInterceptor.SKIP_DYNAMIC_BASE_URL_HEADER, "true")
            .build()

        var executedRequest: Request? = null
        val fakeChain = object : Interceptor.Chain {
            override fun request(): Request = originalRequest
            override fun proceed(request: Request): Response {
                executedRequest = request
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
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

        interceptor.intercept(fakeChain)

        assertEquals("https://staging.example.com/api/auth/config", executedRequest?.url.toString())
        assertEquals(null, executedRequest?.header(DynamicBaseUrlInterceptor.SKIP_DYNAMIC_BASE_URL_HEADER))
    }

    /**
     * Xác minh kiểm tra cùng origin backend chỉ trả true khi khớp scheme, host và port.
     */
    @Test
    fun testIsSameBackendOrigin() {
        assertTrue(
            DynamicBaseUrlInterceptor.isSameBackendOrigin(
                "https://truyenrpg.duckdns.org/api/v1/rpg/sessions".toHttpUrl(),
                "https://truyenrpg.duckdns.org/api/v1/"
            )
        )
        assertFalse(
            DynamicBaseUrlInterceptor.isSameBackendOrigin(
                "https://other-host.example/api/v1/rpg/sessions".toHttpUrl(),
                "https://truyenrpg.duckdns.org/api/v1/"
            )
        )
        assertFalse(
            DynamicBaseUrlInterceptor.isSameBackendOrigin(
                "http://truyenrpg.duckdns.org/api/v1/rpg/sessions".toHttpUrl(),
                "https://truyenrpg.duckdns.org/api/v1/"
            )
        )
    }
}
