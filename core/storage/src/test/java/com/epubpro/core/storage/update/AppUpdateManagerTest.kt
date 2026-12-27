package com.epubpro.core.storage.update

import android.content.SharedPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub
import org.mockito.kotlin.whenever

/** Kiểm thử lúc nào hỏi máy chủ, lúc nào hiện hộp thoại và các bước tải. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdateManagerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val stored = mutableMapOf<String, Long>()
    private val preferences = mock<SharedPreferences>().also { prefs ->
        val editor = mock<SharedPreferences.Editor>()
        whenever(editor.putLong(any(), any())).doAnswer {
            stored[it.getArgument(0)] = it.getArgument(1)
            editor
        }
        whenever(prefs.edit()).thenReturn(editor)
        whenever(prefs.getLong(any(), any())).doAnswer { stored[it.getArgument(0)] ?: it.getArgument(1) }
    }
    private var now = 1_700_000_000_000L
    private var checks = 0
    private var latest: () -> AppUpdate? = { update(12) }
    private val repository = mock<AppUpdateRepository> {
        onBlocking { checkLatest() } doSuspendableAnswer { checks++; latest() }
    }

    /**
     * Bản mới mẫu.
     *
     * @param code Mã phiên bản.
     * @param required Máy chủ bắt buộc cập nhật.
     * @return Bản cập nhật.
     */
    private fun update(code: Long, required: Boolean = false) =
        AppUpdate(code, "1.0.$code", 10, "", "", "https://a/b.apk", required)

    /**
     * Tạo bộ quản lý như lúc vừa mở app; [stored] được giữ giữa các lần mở.
     *
     * @return Bộ quản lý mới.
     */
    private fun launch() = AppUpdateManager(repository, preferences, TestScope(UnconfinedTestDispatcher()), { now })

    @Test
    fun promptsAgainOnNextLaunchUntilUserAnswersThenWaitsOneDay() = runTest {
        launch().checkIfDue()
        val manager = launch()
        manager.checkIfDue()
        assertTrue(manager.promptVisible.value)
        assertEquals(2, checks)

        manager.remindLater()
        launch().checkIfDue()
        assertEquals(2, checks)

        now += 24 * 3_600_000L + 1
        val nextDay = launch()
        nextDay.checkIfDue()
        assertTrue(nextDay.promptVisible.value)
    }

    @Test
    fun skippedVersionIsSilentButManualCheckAndNewerVersionStillShow() = runTest {
        val manager = launch()
        manager.checkIfDue()
        manager.skipThisVersion()
        now += 25 * 3_600_000L

        val later = launch()
        later.checkIfDue()
        assertFalse(later.promptVisible.value)
        assertTrue(later.state.value is AppUpdateState.Available)
        later.checkNow()
        assertTrue(later.promptVisible.value)

        now += 25 * 3_600_000L
        latest = { update(13) }
        val newer = launch()
        newer.checkIfDue()
        assertTrue(newer.promptVisible.value)
    }

    @Test
    fun requiredUpdateIgnoresSkip() = runTest {
        launch().apply { checkIfDue(); skipThisVersion() }
        now += 25 * 3_600_000L
        latest = { update(12, required = true) }
        val manager = launch()
        manager.checkIfDue()
        assertTrue(manager.promptVisible.value)
    }

    @Test
    fun automaticFailureIsSilentAndRetriesAfterAnHourWhileManualFailureIsShown() = runTest {
        latest = { throw AppUpdateException(AppUpdateError.NETWORK, "mất mạng") }
        val manager = launch()
        manager.checkIfDue()
        assertEquals(AppUpdateState.Idle, manager.state.value)
        manager.checkIfDue()
        assertEquals(1, checks)
        now += 3_600_000L
        manager.checkIfDue()
        assertEquals(2, checks)

        manager.checkNow()
        assertEquals(AppUpdateState.CheckFailed(AppUpdateError.NETWORK), manager.state.value)
        assertFalse(manager.promptVisible.value)
    }

    @Test
    fun checksAgainWhenClockWasMovedBack() = runTest {
        latest = { null }
        launch().checkIfDue()
        now -= 400L * 24 * 3_600_000
        launch().checkIfDue()
        assertEquals(2, checks)
    }

    @Test
    fun downloadsOnceKeepsGoingWhenHiddenAndCanBeCancelled() = runTest {
        val apk = folder.newFile("a.apk")
        val gate = CompletableDeferred<Unit>()
        var downloads = 0
        repository.stub {
            onBlocking { download(any(), anyOrNull()) } doSuspendableAnswer {
                downloads++
                it.getArgument<(Int) -> Unit>(1)(40)
                gate.await()
                apk
            }
        }
        val manager = launch()
        manager.checkIfDue()
        manager.download()
        manager.download()
        manager.remindLater()
        assertEquals(1, downloads)
        assertEquals(AppUpdateState.Downloading(update(12), 40), manager.state.value)

        manager.cancelDownload()
        assertEquals(AppUpdateState.Available(update(12)), manager.state.value)
        assertNull(manager.fileToInstall())

        manager.download()
        gate.complete(Unit)
        assertEquals(apk, manager.fileToInstall())
        apk.delete()
        assertNull(manager.fileToInstall())
        assertEquals(AppUpdateState.Available(update(12)), manager.state.value)
    }

    @Test
    fun failedDownloadCanBeRetried() = runTest {
        var fail = true
        val apk = folder.newFile("b.apk")
        repository.stub {
            onBlocking { download(any(), anyOrNull()) } doSuspendableAnswer {
                if (fail) throw AppUpdateException(AppUpdateError.CORRUPTED, "sai mã") else apk
            }
        }
        val manager = launch()
        manager.checkIfDue()
        manager.download()
        assertEquals(AppUpdateState.DownloadFailed(update(12), AppUpdateError.CORRUPTED), manager.state.value)
        fail = false
        manager.download()
        assertEquals(AppUpdateState.Ready(update(12), apk), manager.state.value)
    }
}
