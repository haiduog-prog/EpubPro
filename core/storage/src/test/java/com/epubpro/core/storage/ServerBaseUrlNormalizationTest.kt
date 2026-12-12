package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * Kiểm tra chuẩn hóa Base URL: thiếu scheme thì mặc định HTTPS, chỉ host cục bộ/LAN mới dùng HTTP,
 * và tự động chuyển đổi domain cũ sang `https://truyenrpg.duckdns.org/api/v1/`.
 */
class ServerBaseUrlNormalizationTest {

    /** Host công khai không có scheme phải dùng HTTPS để token không bị gửi dạng thô. */
    @Test
    fun publicHostWithoutSchemeDefaultsToHttps() {
        assertEquals(
            "https://truyenrpg.duckdns.org/api/v1/",
            normalizeServerBaseUrl("truyenrpg.duckdns.org/api/v1")
        )
        assertEquals("https://8.8.8.8:8000/", normalizeServerBaseUrl(" 8.8.8.8:8000 "))
    }

    /** Server phát triển trên máy/LAN thường không có chứng chỉ nên vẫn mặc định HTTP. */
    @Test
    fun localAndPrivateHostsWithoutSchemeDefaultToHttp() {
        assertEquals("http://10.0.2.2:8000/api/v1/", normalizeServerBaseUrl("10.0.2.2:8000/api/v1/"))
        assertEquals("http://127.0.0.1:8000/", normalizeServerBaseUrl("127.0.0.1:8000"))
        assertEquals("http://192.168.1.20:8000/", normalizeServerBaseUrl("192.168.1.20:8000"))
        assertEquals("http://localhost:8000/", normalizeServerBaseUrl("localhost:8000"))
        assertEquals("http://my-pc.local/", normalizeServerBaseUrl("my-pc.local"))
    }

    /** Scheme người dùng nhập rõ ràng được giữ nguyên, kể cả HTTP. */
    @Test
    fun explicitSchemeIsKept() {
        assertEquals("http://example.com/", normalizeServerBaseUrl("http://example.com"))
        assertEquals("https://10.0.2.2:8443/", normalizeServerBaseUrl("https://10.0.2.2:8443/"))
    }

    /** Chuỗi rỗng quay về server mặc định mới truyenrpg.duckdns.org. */
    @Test
    fun blankUsesDefaultBaseUrl() {
        assertEquals("https://truyenrpg.duckdns.org/api/v1/", ServerPreferencesManager.DEFAULT_BASE_URL)
        assertEquals(ServerPreferencesManager.DEFAULT_BASE_URL, normalizeServerBaseUrl("   "))
    }

    /** URL cũ từ Render trong SharedPreferences phải được tự động chuyển sang truyenrpg.duckdns.org. */
    @Test
    fun legacyRenderDomainMigratesToNewProductionDomain() {
        val stored = mutableMapOf<String, String?>(
            "server_base_url" to "https://epubbackend.onrender.com/api/v1/"
        )
        val mockContext: Context = mock()
        val mockPrefs: SharedPreferences = mock()
        val mockEditor: SharedPreferences.Editor = mock()

        whenever(mockContext.getSharedPreferences(any(), any())).thenReturn(mockPrefs)
        whenever(mockPrefs.getString(any(), anyOrNull())).thenAnswer { inv ->
            stored[inv.arguments[0] as String] ?: (inv.arguments[1] as? String)
        }
        whenever(mockPrefs.edit()).thenReturn(mockEditor)
        whenever(mockEditor.putString(any(), anyOrNull())).thenAnswer { inv ->
            stored[inv.arguments[0] as String] = inv.arguments[1] as? String
            mockEditor
        }

        val manager = ServerPreferencesManager(mockContext)
        assertEquals("https://truyenrpg.duckdns.org/api/v1/", manager.getBaseUrl())
        assertEquals("https://truyenrpg.duckdns.org", manager.getServerOrigin())
        assertEquals("https://truyenrpg.duckdns.org/api/v1/", stored["server_base_url"])
    }

    /** Ranh giới các dải IPv4 private không được nhận nhầm IP công khai. */
    @Test
    fun privateRangeBoundaries() {
        assertTrue(isLocalDevelopmentHost("172.16.0.1"))
        assertTrue(isLocalDevelopmentHost("172.31.255.255:80"))
        assertFalse(isLocalDevelopmentHost("172.32.0.1"))
        assertFalse(isLocalDevelopmentHost("192.169.0.1"))
        assertFalse(isLocalDevelopmentHost("10.example.com"))
        assertFalse(isLocalDevelopmentHost("localhost.evil.com"))
    }
}
