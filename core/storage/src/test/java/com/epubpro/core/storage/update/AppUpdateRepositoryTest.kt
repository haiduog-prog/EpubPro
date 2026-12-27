package com.epubpro.core.storage.update

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Kiểm thử hỏi bản mới và tải APK: chỉ nhận đúng file, đúng máy chủ, đúng chữ ký. */
class AppUpdateRepositoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val apk = ByteArray(200_000) { (it % 251).toByte() }
    private val sha256 = MessageDigest.getInstance("SHA-256").digest(apk).toHex()
    private val requests = mutableListOf<Request>()
    private var origin = "https://sach.example.com"
    private var respond: (Request) -> Pair<Int, ByteArray> = { 200 to apk }
    private var downloaded: ApkIdentity? = ApkIdentity("com.epubpro.app", 12, setOf("chu-ky"))

    private val inspector = object : ApkInspector(mock()) {
        override fun installed() = ApkIdentity("com.epubpro.app", 11, setOf("chu-ky"))
        override fun inspect(file: File) = downloaded
    }
    private val updatesDir by lazy { File(folder.root, "updates") }
    private val repository by lazy {
        val client = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                requests += chain.request()
                val (code, body) = respond(chain.request())
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                    .body(body.toResponseBody("application/octet-stream".toMediaType())).build()
            }
        ).build()
        AppUpdateRepository({ origin }, updatesDir, client, inspector)
    }

    /**
     * Dựng phản hồi JSON của máy chủ.
     *
     * @param code Mã phiên bản.
     * @param url Đường dẫn tải.
     * @param minimum Mã thấp nhất còn hỗ trợ.
     * @param packageName Tên gói.
     */
    private fun latest(
        code: Int = 12,
        url: String = "/api/app-updates/android/download/com.epubpro.app/a.apk",
        minimum: Int = 0,
        packageName: String = "com.epubpro.app"
    ) {
        val json = """{"package":"$packageName","version_code":$code,"version_name":"1.0.4","size":${apk.size},
            "min_supported_code":$minimum,"sha256":"${sha256.uppercase()}","changelog":"Sửa lỗi","apk_url":"$url"}"""
        respond = { if (it.url.encodedPath.endsWith("latest")) 200 to json.toByteArray() else 200 to apk }
    }

    /**
     * Chạy [block] và lấy lý do lỗi.
     *
     * @param block Việc phải báo lỗi.
     * @return Lý do lỗi.
     */
    private suspend fun failure(block: suspend () -> Unit): AppUpdateError {
        try {
            block()
        } catch (error: AppUpdateException) {
            return error.reason
        }
        fail("Phải báo lỗi")
        error("không tới đây")
    }

    /** Bản mới mẫu, khớp với [apk]. */
    private fun update() = AppUpdate(12, "1.0.4", apk.size.toLong(), sha256, "", "$origin/a.apk", false)

    @Test
    fun readsNewVersionAndResolvesDownloadUrl() = runTest {
        latest()
        val update = repository.checkLatest()!!

        assertEquals("https://sach.example.com/api/app-updates/android/download/com.epubpro.app/a.apk", update.apkUrl)
        assertEquals(sha256, update.sha256)
        assertFalse(update.isRequired)
        assertEquals("11", requests.single().url.queryParameter("current_version_code"))
        assertNull(requests.single().header("Authorization"))
    }

    @Test
    fun sameOrOlderVersionAndNothingPublishedAreNotUpdates() = runTest {
        latest(code = 11)
        assertNull(repository.checkLatest())
        latest(code = 10)
        assertNull(repository.checkLatest())
        respond = { 404 to ByteArray(0) }
        assertNull(repository.checkLatest())
    }

    @Test
    fun marksUpdateRequiredWhenInstalledVersionIsNoLongerSupported() = runTest {
        latest(minimum = 12)
        assertTrue(repository.checkLatest()!!.isRequired)
    }

    @Test
    fun rejectsOtherHostOtherPackageBadJsonAndServerError() = runTest {
        latest(url = "https://ke-xau.example.net/a.apk")
        assertEquals(AppUpdateError.SERVER, failure { repository.checkLatest() })
        latest(url = "http://sach.example.com/a.apk")
        assertEquals(AppUpdateError.SERVER, failure { repository.checkLatest() })
        latest(packageName = "com.khac")
        assertEquals(AppUpdateError.SERVER, failure { repository.checkLatest() })
        respond = { 200 to "<html>".toByteArray() }
        assertEquals(AppUpdateError.SERVER, failure { repository.checkLatest() })
        respond = { 503 to ByteArray(0) }
        assertEquals(AppUpdateError.SERVER, failure { repository.checkLatest() })
    }

    @Test
    fun refusesPlainHttpServer() = runTest {
        origin = "http://192.168.1.5:8000"
        assertEquals(AppUpdateError.SERVER, failure { repository.checkLatest() })
        assertTrue(requests.isEmpty())
    }

    @Test
    fun reportsNetworkLoss() = runTest {
        respond = { throw IOException("mất mạng") }
        assertEquals(AppUpdateError.NETWORK, failure { repository.checkLatest() })
        assertEquals(AppUpdateError.NETWORK, failure { repository.download(update()) })
    }

    @Test
    fun downloadsOnceThenReusesVerifiedFile() = runTest {
        updatesDir.mkdirs()
        File(updatesDir, "epubpro-11.apk").writeText("bản cũ")
        val percents = mutableListOf<Int>()

        val file = repository.download(update(), percents::add)

        assertTrue(file.readBytes().contentEquals(apk))
        assertEquals(100, percents.last())
        assertEquals(listOf(file), updatesDir.listFiles()!!.toList())
        assertEquals(file, repository.download(update()))
        assertEquals(1, requests.size)
    }

    @Test
    fun deletesFileWithWrongContentOrSize() = runTest {
        respond = { 200 to apk.copyOf().also { it[5] = 99 } }
        assertEquals(AppUpdateError.CORRUPTED, failure { repository.download(update()) })
        respond = { 200 to apk.copyOf(1000) }
        assertEquals(AppUpdateError.CORRUPTED, failure { repository.download(update()) })
        respond = { 200 to apk + apk }
        assertEquals(AppUpdateError.CORRUPTED, failure { repository.download(update()) })
        assertEquals(0, updatesDir.listFiles()!!.size)
    }

    @Test
    fun rejectsApkThatCannotUpgradeThisApp() = runTest {
        val good = downloaded!!
        listOf(
            null,
            good.copy(packageName = "com.khac"),
            good.copy(versionCode = 13),
            good.copy(signers = setOf("chu-ky-khac")),
            good.copy(signers = emptySet()),
            good.copy(runsOnThisDevice = false)
        ).forEach {
            downloaded = it
            assertEquals("$it", AppUpdateError.UNTRUSTED, failure { repository.download(update()) })
        }
        assertEquals(0, updatesDir.listFiles()!!.size)
    }

    @Test
    fun doesNotFollowErrorOrRedirectWhenDownloading() = runTest {
        respond = { 302 to ByteArray(0) }
        assertEquals(AppUpdateError.SERVER, failure { repository.download(update()) })
    }
}
