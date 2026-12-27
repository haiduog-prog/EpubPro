package com.epubpro.core.storage.network

import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.model.ReadingParagraphAnchor
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.RemoteReadingProgress
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.epubpro.domain.repository.ReadingProgressPermanentRejectionException
import com.epubpro.domain.repository.ReadingProgressRemoteDataSource
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Triển khai [ReadingProgressRemoteDataSource] kết nối trực tiếp tới backend VPS qua Retrofit:
 * - `GET /api/v1/reader/me/state` để lấy toàn bộ tiến độ đọc (và lọc theo `novel_id` khi cần).
 * - `PUT /api/v1/reader/me/progress/{novel_id}` để cập nhật `chapter_index` (>= 1), `scroll_top` (>= 0)
 *   và mốc đoạn `paragraph_index`/`paragraph_offset` khi nguồn đọc tính được theo chuẩn web.
 *
 * Tự động phân loại lỗi 404/422 thành [ReadingProgressPermanentRejectionException] và đồng bộ ngược
 * danh sách `progress` trả về vào [OnlineReadingProgressRepository] khi bản trên server mới hơn.
 */
@Singleton
class RemoteReadingProgressDataSourceImpl @Inject constructor(
    private val readerStateApiService: ReaderStateApiService,
    private val onlineReadingProgressRepository: OnlineReadingProgressRepository
) : ReadingProgressRemoteDataSource {

    override val isConfigured: Boolean = true

    /** Đồng hồ của máy (epoch ms), thay được trong test. */
    internal var clockMs: () -> Long = System::currentTimeMillis

    override suspend fun pushProgress(payload: ReadingProgressSyncPayload): Result<Unit> {
        val novelId = payload.onlineNovelId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return Result.failure(
                ReadingProgressPermanentRejectionException(
                    httpCode = 422,
                    message = "Thiếu novel_id hợp lệ để cập nhật tiến độ đọc."
                )
            )
        if (payload.chapterNumber < 1 || payload.scrollTop < 0) {
            return Result.failure(
                ReadingProgressPermanentRejectionException(
                    httpCode = 422,
                    message = "Giá trị chapter_index (${payload.chapterNumber}) hoặc scroll_top (${payload.scrollTop}) không hợp lệ."
                )
            )
        }

        return try {
            val anchor = resolveOutgoingAnchor(payload)
            val localBeforePush = onlineReadingProgressRepository.getProgress(novelId)
            val response = readerStateApiService.updateReadingProgress(
                novelId = novelId,
                body = ReaderProgressUpdatePayloadDto(
                    chapterIndex = payload.chapterNumber,
                    scrollTop = payload.scrollTop,
                    paragraphIndex = anchor?.index,
                    paragraphOffset = anchor?.offset?.toDouble(),
                    ageSeconds = ageSeconds(payload.updatedAt, clockMs())
                )
            )
            // Người dùng đọc tiếp trong lúc chờ server: phản hồi chỉ là vị trí vừa gửi nhưng mang giờ server mới hơn,
            // gộp vào sẽ kéo lùi tiến độ trên máy.
            val movedDuringPush = onlineReadingProgressRepository.getProgress(novelId) != localBeforePush
            val remoteItems = response.progress.map(::mapProgressItem)
                .filterNot { movedDuringPush && it.onlineNovelId == novelId }
            mergeNewerRemoteItemsIntoLocalStore(remoteItems)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (e.code() == 404 || e.code() == 422) {
                Result.failure(
                    ReadingProgressPermanentRejectionException(
                        httpCode = e.code(),
                        message = "Backend từ chối cập nhật tiến độ cho $novelId (HTTP ${e.code()})."
                    )
                )
            } else {
                Result.failure(e)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun fetchProgress(onlineNovelId: String?): Result<List<RemoteReadingProgress>> {
        return try {
            val response = readerStateApiService.getReaderState()
            val allRemote = response.progress.map(::mapProgressItem)
            mergeNewerRemoteItemsIntoLocalStore(allRemote)
            val filtered = if (onlineNovelId.isNullOrBlank()) {
                allRemote
            } else {
                allRemote.filter { it.onlineNovelId == onlineNovelId }
            }
            Result.success(filtered)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Hợp nhất các bản tiến độ mới hơn từ server vào kho tiến độ đọc online cục bộ,
     * đảm bảo không bao giờ ghi đè bản cục bộ mới hơn bằng dữ liệu cũ từ server.
     */
    private suspend fun mergeNewerRemoteItemsIntoLocalStore(items: List<RemoteReadingProgress>) {
        for (item in items) {
            if (item.onlineNovelId.isBlank() || item.chapterNumber < 1) continue
            val existing = onlineReadingProgressRepository.getProgress(item.onlineNovelId)
            val shouldApply = existing == null ||
                (item.updatedAt > 0L && item.updatedAt > existing.updatedAt)
            if (!shouldApply) continue

            val sameChapter = existing != null && existing.chapterNumber == item.chapterNumber
            onlineReadingProgressRepository.saveProgress(
                OnlineReadingProgress(
                    novelId = item.onlineNovelId,
                    chapterNumber = item.chapterNumber,
                    scrollTop = item.scrollTop,
                    chapterProgress = if (sameChapter) existing?.chapterProgress ?: 0f else 0f,
                    totalChapters = existing?.totalChapters ?: 0,
                    anchorText = if (sameChapter) existing?.anchorText else null,
                    paragraphIndex = item.paragraphIndex,
                    paragraphOffset = item.paragraphOffset,
                    updatedAt = item.updatedAt
                )
            )
        }
    }

    private fun mapProgressItem(dto: ReaderProgressItemDto): RemoteReadingProgress {
        val anchor = ReadingParagraphAnchor.fromNullable(dto.paragraphIndex, dto.paragraphOffset?.toFloat())
        return RemoteReadingProgress(
            onlineNovelId = dto.novelId,
            chapterNumber = dto.chapterIndex.coerceAtLeast(1),
            scrollTop = dto.scrollTop.coerceAtLeast(0),
            chapterProgress = 0f,
            overallProgress = 0f,
            anchorText = null,
            paragraphIndex = anchor?.index,
            paragraphOffset = anchor?.offset,
            updatedAt = parseIsoTimestampToEpochMillis(dto.updatedAt),
            sourceApp = null
        )
    }

    companion object {
        /**
         * Chọn mốc đoạn để gửi kèm `PUT /me/progress`. Chỉ gửi khi payload có cả `paragraphIndex` lẫn
         * `paragraphOffset`: nguồn đọc chỉ có chỉ số đoạn theo DOM EPUB (không đếm như web) sẽ không gửi
         * để tránh ghi mốc sai lên server.
         *
         * @param payload Bản ghi tiến độ cần đẩy.
         * @return Mốc đoạn hợp lệ đã kẹp miền giá trị, hoặc `null` nếu không gửi mốc.
         */
        internal fun resolveOutgoingAnchor(payload: ReadingProgressSyncPayload): ReadingParagraphAnchor? {
            if (payload.paragraphOffset == null) return null
            return ReadingParagraphAnchor.fromNullable(payload.paragraphIndex, payload.paragraphOffset)
        }

        /**
         * Tính tuổi của một vị trí đọc để gửi kèm, kẹp trong khoảng server chấp nhận.
         *
         * @param updatedAt Lúc ghi vị trí (epoch ms); `0` hoặc âm nghĩa là không biết.
         * @param now Giờ hiện tại của máy (epoch ms).
         * @return Số giây đã trôi qua, hoặc `null` nếu không biết lúc ghi.
         */
        internal fun ageSeconds(updatedAt: Long, now: Long): Double? {
            if (updatedAt <= 0L) return null
            return ((now - updatedAt) / 1000.0).coerceIn(0.0, MAX_AGE_SECONDS)
        }

        /** Giới hạn trên của `age_seconds` phía server: 100 năm. */
        private const val MAX_AGE_SECONDS = 100.0 * 365 * 86_400

        /**
         * Phân tích chuỗi thời gian ISO-8601 từ backend (hỗ trợ hậu tố `Z`, offset `+00:00`,
         * phần thập phân microsecond hoặc chuỗi không có múi giờ mặc định UTC) sang epoch millis.
         *
         * @param raw Chuỗi ISO-8601 trả về từ server, có thể `null`.
         * @return Mốc thời gian UTC tính bằng milliseconds, hoặc `0L` nếu không phân tích được.
         */
        internal fun parseIsoTimestampToEpochMillis(raw: String?): Long {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
            runCatching { return Instant.parse(trimmed).toEpochMilli() }
            runCatching { return OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
            runCatching { return LocalDateTime.parse(trimmed).toInstant(ZoneOffset.UTC).toEpochMilli() }
            return 0L
        }
    }
}
