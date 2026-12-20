# Authentication (API auth tự quản của backend)

> Tổng hợp kiến thức về hệ thống xác thực tài khoản, tích hợp Supabase Auth, mã hóa token bằng Android Keystore, Dynamic URL routing và quản lý phiên trong dự án EpubPro.
> Cập nhật lần cuối: 2026-12-20. Các mục nhắc Supabase bên dưới là lịch sử trước 2026-12-20; luồng gọi Supabase đã bị gỡ.

---

## Architecture

### Bỏ Supabase Auth, chuyển sang `/api/auth/...` của backend
- **Ngày**: 2026-12-20
- **Chi tiết**: Backend quản lý tài khoản trong `auth_accounts`; server không nhận token Supabase cũ. App không dùng SDK Supabase (chỉ gọi REST), nên chỉ đổi endpoint: `POST {origin}/api/auth/login` → `AuthSessionResponseDto` (`access_token` 60 phút, `refresh_token` 30 ngày, `expires_at`, `user.user_metadata.full_name`); `POST /api/auth/refresh` trả **refresh token mới**, token cũ chết sau 30 giây và gửi lại token đã dùng thì server thu hồi cả chuỗi phiên ⇒ mọi refresh phải đi qua khóa của `TokenRefreshManager` (kể cả `AuthRepository.refreshToken()`), lưu đè cả hai token qua `replaceTokensIfCurrent`. `POST /api/auth/logout` gửi `refresh_token` rồi luôn `clearSession()`. Lỗi trả `{"detail": ...}` (422 có `detail` dạng mảng nên parse bằng `JsonElement`); repository trả `AuthException(AuthFailureReason, serverDetail)`, `AuthViewModel` hiển thị `detail` nếu có, nếu không thì map 401/429/503/mạng sang string resource. Không có đăng ký/quên mật khẩu/OAuth. Refresh chủ động (còn <60s) mà bị 401 thì xóa phiên và phát `sessionExpiredEvents` ngay. Phiên Supabase cũ trên máy tự bị đẩy về màn đăng nhập ở lần refresh đầu tiên.
- **Lưu ý**: viết `/api/auth/*` trong KDoc làm Kotlin báo `Unclosed comment` (`/*` mở comment lồng) — dùng `/api/auth/...`.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/network/AuthRepositoryImpl.kt`, `TokenRefreshManager.kt`, `AuthApiService.kt`, `AuthDtos.kt`, `domain/src/main/java/com/epubpro/domain/model/AuthModels.kt`, `feature/profile/src/main/java/com/epubpro/feature/profile/auth/AuthViewModel.kt`

### Backend Config kết hợp Supabase Direct Auth & Keystore Token Storage
- **Ngày**: 2026-12-09
- **Chi tiết**: Hệ thống áp dụng mô hình 2 tầng: (1) Client gọi `GET https://truyenrpg.duckdns.org/api/auth/config` lấy `supabase_url`, `supabase_publishable_key`, `mode`, `auth_required` (lưu cache gắn kèm `backendOrigin` để đổi domain không dùng nhầm project Supabase); (2) Client gọi trực tiếp Supabase Auth (`/auth/v1/token?grant_type=password`, `/auth/v1/token?grant_type=refresh_token`, `/auth/v1/logout`, `/auth/v1/recover`) với header `apikey`; (3) `access_token` và `refresh_token` được mã hóa AES-GCM bằng `KeystoreSecretStore` (trong `noBackupFilesDir`, không ghi thô vào `SharedPreferences` hay `auth_user_data_json`) và chỉ gắn `Authorization: Bearer` cho request khớp `isSameBackendOrigin`.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/AuthPreferencesManager.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/AuthRepositoryImpl.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/NetworkModule.kt`

### Hai tầng Token Refresh, FallbackDns & Redirect khi 401 không khôi phục được
- **Ngày**: 2026-12-09
- **Chi tiết**: Xử lý vòng đời JWT 1 giờ của Supabase bằng 2 tầng: (1) `authInterceptor` chủ động làm mới trước hạn 60s; (2) `okhttp3.Authenticator` bắt HTTP 401 từ backend, đồng bộ hóa `refreshOn401` (dùng `rawHttpClient` có `FallbackDns` và tự tải lại `/api/auth/config` nếu cache trống), lưu cả `refresh_token` mới (single-use) và thử lại tối đa 1 lần. Phân loại `TokenRefreshResult` (`Success`, `AuthFailed`, `TransientFailure`): chỉ xóa phiên (`clearSessionIfTokenMatches`) và phát `sessionExpiredEvents` đưa về `Screen.Login` khi `AuthFailed` (400/401/403) hoặc retry vẫn 401; không xóa phiên khi mất mạng tạm thời (`IOException`/5xx).
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/network/TokenRefreshManager.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/NetworkModule.kt`, `app/src/main/java/com/epubpro/app/navigation/AppNavigation.kt`

### Backend-Scoped Coil ImageLoader cho ảnh cần xác thực
- **Ngày**: 2026-12-09
- **Chi tiết**: `EpubApplication` triển khai `ImageLoaderFactory` dùng `@BackendImageOkHttpClient` (gắn `FallbackDns`, `authInterceptor` giới hạn đúng origin backend và `tokenAuthenticator`, KHÔNG gắn `DynamicBaseUrlInterceptor`). Ảnh lưu trên VPS tự động gửi `Authorization: Bearer` qua header (tránh lộ `?access_token=` trong log URL) trong khi ảnh từ domain ngoài (webnovel/truyện tranh) không bị rewrite hay lộ token.
- **Files liên quan**: `app/src/main/java/com/epubpro/app/EpubApplication.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/NetworkModule.kt`

---

## Bugs & Solutions

### Lỗi 401 Unauthorized khi phiên đăng nhập vượt quá 1 giờ
- **Ngày**: 2026-08-24
- **Vấn đề**: Người dùng đăng nhập thành công nhưng sau 1 giờ sử dụng thì mọi request (tải truyện, lấy metadata) đều bị từ chối với mã lỗi HTTP 401.
- **Root cause**: Access Token của Supabase Auth hết hạn sau 3600 giây. Ứng dụng có API `refreshToken` nhưng chưa được gắn vào tầng mạng tự động của OkHttp.
- **Fix**: Xây dựng `TokenRefreshManager` an toàn đa luồng (`synchronized`) kết nối trực tiếp endpoint `{supabase_url}/auth/v1/token?grant_type=refresh_token`, tích hợp vào `authInterceptor` và `tokenAuthenticator` trong `NetworkModule`.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/network/TokenRefreshManager.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/NetworkModule.kt`

### Lỗi 404 và ghi đè host sai trong DynamicBaseUrlInterceptor
- **Ngày**: 2026-12-09
- **Vấn đề**: Request `GET /api/auth/config` từng bị chèn `/v1/` thành 404; ngoài ra nhánh cũ kiểm tra `SKIP_DYNAMIC_BASE_URL_HEADER` vẫn ghi đè `scheme/host/port` theo `serverPreferencesManager.getBaseUrl()`, làm hỏng request kiểm tra URL ứng viên hoặc custom Supabase domain.
- **Root cause**: Gộp chung điều kiện `SKIP_DYNAMIC_BASE_URL_HEADER` với nhánh `/api/auth/` có rewrite host.
- **Fix**: Tách riêng: nếu là `isSupabaseHost` hoặc có `SKIP_DYNAMIC_BASE_URL_HEADER` thì giữ nguyên hoàn toàn URL gốc và chỉ gỡ header nội bộ; nhánh `/api/auth/` không có skip header mới đổi origin theo `overrideBaseUrl ?: getBaseUrl()` và giữ nguyên path.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/network/DynamicBaseUrlInterceptor.kt`, `core/storage/src/test/java/com/epubpro/core/storage/network/DynamicBaseUrlInterceptorTest.kt`

### Không nhận diện lỗi HTTP 400 `error_code: "invalid_credentials"` từ Supabase GoTrue
- **Ngày**: 2026-12-09
- **Vấn đề**: Supabase GoTrue mới trả về `{"code":400,"error_code":"invalid_credentials","msg":"..."}` nhưng `SupabaseErrorDto` thiếu trường `error_code`, đồng thời `login()` từng `.trim()` mật khẩu làm sai mật khẩu có khoảng trắng.
- **Root cause**: DTO chỉ parse `error`/`error_description`/`msg`/`message` theo OAuth2 cũ.
- **Fix**: Bổ sung `code` và `error_code` vào `SupabaseErrorDto`, ưu tiên map theo `error_code` (`invalid_credentials`, `email_not_confirmed`, `over_request_rate_limit`, `user_banned`), bỏ `.trim()` mật khẩu, và gỡ nút Google Sign-In sinh token giả cùng tài khoản dev hardcode khỏi `LoginScreen`/`AuthViewModel`.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/network/AuthDtos.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/AuthRepositoryImpl.kt`, `feature/profile/src/main/java/com/epubpro/feature/profile/auth/AuthViewModel.kt`, `feature/profile/src/main/java/com/epubpro/feature/profile/auth/LoginScreen.kt`

### Lỗi rơi sự kiện phiên hết hạn khi Activity recreate
- **Ngày**: 2026-12-09
- **Vấn đề**: Khi dùng `MutableSharedFlow(replay = 0, extraBufferCapacity = 1)` cho `sessionExpiredEvents`, nếu HTTP 401 xảy ra lúc chưa có collector đang gắn (ví dụ Activity đang recreate), sự kiện điều hướng về `Screen.Login` bị mất.
- **Root cause**: `SharedFlow` không buffer cho collector chưa subscribe.
- **Fix**: Chuyển sang `Channel<Unit>(Channel.CONFLATED)` phát qua `receiveAsFlow()` để vừa gom gọn nhiều 401 đồng thời thành 1 sự kiện, vừa giữ lại cho đến khi `AppNavHost` thu thập.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/AuthPreferencesManager.kt`, `app/src/main/java/com/epubpro/app/navigation/AppNavigation.kt`

### Lỗi 401 Unauthorized do Fallback ngầm tài khoản Local Dev
- **Ngày**: 2026-08-24
- **Vấn đề**: Người dùng nhập tài khoản thật nhưng app tự nhận diện là "Thành viên Local Dev", gửi token giả `local_jwt_...` lên backend và bị từ chối 401 khi truy cập thư viện sách.
- **Root cause**: Khi `fetchAuthConfig()` bị lỗi 404, logic cũ rơi vào nhánh fallback ngầm tạo tài khoản offline thay vì báo lỗi.
- **Fix**: Loại bỏ hoàn toàn fallback ngầm. Nếu không lấy được cấu hình hoặc Supabase từ chối (sai mật khẩu, lỗi mạng), ném `Result.failure` và hiển thị thông báo lỗi cụ thể lên UI.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/network/AuthRepositoryImpl.kt`

### Token "sống lại" sau khi đăng xuất hoặc đổi tài khoản
- **Ngày**: 2026-11-25
- **Vấn đề**: Đăng xuất đúng lúc `TokenRefreshManager` đang làm mới token thì token cũ được ghi lại vào prefs; interceptor tiếp tục gắn Bearer của người dùng cũ.
- **Root cause**: `saveTokens()` ghi thẳng từ luồng OkHttp, không đồng bộ với `clearSession()` và không kiểm tra phiên còn đúng.
- **Fix**: Mọi thao tác phiên trong `AuthPreferencesManager` dùng chung `sessionLock`; kết quả refresh ghi qua `replaceTokensIfCurrent(expectedRefreshToken, ...)`; xóa phiên sau 401 dùng `clearSessionIfTokenMatches(failedToken)`.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/AuthPreferencesManager.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/TokenRefreshManager.kt`

### Email và tiền tố token lọt vào Logcat bản release
- **Ngày**: 2026-11-25
- **Vấn đề**: Log đăng nhập ghi email, interceptor ghi `token.take(8)` và đường dẫn mọi request bằng `Log.d` ở cả release.
- **Fix**: Bỏ email/token khỏi message; log chẩn đoán xác thực chỉ ghi khi `BuildConfig.DEBUG` và bọc an toàn cho JVM unit test.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/network/AuthRepositoryImpl.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/NetworkModule.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/TokenRefreshManager.kt`

---

## How-To

### Quy trình tích hợp và kiểm tra luồng xác thực Supabase
- **Ngày**: 2026-12-09
- **Bước thực hiện**:
  1. Lấy origin từ `ServerPreferencesManager.getServerOrigin()` và gọi `GET {origin}/api/auth/config` kèm `SKIP_DYNAMIC_BASE_URL_HEADER`; lưu cache gắn kèm origin.
  2. Gửi `POST {supabase_url}/auth/v1/token?grant_type=password` kèm header `apikey: {supabase_publishable_key}`.
  3. Lưu phiên nguyên tử bằng `AuthPreferencesManager.saveSession(...)` (mã hóa `access_token` và `refresh_token` bằng `KeystoreSecretStore`, không lưu token thô vào SharedPreferences).
  4. `NetworkModule` tự động gắn `Authorization: Bearer` cho đúng origin backend, làm mới khi sắp hết hạn hoặc gặp 401 qua `TokenRefreshManager`, và phát `sessionExpiredEvents` về `AppNavHost` nếu không thể khôi phục.
  5. Khi đăng xuất: gọi `POST {supabase_url}/auth/v1/logout` kèm `apikey` + `Authorization: Bearer` rồi luôn gọi `clearSession()`.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/network/AuthApiService.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/NetworkModule.kt`, `core/storage/src/main/java/com/epubpro/core/storage/AuthPreferencesManager.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/TokenRefreshManager.kt`

---

## Patterns

### Tách TokenSecretStore để vừa mã hóa Keystore trên Android vừa test thuần JVM
- **Ngày**: 2026-12-09
- **Chi tiết**: Định nghĩa `internal interface TokenSecretStore` (bản production bọc `KeystoreSecretStore` bằng `by lazy`, bản unit test inject `FakeTokenSecretStore` trong bộ nhớ qua `internal constructor`). Khi lưu `User` vào `SharedPreferences`, luôn xóa `token = null, refreshToken = null` khỏi JSON; lần đọc đầu tự migrate bản thô cũ sang kho mã hóa rồi xóa khóa cũ.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/AuthPreferencesManager.kt`, `core/storage/src/test/java/com/epubpro/core/storage/AuthRepositoryImplTest.kt`

### Safe Logging trong Android Module thuần JVM Unit Tests
- **Ngày**: 2026-08-24
- **Chi tiết**: Trong module Android library (như `:core:storage`), gọi trực tiếp `android.util.Log` trong các class được test bằng JUnit 4 thuần JVM sẽ ném `RuntimeException: Method d in android.util.Log not mocked`. Luôn kiểm tra `BuildConfig.DEBUG` và bọc `try { android.util.Log.d(...) } catch (_: Throwable) { }`.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/network/AuthRepositoryImpl.kt`, `core/storage/src/main/java/com/epubpro/core/storage/network/TokenRefreshManager.kt`

### Bí mật dùng Keystore, phiên đăng nhập không vào bản sao lưu
- **Ngày**: 2026-11-25
- **Chi tiết**: API key/client key và auth tokens lưu qua `KeystoreSecretStore` (AES-GCM, khóa trong Android Keystore, file trong `noBackupFilesDir`); `epubpro_auth_prefs` và `server_settings_prefs` bị loại khỏi sao lưu qua `data_extraction_rules.xml` (API 31+) và `backup_rules.xml`. Khi thêm file prefs chứa token/key mới phải bổ sung vào cả hai file rule.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/KeystoreSecretStore.kt`, `core/storage/src/main/java/com/epubpro/core/storage/ServerPreferencesManager.kt`, `app/src/main/res/xml/data_extraction_rules.xml`

### Base URL thiếu scheme mặc định HTTPS
- **Ngày**: 2026-11-25
- **Chi tiết**: `normalizeServerBaseUrl()` thêm `https://` khi người dùng không nhập scheme; chỉ host cục bộ/LAN (`localhost`, `*.local`, `127/8`, `10/8` gồm `10.0.2.2`, `172.16/12`, `192.168/16`, `169.254/16`) mới dùng `http://`, tránh gửi Bearer token và API key dạng thô.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/ServerPreferencesManager.kt`
