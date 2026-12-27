package com.epubpro.core.storage.network

import com.epubpro.core.storage.AuthPreferencesManager
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import retrofit2.http.Body
import retrofit2.http.PUT
import retrofit2.http.Path
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Nội dung gửi của `PUT /api/v1/reader/me/reports/{report_id}`.
 *
 * @property novelId ID truyện trên máy chủ.
 * @property chapterIndex Số chương trên máy chủ, tính từ 1.
 * @property quote Chữ trích trong chương.
 * @property note Mô tả lỗi.
 * @property kind Loại góp ý theo cách chia của máy chủ.
 */
data class StoryReportDto(
    @SerializedName("novel_id") val novelId: String,
    @SerializedName("chapter_index") val chapterIndex: Int,
    @SerializedName("quote") val quote: String,
    @SerializedName("note") val note: String,
    @SerializedName("kind") val kind: String = "other"
)

/** API góp ý lỗi truyện cho người biên tập. */
interface StoryReportApi {
    /**
     * Gửi hoặc sửa một góp ý; gửi lại cùng mã không tạo bản thứ hai.
     *
     * @param reportId Mã do máy tạo (UUID).
     * @param body Nội dung.
     */
    @PUT("reader/me/reports/{report_id}")
    suspend fun saveReport(@Path("report_id") reportId: String, @Body body: StoryReportDto)
}

/**
 * Góp ý người đọc đã xem và đồng ý gửi.
 *
 * @property novelId ID truyện trên máy chủ.
 * @property chapterNumber Số chương trên máy chủ, tính từ 1.
 * @property quote Chữ trích.
 * @property note Mô tả lỗi.
 * @property issueKey Khóa của lỗi, gồm loại và nội dung chương, để cùng một lỗi không thành nhiều góp ý.
 */
data class StoryReport(
    val novelId: String,
    val chapterNumber: Int,
    val quote: String,
    val note: String,
    val issueKey: String
)

/** Kết quả gửi góp ý. */
enum class StoryReportResult {
    /** Máy chủ đã nhận. */
    SENT,

    /** Người biên tập đã xử lý góp ý này từ trước. */
    ALREADY_HANDLED,

    /** Chưa đăng nhập hoặc hết phiên. */
    NOT_LOGGED_IN,

    /** Lỗi mạng hoặc máy chủ. */
    FAILED
}

/**
 * Gửi góp ý lỗi truyện lên máy chủ bằng tài khoản đang đăng nhập.
 *
 * @param api API góp ý.
 * @param auth Phiên đăng nhập.
 */
@Singleton
class StoryReportSender @Inject constructor(
    private val api: StoryReportApi,
    private val auth: AuthPreferencesManager
) {
    /**
     * Gửi một góp ý.
     *
     * @param report Góp ý đã được người đọc xác nhận.
     * @return Kết quả; không ném lỗi ngoài hủy coroutine.
     */
    suspend fun send(report: StoryReport): StoryReportResult {
        val userId = auth.getSavedUser()?.id ?: return StoryReportResult.NOT_LOGGED_IN
        return try {
            api.saveReport(
                reportId(userId, report),
                StoryReportDto(report.novelId, report.chapterNumber, report.quote.take(MAX_TEXT), report.note.take(MAX_TEXT))
            )
            StoryReportResult.SENT
        } catch (error: CancellationException) {
            throw error
        } catch (error: HttpException) {
            when (error.code()) {
                409 -> StoryReportResult.ALREADY_HANDLED
                401, 403 -> StoryReportResult.NOT_LOGGED_IN
                else -> StoryReportResult.FAILED
            }
        } catch (_: Exception) {
            StoryReportResult.FAILED
        }
    }

    internal companion object {
        private const val MAX_TEXT = 2_000

        /**
         * Tạo mã cố định cho một lỗi, nên gửi lại hoặc gửi từ máy khác của cùng người thì vẫn là một góp ý.
         *
         * @param userId ID tài khoản, vì máy chủ không cho hai người dùng chung một mã.
         * @param report Góp ý.
         * @return UUID.
         */
        fun reportId(userId: String, report: StoryReport): String = UUID.nameUUIDFromBytes(
            listOf(userId, report.novelId, report.chapterNumber, report.issueKey).joinToString("\n").toByteArray()
        ).toString()
    }
}
