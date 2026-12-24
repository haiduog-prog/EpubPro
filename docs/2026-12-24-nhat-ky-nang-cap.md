# Nhật ký nâng cấp app Android

Bắt đầu 24/12/2026. Mỗi mục ghi: đổi gì cho người đọc, đã kiểm tra thế nào, còn lưu ý gì.
Máy thử: RMX1971, Android 11, bản debug, dùng sách thử riêng.

## Đã lên `master` (GitHub)

### 1. Dấu trang, tiến độ cuộn dọc, chỗ đang nghe
- Bấm dấu trang mở đúng trang đã đánh dấu; mở lại sách không còn lùi một trang.
- Cuộn dọc báo đúng phần trăm và nhớ đúng chỗ. Trước đây luôn báo trang 1 và 0%.
- Đóng Reader khi đang nghe vẫn lưu chỗ nghe trong chương.
- Kiểm tra: 460 unit test đạt; đã thử trên máy.
- Lưu ý: máy thử không có giọng đọc nào dùng được, nên chưa nghe thử bằng giọng thật.

## Đã commit trên máy tính, chưa push

### 2. Mép trái không còn nuốt thao tác lật trang
- Chạm và vuốt ngang ở dải 36dp bên trái giờ lật trang bình thường; vuốt dọc vẫn chỉnh độ sáng.
- Bảng phần trăm độ sáng có nền đặc, chữ sách không lọt qua.
- Kiểm tra: đã thử chạm, vuốt ngang và vuốt dọc ở mép trên máy.
- Lưu ý: vuốt ngang từ sát mép (khoảng 20px) vẫn là cử chỉ Trở về của Android.

### 3. Mục lục có ô tìm, nhảy theo số chương
- Gõ số thì chương đúng số đứng đầu; bấm Đi (Go) trên bàn phím là mở luôn. Gõ chữ thì tìm không cần dấu.
- Mục lục mở ngay tại chương đang đọc, có nút quay về chương đó.
- Thanh dưới ghi số theo tên chương. Trước đây sách có trang bìa bị lệch, ví dụ đọc chương 120 mà ghi 122.
- Kiểm tra: đã thử với sách 150 chương trên máy, gồm trường hợp không có kết quả và khi bàn phím mở.
