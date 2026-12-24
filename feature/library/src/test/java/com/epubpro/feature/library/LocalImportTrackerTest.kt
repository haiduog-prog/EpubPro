package com.epubpro.feature.library

import androidx.work.WorkInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Kiểm thử [LocalImportTracker]: báo đúng cuốn vừa nhập dù danh sách của WorkManager không theo thứ tự thời gian. */
class LocalImportTrackerTest {

    private val tracker = LocalImportTracker()

    /**
     * Tạo thông tin tác vụ giả.
     *
     * @param id ID tác vụ.
     * @param state Trạng thái tác vụ.
     * @return [WorkInfo] với ID và trạng thái đã cho.
     */
    private fun work(id: UUID, state: WorkInfo.State) = WorkInfo(id, state, emptySet())

    @Test
    fun reportsOnlyTheImportThatJustFinishedWhateverTheListOrder() {
        val old = work(UUID.randomUUID(), WorkInfo.State.FAILED)
        val id = UUID.randomUUID()
        assertTrue(tracker.onWorkInfos(listOf(old)).finished.isEmpty())
        assertEquals(id, tracker.onWorkInfos(listOf(work(id, WorkInfo.State.RUNNING), old)).active?.id)

        val done = work(id, WorkInfo.State.SUCCEEDED)
        val update = tracker.onWorkInfos(listOf(done, old))

        assertNull(update.active)
        assertEquals(listOf(id), update.finished.map { it.id })
        assertTrue(tracker.onWorkInfos(listOf(old, done)).finished.isEmpty())
    }

    @Test
    fun reportsFinishedImportWhileAnotherIsStillRunning() {
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        tracker.onWorkInfos(listOf(work(first, WorkInfo.State.RUNNING), work(second, WorkInfo.State.ENQUEUED)))

        val update = tracker.onWorkInfos(
            listOf(work(second, WorkInfo.State.RUNNING), work(first, WorkInfo.State.SUCCEEDED))
        )

        assertEquals(second, update.active?.id)
        assertEquals(listOf(first), update.finished.map { it.id })
    }

    @Test
    fun reportsImportThatFinishedBeforeItWasTracked() {
        val id = UUID.randomUUID()
        assertTrue(tracker.onWorkInfos(listOf(work(id, WorkInfo.State.SUCCEEDED))).finished.isEmpty())

        assertEquals(listOf(id), tracker.track(id).finished.map { it.id })
    }

    @Test
    fun clearedImportsAreNotReported() {
        val id = UUID.randomUUID()
        tracker.onWorkInfos(listOf(work(id, WorkInfo.State.RUNNING)))
        tracker.clear()

        assertTrue(tracker.onWorkInfos(listOf(work(id, WorkInfo.State.CANCELLED))).finished.isEmpty())
    }
}
