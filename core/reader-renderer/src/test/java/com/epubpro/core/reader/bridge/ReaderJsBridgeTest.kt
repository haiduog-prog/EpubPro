package com.epubpro.core.reader.bridge

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderJsBridgeTest {

    @Test
    fun layoutReadyForwardsLoadGeneration() {
        var receivedGeneration = -1
        val bridge = ReaderJsBridge(
            onCfiChangedListener = { _, _ -> },
            onPageTappedListener = {},
            onReaderLayoutReadyListener = { receivedGeneration = it }
        )

        bridge.onReaderLayoutReady(17)

        assertEquals(17, receivedGeneration)
    }


    /** Chạm vào đoạn đã tô phải báo đúng đoạn nào. */
    @Test
    fun highlightTapForwardsId() {
        var tappedId = ""
        val bridge = ReaderJsBridge(
            onCfiChangedListener = { _, _ -> },
            onPageTappedListener = {},
            onHighlightTappedListener = { tappedId = it }
        )

        bridge.onHighlightTapped("highlight-1")

        assertEquals("highlight-1", tappedId)
    }

    @Test
    fun autoScrollFinishedForwardsToListener() {
        var finishedCount = 0
        val bridge = ReaderJsBridge(
            onCfiChangedListener = { _, _ -> },
            onPageTappedListener = {},
            onAutoScrollFinishedListener = { finishedCount++ }
        )

        bridge.onAutoScrollFinished()

        assertEquals(1, finishedCount)
    }

    @Test
    fun prefetchCallbacksForwardToListeners() {
        var nextPrefetchCount = 0
        var previousPrefetchCount = 0
        val bridge = ReaderJsBridge(
            onCfiChangedListener = { _, _ -> },
            onPageTappedListener = {},
            onNextChapterPrefetchListener = { nextPrefetchCount++ },
            onPreviousChapterPrefetchListener = { previousPrefetchCount++ }
        )

        bridge.onNextChapterPrefetchRequested()
        bridge.onPreviousChapterPrefetchRequested()

        assertEquals(1, nextPrefetchCount)
        assertEquals(1, previousPrefetchCount)
    }

}
