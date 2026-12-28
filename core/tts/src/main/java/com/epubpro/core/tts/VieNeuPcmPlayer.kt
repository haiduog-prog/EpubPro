package com.epubpro.core.tts

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

/**
 * Bộ phát PCM float32 mono 24 kHz dùng chung cho streaming đọc sách và nghe thử trong Cài đặt.
 *
 * Giữ một [AudioTrack] mở liên tục qua các chunk/câu để đọc nối tiếp không khựng tiếng,
 * đồng thời theo dõi `playbackHeadPosition` để đồng bộ highlight đúng thời điểm âm thanh kết thúc.
 *
 * @property sampleRate Tần số lấy mẫu đầu ra (Hz), mặc định 24.000 Hz.
 * @property bufferMs Độ dài đệm [AudioTrack] tính bằng mili-giây (tối thiểu bằng đệm nhỏ nhất của phần cứng), mặc định 1.000 ms.
 * @property audioManager Dịch vụ hệ thống quản lý AudioFocus (chỉ truyền khi phát độc lập như preview).
 * @property onAudioFocusLost Callback gọi khi bị mất AudioFocus tạm thời hoặc vĩnh viễn.
 */
open class VieNeuPcmPlayer(
    private val sampleRate: Int = VieNeuNanoEngine.SAMPLE_RATE,
    private val bufferMs: Int = 1_000,
    private val audioManager: AudioManager? = null,
    private val onAudioFocusLost: (() -> Unit)? = null,
) : Closeable {
    private val trackLock = Any()
    private val epoch = AtomicLong(0L)

    private var track: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null
    private var totalFramesWritten: Long = 0L

    private val audioAttributes: AudioAttributes by lazy(LazyThreadSafetyMode.PUBLICATION) {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private val focusChangeListener: AudioManager.OnAudioFocusChangeListener by lazy(LazyThreadSafetyMode.PUBLICATION) {
        AudioManager.OnAudioFocusChangeListener { focusChange ->
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                -> onAudioFocusLost?.invoke()
            }
        }
    }

    /**
     * Trả về epoch hiện tại để phát hiện chính xác việc [pauseAndFlush] giữa các lần ghi buffer.
     *
     * @return Giá trị bộ đếm epoch hiện tại.
     */
    fun currentEpoch(): Long = epoch.get()

    /**
     * Trả về tổng số frame đã ghi vào [AudioTrack] từ lúc mở phiên phát hiện tại.
     *
     * @return Số frame PCM đã ghi thành công.
     */
    fun currentFramesWritten(): Long = synchronized(trackLock) { totalFramesWritten }

    /**
     * Đảm bảo [AudioTrack] ở trạng thái sẵn sàng phát và trả về epoch hiện hành.
     *
     * @return Giá trị epoch gắn với [AudioTrack] đang hoạt động.
     * @throws IllegalStateException Nếu phần cứng không hỗ trợ PCM float 24 kHz hoặc khởi tạo thất bại.
     */
    open fun ensureStarted(): Long = synchronized(trackLock) {
        val current = track
        if (current != null && current.state == AudioTrack.STATE_INITIALIZED) {
            // Câu mới lại chờ đầy đệm nếu bị hụt tiếng, để máy tổng hợp chậm không phát vụn.
            setStartThresholdLocked(current, current.bufferSizeInFrames)
            if (current.playState != AudioTrack.PLAYSTATE_PLAYING) {
                current.play()
            }
            return@synchronized epoch.get()
        }

        releaseTrackLocked()
        totalFramesWritten = 0L

        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT,
        )
        check(minBytes > 0) { "Thiết bị không hỗ trợ PCM float $sampleRate Hz (code=$minBytes)" }

        val bufferBytes = max(minBytes.toLong(), sampleRate.toLong() * Float.SIZE_BYTES * bufferMs / 1_000L).toInt()
        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val created = AudioTrack.Builder()
            .setAudioAttributes(audioAttributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        if (created.state != AudioTrack.STATE_INITIALIZED) {
            created.release()
            throw IllegalStateException("Không thể khởi tạo AudioTrack (state=${created.state})")
        }

        requestAudioFocusLocked()
        try {
            appliedSpeed = 1.0f
            if (speedControlled) applyPlaybackSpeedLocked(created)
            created.setVolume(gain)
            created.play()
        } catch (error: IllegalStateException) {
            // Track chưa được giữ lại nên phải tự đóng ở đây, và trả focus vừa xin.
            abandonAudioFocusLocked()
            releaseTrackQuietly(created)
            throw error
        }
        track = created
        epoch.incrementAndGet()
    }

    @Volatile
    private var gain: Float = 1.0f

    /**
     * Đặt độ to, áp dụng ngay cho track đang phát và mọi track tạo sau.
     *
     * @param gain Từ `0f` tới `1f`.
     */
    open fun setGain(gain: Float) {
        val clamped = gain.coerceIn(0f, 1f)
        synchronized(trackLock) {
            this.gain = clamped
            track?.setVolume(clamped)
        }
    }

    @Volatile
    private var playbackSpeed: Float = 1.0f

    /** `true` khi player từng được đặt tốc độ (VieNeu Turbo); player Nano giữ nguyên track mặc định. */
    @Volatile
    private var speedControlled: Boolean = false

    /** Tốc độ thực sự đang áp trên track hiện tại (1f nếu thiết bị không hỗ trợ time-stretch). */
    @Volatile
    private var appliedSpeed: Float = 1.0f

    /**
     * Đặt tốc độ phát bằng time-stretch của [AudioTrack] (giữ nguyên cao độ), dùng cho engine không có tham số
     * tốc độ khi tổng hợp (VieNeu Turbo). Áp dụng ngay cho track đang phát và mọi track tạo sau.
     *
     * @param speed Tốc độ phát (`0.5f..2.0f`).
     */
    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        if (!speedControlled && clamped == 1.0f) return
        speedControlled = true
        playbackSpeed = clamped
        synchronized(trackLock) { track?.let { applyPlaybackSpeedLocked(it) } }
    }

    /** Áp [playbackSpeed] cho [target]; thiết bị không hỗ trợ time-stretch thì giữ tốc độ gốc. */
    private fun applyPlaybackSpeedLocked(target: AudioTrack) {
        appliedSpeed = runCatching {
            target.playbackParams = android.media.PlaybackParams().setSpeed(playbackSpeed).setPitch(1.0f)
            playbackSpeed
        }.getOrDefault(1.0f)
    }

    /**
     * Ghi mảng mẫu PCM float32 vào [AudioTrack] theo từng khối vừa phải để có thể ngắt nhanh khi dừng.
     *
     * @param samples Mảng mẫu PCM float32 mono trong khoảng `[-1f, 1f]`.
     * @param expectedEpoch Epoch kỳ vọng lấy từ [ensureStarted].
     * @param isCancelled Hàm kiểm tra yêu cầu hủy giữa các lần ghi khối.
     * @return Tổng số frame đã ghi tính đến cuối mảng, hoặc `-1L` nếu bị ngắt/lỗi phần cứng.
     */
    open fun writeSamples(
        samples: FloatArray,
        expectedEpoch: Long = currentEpoch(),
        isCancelled: () -> Boolean = { false },
    ): Long {
        if (samples.isEmpty()) return currentFramesWritten()
        var offset = 0
        while (offset < samples.size && !isCancelled() && epoch.get() == expectedEpoch) {
            val activeTrack = synchronized(trackLock) {
                if (epoch.get() == expectedEpoch) track else null
            } ?: return -1L

            val sliceCount = min(WRITE_SLICE_SAMPLES, samples.size - offset)
            val written = try {
                activeTrack.write(samples, offset, sliceCount, AudioTrack.WRITE_BLOCKING)
            } catch (_: IllegalStateException) {
                return -1L
            }
            if (written <= 0) {
                synchronized(trackLock) {
                    if (epoch.get() == expectedEpoch) {
                        epoch.incrementAndGet()
                        releaseTrackLocked()
                    }
                }
                return -1L
            }
            offset += written
            synchronized(trackLock) {
                if (epoch.get() == expectedEpoch) {
                    totalFramesWritten += written.toLong()
                }
            }
        }
        return if (epoch.get() == expectedEpoch && !isCancelled()) currentFramesWritten() else -1L
    }

    /**
     * Chèn [sampleCount] mẫu im lặng vào luồng phát để tạo khoảng nghỉ câu/đoạn hoặc đệm cuối câu.
     *
     * @param sampleCount Số mẫu bằng `0f` cần ghi thêm.
     * @param expectedEpoch Epoch kỳ vọng lấy từ [ensureStarted].
     * @param isCancelled Hàm kiểm tra yêu cầu hủy.
     * @return Tổng số frame đã ghi sau khi chèn im lặng, hoặc `-1L` nếu bị ngắt.
     */
    open fun writeSilence(
        sampleCount: Int,
        expectedEpoch: Long = currentEpoch(),
        isCancelled: () -> Boolean = { false },
    ): Long {
        if (sampleCount <= 0) return currentFramesWritten()
        lowerStartThreshold(expectedEpoch)
        val reusableZeroChunk = FloatArray(min(sampleCount, WRITE_SLICE_SAMPLES))
        var remaining = sampleCount
        while (remaining > 0 && !isCancelled() && epoch.get() == expectedEpoch) {
            val count = min(remaining, reusableZeroChunk.size)
            val slice = if (count == reusableZeroChunk.size) reusableZeroChunk else FloatArray(count)
            val writtenTotal = writeSamples(slice, expectedEpoch, isCancelled)
            if (writtenTotal < 0L) return -1L
            remaining -= count
        }
        return if (epoch.get() == expectedEpoch && !isCancelled()) currentFramesWritten() else -1L
    }

    /**
     * Cho phép phát ngay phần đã ghi mà không chờ đầy đệm.
     *
     * Mặc định [AudioTrack] chỉ phát khi đệm đã đầy, nên câu đầu ngắn hơn đệm (thường là tên chương) sẽ nằm im
     * và câu không bao giờ báo xong. Gọi khi lời đã ghi xong và sắp chèn im lặng; Android dưới 12 không có API này nên
     * [awaitFramePlayed] lấp đầy đệm thay thế.
     *
     * @param expectedEpoch Epoch của phiên phát đang ghi.
     */
    private fun lowerStartThreshold(expectedEpoch: Long) {
        synchronized(trackLock) {
            if (epoch.get() != expectedEpoch) return
            track?.let { setStartThresholdLocked(it, sampleRate / START_THRESHOLD_DIVISOR) }
        }
    }

    /**
     * Đặt số frame phải có trong đệm trước khi [target] bắt đầu phát; bỏ qua trên Android dưới 12.
     *
     * @param target Track đang mở.
     * @param frames Số frame cần có.
     */
    private fun setStartThresholdLocked(target: AudioTrack, frames: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching { target.setStartThresholdInFrames(frames) }
    }

    /**
     * Lấp phần đệm còn trống bằng im lặng để track chịu phát câu ngắn trên Android dưới 12.
     * Chỉ ghi vừa đúng chỗ trống nên không chặn; câu kế tiếp có thể chậm thêm tối đa bằng độ dài đệm.
     *
     * @param target Track đang chờ phát.
     * @param playedFrames Số frame đã phát.
     * @param expectedEpoch Epoch của phiên phát.
     * @param isCancelled Hàm kiểm tra yêu cầu hủy.
     */
    private fun fillBufferWithSilence(
        target: AudioTrack,
        playedFrames: Long,
        expectedEpoch: Long,
        isCancelled: () -> Boolean,
    ) {
        val free = target.bufferSizeInFrames - (currentFramesWritten() - playedFrames)
        if (free > 0) writeSilence(free.toInt(), expectedEpoch, isCancelled)
    }

    /**
     * Chờ phần cứng phát tới ít nhất [targetFrame] trước khi nhường sang chunk/câu kế tiếp.
     *
     * @param targetFrame Mốc số frame cuối lời thoại (không tính phần im lặng đệm cuối).
     * @param expectedEpoch Epoch kỳ vọng của phiên phát.
     * @param isCancelled Hàm kiểm tra yêu cầu hủy.
     * @return `true` nếu phát tới mốc [targetFrame], `false` nếu bị dừng/hủy hoặc stall phần cứng.
     */
    open suspend fun awaitFramePlayed(
        targetFrame: Long,
        expectedEpoch: Long = currentEpoch(),
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        if (targetFrame <= 0L) return true
        var lastPlayedFrames = -1L
        var lastProgressAtMs = System.currentTimeMillis()
        var absoluteDeadlineMs = -1L
        var needsFilledBuffer = Build.VERSION.SDK_INT < Build.VERSION_CODES.S

        while (!isCancelled() && epoch.get() == expectedEpoch && currentCoroutineContext().isActive) {
            val activeTrack = synchronized(trackLock) {
                if (epoch.get() == expectedEpoch) track else null
            } ?: return false

            val playedFrames = try {
                activeTrack.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            } catch (_: IllegalStateException) {
                return false
            }

            if (playedFrames >= targetFrame) return true

            val now = System.currentTimeMillis()
            if (absoluteDeadlineMs < 0L) {
                // Time-stretch làm frame phát chậm/nhanh theo tốc độ: hạn chờ phải chia cho tốc độ đang áp.
                val remainingMs = (((targetFrame - playedFrames).coerceAtLeast(0L) * 1_000L) / sampleRate /
                    appliedSpeed.coerceAtLeast(MIN_SPEED_FOR_DEADLINE)).toLong()
                absoluteDeadlineMs = now + remainingMs + DRAIN_SAFETY_MARGIN_MS
            }

            if (playedFrames > lastPlayedFrames) {
                lastPlayedFrames = playedFrames
                lastProgressAtMs = now
            } else if (now - lastProgressAtMs >= MAX_STALL_WAIT_MS) {
                return false
            } else if (needsFilledBuffer && now - lastProgressAtMs >= FILL_BUFFER_WAIT_MS) {
                needsFilledBuffer = false
                runCatching { fillBufferWithSilence(activeTrack, playedFrames, expectedEpoch, isCancelled) }
            }
            if (now >= absoluteDeadlineMs) return true

            delay(DRAIN_POLL_INTERVAL_MS)
        }
        return false
    }

    /**
     * Phát trọn vẹn một chunk có đồng bộ đầu/cuối và hỗ trợ chèn khoảng nghỉ trước lẫn im lặng đệm sau.
     *
     * @param samples Mảng mẫu PCM của phần lời nói.
     * @param prePauseSamples Số mẫu im lặng cần chèn trước [samples].
     * @param trailingSilenceSamples Số mẫu im lặng đệm thêm sau [samples] (không chờ phát hết khoảng này).
     * @param isCancelled Hàm kiểm tra yêu cầu hủy.
     * @param onSpeechStarted Callback gọi ngay trước khi bắt đầu đẩy mẫu lời nói vào [AudioTrack].
     * @return `true` nếu chunk phát hết lời thoại bình thường, `false` nếu bị ngắt/hủy.
     */
    suspend fun playChunkSynced(
        samples: FloatArray,
        prePauseSamples: Int = 0,
        trailingSilenceSamples: Int = 0,
        isCancelled: () -> Boolean = { false },
        onSpeechStarted: (() -> Unit)? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val activeEpoch = ensureStarted()
        if (prePauseSamples > 0 && writeSilence(prePauseSamples, activeEpoch, isCancelled) < 0L) {
            return@withContext false
        }
        onSpeechStarted?.invoke()
        val speechEndFrame = writeSamples(samples, activeEpoch, isCancelled)
        if (speechEndFrame < 0L) return@withContext false
        if (trailingSilenceSamples > 0 && writeSilence(trailingSilenceSamples, activeEpoch, isCancelled) < 0L) {
            return@withContext false
        }
        awaitFramePlayed(speechEndFrame, activeEpoch, isCancelled)
    }

    /**
     * Phát một đoạn mẫu ngắn độc lập (dùng cho nút Nghe thử trong Cài đặt) rồi tự giải phóng phần cứng.
     * Luôn thực thi trên [Dispatchers.IO] để `WRITE_BLOCKING` không bao giờ chặn Main Thread.
     *
     * @param samples Mảng mẫu PCM cần phát.
     * @param isCancelled Hàm kiểm tra yêu cầu hủy.
     */
    open suspend fun playOneShot(
        samples: FloatArray,
        isCancelled: () -> Boolean = { false },
    ) = withContext(Dispatchers.IO) {
        if (samples.isEmpty()) return@withContext
        pauseAndFlush()
        // Đã bị dừng thì không mở track, vì mở là lấy audio focus của sách đang nghe.
        if (isCancelled()) return@withContext
        try {
            val activeEpoch = ensureStarted()
            if (writeSamples(samples, activeEpoch, isCancelled) < 0L) return@withContext
            val targetFrame = writeSilence(sampleRate / 12, activeEpoch, isCancelled)
            if (targetFrame >= 0L) {
                awaitFramePlayed(targetFrame, activeEpoch, isCancelled)
            }
        } finally {
            pauseAndFlush()
        }
    }

    /**
     * Dừng phát ngay lập tức, xoá toàn bộ dữ liệu đang xếp hàng trong [AudioTrack] và giải phóng track.
     *
     * Tách tham chiếu [AudioTrack] và đánh thức `WRITE_BLOCKING` ngay tức thì trước khi vào `trackLock`
     * để luồng UI không bị chờ khi luồng ghi nền đang giữ lock hoặc giải phóng phần cứng.
     */
    open fun pauseAndFlush() {
        epoch.incrementAndGet()
        val trackToRelease = synchronized(trackLock) {
            val current = track
            track = null
            totalFramesWritten = 0L
            abandonAudioFocusLocked()
            current
        }
        releaseTrackQuietly(trackToRelease)
    }

    /**
     * Dừng phát và giải phóng tài nguyên phần cứng khi không dùng nữa.
     */
    override fun close() {
        pauseAndFlush()
    }

    /**
     * Xin AudioFocus tạm thời khi [audioManager] được cung cấp.
     */
    private fun requestAudioFocusLocked() {
        val manager = audioManager ?: return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(audioAttributes)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener(focusChangeListener)
            .build()
        manager.requestAudioFocus(request)
        focusRequest = request
    }

    /**
     * Trả lại AudioFocus đã xin trước đó (nếu còn).
     */
    private fun abandonAudioFocusLocked() {
        val request = focusRequest ?: return
        focusRequest = null
        audioManager?.abandonAudioFocusRequest(request)
    }

    /**
     * Giải phóng [AudioTrack] hiện tại dưới `trackLock`.
     */
    private fun releaseTrackLocked() {
        val current = track
        track = null
        totalFramesWritten = 0L
        abandonAudioFocusLocked()
        releaseTrackQuietly(current)
    }

    /**
     * Dừng, xả buffer và giải phóng [AudioTrack] an toàn ngoài `trackLock`.
     *
     * @param target Đối tượng [AudioTrack] cần đóng (có thể `null`).
     */
    private fun releaseTrackQuietly(target: AudioTrack?) {
        if (target == null) return
        try {
            target.pause()
            target.flush()
        } catch (_: IllegalStateException) {
        }
        try {
            target.stop()
        } catch (_: IllegalStateException) {
        }
        try {
            target.release()
        } catch (_: IllegalStateException) {
        }
    }

    companion object {
        private const val WRITE_SLICE_SAMPLES = 4_096
        /** Ngưỡng bắt đầu phát khi câu đã ghi xong: 1/20 giây. */
        private const val START_THRESHOLD_DIVISOR = 20
        private const val DRAIN_POLL_INTERVAL_MS = 15L
        private const val DRAIN_SAFETY_MARGIN_MS = 3_000L
        private const val FILL_BUFFER_WAIT_MS = 300L
        private const val MAX_STALL_WAIT_MS = 2_500L
        private const val MIN_SPEED_FOR_DEADLINE = 0.25f
    }
}
