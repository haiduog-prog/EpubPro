# Profile & Settings Screen

> Tổng hợp kiến thức về màn hình Cá nhân & Cài đặt (Profile & Settings), chuyển đổi Stitch sang Compose và tối ưu hiệu năng cuộn trong dự án EpubPro.
> Cập nhật lần cuối: 2026-08-27

---

## Architecture

### Tab Cá nhân dạng danh sách phẳng (thay bố cục Data-Focused)
- **Ngày**: 2026-12-23
- **Chi tiết**: Tài khoản là một hàng trên cùng, các nhóm Đọc và nghe / Giao diện / Bảo mật / Nâng cao là hàng phẳng trên nền, dòng phụ hiện giá trị đang dùng. Đã bỏ ba ô thống kê và badge VIP vì app chưa từng ghi các số đó (`User.readingStreakDays`, `totalReadBooks`, `totalReadHours` luôn là giá trị mặc định); chỉ thêm lại khi có thống kê thật.
- **Files liên quan**: `feature/profile/src/main/java/com/epubpro/feature/profile/ProfileContent.kt`, `ProfileSettingsComponents.kt`, `ProfileFormatters.kt`

### Phong cách Data-Focused & Editorial cho màn hình Profile (đã thay ngày 2026-12-23)
- **Ngày**: 2026-08-27
- **Chi tiết**: Áp dụng triết lý thiết kế Data-Focused từ Google Stitch cho tab Cá nhân: Nền sáng ấm (`#F8F9FA` / `#FCF9F8`), Avatar tròn 96dp có badge VIP pill ở góc dưới phải, 3 thẻ thống kê ngang (Đã đọc, Chuỗi ngày đọc với nền Terracotta `#D97757` ngọn lửa trắng, Giờ đọc với nền kem `#FFF7F2`) và các khối cài đặt dạng Card phân nhóm (Đồng bộ, Cài đặt ứng dụng, Nâng cao, Tài khoản).
- **Files liên quan**: `feature/profile/src/main/java/com/epubpro/feature/profile/ProfileScreen.kt`, `core/designsystem/src/main/res/values/strings.xml`

### Tối ưu kiến trúc cuộn: Column + verticalScroll cho layout cố định
- **Ngày**: 2026-08-27
- **Chi tiết**: Đối với màn hình cài đặt có số lượng section cố định (~5 khối Card lớn), thay vì dùng `LazyColumn` (gây overhead đo đạc, subcomposition và tái tạo Composable tree mỗi khi cuộn qua lại), sử dụng `Column(modifier = Modifier.verticalScroll(rememberScrollState()))` giúp Compose dựng sẵn toàn bộ layout một lần duy nhất, GPU xử lý chuyển dịch vẽ (draw offset) thuần túy đạt 60fps/120fps mượt mà.
- **Files liên quan**: `feature/profile/src/main/java/com/epubpro/feature/profile/ProfileScreen.kt`

---

## Bugs & Solutions

### Hiện tượng vuốt giật/khựng (Scroll Jank) trên màn hình Profile
- **Ngày**: 2026-08-27
- **Vấn đề**: Người dùng thực hiện thao tác vuốt cuộn trên Tab Cá nhân thì giao diện bị khựng, phản hồi không mượt mà.
- **Root cause**: `LazyColumn` với các item chứa cây Composable lồng nhau phức tạp (`ProfileSectionCard` chứa nhiều `ProfileCardItem` và clickable ripple) liên tục bị compose/dispose trên từng frame khi cuộn.
- **Fix**: Chuyển `LazyColumn` sang `Column(Modifier.verticalScroll(rememberScrollState()))` và bọc các phép tính chuỗi (`remember(readHours)`, `remember(user.displayName)`) để tránh re-allocate bộ nhớ.
- **Files liên quan**: `feature/profile/src/main/java/com/epubpro/feature/profile/ProfileScreen.kt`

### Avatar hiển thị mờ nhạt và mất tương phản
- **Ngày**: 2026-08-27
- **Vấn đề**: Avatar chữ cái đại diện bị nhạt nhòa, chữ "H" mảnh và vòng tròn gần như chìm vào nền trắng.
- **Root cause**: Background avatar dùng `primaryContainer.copy(alpha = 0.5f)` kết hợp màu nền sáng khiến độ tương phản < 1.5:1.
- **Fix**: Áp dụng màu ấm đào đặc `#FFE8E0`, chữ cái in đậm `FontFamily.Serif` 38sp màu `#D97757`, kết hợp Badge VIP viên thuốc viền trắng `2.5dp` đổ bóng nhẹ `2dp` tại góc `BottomEnd`.
- **Files liên quan**: `feature/profile/src/main/java/com/epubpro/feature/profile/ProfileScreen.kt`

---

## How-To

### Quy trình chuyển đổi giao diện Stitch sang Jetpack Compose chuẩn dự án
- **Ngày**: 2026-08-27
- **Bước thực hiện**:
  1. Trích xuất mã màu tokens và HTML/Tailwind config từ Stitch (`bg-stats-bg: #FFF7F2`, `custom-terracotta: #D97757`, `rounded-3xl: 24px`).
  2. Bổ sung 100% chuỗi UI vào `core/designsystem/src/main/res/values/strings.xml`, không hardcode chuỗi trong Kotlin.
  3. Xây dựng các Composable theo slot API, bố trí padding và typography đúng tỷ lệ.
  4. Đảm bảo toàn bộ logic ViewModel/StateFlow không bị thay đổi, giữ backward compatibility.
  5. Chạy `./gradlew :feature:profile:testDebugUnitTest` để xác thực 0 regression.
- **Files liên quan**: `feature/profile/src/main/java/com/epubpro/feature/profile/ProfileScreen.kt`, `core/designsystem/src/main/res/values/strings.xml`

---

## Patterns

### Card Grouping cho Cài đặt & NavigationBarItem Styling
- **Ngày**: 2026-08-27
- **Chi tiết**: Pattern chuẩn cho các nhóm cài đặt bo góc 24dp kèm divider mỏng và thanh điều hướng BottomBar 4 tabs chuẩn màu Material 3.
- **Ví dụ code**:
  ```kotlin
  // Card Container cho nhóm cài đặt
  Card(
      shape = RoundedCornerShape(24.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
  ) { ... }

  // Bottom Navigation styling
  NavigationBarItemDefaults.colors(
      selectedIconColor = MaterialTheme.colorScheme.primary,
      selectedTextColor = MaterialTheme.colorScheme.primary,
      indicatorColor = MaterialTheme.colorScheme.primaryContainer,
      unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
      unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
  )
  ```
- **Files liên quan**: `feature/profile/src/main/java/com/epubpro/feature/profile/ProfileScreen.kt`, `app/src/main/java/com/epubpro/app/navigation/AppNavigation.kt`

### Màn Dung lượng
- **Ngày**: 2026-12-28
- Thư mục dữ liệu mới của app phải được khai báo trong `StorageLayout`, nếu không nó nằm ở nhóm "khác" và người dùng không dọn được.
- Mở một `WebView` chỉ để xóa cache web lại sinh ra khoảng 4 MB, nên chỉ xóa khi cache web từ 5 MB.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/space/`

### Đồng bộ: mục bị từ chối và ghép sao lưu
- **Ngày**: 2026-12-28
- Mục máy chủ từ chối phải giữ mốc cũ và nhớ mã băm trong `RefusedItemStore`. Đánh dấu là đã xong thì máy khác đổi sẽ ghi đè bản trên máy.
- Khôi phục: chỉ `ShelfMatch.same` (trùng mã hoặc khóa nội dung) mới được áp phần đã đọc; `named` và `unsure` thì không.
- **Thử trên máy**: `adb input tap` không chọn được file trong trình chọn của Android 11. Nhập sách bằng `am start -a VIEW -d content://media/external/file/<id>`; với khôi phục thì dùng activity debug tạm thay `LocalActivityResultRegistryOwner`.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/sync/LibrarySyncEngine.kt`, `core/storage/src/main/java/com/epubpro/core/storage/backup/LibraryBackupMerge.kt`

### Đồng bộ phần đã đọc (`readshare`, `readrange`)
- **Ngày**: 2026-12-28
- Loại đồng bộ nào có dữ liệu mà máy này không dùng được (chương khác bản, chương chưa có) thì phải cất lại và trả ra trong `read()`; thiếu là lần gửi sau xóa mất phần của máy kia. `SharedReadStore.unmatched` làm việc này.
- `apply` trả `false` nghĩa là "giữ bản trên máy", lần gửi sau sẽ đè lên máy chủ. Chưa ghép được vì lý do tạm thời thì ném lỗi, hoặc để `covers` là `false`.
- `readshare` phải đứng trước `readrange` trong `SyncKinds.all`.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/sync/ReadRangeSyncKinds.kt`, `SharedReadStore.kt`, `ReadHistorySharingImpl.kt`

### Đồng bộ: gắn chủ sở hữu và mốc cũ
- **Ngày**: 2026-12-28
- API đồng bộ nào cũng phải nhận `@Tag SessionOwner` và gọi qua `overNetwork(ownerId)`; thiếu thì request có thể đi bằng token của tài khoản vừa đăng nhập.
- `remoteValue` khác `localValue` không có nghĩa là bị từ chối: chỗ nghe chờ chọn và dữ liệu được chuẩn hóa cũng vậy. Dòng cũ của 1.3.1 nhận ra bằng `withTrueBase()`.
- Loại nào máy này có thể thiếu phần của máy khác thì ghi đè `SyncKind.completeForSending`.
- Khôi phục sao lưu: DAO ghi bằng REPLACE theo ID, nên phải lọc trùng ID chứ không chỉ trùng vị trí.
- Dòng cũ có mốc khác bản trên máy chủ mà không rõ lý do: `DoubtfulItemStore` ghi nhận một lần cho mỗi tài khoản, chỉ dùng để gộp khi có bản mới, không dùng để tự gửi.
- Quy tắc AI và quy tắc lọc giữ nguyên mã khi đổi phạm vi sách/mọi sách, nên so trùng mã phải xét mọi phạm vi.
