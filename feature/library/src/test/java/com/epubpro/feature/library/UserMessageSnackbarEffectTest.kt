package com.epubpro.feature.library

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.epubpro.core.designsystem.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Kiểm tra [UserMessageSnackbarEffect] với đúng loại hàng thông báo mà các ViewModel của Thư viện dùng. */
@RunWith(RobolectricTestRunner::class)
class UserMessageSnackbarEffectTest {

    @get:Rule
    val compose = createComposeRule()

    /** Vòng đời điều khiển bằng tay, thay cho Activity xoay màn hoặc ra nền. */
    private class FakeOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private val channel = Channel<UserMessage>(Channel.BUFFERED)
    private val received = mutableListOf<UserMessage>()
    private val events = channel.receiveAsFlow().onEach { received += it }

    private var owner by mutableStateOf(FakeOwner())
    private var host by mutableStateOf(SnackbarHostState())
    private var isAttached by mutableStateOf(true)
    private var tick by mutableStateOf(0)

    private val first = UserMessage(R.string.bookmark_deleted)
    private val second = UserMessage(R.string.highlight_note_format, listOf("Đường về 100%"))

    /**
     * Mở một màn chỉ có thông báo.
     *
     * @param state Vòng đời ban đầu của màn.
     */
    private fun show(state: Lifecycle.State = Lifecycle.State.STARTED) {
        moveTo(state)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Text("$tick")
                if (isAttached) UserMessageSnackbarEffect(events, host)
                SnackbarHost(host)
            }
        }
        compose.waitForIdle()
    }

    /**
     * Đổi vòng đời của màn đang mở.
     *
     * @param state Trạng thái mới.
     */
    private fun moveTo(state: Lifecycle.State) = compose.runOnUiThread { owner.lifecycle.currentState = state }

    /**
     * Gửi thông báo như ViewModel gửi.
     *
     * @param messages Các thông báo, theo thứ tự.
     */
    private fun send(vararg messages: UserMessage) {
        messages.forEach { assertTrue(channel.trySend(it).isSuccess) }
        compose.waitForIdle()
    }

    /** Tắt thông báo đang hiện như khi hết giờ. */
    private fun dismiss() {
        compose.runOnIdle { host.currentSnackbarData!!.dismiss() }
        compose.waitForIdle()
    }

    /** @return Chữ của thông báo đang hiện, hoặc `null`. */
    private fun shown(): String? = compose.runOnIdle { host.currentSnackbarData?.visuals?.message }

    /**
     * @param message Thông báo.
     * @return Chữ mà người dùng phải thấy.
     */
    private fun textOf(message: UserMessage): String = RuntimeEnvironment.getApplication().getString(message.textRes, *message.formatArgs.toTypedArray())

    /** Thông báo sau đợi thông báo trước tắt; tham số được điền đúng; hai thông báo giống nhau vẫn hiện đủ hai lần. */
    @Test
    fun messagesAppearOneAfterAnother() {
        show()
        send(first, second, second)
        assertEquals(textOf(first), shown())
        assertEquals(listOf(first), received)

        dismiss()
        assertTrue(textOf(second).contains("Đường về 100%"))
        assertEquals(textOf(second), shown())
        dismiss()
        assertEquals(textOf(second), shown())
        dismiss()

        assertNull(shown())
        assertEquals(listOf(first, second, second), received)
    }

    /** Vẽ lại màn không được nhận lại hay hiện lại thông báo. */
    @Test
    fun recompositionDoesNotRepeatAMessage() {
        show()
        send(first)
        repeat(3) { compose.runOnIdle { tick++ } }
        assertEquals(textOf(first), shown())

        dismiss()
        assertNull(shown())
        assertEquals(listOf(first), received)
    }

    /** Thông báo gửi lúc màn ở nền phải đợi, và hiện đúng một lần khi màn quay lại. */
    @Test
    fun messageSentInBackgroundWaitsForTheScreen() {
        show(Lifecycle.State.CREATED)
        send(first)
        assertNull(shown())
        assertEquals(emptyList<UserMessage>(), received)

        moveTo(Lifecycle.State.STARTED)
        assertEquals(textOf(first), shown())
        dismiss()

        moveTo(Lifecycle.State.CREATED)
        moveTo(Lifecycle.State.STARTED)
        assertNull(shown())
        assertEquals(listOf(first), received)
    }

    /** Xoay màn: Activity và nơi hiện thông báo đều mới, cái đã hiện không lặp lại, cái còn đợi không mất. */
    @Test
    fun rotationKeepsWaitingMessagesOnly() {
        show()
        send(first, second)
        assertEquals(textOf(first), shown())

        moveTo(Lifecycle.State.CREATED)
        compose.runOnIdle {
            owner = FakeOwner().apply { lifecycle.currentState = Lifecycle.State.STARTED }
            host = SnackbarHostState()
        }

        assertEquals(textOf(second), shown())
        dismiss()
        assertNull(shown())
        assertEquals(listOf(first, second), received)
    }

    /** Rời màn rồi quay lại chỉ có một nơi nhận, thông báo gửi lúc vắng mặt hiện một lần. */
    @Test
    fun leavingAndReturningLeavesASingleCollector() {
        show()
        compose.runOnIdle { isAttached = false }
        compose.waitForIdle()
        send(first)
        assertEquals(emptyList<UserMessage>(), received)

        compose.runOnIdle { isAttached = true }
        assertEquals(textOf(first), shown())
        dismiss()

        assertNull(shown())
        assertEquals(listOf(first), received)
    }

    /** Snackbar có nút của màn dùng chung nơi hiện vẫn trả kết quả riêng. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun hostStillServesSnackbarsWithAction() {
        show()
        val scope = CoroutineScope(Dispatchers.Main)
        val result = scope.async { host.showSnackbar("a", "b") }
        compose.waitForIdle()

        compose.runOnIdle { host.currentSnackbarData!!.performAction() }
        compose.waitForIdle()

        assertEquals(SnackbarResult.ActionPerformed, result.getCompleted())
        assertEquals(emptyList<UserMessage>(), received)
        scope.cancel()
    }
}
