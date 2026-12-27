package com.epubpro.core.reader.tts.scene

import com.epubpro.domain.model.SceneMood
import com.epubpro.domain.model.TtsPlayerState

/** Giọng đọc đang ở đâu, theo góc nhìn của nhạc nền. */
internal sealed interface SceneVoice {
    /**
     * Đang có tiếng đọc.
     *
     * @property overdueAtMs Lúc câu này chắc chắn phải xong; qua lúc đó mà chưa sang câu khác thì coi là giọng đã
     *   treo, vì engine chỉ báo lúc bắt đầu và lúc xong câu.
     */
    data class Speaking(val overdueAtMs: Long) : SceneVoice

    /** Người nghe vẫn muốn nghe nhưng chưa có tiếng: chuẩn bị câu kế tiếp hoặc đang sang chương. */
    data object Pending : SceneVoice

    /**
     * Giọng đã dừng.
     *
     * @property fades `true` khi nhạc được nhỏ dần (hẹn giờ, hết sách, lỗi giọng), `false` khi phải cắt ngay.
     */
    data class Stopped(val fades: Boolean) : SceneVoice
}

/**
 * Quy trạng thái của `TtsService` về [SceneVoice].
 *
 * @param state Trạng thái phát.
 * @param chapterPlayWhenReady Ý định phát lúc đang sang chương; bấm dừng lúc đó chỉ đổi cờ này.
 * @param isPreviewing Đang nghe thử hoặc nghe "Trước đó có gì?".
 * @param fadesWhenIdle Phiên vừa đóng không phải do người nghe bấm dừng.
 * @param overdueAtMs Lúc câu đang đọc chắc chắn phải xong.
 * @return Trạng thái giọng cho nhạc nền.
 */
internal fun sceneVoiceOf(
    state: TtsPlayerState,
    chapterPlayWhenReady: Boolean,
    isPreviewing: Boolean,
    fadesWhenIdle: Boolean,
    overdueAtMs: Long
): SceneVoice = if (isPreviewing) {
    SceneVoice.Stopped(fades = false)
} else {
    when (state) {
        is TtsPlayerState.Playing -> SceneVoice.Speaking(overdueAtMs)
        is TtsPlayerState.Preparing -> SceneVoice.Pending
        TtsPlayerState.Loading ->
            if (chapterPlayWhenReady) SceneVoice.Pending else SceneVoice.Stopped(fades = false)
        is TtsPlayerState.Paused -> SceneVoice.Stopped(fades = false)
        is TtsPlayerState.Completed,
        is TtsPlayerState.Error -> SceneVoice.Stopped(fades = true)
        TtsPlayerState.Idle -> SceneVoice.Stopped(fades = fadesWhenIdle)
    }
}

/** Việc trình phát nhạc phải làm. */
internal sealed interface SceneMusicCommand {
    /**
     * Phát bài này; đang phát bài khác thì chuyển mờ dần.
     *
     * @property uri Địa chỉ file nhạc.
     */
    data class Play(val uri: String) : SceneMusicCommand

    /** Giữ nguyên. */
    data object Hold : SceneMusicCommand

    /** Nhỏ dần rồi tắt. */
    data object FadeOut : SceneMusicCommand

    /** Tắt ngay. */
    data object Cut : SceneMusicCommand
}

/**
 * Quyết định lúc nào phát, đổi và tắt nhạc nền. Không phụ thuộc Android; mọi lời gọi trên cùng một thread.
 */
internal class SceneMusicDirector {
    private var mood: SceneMood? = null
    private var uri: String? = null
    private var startedAtMs = 0L

    /** Lúc bắt đầu im; đang đọc thì là lúc câu quá hạn, nằm ở tương lai. */
    private var silentSinceMs: Long? = null

    /** Lúc cần gọi lại [decide] dù không có gì đổi (hết thời gian chờ tiếng đọc), `null` nếu không cần. */
    val recheckAtMs: Long? get() = silentSinceMs?.plus(MAX_SILENCE_MS)

    /**
     * Quyết định việc cần làm từ trạng thái hiện tại.
     *
     * @param enabled Đang bật nhạc nền.
     * @param voice Trạng thái giọng đọc.
     * @param scene Loại cảnh của đoạn đang đọc, `null` khi chương chưa được chấm.
     * @param tracks Địa chỉ file phát được của từng loại cảnh.
     * @param nowMs Thời điểm hiện tại, đồng hồ đơn điệu.
     * @return Lệnh cho trình phát.
     */
    fun decide(
        enabled: Boolean,
        voice: SceneVoice,
        scene: SceneMood?,
        tracks: Map<SceneMood, String>,
        nowMs: Long
    ): SceneMusicCommand = when {
        !enabled -> stopped(SceneMusicCommand.Cut)
        voice is SceneVoice.Stopped ->
            stopped(if (voice.fades) SceneMusicCommand.FadeOut else SceneMusicCommand.Cut)
        voice is SceneVoice.Speaking && nowMs < voice.overdueAtMs ->
            whileSpeaking(scene, tracks, nowMs).also {
                silentSinceMs = if (uri == null) null else voice.overdueAtMs
            }
        else -> whilePending(tracks, nowMs)
    }

    /**
     * Chưa có tiếng đọc: giữ nhạc tối đa [MAX_SILENCE_MS], không bắt đầu bài mới.
     *
     * @param tracks Địa chỉ file phát được của từng loại cảnh.
     * @param nowMs Thời điểm hiện tại.
     * @return Giữ, hoặc tắt khi chờ quá lâu hay bài đang phát không còn được chọn.
     */
    private fun whilePending(tracks: Map<SceneMood, String>, nowMs: Long): SceneMusicCommand {
        if (uri == null) return SceneMusicCommand.Hold
        val since = minOf(silentSinceMs ?: nowMs, nowMs)
        silentSinceMs = since
        return if (tracks[mood] != uri || nowMs - since >= MAX_SILENCE_MS) {
            stopped(SceneMusicCommand.FadeOut)
        } else {
            SceneMusicCommand.Hold
        }
    }

    /**
     * Đang đọc: bắt đầu nhạc, hoặc đổi bài khi cảnh đổi và bài hiện tại đã phát đủ lâu.
     *
     * @param scene Loại cảnh của đoạn đang đọc.
     * @param tracks Địa chỉ file phát được của từng loại cảnh.
     * @param nowMs Thời điểm hiện tại.
     * @return Lệnh cho trình phát.
     */
    private fun whileSpeaking(
        scene: SceneMood?,
        tracks: Map<SceneMood, String>,
        nowMs: Long
    ): SceneMusicCommand {
        val current = mood
        if (uri == null || current == null) {
            val first = scene?.let(tracks::get) ?: return SceneMusicCommand.Hold
            return start(scene, first, nowMs)
        }
        // Người dùng đổi hoặc bỏ file của bài đang phát: áp dụng ngay.
        val chosen = tracks[current]
        if (chosen != uri) {
            return if (chosen == null) stopped(SceneMusicCommand.FadeOut) else start(current, chosen, nowMs)
        }
        if (scene == null || scene == current || nowMs - startedAtMs < MIN_PLAY_MS) return SceneMusicCommand.Hold
        val next = tracks[scene] ?: return stopped(SceneMusicCommand.FadeOut)
        if (next == uri) {
            mood = scene
            return SceneMusicCommand.Hold
        }
        return start(scene, next, nowMs)
    }

    /**
     * Ghi nhận bài mới.
     *
     * @param scene Loại cảnh của bài.
     * @param track Địa chỉ file.
     * @param nowMs Thời điểm bắt đầu.
     * @return Lệnh phát.
     */
    private fun start(scene: SceneMood, track: String, nowMs: Long): SceneMusicCommand {
        mood = scene
        uri = track
        startedAtMs = nowMs
        return SceneMusicCommand.Play(track)
    }

    /**
     * Quên bài đang phát.
     *
     * @param command Cách tắt.
     * @return Chính [command].
     */
    private fun stopped(command: SceneMusicCommand): SceneMusicCommand {
        mood = null
        uri = null
        silentSinceMs = null
        return command
    }

    companion object {
        const val MAX_SILENCE_MS = 5_000L
        const val MIN_PLAY_MS = 60_000L
    }
}
