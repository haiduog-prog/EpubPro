package com.epubpro.core.storage.network

import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Url

/**
 * Retrofit Service Interface cho nhóm endpoint xác thực tự quản của backend EpubPro (`/api/auth/...`).
 *
 * Mọi hàm nhận URL tuyệt đối (`{origin}/api/auth/...`) kèm header bỏ qua rewrite URL động, để path không bị
 * chèn thêm `/v1/`. Interceptor không tự gắn Bearer cho `/api/auth/`; việc làm mới token chạy riêng trong
 * [TokenRefreshManager].
 */
interface BackendAuthApiService {

    /**
     * Lấy cấu hình xác thực từ Backend API qua URL trực tiếp (ví dụ: `https://truyenrpg.duckdns.org/api/auth/config`).
     *
     * @param url URL tuyệt đối của endpoint config.
     * @param skipDynamic Header nội bộ để [DynamicBaseUrlInterceptor] giữ nguyên URL.
     * @return [AuthConfigDto] của server.
     */
    @GET
    suspend fun getAuthConfigFromUrl(
        @Url url: String,
        @Header(DynamicBaseUrlInterceptor.SKIP_DYNAMIC_BASE_URL_HEADER) skipDynamic: String = "true"
    ): AuthConfigDto

    /**
     * Đăng nhập bằng email và mật khẩu (`POST {origin}/api/auth/login`).
     *
     * @param url URL tuyệt đối của endpoint login.
     * @param body Email và mật khẩu.
     * @param skipDynamic Header nội bộ để [DynamicBaseUrlInterceptor] giữ nguyên URL.
     * @return Phiên đăng nhập mới.
     * @throws retrofit2.HttpException Khi server trả `401` (sai thông tin/khóa), `429` (quá số lần) hoặc `503`.
     */
    @POST
    suspend fun login(
        @Url url: String,
        @Body body: AuthLoginRequestDto,
        @Header(DynamicBaseUrlInterceptor.SKIP_DYNAMIC_BASE_URL_HEADER) skipDynamic: String = "true"
    ): AuthSessionResponseDto

    /**
     * Thu hồi refresh token của thiết bị (`POST {origin}/api/auth/logout`, server trả `204`).
     *
     * @param url URL tuyệt đối của endpoint logout.
     * @param body Refresh token cần thu hồi.
     * @param skipDynamic Header nội bộ để [DynamicBaseUrlInterceptor] giữ nguyên URL.
     * @return Response thô; người gọi không cần đọc body.
     */
    @POST
    suspend fun logout(
        @Url url: String,
        @Body body: AuthRefreshTokenRequestDto,
        @Header(DynamicBaseUrlInterceptor.SKIP_DYNAMIC_BASE_URL_HEADER) skipDynamic: String = "true"
    ): Response<ResponseBody>
}
