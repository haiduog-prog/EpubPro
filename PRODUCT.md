# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

- **Người dùng chính:** bản thân tác giả và một nhóm nhỏ người quen. App được phát hành qua APK / GitHub Release (`publish-apk.bat`, `docs/github-release-tester-guide.md`), chưa nhắm Play Store hay người dùng đại trà.
- **Tình huống:** đọc và nghe truyện dài bằng tiếng Việt (EPUB, web novel, truyện convert, truyện tranh), thường là nghe TTS chạy nền trong lúc làm việc khác, khoá màn hình hoặc đi đường.
- **Việc cần làm:** mở đúng chỗ đang đọc dở, bấm nghe, và để app đọc liên tục qua nhiều chương mà không phải can thiệp.

## Product Purpose

EpubPro biến sách và truyện tiếng Việt thành thứ có thể **nghe như audiobook** bằng giọng đọc AI chạy ngay trên máy, đồng thời là một trình đọc đầy đủ cho các nguồn truyện người dùng thật sự có (file EPUB, site web novel, truyện tranh). Thành công nghĩa là: nghe được nhiều giờ liền, không khựng giữa câu, không mất vị trí, không cần mạng cho phần đọc/nghe.

## Positioning

Điểm lõi cần giữ: **nghe truyện tiếng Việt bằng TTS neural offline**. Giọng VieNeu-TTS (Nano, Turbo với 26 giọng Việt) và sherpa-onnx chạy cục bộ, phát nền qua foreground service và MediaSession như một audiobook, có prefetch để không hở giữa các câu. Các tính năng khác phục vụ việc này, không cạnh tranh vị trí với nó.

## Operating Context

- Dùng trên điện thoại Android (minSdk 26, targetSdk 34), phần lớn thời gian ở trạng thái phát nền: notification, nút tai nghe/media key, widget, màn hình khoá.
- Nguồn nội dung: file EPUB/CBZ trong máy, sách scan qua OCR, site web novel và truyện tranh online (có site chặn hoặc đổi domain), kho truyện online trên backend riêng.
- Backend riêng trên VPS (`truyenrpg.duckdns.org`) với Supabase Auth: đồng bộ tiến độ đọc 2 chiều, upload EPUB, Book Bible.
- **Web reader đồng hành** (`web-reader/`): bản đọc trên trình duyệt cùng người dùng và cùng giọng điệu với app, dùng chung khái niệm kệ sách, lịch sử đọc và danh mục giọng TTS. App Android là sản phẩm chính; web reader đi theo, không dẫn hướng.
- Readexa (`readexa_*.md`) là sản phẩm tham khảo đã được phân tích, không phải cam kết thương hiệu.

## Capabilities and Constraints

- **Đọc:** EPUB (Readium + renderer riêng, lật trang ngang / cuộn dọc), truyện tranh CBZ và online, sách scan qua OCR (VietOCR ONNX) sang EPUB.
- **Nghe:** TTS offline nhiều backend, phát nền, hẹn giờ, theo dõi câu đang đọc.
- **Nguồn truyện:** tìm và cào web novel thành EPUB, gộp chương không mất dữ liệu, tải truyện tranh thành CBZ offline, xuất sách.
- **Đọc truyện convert:** convert Hán-Việt offline, AI viết lại thuần Việt, bộ lọc nội dung.
- **Book Bible:** hồ sơ nhân vật và dòng thời gian theo đúng chương đang đọc, không spoiler; chỉ gửi nội dung chương khi người dùng đồng ý theo từng sách.
- **Khác:** thư viện, đánh dấu, tìm kiếm toàn văn, khoá app bằng vân tay/PIN, ghim sách ra màn hình chính, widget.
- **Ràng buộc kỹ thuật:** Kotlin + Jetpack Compose, kiến trúc đa module (`app`, `domain`, `core:*`, `feature:*`); chuỗi UI nằm trong `core/designsystem/src/main/res/values/strings.xml`, không hardcode; token phiên lưu bằng Android Keystore, không log dữ liệu nhạy cảm.
- **Thuật ngữ:** Book Bible, web novel, truyện convert, thuần Việt, kệ sách, đọc tiếp.

## Brand Commitments

- Tên: **EpubPro** (`com.epubpro.app`).
- Giao diện chỉ bằng **tiếng Việt**; không có kế hoạch đa ngôn ngữ.

## Evidence on Hand

- App mẫu VieNeu-TTS trong `samples/vieneu-tts-sample`; danh mục giọng TTS thật (VieNeu Nano/Turbo, sherpa-onnx).
- Tài liệu thiết kế kỹ thuật trong `docs/` và kho learnings theo tính năng trong `.agents/learnings/`.
- Không có testimonial, số liệu người dùng, bảng giá hay báo chí. Không bịa thêm.

## Product Principles

1. **Nghe là luồng chính.** Mọi màn hình liên quan đọc phải cho người dùng bắt đầu hoặc tiếp tục nghe nhanh, và việc phát nền không được bị gián đoạn bởi UI.
2. **Offline trước.** Đọc, nghe, convert chạy trên máy; mạng chỉ dùng cho nguồn truyện online và đồng bộ.
3. **Không mất chỗ đọc.** Tiến độ, chương và vị trí luôn được giữ, qua đổi chương, đổi nguồn và đổi thiết bị.
4. **Dữ liệu của người dùng ở lại với họ.** Nội dung chỉ rời máy khi họ chọn (đồng bộ, upload, Book Bible có đồng ý).
5. **Công cụ cho người quen, không phải sản phẩm đại trà.** Ưu tiên độ tin cậy và sự tiện cho người đọc truyện dài hơn là onboarding hay tiếp thị.

## Accessibility & Inclusion

Theo chuẩn Android thông thường (touch target, `contentDescription`, hỗ trợ dark mode); chưa có cam kết WCAG hay TalkBack cụ thể.
