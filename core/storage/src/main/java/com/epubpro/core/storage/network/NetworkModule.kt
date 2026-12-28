package com.epubpro.core.storage.network

import com.epubpro.core.storage.AuthPreferencesManager
import com.epubpro.core.storage.BookSearchIndexerImpl
import com.epubpro.core.storage.BuildConfig
import com.epubpro.core.storage.OnlineReadingProgressStore
import com.epubpro.core.storage.ServerPreferencesManager
import com.epubpro.core.storage.bookbible.BookBibleRepositoryImpl
import com.epubpro.core.storage.sync.LibrarySyncApi
import com.epubpro.core.storage.sync.LibrarySyncManager
import com.epubpro.core.storage.sync.ReadHistorySharingImpl
import com.epubpro.domain.repository.AuthRepository
import com.epubpro.core.storage.offline.OfflineChapterKeeperImpl
import com.epubpro.domain.repository.BookBibleRepository
import com.epubpro.domain.repository.BookSearchIndexer
import com.epubpro.domain.repository.LibrarySyncCoordinator
import com.epubpro.domain.repository.OfflineChapterKeeper
import com.epubpro.domain.repository.OnlineNovelRepository
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.epubpro.domain.repository.ReadHistorySharing
import com.epubpro.domain.repository.ReadingProgressRemoteDataSource
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

/**
 * Qualifier đánh dấu [OkHttpClient] dành riêng cho trình tải ảnh (Coil):
 * tự động gắn `Authorization: Bearer` cho ảnh từ máy chủ backend đang cấu hình mà không rewrite các URL ảnh bên ngoài.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class BackendImageOkHttpClient

@Module
@InstallIn(SingletonComponent::class)
abstract class NetworkBindModule {
    @Binds
    @Singleton
    abstract fun bindOnlineNovelRepository(
        impl: OnlineNovelRepositoryImpl
    ): OnlineNovelRepository

    @Binds
    @Singleton
    abstract fun bindOfflineChapterKeeper(
        impl: OfflineChapterKeeperImpl
    ): OfflineChapterKeeper

    @Binds
    @Singleton
    abstract fun bindBookBibleRepository(
        impl: BookBibleRepositoryImpl
    ): BookBibleRepository

    @Binds
    @Singleton
    abstract fun bindAuthRepository(
        impl: AuthRepositoryImpl
    ): AuthRepository

    @Binds
    @Singleton
    abstract fun bindOnlineReadingProgressRepository(
        impl: OnlineReadingProgressStore
    ): OnlineReadingProgressRepository

    @Binds
    @Singleton
    abstract fun bindReadingProgressRemoteDataSource(
        impl: RemoteReadingProgressDataSourceImpl
    ): ReadingProgressRemoteDataSource

    @Binds
    @Singleton
    abstract fun bindReadingProgressSyncCoordinator(
        impl: ReadingProgressSyncManager
    ): ReadingProgressSyncCoordinator

    /**
     * Nối [LibrarySyncCoordinator] với [LibrarySyncManager].
     *
     * @param manager Bộ đồng bộ dữ liệu riêng giữa các máy.
     * @return Bộ đồng bộ dùng chung.
     */
    @Binds
    @Singleton
    abstract fun bindLibrarySyncCoordinator(manager: LibrarySyncManager): LibrarySyncCoordinator

    @Binds
    @Singleton
    abstract fun bindReadHistorySharing(impl: ReadHistorySharingImpl): ReadHistorySharing

    @Binds
    @Singleton
    abstract fun bindBookSearchIndexer(
        impl: BookSearchIndexerImpl
    ): BookSearchIndexer
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideGson(): Gson {
        return GsonBuilder()
            .setLenient()
            .create()
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(
        dynamicBaseUrlInterceptor: DynamicBaseUrlInterceptor,
        fallbackDns: FallbackDns,
        serverPreferencesManager: ServerPreferencesManager,
        authPreferencesManager: AuthPreferencesManager,
        tokenRefreshManager: TokenRefreshManager
    ): OkHttpClient {
        val loggingInterceptor = createLoggingInterceptor()
        val authInterceptor = createBackendAuthInterceptor(
            serverPreferencesManager = serverPreferencesManager,
            authPreferencesManager = authPreferencesManager,
            tokenRefreshManager = tokenRefreshManager,
            includeBookBibleHeaders = true
        )
        val tokenAuthenticator = createTokenAuthenticator(
            serverPreferencesManager = serverPreferencesManager,
            authPreferencesManager = authPreferencesManager,
            tokenRefreshManager = tokenRefreshManager
        )

        return OkHttpClient.Builder()
            .dns(fallbackDns)
            .addInterceptor(dynamicBaseUrlInterceptor)
            .addInterceptor(authInterceptor)
            .addInterceptor(loggingInterceptor)
            .authenticator(tokenAuthenticator)
            .connectTimeout(60, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Cung cấp [OkHttpClient] cho Coil tải ảnh: giữ nguyên URL ảnh bên ngoài, nhưng tự động đính kèm
     * `Authorization: Bearer` và hỗ trợ làm mới token 401 cho các ảnh lưu trên backend VPS hiện tại.
     *
     * @param fallbackDns Bộ phân giải DNS dự phòng DoH.
     * @param serverPreferencesManager Quản lý Base URL backend hiện tại.
     * @param authPreferencesManager Quản lý cấu hình và phiên xác thực.
     * @param tokenRefreshManager Trình làm mới token an toàn đa luồng.
     * @return [OkHttpClient] dùng cho [coil.ImageLoader].
     */
    @Provides
    @Singleton
    @BackendImageOkHttpClient
    fun provideBackendImageOkHttpClient(
        fallbackDns: FallbackDns,
        serverPreferencesManager: ServerPreferencesManager,
        authPreferencesManager: AuthPreferencesManager,
        tokenRefreshManager: TokenRefreshManager
    ): OkHttpClient {
        val authInterceptor = createBackendAuthInterceptor(
            serverPreferencesManager = serverPreferencesManager,
            authPreferencesManager = authPreferencesManager,
            tokenRefreshManager = tokenRefreshManager,
            includeBookBibleHeaders = false
        )
        val tokenAuthenticator = createTokenAuthenticator(
            serverPreferencesManager = serverPreferencesManager,
            authPreferencesManager = authPreferencesManager,
            tokenRefreshManager = tokenRefreshManager
        )

        return OkHttpClient.Builder()
            .dns(fallbackDns)
            .addInterceptor(authInterceptor)
            .authenticator(tokenAuthenticator)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    @Provides
    @Singleton
    fun provideRetrofit(
        okHttpClient: OkHttpClient,
        gson: Gson,
        serverPreferencesManager: ServerPreferencesManager
    ): Retrofit {
        return Retrofit.Builder()
            .baseUrl(serverPreferencesManager.getBaseUrl())
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
    }

    @Provides
    @Singleton
    fun provideOnlineNovelApiService(retrofit: Retrofit): OnlineNovelApiService {
        return retrofit.create(OnlineNovelApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideBookBibleApiService(retrofit: Retrofit): BookBibleApiService {
        return retrofit.create(BookBibleApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideBackendAuthApiService(retrofit: Retrofit): BackendAuthApiService {
        return retrofit.create(BackendAuthApiService::class.java)
    }

    /**
     * Cung cấp Retrofit service cho API đồng bộ trạng thái & tiến độ đọc `/api/v1/reader/me/...`.
     *
     * @param retrofit Instance Retrofit dùng chung cấu hình Base URL động và Bearer Auth.
     * @return [ReaderStateApiService] sẵn sàng gọi backend.
     */
    @Provides
    @Singleton
    fun provideReaderStateApiService(retrofit: Retrofit): ReaderStateApiService {
        return retrofit.create(ReaderStateApiService::class.java)
    }

    /**
     * Cung cấp API đồng bộ dữ liệu riêng giữa các máy.
     *
     * @param retrofit Retrofit dùng chung.
     * @return [LibrarySyncApi] sẵn sàng gọi backend.
     */
    @Provides
    @Singleton
    fun provideLibrarySyncApi(retrofit: Retrofit): LibrarySyncApi = retrofit.create(LibrarySyncApi::class.java)

    /**
     * Cung cấp API góp ý lỗi truyện.
     *
     * @param retrofit Retrofit dùng chung.
     * @return [StoryReportApi] sẵn sàng gọi backend.
     */
    @Provides
    @Singleton
    fun provideStoryReportApi(retrofit: Retrofit): StoryReportApi = retrofit.create(StoryReportApi::class.java)

    /**
     * Tạo interceptor gắn `Authorization: Bearer <access_token>` chỉ cho các request gửi tới đúng origin
     * của backend đang cấu hình (không gắn sang host bên ngoài, `/api/auth/config` hay request ping server).
     *
     * @param serverPreferencesManager Quản lý Base URL backend.
     * @param authPreferencesManager Quản lý cấu hình auth đã lưu.
     * @param tokenRefreshManager Trình lấy token hợp lệ có chủ động làm mới trước hạn.
     * @param includeBookBibleHeaders `true` nếu cần gắn thêm header cho nhóm API Book Bible.
     * @return OkHttp [Interceptor]; request có [SessionOwner] bị hủy bằng [SessionOwnerChangedException] khi máy đã sang
     *   tài khoản khác.
     */
    internal fun createBackendAuthInterceptor(
        serverPreferencesManager: ServerPreferencesManager,
        authPreferencesManager: AuthPreferencesManager,
        tokenRefreshManager: TokenRefreshManager,
        includeBookBibleHeaders: Boolean
    ): Interceptor = Interceptor { chain ->
        val original = chain.request()
        val isBaseUrlOverridden = original.header(DynamicBaseUrlInterceptor.BASE_URL_OVERRIDE_HEADER) != null ||
            original.header(DynamicBaseUrlInterceptor.BASE_URL_OVERRIDDEN_MARKER_HEADER) != null
        val builder = original.newBuilder()
            .removeHeader(DynamicBaseUrlInterceptor.BASE_URL_OVERRIDDEN_MARKER_HEADER)

        val shouldAttachBackendAuth = !isBaseUrlOverridden &&
            isProtectedBackendRequest(original, serverPreferencesManager, authPreferencesManager)

        if (shouldAttachBackendAuth) {
            val owner = original.tag(SessionOwner::class.java)
            val token = if (owner == null) tokenRefreshManager.getValidAuthToken()
            else tokenRefreshManager.getValidAuthTokenOf(owner) ?: throw SessionOwnerChangedException()
            if (!token.isNullOrBlank() && original.header("Authorization") == null) {
                builder.header("Authorization", "Bearer $token")
                logDebug("🔑 [AUTH] Đã đính kèm Authorization Bearer vào request: ${original.method} ${original.url.encodedPath}")
            } else if (token.isNullOrBlank()) {
                logDebug("⚠️ [AUTH] Request ${original.method} ${original.url.encodedPath} không có Access Token.")
            }

            if (includeBookBibleHeaders && original.url.encodedPath.contains("book-bible")) {
                val clientKey = serverPreferencesManager.getBookBibleClientKey()
                if (!clientKey.isNullOrBlank() && original.header("X-Book-Bible-Client-Key") == null) {
                    builder.header("X-Book-Bible-Client-Key", clientKey)
                }

                val apiKey = serverPreferencesManager.getLlmApiKey()
                if (!apiKey.isNullOrBlank() && original.header("X-Api-Key") == null) {
                    builder.header("X-Api-Key", apiKey)
                }

                val model = serverPreferencesManager.getLlmModel()
                if (!model.isNullOrBlank() && original.header("X-Model") == null) {
                    builder.header("X-Model", model)
                }
            }
        }

        chain.proceed(builder.build())
    }

    /**
     * Tạo OkHttp [Authenticator] xử lý HTTP 401 từ backend: gọi `/api/auth/refresh` (một refresh dùng chung cho mọi request cùng bị 401) và thử lại tối đa 1 lần.
     * Nếu làm mới thất bại hoặc lần thử lại vẫn trả 401, xóa phiên đăng nhập và thông báo chuyển về màn đăng nhập.
     *
     * @param serverPreferencesManager Quản lý Base URL backend.
     * @param authPreferencesManager Quản lý cấu hình auth đã lưu.
     * @param tokenRefreshManager Trình làm mới token và xử lý phiên hết hạn.
     * @return OkHttp [Authenticator].
     */
    internal fun createTokenAuthenticator(
        serverPreferencesManager: ServerPreferencesManager,
        authPreferencesManager: AuthPreferencesManager,
        tokenRefreshManager: TokenRefreshManager
    ): Authenticator = Authenticator { _, response ->
        val originalRequest = response.request
        if (!isProtectedBackendRequest(originalRequest, serverPreferencesManager, authPreferencesManager)) {
            return@Authenticator null
        }

        val failedToken = originalRequest.header("Authorization")
            ?.removePrefix("Bearer ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        // Kiểm tra số lần thử lại: chỉ thử lại tối đa 1 lần sau khi refresh; vẫn 401 -> về màn đăng nhập.
        if (responseCount(response) >= 2) {
            logDebug("⚠️ [AUTH] Đã thử làm mới token và gọi lại nhưng vẫn HTTP 401, dừng retry.")
            tokenRefreshManager.handleUnrecoverable401(failedToken)
            return@Authenticator null
        }

        when (val refreshResult = tokenRefreshManager.refreshOn401(failedToken)) {
            is TokenRefreshResult.Success -> {
                val owner = originalRequest.tag(SessionOwner::class.java)
                // Token mới có thể là của tài khoản vừa đăng nhập trong lúc request này đang chạy.
                if (owner != null && authPreferencesManager.getAuthTokenOf(owner.userId) != refreshResult.accessToken) {
                    return@Authenticator null
                }
                logDebug("🔄 [AUTH] Thử lại request với Token mới: ${originalRequest.method} ${originalRequest.url.encodedPath}")
                originalRequest.newBuilder()
                    .header("Authorization", "Bearer ${refreshResult.accessToken}")
                    .build()
            }
            TokenRefreshResult.AuthFailed -> {
                if (failedToken != null || authPreferencesManager.isLoggedIn()) {
                    tokenRefreshManager.handleUnrecoverable401(failedToken)
                }
                null
            }
            TokenRefreshResult.TransientFailure -> null
        }
    }

    /**
     * Xác định request có phải gọi tới API nghiệp vụ cần xác thực của backend hiện tại hay không.
     * Loại trừ domain bên ngoài và nhóm `/api/auth/` (login/refresh/logout tự xử lý token riêng).
     *
     * @param request Request OkHttp cần kiểm tra.
     * @param serverPreferencesManager Nguồn Base URL backend đang cấu hình.
     * @param authPreferencesManager Giữ lại để không đổi chữ ký hàm; không còn dùng để lọc host.
     * @return `true` nếu request thuộc backend hiện tại và cần gắn/làm mới Bearer token.
     */
    internal fun isProtectedBackendRequest(
        request: Request,
        serverPreferencesManager: ServerPreferencesManager,
        authPreferencesManager: AuthPreferencesManager
    ): Boolean {
        val requestUrl = request.url
        if (DynamicBaseUrlInterceptor.isSupabaseHost(requestUrl.host)) return false
        val path = requestUrl.encodedPath
        if (path.startsWith("/api/auth/") || path == "/api/auth/config") return false

        return DynamicBaseUrlInterceptor.isSameBackendOrigin(requestUrl, serverPreferencesManager.getBaseUrl())
    }

    /**
     * Đếm số phản hồi liên tiếp trong chuỗi retry của OkHttp cho cùng một request.
     *
     * @param response Phản hồi HTTP 401 hiện tại.
     * @return Số lần nhận phản hồi (1 nghĩa là lần đầu gặp 401).
     */
    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }

    /**
     * Tạo [HttpLoggingInterceptor] đã ẩn toàn bộ header nhạy cảm và chỉ bật ở bản debug.
     */
    private fun createLoggingInterceptor(): HttpLoggingInterceptor {
        val prettyLogger = HttpLoggingInterceptor.Logger { message ->
            val tag = "API_HTTP"
            when {
                message.startsWith("--> POST") || message.startsWith("--> GET") || message.startsWith("--> PUT") || message.startsWith("--> DELETE") -> {
                    android.util.Log.d(tag, "┌────── 🚀 [HTTP REQUEST] ──────────────────────────────────────────────────")
                    android.util.Log.d(tag, "│ $message")
                }
                message.startsWith("--> END") -> {
                    android.util.Log.d(tag, "└───────────────────────────────────────────────────────────────────────────")
                }
                message.startsWith("<-- 200") || message.startsWith("<-- 201") || message.startsWith("<-- 202") || message.startsWith("<-- 204") -> {
                    android.util.Log.d(tag, "┌────── ✅ [HTTP RESPONSE SUCCESS] ─────────────────────────────────────────")
                    android.util.Log.d(tag, "│ $message")
                }
                message.startsWith("<-- 4") || message.startsWith("<-- 5") -> {
                    android.util.Log.e(tag, "┌────── ❌ [HTTP RESPONSE ERROR] ───────────────────────────────────────────")
                    android.util.Log.e(tag, "│ $message")
                }
                message.startsWith("<-- END") -> {
                    android.util.Log.d(tag, "└───────────────────────────────────────────────────────────────────────────")
                }
                else -> {
                    android.util.Log.d(tag, "│ $message")
                }
            }
        }

        return HttpLoggingInterceptor(prettyLogger).apply {
            redactHeader("X-Book-Bible-Client-Key")
            redactHeader("X-Api-Key")
            redactHeader("Authorization")
            redactHeader("apikey")
            redactHeader("Cookie")
            redactHeader("Set-Cookie")
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.HEADERS
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }
    }

    private fun logDebug(message: String) {
        if (!BuildConfig.DEBUG) return
        try {
            android.util.Log.d("API_HTTP", message)
        } catch (_: Throwable) {
            // Bỏ qua trong JVM unit test nơi android.util.Log không được mock.
        }
    }
}
