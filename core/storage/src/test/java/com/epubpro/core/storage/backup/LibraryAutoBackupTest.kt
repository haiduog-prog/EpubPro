package com.epubpro.core.storage.backup

import android.net.Uri
import com.epubpro.core.storage.InMemoryPreferences
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

/** Kiểm thử tự sao lưu vào thư mục người dùng chọn. */
class LibraryAutoBackupTest {
    private val storage = FakeStorage()
    private val preferences = InMemoryPreferences()
    private val schedule = FakeSchedule()
    private var isArchiveBroken = false
    private val archive = mock<LibraryBackupArchive> {
        onBlocking { write(any(), any(), any(), any()) } doAnswer {
            if (isArchiveBroken) throw IOException()
            mock<LibraryBackup> { on { books } doReturn emptyList() }
        }
    }
    private val manager = LibraryBackupManager(
        archive = archive,
        preferences = preferences,
        documents = storage,
        scope = CoroutineScope(Dispatchers.Unconfined),
        clockMs = { 1_234L }
    )

    /**
     * Tạo bộ tự sao lưu trên cùng dữ liệu, như khi mở lại app.
     *
     * @return Bộ tự sao lưu.
     */
    private fun autoBackup() = LibraryAutoBackup(manager, preferences, storage, schedule) { 1_234L }

    @Test
    fun keepsTheTwoNewestCopiesAcrossRestarts() = runBlocking {
        autoBackup().enable(storage.uri("thu-muc"), includeFiles = true)
        assertTrue(autoBackup().run())
        assertTrue(autoBackup().run())

        assertEquals(listOf("thu-muc/2", "thu-muc/3"), storage.files)
        assertEquals(
            AutoBackupSettings("thu-muc", "Tên thu-muc", includeFiles = true, files = listOf("thu-muc/2", "thu-muc/3")),
            autoBackup().settings.value
        )
        assertEquals(setOf("thu-muc"), storage.keptFolders)
    }

    @Test
    fun aFailedRunKeepsOldCopiesAndIsReported() = runBlocking {
        val auto = autoBackup()
        auto.enable(storage.uri("a"), includeFiles = false)
        isArchiveBroken = true

        assertFalse(auto.run())
        assertEquals(listOf("a/1"), storage.files)
        assertTrue(auto.settings.value!!.hasFailed)

        isArchiveBroken = false
        assertTrue(auto.run())
        assertFalse(auto.settings.value!!.hasFailed)
    }

    @Test
    fun aFolderThatCannotBeWrittenIsNotTurnedOn() {
        val auto = autoBackup()
        isArchiveBroken = true
        auto.enable(storage.uri("a"), includeFiles = false)

        assertNull(auto.settings.value)
        assertTrue(storage.keptFolders.isEmpty())
        assertFalse(schedule.isRunning)

        isArchiveBroken = false
        auto.enable(storage.uri("a"), includeFiles = false)
        isArchiveBroken = true
        auto.enable(storage.uri("b"), includeFiles = false)

        assertEquals("a", auto.settings.value?.folder)
        assertEquals(setOf("a"), storage.keptFolders)
    }

    @Test
    fun changingFolderAndTurningOffLeaveExistingCopies() = runBlocking {
        val auto = autoBackup()
        auto.enable(storage.uri("a"), includeFiles = false)
        auto.enable(storage.uri("b"), includeFiles = false)

        assertEquals(listOf("a/1", "b/2"), storage.files)
        assertEquals(setOf("b"), storage.keptFolders)

        auto.disable()
        assertNull(autoBackup().settings.value)
        assertTrue(storage.keptFolders.isEmpty())
        assertFalse(schedule.isRunning)
        assertTrue(auto.run())
        assertEquals(2, storage.files.size)
    }

    @Test
    fun waitsWhileAnotherTaskIsRunning() = runBlocking {
        val auto = autoBackup()
        auto.enable(storage.uri("a"), includeFiles = false)

        val result = manager.runIfIdle { auto.run() }

        assertEquals(false, result)
        assertFalse(auto.settings.value!!.hasFailed)
    }

    /** Lịch chạy giả. */
    private class FakeSchedule : AutoBackupSchedule {
        var isRunning = false

        override fun start() {
            isRunning = true
        }

        override fun stop() {
            isRunning = false
        }
    }

    /** Các thư mục và file trong bộ nhớ. */
    private class FakeStorage : BackupDocuments, BackupFolders {
        val files = mutableListOf<String>()
        val keptFolders = mutableSetOf<String>()
        private var createdCount = 0

        /**
         * Tạo URI giả có chuỗi cho trước.
         *
         * @param value Chuỗi của URI.
         * @return URI giả.
         */
        fun uri(value: String): Uri = mock { on { toString() } doReturn value }

        override fun openOutput(uri: Uri): OutputStream = ByteArrayOutputStream()

        override fun openInput(uri: Uri): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun delete(uri: Uri) = delete(uri.toString())

        override fun keepAccess(folder: Uri) {
            keptFolders += folder.toString()
        }

        override fun releaseAccess(folder: String) {
            keptFolders -= folder
        }

        override fun nameOf(folder: Uri): String = "Tên $folder"

        override fun create(folder: String, name: String): Uri {
            createdCount++
            files += "$folder/$createdCount"
            return uri("$folder/$createdCount")
        }

        override fun delete(file: String) {
            files -= file
        }
    }
}
