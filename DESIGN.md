# Hướng dẫn giao diện EpubPro

Cách làm giao diện Compose trong app Android. Người dùng và mục tiêu nằm ở [PRODUCT.md](PRODUCT.md), quy định code nằm ở [AGENTS.md](AGENTS.md).

File này chỉ mô tả thứ đang có trong code. Hai bên lệch nhau thì tin code và sửa file này trong cùng thay đổi.

## Màu

- Nguồn duy nhất: [Theme.kt](core/designsystem/src/main/java/com/epubpro/core/designsystem/theme/Theme.kt) và [SeedColorScheme.kt](core/designsystem/src/main/java/com/epubpro/core/designsystem/theme/SeedColorScheme.kt).
- Trong màn hình chỉ dùng `MaterialTheme.colorScheme`, không viết mã màu. Ngoại lệ là màu thuộc về dữ liệu, như màu tô của người dùng và nền trang đọc.
- `EpubProTheme` có bốn bộ dựng sẵn: `WARM_PAPER` (mặc định), `PURE_INK`, `CRISP_GRAPHITE`, `TERRACOTTA`, và bộ sinh từ màu người dùng chọn (`resolveAccentColors`). Màn mới phải đọc được ở mọi bộ, cả sáng lẫn tối.
- `darkTheme` mặc định là `false`; theme không tự theo máy, nơi gọi phải truyền.
- Cần nền tối riêng trong một màn: `EpubProTheme(darkTheme = true, accentColors = LocalEpubProAccentColors.current)`, để giữ màu người dùng đã chọn.
- `previewSwatches` chỉ để vẽ ô chọn màu trong Cài đặt.

## Chữ, bo góc, khoảng cách

- Dự án **chưa có** bộ typography, shapes hay spacing riêng. `EpubProTheme` chỉ đặt màu, phần còn lại là mặc định của Material 3.
- Dùng `MaterialTheme.typography`. Cách dùng phổ biến: `titleSmall` cho tên nhóm, `bodyLarge` cho nội dung chính của dòng, `bodySmall` cho dòng phụ.
- Khoảng cách và bo góc theo màn cùng loại gần nhất. Con số trong một màn không phải quy ước chung.

## Thành phần dùng chung

Nằm trong [components/](core/designsystem/src/main/java/com/epubpro/core/designsystem/components):

| Cần | Dùng |
|---|---|
| `Slider` | `colors = epubProSliderColors()`, vì màu rãnh mặc định gần trùng nền |
| `FilterChip` | `colors = epubProFilterChipColors()`, vì ô đang chọn mặc định khó nhận ra |
| Nghe thử giọng | `VoicePreviewTextButton`, `VoicePreviewIconButton`, trạng thái lấy từ `VoicePreview?.statusOf(...)` |
| Bìa cho sách không có ảnh | `GeneratedCoverPalette.gradientFor(title)` |

## Chữ hiển thị và trợ năng

- Mọi chuỗi, kể cả `contentDescription`, nằm trong [strings.xml](core/designsystem/src/main/res/values/strings.xml). Chuỗi có biến thì dùng `%1$s`, không nối tay.
- Biểu tượng bấm được cần mô tả nói rõ tác động lên cái gì, như "Xóa dấu trang ở Chương 3". Biểu tượng trang trí để `null`.
- Vùng chạm tối thiểu 48dp. Không đặt chữ trong khung cao cố định, để cỡ chữ lớn không bị cắt.

## Cấu trúc một màn

Tách phần nối dữ liệu khỏi phần vẽ, theo mẫu [BookmarkScreen.kt](feature/bookmark/src/main/java/com/epubpro/feature/bookmark/BookmarkScreen.kt):

- `BookmarkRoute` giữ ViewModel, thu state bằng `collectAsStateWithLifecycle()`, chạy effect.
- `BookmarkContent` chỉ nhận state và callback, không biết ViewModel, nên xem trước và test được.
- Điều hướng do nơi gọi truyền vào bằng callback.

[StorageScreen.kt](feature/profile/src/main/java/com/epubpro/feature/profile/storage/StorageScreen.kt) cũng tách như vậy. Màn cũ chưa tách thì để yên, chỉ tách khi đang sửa màn đó.

Đủ trạng thái: đang tải, rỗng, có dữ liệu, và lỗi nếu có. Đang tải thì không hiện câu báo rỗng.

## Thông báo một lần

- Trong `:feature:library`, ViewModel gửi `UserMessage` qua `Channel`, màn gọi [UserMessageSnackbarEffect](feature/library/src/main/java/com/epubpro/feature/library/UserMessageSnackbarEffect.kt) đúng một lần.
- Màn ở nền thì thông báo đợi. Thông báo đang hiện mà rời màn thì mất, nên không dùng cho việc người dùng bắt buộc phải biết.
- Lời mời có nút như Hoàn tác thì giữ trong state (xem `UndoPrompt` của màn dấu trang), không đi qua đường này.

## Danh sách và hiệu năng

- `LazyColumn` có `key` ổn định, và `contentType` khi có nhiều loại dòng.
- Model trong `com.epubpro.domain.model` được khai là bất biến ở [compose-stability.conf](build-logic/compose-stability.conf). `List`/`Set`/`Map` chỉ được coi là bất biến khi kiểu phần tử bên trong cũng bất biến. Đổi dữ liệu bằng `copy()`; sửa tại chỗ thì màn hình không vẽ lại.

## Xem trước và kiểm tra

- Màn mới hoặc sửa nhiều có `@Preview` cho từng trạng thái ở nền sáng và tối, thêm `fontScale = 1.3f` cho trạng thái có dữ liệu. Mẫu: [BookmarkPreview.kt](feature/bookmark/src/main/java/com/epubpro/feature/bookmark/BookmarkPreview.kt).
- Preview phải truyền `darkTheme = isSystemInDarkTheme()`, nếu không bản tối vẫn ra màu sáng.
- Test giao diện chạy trên JVM bằng Robolectric. Mẫu: [BookmarkContentTest.kt](feature/bookmark/src/test/java/com/epubpro/feature/bookmark/BookmarkContentTest.kt).
- Lệnh giống hệt lúc GitHub kiểm tra Pull Request và mỗi lần push lên `master`:

```bash
./gradlew testDebugUnitTest :domain:test :core:convert:test :app:lintDebug detekt --continue --stacktrace
```

Lint báo lỗi mới thì sửa code, không ghi thêm vào `app/lint-baseline.xml`.
