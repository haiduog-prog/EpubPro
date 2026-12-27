package com.epubpro.core.reader.tts.scene

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Trình phát nhạc nền mà [SceneMusicController] điều khiển. */
internal interface SceneMusicOutput {
    /**
     * Phát lặp một file, chuyển mờ dần từ bài đang phát.
     *
     * @param uri Địa chỉ file.
     */
    fun play(uri: String)

    /** Nhỏ dần rồi tắt và giải phóng. */
    fun fadeOut()

    /** Tắt và giải phóng ngay. */
    fun cut()

    /**
     * Đặt âm lượng.
     *
     * @param percent Từ 0 đến 100.
     */
    fun setVolume(percent: Int)

    /**
     * Giảm nhạc theo giọng đọc khi sắp hết giờ hẹn.
     *
     * @param gain Từ `0f` tới `1f`, nhân với âm lượng đã đặt.
     */
    fun setSessionGain(gain: Float)

    /** Đóng trình phát; đang nhỏ dần thì tắt nốt rồi mới đóng. */
    fun release()
}

/**
 * [SceneMusicOutput] dùng [MediaPlayer]. Không xin audio focus: focus của giọng đọc đã bao cả app, xin thêm sẽ làm
 * sách tự tạm dừng. Nhiều nhất hai [MediaPlayer] cùng sống, và chỉ trong lúc chuyển bài. Scope riêng để việc nhỏ
 * dần không bị cắt khi service bị hủy. Chỉ gọi trên main thread. Không ghi log địa chỉ file.
 *
 * @param setSource Đặt loại âm thanh và nguồn cho trình phát; gọi trên [ioDispatcher], ném lỗi khi không mở được.
 * @param onReady Gọi khi file phát được.
 * @param onFailed Gọi khi file không mở hoặc không phát được.
 * @param newPlayer Tạo trình phát.
 * @param mainDispatcher Main thread, nơi mọi trạng thái được đổi.
 * @param ioDispatcher Luồng mở file.
 */
internal class SceneMusicPlayer(
    private val setSource: (player: MediaPlayer, uri: String) -> Unit,
    private val onReady: (uri: String) -> Unit,
    private val onFailed: (uri: String) -> Unit,
    private val newPlayer: () -> MediaPlayer = ::MediaPlayer,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : SceneMusicOutput {

    /**
     * Tạo trình phát đọc file qua `ContentResolver`.
     *
     * @param context Context của ứng dụng.
     * @param onReady Gọi khi file phát được.
     * @param onFailed Gọi khi file không mở hoặc không phát được.
     */
    constructor(context: Context, onReady: (uri: String) -> Unit, onFailed: (uri: String) -> Unit) : this(
        setSource = { player, uri ->
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setDataSource(context.applicationContext, Uri.parse(uri))
        },
        onReady = onReady,
        onFailed = onFailed
    )

    /** Một bài cùng mức mờ dần của nó (0 là im, 1 là đủ âm lượng đã đặt). */
    private class Deck(val uri: String) {
        var player: MediaPlayer? = null
        var isPlaying = false
        var level = 0f
        var openJob: Job? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private var incoming: Deck? = null
    private var outgoing: Deck? = null
    private var fadeJob: Job? = null
    private var gain = 0f
    private var sessionGain = 1f
    private var isReleased = false

    override fun play(uri: String) {
        if (isReleased || incoming?.uri == uri) return
        outgoing?.takeIf { it.uri == uri }?.let { revived ->
            // Bài đang nhỏ dần được gọi lại: cho to lại thay vì mở file lần nữa.
            outgoing = incoming?.takeIf { it.isPlaying }
            incoming?.takeIf { !it.isPlaying }?.let(::close)
            incoming = revived
            fade(FADE_MS)
            return
        }
        val previous = incoming
        if (previous != null) {
            if (previous.isPlaying) {
                outgoing?.let(::close)
                outgoing = previous
            } else {
                close(previous)
            }
        }
        val deck = Deck(uri)
        incoming = deck
        open(deck)
    }

    override fun fadeOut() {
        val deck = incoming
        // Bài mới mở lỗi giữa lúc chuyển bài có thể để lại bài cũ còn kêu mà không còn gì đang làm nó nhỏ đi.
        if (deck == null && (outgoing == null || fadeJob?.isActive == true)) return
        incoming = null
        if (deck != null) {
            if (deck.isPlaying) {
                outgoing?.let(::close)
                outgoing = deck
            } else {
                close(deck)
            }
        }
        fade(FADE_OUT_MS)
    }

    override fun cut() {
        fadeJob?.cancel()
        fadeJob = null
        incoming?.let(::close)
        outgoing?.let(::close)
        incoming = null
        outgoing = null
    }

    override fun setVolume(percent: Int) {
        gain = percent.coerceIn(0, 100) / 100f * MAX_GAIN
        incoming?.let(::applyVolume)
        outgoing?.let(::applyVolume)
    }

    override fun setSessionGain(gain: Float) {
        if (gain == sessionGain) return
        sessionGain = gain
        incoming?.let(::applyVolume)
        outgoing?.let(::applyVolume)
    }

    override fun release() {
        isReleased = true
        if (incoming == null && outgoing != null && fadeJob?.isActive == true) return
        cut()
        scope.cancel()
    }

    /**
     * Mở file ngoài main thread (nguồn có thể chậm, ví dụ file trên đám mây) rồi chuẩn bị phát.
     *
     * @param deck Bài cần mở.
     */
    private fun open(deck: Deck) {
        deck.openJob = scope.launch {
            var opened: MediaPlayer? = null
            try {
                // Không hủy giữa chừng để trình phát vừa tạo luôn được giải phóng ở `finally`.
                val result = withContext(NonCancellable + ioDispatcher) {
                    val player = newPlayer()
                    opened = player
                    runCatching { setSource(player, deck.uri) }
                }
                val player = opened ?: return@launch
                if (!isActive || incoming !== deck) return@launch
                if (result.isFailure) {
                    fail(deck, result.exceptionOrNull()?.javaClass?.simpleName)
                    return@launch
                }
                deck.player = player
                opened = null
                prepare(deck, player)
            } finally {
                opened?.release()
            }
        }
    }

    /**
     * Chuẩn bị bất đồng bộ, sẵn sàng thì phát lặp và chuyển mờ dần.
     *
     * @param deck Bài đang mở.
     * @param player Trình phát đã đặt nguồn.
     */
    private fun prepare(deck: Deck, player: MediaPlayer) {
        runCatching {
            player.setOnPreparedListener {
                if (incoming !== deck) return@setOnPreparedListener
                runCatching {
                    player.isLooping = true
                    applyVolume(deck)
                    player.start()
                }.onSuccess {
                    deck.isPlaying = true
                    onReady(deck.uri)
                    fade(FADE_MS)
                }.onFailure { fail(deck, it.javaClass.simpleName) }
            }
            player.setOnErrorListener { _, what, extra ->
                fail(deck, "$what/$extra")
                true
            }
            player.prepareAsync()
        }.onFailure { fail(deck, it.javaClass.simpleName) }
    }

    /**
     * Đóng bài lỗi và báo lại.
     *
     * @param deck Bài lỗi.
     * @param reason Loại lỗi để ghi log, không chứa địa chỉ file.
     */
    private fun fail(deck: Deck, reason: String?) {
        if (incoming !== deck && outgoing !== deck) return
        Log.w(TAG, "Không phát được nhạc nền: $reason")
        if (incoming === deck) incoming = null
        if (outgoing === deck) outgoing = null
        close(deck)
        onFailed(deck.uri)
    }

    /**
     * Đưa bài mới lên to dần và bài cũ nhỏ dần, giải phóng bài cũ khi đã im.
     *
     * @param durationMs Thời gian đi hết từ im đến đủ âm lượng.
     */
    private fun fade(durationMs: Long) {
        fadeJob?.cancel()
        fadeJob = scope.launch {
            val step = STEP_MS.toFloat() / durationMs
            while (true) {
                val rising = incoming?.takeIf { it.isPlaying }
                rising?.let {
                    it.level = (it.level + step).coerceAtMost(1f)
                    applyVolume(it)
                }
                outgoing?.let {
                    it.level = (it.level - step).coerceAtLeast(0f)
                    applyVolume(it)
                    if (it.level == 0f) {
                        close(it)
                        outgoing = null
                    }
                }
                if (outgoing == null && (rising == null || rising.level == 1f)) break
                delay(STEP_MS)
            }
            if (isReleased) scope.cancel()
        }
    }

    /**
     * Áp mức mờ dần và âm lượng đã đặt.
     *
     * @param deck Bài cần chỉnh.
     */
    private fun applyVolume(deck: Deck) {
        val volume = deck.level * gain * sessionGain
        runCatching { deck.player?.setVolume(volume, volume) }
    }

    /**
     * Dừng mở file và giải phóng trình phát.
     *
     * @param deck Bài cần đóng.
     */
    private fun close(deck: Deck) {
        deck.openJob?.cancel()
        runCatching { deck.player?.release() }
        deck.player = null
        deck.isPlaying = false
    }

    private companion object {
        const val TAG = "SceneMusicPlayer"

        /** Âm lượng 100% trong cài đặt chỉ bằng một nửa biên độ file, để nhạc luôn nhỏ hơn giọng đọc. */
        const val MAX_GAIN = 0.5f
        const val FADE_MS = 1_500L
        const val FADE_OUT_MS = 1_200L
        const val STEP_MS = 50L
    }
}
