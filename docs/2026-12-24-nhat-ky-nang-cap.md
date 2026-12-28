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

### 4. Tìm trong nội dung sách ngay từ Reader
- Menu ⋮ có mục "Tìm trong sách"; ô tìm của mục lục cũng có dòng tìm trong nội dung. Gõ không dấu vẫn ra.
- Kết quả gom theo chương, tô đậm chỗ khớp; bấm vào mở đúng trang chứa đoạn đó.
- Sau khi nhảy bằng tìm kiếm hoặc mục lục, thanh dưới có nút "Về chỗ vừa đọc". Đọc tiếp qua 2 chương thì nút tự ẩn.
- Sửa kèm: trang cũ báo vị trí trễ có thể ghi đè chỗ vừa mở; bàn phím không còn che trang sách khi quay về Reader.
- Kiểm tra: toàn bộ unit test đạt; trên máy, sách 800 chương (8,5 triệu ký tự) tìm hết trong chưa tới 2 giây.
- Lưu ý: hiện tối đa 300 kết quả đầu. Sách chưa lập chỉ mục xong thì màn tìm sẽ báo.

### 5. Truyện online đã tải mở bằng Reader đầy đủ
- Màn chi tiết truyện có nút "Đọc sách đã tải", mở thẳng Reader có nghe, lật trang và tìm trong sách.
- Đọc online tới đâu, mở bản đã tải sẽ được mời chuyển tới đúng chỗ đó, kể cả khi mất mạng hoặc chưa đăng nhập.
- Sửa kèm: chữ trên nút tải bị cắt mất dòng dưới.
- Kiểm tra: thử trọn luồng đọc online, tải về, mở bản đã tải trên máy với máy chủ giả (máy thử chưa đăng nhập kho thật).
- Lưu ý: bấm vào từng chương trong danh sách vẫn đọc online như cũ, vì bản tải về có thể cũ hơn bản trên server.

### 6. Màn đọc online: chuyển chương và cỡ chữ
- Cuối chương có nút "Chương trước" và "Chương sau", không phải quay về danh sách nữa. Chương cuối báo đã đọc tới chương mới nhất.
- Chữ, giãn dòng và lề dùng chung cài đặt với Reader. Menu ⋮ chỉnh được cỡ chữ, đổi xong vẫn đứng đúng đoạn đang đọc.
- Thanh trên hiện tên chương thay vì chỉ số chương.
- Kiểm tra: 2 unit test mới; thử trên máy với máy chủ giả, đã xóa truyện thử và khôi phục địa chỉ máy chủ gốc.
- Lưu ý: đổi cỡ chữ ở đây cũng đổi cỡ chữ của Reader.

### 7. Cuộn dọc: kéo để sang chương
- Ở cuối chương, kéo tiếp lên rồi thả tay thì sang chương sau. Ở đầu chương, kéo xuống thì về chương trước. Có gợi ý hiện trong lúc kéo, kéo ngược lại trước khi thả là hủy.
- Một cú vuốt từ giữa chương chỉ đưa tới cuối chương, không nhảy luôn sang chương khác.
- Lùi chương khi cuộn dọc giờ mở ở cuối chương trước. Trước đây luôn mở ở đầu chương.
- Dòng "Chương 52 / 150" ở chân trang có nền, không còn đè lên chữ khi cuộn dọc.
- Kiểm tra: 8 unit test mới; thử trên máy cả hai chiều, chương đầu, chương cuối, và lật ngang qua ranh giới chương.

### 8. Nghe truyện: theo từng câu, báo lỗi rõ
- Tô đúng câu đang đọc thay vì tô cả đoạn. Đoạn đang đọc vẫn có vạch bên trái.
- Đoạn dài vắt qua hai trang thì trang tự lật khi câu đọc sang trang sau. Trước đây phải đợi hết đoạn mới lật.
- Lật đi xem chỗ khác trong lúc nghe thì không bị kéo về ngay, tới đoạn mới mới theo tiếp.
- Bấm nghe thì bắt đầu từ câu đầu tiên trên trang đang xem, không đọc lại từ đầu đoạn ở trang trước.
- Dừng nghe thì bỏ vệt tô. Trước đây vệt tô nằm lại trên trang.
- Giọng đọc hỏng thì màn nghe và thanh nghe báo lý do, có nút "Chọn giọng khác" và "Thử lại". Trước đây màn trống trơn.
- Giọng đọc hỏng thì giữ nguyên chỗ nghe. Trước đây mỗi lần bấm phát bị nhảy qua hai câu.
- Kiểm tra: 3 unit test mới; thử trên máy việc tô câu, lật trang, cuộn dọc và lỗi giọng đọc. **Chưa nghe thử được bằng giọng thật**, vì máy đang cắm không có giọng đọc nào dùng được.

### 9. Tô màu đoạn văn và "Nghe từ đây"
- Giữ chữ để chọn, thanh công cụ có thêm "Tô màu" và "Nghe từ đây", cạnh "Thay thế" có sẵn. "Sao chép" chuyển vào dấu ba chấm.
- Đoạn tô màu hiện ngay trên trang và còn đó khi mở lại sách. Trước đây app có tab Highlights nhưng không có cách nào tạo highlight.
- Chạm vào đoạn đã tô để ghi chú (tự lưu khi đóng), nghe từ đó, hoặc bỏ tô.
- "Nghe từ đây" đọc từ đúng câu đang chọn. Chưa thiết lập giọng thì mở phần thiết lập trước, xong vẫn bắt đầu từ câu đó.
- Bản AI hoặc bản Convert có chữ khác bản gốc thì đoạn tô không hiện ở bản đó, tránh tô nhầm chỗ.
- Kiểm tra: 6 unit test mới; thử trên máy việc chọn qua hai đoạn, lật chương hai chiều, nền tối, mở từ tab Highlights, ghi chú và bỏ tô. "Nghe từ đây" mới kiểm được chỗ bắt đầu, chưa nghe được tiếng (lý do như mục 8).

### 10. Nghe thẳng từ kệ sách
- Mỗi sách trên kệ có nút "Nghe": bấm là mở sách và phát ngay từ chỗ đang đọc dở. Trước đây phải mở sách, bấm tai nghe rồi bấm phát. Truyện tranh không có nút này.
- Đang nghe mà ra khỏi sách thì cả bốn tab chính đều có thanh nghe ở đáy: tên sách, câu đang đọc, phát/tạm dừng, tắt. Chạm vào thanh để mở lại màn nghe.
- Chưa thiết lập giọng thì nút "Nghe" mở phần thiết lập trước, xong vẫn đọc từ đúng chỗ.
- Kiểm tra: 4 unit test mới; thử trên máy nút Nghe, vị trí bắt đầu, thanh nghe ở bốn tab, mở lại, tắt, nền sáng và tối. Máy thử không có giọng dùng được nên chỉ thấy thanh nghe ở trạng thái báo lỗi, chưa thấy lúc đang phát.

### 11. Thanh kéo tới trang bất kỳ
- Thanh dưới của Reader có thanh kéo giữa hai nút chuyển chương. Kéo tới đâu trang phía sau đổi tới đó, dùng được cả khi lật ngang và cuộn dọc.
- Kéo xong hiện nút "Về chỗ vừa đọc". Kéo thêm vài lần để chỉnh cho đúng chỗ vẫn quay về được trang đọc ban đầu.
- Sửa kèm: thanh nghe không còn đè lên dòng "Về chỗ vừa đọc"; thanh trên và thanh dưới có nền đặc, chữ sách không lộ mờ qua.
- Kiểm tra: 3 unit test mới; thử trên máy kéo chậm, kéo rất nhanh (mép trang vẫn khớp), quay về, lật sang chương sau ngay khi vừa kéo, cuộn dọc và nền tối.

### 12. Dấu trang và đoạn tô màu ngay trong Reader
- Bảng mục lục có ba tab: Mục lục, Dấu trang, Tô màu. Trước đây muốn xem dấu trang phải thoát ra kệ sách.
- Mỗi dấu trang kèm câu trích ở chỗ đánh dấu, nên phân biệt được nhiều dấu trong cùng một chương. Danh sách xếp theo thứ tự trong sách.
- Mở lần lượt nhiều chỗ để xem lại thì nút "Về chỗ vừa đọc" vẫn đưa về trang đọc ban đầu.
- Nút dấu trang giờ là bật/tắt: trang đã đánh dấu thì biểu tượng tô đặc, bấm lần nữa là bỏ. Trước đây bấm hai lần tạo hai dấu giống nhau. Đổi cỡ chữ hay cuộn dọc vẫn nhận đúng trang.
- Các màn dùng chung chữ "dấu trang" và "đoạn tô màu" thay cho "bookmark" và "highlight".
- Kiểm tra: 4 unit test mới; thử trên máy đánh dấu, bỏ dấu, mở từng dấu, quay về, chữ 18 và 24, lật ngang, cuộn dọc, nền sáng và tối.

### 13. Sao lưu và khôi phục cả thư viện
- Tab Cá nhân có nhóm "Dữ liệu thư viện": sao lưu ra một file, hoặc khôi phục từ file đó. Trước đây mất máy hay gỡ app là mất hết sách, chỗ đọc và dấu trang.
- File sao lưu gồm chỗ đang đọc, dấu trang, đoạn tô màu, quy tắc AI, tên riêng Convert, nguồn truyện web, cài đặt đọc và quy tắc lọc. Kèm file sách hay không là do bạn chọn, có ghi trước dung lượng.
- Khôi phục là gộp, không xóa hay ghi đè: chỗ đọc nào mới hơn thì giữ, chạy lại nhiều lần không nhân đôi. Có màn xem trước để biết sẽ thêm mấy sách trước khi đồng ý.
- Lưu xong app đọc lại cả file rồi mới báo xong. Dừng giữa chừng không để lại sách dở trên kệ.
- Không có trong file: phiên đăng nhập, khóa AI, cookie, cài đặt giọng đọc, từ điển Convert chung, bản dịch AI đã lưu tạm. File không có mật khẩu.
- Tham khảo cách kiểm tra file sao lưu của Mihon (Apache-2.0), không chép code.
- Kiểm tra: 21 unit test mới; thử trên máy sao lưu đủ 4 sách, xóa rồi lấy lại 2 sách thử (chỗ đọc, dấu trang, tìm trong sách đều về đúng), khôi phục lần hai, dừng giữa chừng, file sai, bản không kèm file, nền tối và chữ lớn. Sách 800 chương mất khoảng 15 giây để lấy lại vì phải lập lại chỉ mục tìm kiếm. Chưa thử chuyển sang máy khác.

### 14. Màn dấu trang và đoạn tô màu mở từ kệ
- Danh sách gom theo sách, sách nào có chỗ lưu mới nhất đứng trên. Mỗi dấu trang có câu trích, mỗi đoạn tô có tên chương. Trước đây hai dấu trong cùng chương trông y hệt nhau.
- Xóa nhầm thì bấm "Hoàn tác" trong khoảng 10 giây là lấy lại nguyên vẹn, gồm cả ghi chú. Trước đây bấm thùng rác là mất luôn.
- Chưa có gì thì màn hướng dẫn cách đánh dấu và tô màu.
- Sửa kèm: nút trên mọi thanh thông báo của app đang có màu tím mặc định của Material, nay theo đúng bộ màu đang chọn ở cả nền sáng và tối.
- Kiểm tra: 8 unit test mới; thử trên máy mở đúng trang từ dấu trang, xóa liên tiếp hai dấu rồi hoàn tác, nền sáng, nền tối, chữ lớn. Hoàn tác đoạn tô màu mới kiểm bằng unit test.

### 15. Nhập truyện dạng .txt
- Chọn file `.txt` từ máy, từ Google Drive, hoặc bấm "Mở bằng EpubPro" / chia sẻ file `.txt` từ app khác là thành sách có mục lục, đọc và nghe như EPUB. Trước đây app không nhận định dạng này.
- Tự tách chương: "Chương 12: …", "Hồi thứ nhất", "Quyển 1 - Chương 3", "Đệ thập nhị chương", "第十二章", "Ngoại truyện", hoặc chỉ đánh số "1.", "2.". Câu văn tình cờ có chữ "Chương 5" không bị tách nhầm. File không có tiêu đề nào thì chia thành từng phần dài vừa phải.
- Tự nhận bảng mã: UTF-8, UTF-16, Windows-1258 (file Việt cũ), GBK (bản gốc tiếng Trung). Chưa hỗ trợ file gõ bằng font cũ kiểu TCVN3 (.VnTime) và VNI.
- Bỏ phần làm giọng đọc đọc thừa: mục lục ở đầu file, tiêu đề lặp, dòng kẻ. Tên sách và tác giả ghi trong file được lấy làm thông tin sách. File bị ngắt dòng cứng giữa câu được ghép lại thành đoạn.
- Giới hạn 50 MiB (truyện 5.000 chương khoảng 40 MB).
- Sửa kèm: sách không ghi tác giả hiện "Chưa rõ tác giả" thay cho "Unknown Author".
- Tham khảo cách tách quyển và chương của kaf-cli, không chép code.
- Kiểm tra: 18 unit test mới; thử trên máy file có mục lục và hai quyển, file Windows-1258, file 3.000 chương (14 MB) và file hỏng. Chọn file qua bộ chọn của hệ thống chưa thử tới bước cuối, mới thử đường "Mở bằng".

### 16. Nhập truyện dài nhanh hơn
- Truyện 3.000 chương (14 MB) trên máy thật: mở đọc được sau khoảng 10–15 giây, trước đây phải đợi 42–48 giây. Lập xong phần tìm kiếm sau 14–20 giây.
- Mở đọc được ngay khi sách vào kệ, phần tìm trong sách lập tiếp ở nền. Trong lúc đó "Tìm trong sách" chỉ thấy các chương đã lập xong.
- EPUB dài cũng nhanh hơn ở khâu đọc mục lục và lập chỉ mục, gồm cả truyện tải từ kho và lúc khôi phục sao lưu.
- Chỉ dùng tối đa nửa số nhân CPU để không làm khựng giọng đọc khi đang nghe.
- Kiểm tra: 3 unit test mới, trong đó 20.000 đoạn HTML ngẫu nhiên cho cùng kết quả giữa cách nhanh và cách cũ; trên máy, dữ liệu tìm kiếm của truyện 3.000 chương giống hệt bản lập bằng cách cũ. Số đo là của bản debug.

### 17. Sắp xếp kệ sách, tìm sách gõ không dấu
- Nút sắp xếp nằm cuối hàng bộ lọc: Đọc gần đây, Mới thêm, Tên sách A–Z, Tác giả A–Z. App nhớ lựa chọn cho lần sau.
- Xếp theo tên bỏ qua nhãn đầu như "[Dịch]", "【Full】", theo bảng chữ cái tiếng Việt, "Tập 2" đứng trước "Tập 10". Sách chưa rõ tác giả nằm cuối.
- Ô tìm trên kệ nhận chữ không dấu: gõ "ma thu lanh" ra "Ma Thú Lãnh Chúa". Trước đây phải gõ đúng dấu.
- Sửa kèm: mục lọc không có sách từng báo "Không tìm thấy “”", nay báo "Chưa có sách nào ở mục này"; nhãn "Kho truyện" ở thanh dưới không còn xuống dòng khi để chữ lớn.
- Kiểm tra: 5 unit test mới; thử trên máy bốn kiểu xếp, tìm không dấu, mục trống, chữ lớn, mở lại app vẫn giữ kiểu xếp.

### 18. Làm lại màn nghe toàn màn hình
- Hẹn giờ đếm ngược thật ngay trên nút ("14:32"). Hết giờ thì đọc nốt câu rồi mới dừng, lần sau nghe tiếp từ câu kế. Trước đây nút đứng yên ở "15 phút", ngắt giữa câu, và mở lại sách thì tưởng như chưa hẹn dù giờ vẫn chạy.
- Hẹn "Hết chương" vẫn cho bấm sang chương khác; trước đây bấm tiếp ở câu cuối là dừng luôn.
- Có tên chương đang nghe và nút chương trước / chương sau. Đang nghe giữa chương thì nút chương trước về đầu chương, bấm lần nữa mới lùi chương.
- Kéo thanh tiến độ chỉ nhảy khi thả tay. Trước đây giọng đọc khởi động lại liên tục trong lúc kéo.
- Thời gian đã nghe và còn lại khớp với thông báo và màn hình khóa. Trước đây ước thô 5 giây mỗi câu.
- Hiện bìa thật của sách. Câu dài hoặc chữ lớn thì cuộn được, không bị cắt.
- Kiểm tra: 5 unit test mới; thử trên máy bằng một giọng giả không phát tiếng (chỉ dùng lúc thử, đã gỡ): hết giờ khi đã rời sách, hết chương, đổi chương lúc đang nghe và lúc đã dừng, kéo thanh, mở lại sách, sách tên dài có bìa, chữ lớn, nền tối. Chưa thử bằng giọng thật vì máy chưa có giọng dùng được.

### 19. Tìm trong sách tự lập nốt phần còn thiếu
- App bị tắt giữa lúc nhập truyện dài thì trước đây sách đó chỉ tìm được một phần mãi mãi, không báo gì. Nay lần mở app sau tự làm nốt từ chỗ dở; mở "Tìm trong sách" cũng tự bổ sung nếu còn thiếu.
- Truyện rất dài nhập từ trước mà bị sót chương cuối cũng được bổ sung khi mở màn tìm, không cần nhập lại.
- Màn tìm báo "Đang chuẩn bị dữ liệu tìm kiếm: 1480/3000 chương" và hiện ngay kết quả của phần đã có; xong thì tự tìm lại từ khóa đang gõ.
- Bỏ câu khuyên "Hãy xóa rồi thêm lại sách", vì làm theo là mất chỗ đọc và dấu trang.
- Sửa kèm: đọc xong một cuốn rồi quay ra kệ, cuốn đó lên đầu nhưng bị khuất phía trên; nay kệ tự về đầu nếu trước đó đang ở đầu.
- Kiểm tra: 4 unit test mới; trên máy tắt app khi mới lập 800/3.000 chương, mở lại đủ 3.000 chương không trùng, tìm được chữ ở chương 2990.

### 20. Lịch sử nghe: tìm lại chỗ đã ngủ quên
- Khi đang nghe, app tự ghi một mốc cứ 5 phút: giờ, chương và câu đang đọc. Mở bằng biểu tượng đồng hồ ở góc phải màn nghe, chia theo Hôm nay / Hôm qua / ngày.
- Bấm vào một mốc là nghe lại từ đúng câu đó, kể cả ở chương khác hoặc khi đã dừng nghe từ hôm trước.
- Trước khi nhảy, chỗ đang nghe cũng được ghi lại, nên bấm nhầm vẫn quay về được.
- Giữ khoảng 10 giờ nghe gần nhất cho từng sách, chỉ nằm trên máy, xóa sách là xóa theo. Chưa đưa vào bản sao lưu.
- Kiểm tra: 7 unit test mới; thử trên máy bằng giọng giả với mốc rút xuống 12 giây (đã gỡ): nhảy giữa hai chương khi đang nghe, nhảy khi đã dừng, chữ lớn.

### 21. Nút tai nghe chuyển được cả chương
- Cài đặt âm thanh có thêm công tắc "Nút trước/sau chuyển cả chương", dùng cho nút trên tai nghe, màn hình khóa và thông báo. Mặc định tắt, giữ cách cũ là chuyển từng câu.
- Mọi lần chuyển chương bằng nút (cả trong màn nghe) đều ghi lại chỗ đang nghe vào Lịch sử nghe, nên lỡ bấm vẫn quay về được. Bấm lướt nhiều chương liền thì không ghi mốc thừa.
- Khi thông báo của app bị tắt trong máy, thẻ này nói rõ vì sao màn hình khóa không có nút điều khiển, kèm nút mở thẳng trang cài đặt thông báo.
- Kiểm tra: phím trước/sau giả lập tai nghe chạy đúng ở cả hai chế độ trên máy. **Chưa xem được nhãn nút trên thông báo**, vì máy thử đang tắt thông báo của EpubPro và tôi không tự bật; phần này dùng chung một hàm với nút tai nghe.

### 22. Trình duyệt trong app nhận link truyện .txt
- Trang có link `.txt`, hoặc đang mở thẳng một file `.txt`, giờ có thanh "Tải TXT" để thêm vào kệ; trước đây file chỉ hiện thành trang chữ, không lấy về được.
- Bỏ qua các file kỹ thuật của website (`robots.txt`, `license.txt`…). Trang nào đọc thẳng được bằng Reader thì vẫn ưu tiên gợi ý đọc.
- Kiểm tra: unit test nhận link; trên máy mở một file `.txt` công khai, thanh gợi ý và hộp thoại xác nhận hiện đúng. **Chưa bấm tải thật**, vì tôi không tự tải file về máy bạn; phần nhập TXT sau khi tải là phần đã thử ở mục 15.

### 23. Ô địa chỉ của trình duyệt đọc được tên trang
- Trước đây ô chỉ đủ chỗ hiện "https://ww". Giờ bình thường hiện tên trang (ví dụ `rfc-editor.org`), chạm vào thì ô mở rộng, hiện đủ địa chỉ và có nút xóa nhanh.
- Bấm ra ngoài khi đang gõ dở thì ô trở lại trang đang mở.
- Kiểm tra: đã xem ảnh và thử sửa, xóa, bỏ dở, mở địa chỉ mới trên máy.

### 24. Tự sao lưu thư viện mỗi tuần
- Tab Cá nhân, nhóm "Dữ liệu thư viện", có mục "Tự sao lưu hằng tuần": chọn thư mục một lần, app lưu ngay một bản để chắc là ghi được, sau đó mỗi tuần một bản lúc máy đang sạc. Kèm file sách hay không là do bạn chọn.
- Giữ 2 bản mới nhất. Bản mới ghi xong và đọc lại được rồi mới xóa bản cũ, và chỉ xóa file do chính app tạo.
- Thư mục bị xóa hoặc mất quyền thì mục này báo rõ và bảo chọn lại, không im lặng.
- Vì sao cần: Android có tự sao lưu dữ liệu app lên Google nhưng chỉ nhận tối đa 25 MB. App gửi cả sách, chỉ mục và gói giọng đọc nên thường vượt mức đó và cả gói bị bỏ.
- Tham khảo cách giữ vài bản gần nhất của Mihon (Apache-2.0), không chép code.
- Kiểm tra: 5 unit test mới; trên máy đã chọn thư mục thật, lưu bản đầu (18 sách, 36 MB), chạy lượt nền, tắt. Lượt nền được ép chạy ngay để thử (đã gỡ), **chưa chờ đủ một tuần thật** và chưa thử trường hợp mất thư mục trên máy.

### 25. Nhập sách lỗi thì báo một lần và nói rõ lý do
- Mở file từ app khác mà lỗi, trước đây hiện hai thông báo khác nhau cùng lúc; giờ chỉ còn một.
- Nhập bằng nút "+" mà lỗi, trước đây chỉ có câu chung "Không thể chuyển đổi file sách". Giờ nêu tên file và lý do: file hỏng, có DRM, quá lớn, bố cục cố định hoặc máy hết chỗ.
- Kiểm tra: test kho lưu, kệ sách, app đạt; trên máy thử file hỏng theo cả hai đường.

### 26. Tấm "Thêm sách mới" gọn trong một màn
- Trước đây là 7 thẻ to, dài hơn cả màn hình, và "Chọn file sách từ thiết bị" bị khuất phải kéo mới thấy. Giờ là danh sách gọn, chia hai nhóm "Trong máy" và "Qua mạng", file trong máy nằm đầu tiên, mở ra thấy hết.
- Lời giải thích ngắn lại, bỏ chữ "backend".
- Kiểm tra: test kệ sách đạt; trên máy xem ở cỡ chữ thường và 1.3, mở thử bộ chọn file. Chưa xem ở nền tối (chỉ dùng màu của theme).

### 27. Giọng đọc bỏ qua ký hiệu trang trí
- Dòng ngắt cảnh như `***`, `———`, `◆◇◆` được bỏ qua. Trước đây giọng hệ thống có thể đọc tên ký hiệu, còn giọng Piper không tạo được âm thanh cho dòng đó và báo lỗi, phải thử lại rồi mới đi tiếp.
- Trong câu: bỏ emoji, link, `~`, `*`, ngoặc kiểu Trung `「」《》【】`; gộp `!!!`, `......`, `——`. `100°C`, `3~5 ngày`, `C++`, `5%` vẫn đọc đủ. Chữ trên màn hình giữ nguyên.
- Tham khảo: Legado (GPL-3.0) cũng bỏ đoạn chỉ có ký hiệu. Chỉ lấy ý, không chép code.
- Kiểm tra: 3 unit test mới; trên máy nghe thử một truyện có đủ các ký hiệu trên bằng giọng câm (đã gỡ), câu đưa đi đọc đều đúng. Link có dấu `?` vẫn sót phần sau dấu đó. **Chưa nghe bằng giọng thật** vì máy không có giọng dùng được.

### 28. Báo khi máy tự tắt app lúc đang nghe
- Nhiều hãng máy tự tắt app chạy nền để tiết kiệm pin, khi đó truyện ngừng đọc mà không rõ vì sao. Lần mở app sau, app báo lần nghe trước bị ngắt lúc mấy giờ và có nút mở thẳng trang Thông tin ứng dụng để cho chạy nền.
- Chỉ báo khi chính hệ thống ghi nhận app bị tắt trong lúc đang đọc, mỗi lần một thông báo. App tự lỗi, bạn buộc dừng hoặc cài bản mới thì không báo. Cần Android 11 trở lên.
- Kiểm tra: 1 unit test mới; trên máy cho app đang nghe nhận `SIGKILL` rồi mở lại: báo đúng, nút mở đúng trang, không báo lại lần hai. Mã thử đã gỡ. **Chưa gặp lần bị hãng máy tắt thật**; nếu máy tắt theo kiểu "buộc dừng" thì app không phân biệt được với bạn tự buộc dừng nên không báo.

### 29. Mở lại cùng một file không tạo thêm bản trùng
- Bấm một file TXT, MOBI, CBZ... trong trình quản lý file nhiều lần, trước đây mỗi lần kệ sách lại thêm một bản y hệt. Giờ app nhận ra đúng file đó, báo đã có trên kệ và mở tiếp ở chỗ đang đọc dở. Nhập bằng nút "+" hoặc tải lại từ trình duyệt cũng vậy.
- So bằng dấu SHA-256 của toàn bộ file gốc, không so theo tên. File khác nội dung vẫn được nhập; EPUB trùng ID nhưng khác nội dung vẫn hỏi như cũ.
- Chỉ nhận ra các file nhập từ bản này trở đi. Các bản trùng đã có thì xóa tay.
- Kiểm tra: 1 unit test mới; trên máy mở hai lần cùng một file: kệ chỉ thêm một bản, lần sau mở đúng chương 2 đang đọc. Đường nút "+" và trình duyệt mới kiểm bằng test và build, chưa bấm thử trên máy.

### 30. Bấm nút phát trên tai nghe để nghe tiếp, kể cả khi app đã đóng
- Trước đây hết hẹn giờ, đã dừng nghe hoặc máy đã tắt app thì nút phát trên tai nghe không làm gì (hoặc mở app nhạc khác); phải lấy máy ra mở app. Giờ nút phát đọc tiếp cuốn gần nhất tại đúng câu đang dở.
- Chỉ nút phát (và nút giữa của tai nghe dây) mới bắt đầu nghe; nút tạm dừng, dừng, tới, lùi thì không. Nếu app khác vừa phát nhạc sau EpubPro thì nút vẫn thuộc về app đó, do Android quyết định.
- Không chạy được sau khi "Buộc dừng" trong cài đặt máy.
- Kiểm tra: 1 unit test mới; trên máy (giọng câm) gửi phím phát khi dịch vụ nghe đã đóng và khi tiến trình app đã chết hẳn: cả hai lần đều đọc tiếp đúng câu. Chưa thử với tai nghe Bluetooth thật và máy Android 12 trở lên.

### 31. Nghe tiếp sau khi nghỉ thì tự đọc lại vài câu
- Nghỉ hơn 5 phút rồi nghe tiếp, app lùi lại khoảng 7 giây; hơn 1 giờ thì khoảng 15 giây; hơn 1 ngày thì khoảng nửa phút. Luôn lùi trọn câu và không lùi sang chương trước.
- Có tác dụng với mọi cách nghe tiếp: nút Nghe trên kệ, nút phát trong Reader, thông báo, widget, tai nghe. Khi bạn tự chọn một câu để nghe hoặc nghe lại từ lịch sử thì đọc đúng câu đó, không lùi.
- Tắt được ở Cá nhân → Giọng đọc và âm thanh → "Đọc lại vài câu sau khi nghỉ". Mặc định bật.
- Kiểm tra: 2 unit test mới; trên máy (giọng câm) nghỉ 2 phút không lùi, 10 phút lùi 2 câu, 90 phút lùi 7 câu (các lần này chỉnh mốc giờ trong dữ liệu app), và một lần nghỉ thật hơn 5 phút rồi bấm phím phát thì lùi 1 câu.

### 32. Chân trang Reader cho biết còn bao nhiêu phút thì hết chương
- Dòng "Trang 4 / 6" giờ có thêm "còn 2 phút"; cuộn dọc thì là "Chương 1 / 3000 • còn 2 phút" (số phút là của chương đang đọc, không phải cả truyện). Tắt chung với lựa chọn hiện thanh trạng thái đọc đã có.
- Lần đầu tính theo mức đọc thông thường (khoảng 250 tiếng mỗi phút), sau đó tự học theo tốc độ lật trang của bạn. Lướt nhanh, để máy đó, nhảy trang, thoát app giữa chừng đều không tính. Đang nghe thì không hiện, vì màn nghe đã có thời gian riêng.
- Tốc độ đọc chỉ lưu trong máy (và đi theo cài đặt đọc trong bản sao lưu của bạn), không gửi đi đâu.
- Sửa kèm: dòng "Đang nạp EPUB: ..." trên kệ đổi thành "Đang nạp sách: ...", vì giờ nhập được cả TXT, MOBI, CBZ.
- Kiểm tra: 4 unit test mới; trên máy xem ở lật ngang, cuộn dọc, cỡ chữ 1.0 và 1.3; lật chậm thì tốc độ được cập nhật, lướt nhanh thì không. Chưa so với thời gian đọc thật của một người.

### 33. Sửa từ giọng đọc phát âm sai mà không đổi chữ trên trang
- Quy tắc "Thay thế từ ngữ" có thêm lựa chọn "Chỉ đổi khi đọc thành tiếng". Ví dụ đặt "HP" → "hát pê": giọng đọc nói "hát pê", trang sách và câu đang đọc vẫn hiện "HP". Để trống ô thay thế thì giọng đọc bỏ qua từ đó.
- Dùng được ở cả hai chỗ: bôi đen chữ trong sách → "Thay thế", và Cá nhân → "Lọc nội dung". Trong danh sách, quy tắc loại này có dòng "Chỉ khi đọc thành tiếng".
- Quy tắc cũ giữ nguyên cách hoạt động. Một từ có thể có cả hai loại quy tắc: đổi chữ trước, đổi cách đọc sau. Bản sao lưu có lưu lựa chọn này.
- Sửa kèm: bảng "Sửa quy tắc thay thế" mở lên bị che mất nút Lưu, giờ mở đủ và cuộn được.
- Kiểm tra: 2 unit test mới, mở rộng 2 test sao lưu; trên máy (giọng câm) đặt "xa" → "XYZ": giọng đọc nhận "XYZ", chữ trên trang và tên chương vẫn là "xa"; sửa và tắt lựa chọn trong Cài đặt lưu đúng. Chưa nghe bằng giọng thật.

### 34. Chọn nhiều sách trên kệ để xóa một lần
- Nhấn giữ một cuốn (hoặc menu ⋮ → "Chọn nhiều sách") để vào chế độ chọn, chạm để chọn thêm, có nút "Chọn tất cả". Gõ tên vào ô tìm kiếm hay chọn bộ lọc rồi "Chọn tất cả" là gom được cả loạt bản trùng.
- Trước khi xóa, app liệt kê tên các cuốn sắp mất. Cuốn đang bị ô tìm kiếm hoặc bộ lọc che đi thì không bị xóa, dù đã chọn từ trước.
- Sách biến khỏi kệ ngay khi bạn đồng ý; trước đây truyện vài nghìn chương nằm lại thêm khoảng một giây như chưa xóa. Xóa lỗi cuốn nào thì cuốn đó hiện lại kèm thông báo.
- Kiểm tra: trên máy chọn và xóa 11 rồi 5 sách thử, file và dữ liệu của chúng mất hẳn, các cuốn khác còn nguyên; phím Quay lại thoát chế độ chọn. Phần này không có unit test riêng.

### 35. Sửa tên sách, tác giả và ảnh bìa
- Menu ⋮ của sách → "Sửa thông tin sách": đổi tên, tác giả và chọn ảnh bìa từ máy. Tiện nhất cho truyện nhập từ TXT, vốn lấy tên file làm tên sách và "Chưa rõ tác giả". File sách không bị đổi.
- Sau khi sửa, cập nhật truyện (nhập đè bản mới, tải thêm chương) không ghi đè phần bạn đã sửa. Phần chưa sửa vẫn lấy theo bản mới. Bản sao lưu cũng giữ tên và bìa đã sửa.
- Ảnh chụp dọc hiện đúng chiều và được thu nhỏ trước khi lưu.
- Kiểm tra: 4 unit test mới; trên máy sửa một truyện TXT và một EPUB, rồi nhập đè hai bản mới có tên khác của cuốn EPUB: tên và bìa tự đặt còn nguyên. Lưu ý: đổi tên khi đang nghe chính cuốn đó thì thông báo và widget vẫn hiện tên cũ tới lần nghe sau. Khôi phục sao lưu mới kiểm bằng unit test.

### 36. Mọi chữ app hiện ra đều nằm trong `strings.xml`
- Trước đây hơn 20 file còn viết thẳng chữ trong code. Giờ sửa một chỗ là đổi ở mọi màn, và sau này dịch app sang tiếng khác được.
- Thông báo lỗi dễ hiểu hơn: lỗi mở sách, lỗi AI, lỗi tải hồ sơ Book Bible, nhập sách thất bại và tải giọng Sherpa trước đây có lúc hiện nguyên câu kỹ thuật (lỗi giọng Sherpa còn hiện nhầm thành "Lỗi khi phát thử VieNeu"), giờ là câu tiếng Việt nói rõ chuyện gì xảy ra.
- Vài chữ đổi cho thống nhất: trong Reader "Sepia" thành "Ấm", "Tốc độ trượt lật trang" thành "Tốc độ lật trang"; mô tả giọng "Giọng đọc tự nhiên" thành "Phong cách tự nhiên"; tính năng AI chỉ còn một tên là "AI thuần Việt".
- Cố ý để lại trong code, vì không phải chữ của giao diện hoặc đổi là hỏng: log, mẫu nhận dạng tên chương, từ khóa so khớp của Book Bible, câu lệnh gửi cho AI, tên riêng của giọng đọc, tên "Chương N" app tự đặt lúc nhập sách (được lưu vào sách), dữ liệu xem trước, và ký hiệu như "←", "1.2x".
- Phần còn lại (màn đọc online và màn chi tiết truyện online) đã sửa ở mục 52.
- Kiểm tra: quét lại toàn bộ code bằng script; 4 unit test mới, sửa 5 file test cũ; trên máy so ảnh trước và sau của các màn cài đặt.

### 37. Reader và màn nghe dựng lại ít hơn
- Lật trang, cuộn hoặc nghe tới câu mới thì chỉ dựng lại chỗ có số hay chữ đổi (số trang, thanh trượt, câu đang đọc). Trước đây mỗi lần như vậy gần như dựng lại cả màn. Giao diện và cách dùng không đổi.
- Số đo trên máy thử, bản release, trước → sau (thời gian máy dựng giao diện / số hàm Compose phải chạy lại):

| Thao tác | Thời gian | Số hàm |
|---|---|---|
| Lật 12 trang | 37 → 12 ms | 1128 → 168 |
| Nghe 12 giây, thanh nghe nhỏ | 121 → 24 ms | 4198 → 444 |
| Nghe 12 giây, trình phát toàn màn | 358 → 132 ms | 16705 → 2964 |
| Mở kệ sách 12 giây lúc đang nghe | 137 → 18 ms | 7254 → 426 |
| Bật tắt thanh công cụ 6 lần | 290 → 262 ms | 5682 → 2928 |
| Sang chương 4 lần | 106 → 88 ms | 4587 → 2197 |
| Cuộn dọc 8 lần (bản debug) | 88 → 21 ms | 752 → 60 |

- Đây là phần việc của giao diện, không phải toàn bộ độ mượt: số khung hình trễ ở trình phát dao động nhiều giữa các lượt đo nên chưa kết luận là mượt hơn. Chuyển qua lại 4 tab ở thanh dưới không đổi.
- Cho người viết code: kiểu dữ liệu nằm ở module không dùng Compose mà truyền vào composable thì thêm vào `build-logic/compose-stability.conf`, nếu không phần đó lại bị dựng lại mỗi lần.
- Kiểm tra: 6 unit test mới; trên máy so ảnh thanh công cụ, trình phát, thanh nghe nhỏ và thử chuyển chương hai chiều.

### 38. Tự cuộn khi đọc
- Menu ⋮ trong Reader có mục "Tự cuộn". Đọc kiểu lật ngang thì mục này là "Tự lật trang": trang nhiều chữ dừng lâu hơn, trang ít chữ lật sớm hơn.
- Tốc độ tính bằng từ mỗi phút, chỉnh bằng nút − và + trên thanh nổi. Lần đầu lấy theo tốc độ đọc app đã học được của bạn, sau đó nhớ mức bạn chọn. Thanh nổi tự mờ sau vài giây.
- Chạm giữa màn hình là dừng, chạm lại là chạy tiếp. Giữ ngón tay, bôi đen chữ, mở menu hay kéo thanh thông báo xuống thì trang cũng đứng yên; vuốt đi chỗ khác thì chạy tiếp từ đó.
- Hết chương tự sang chương sau; hết sách thì báo và tắt. Rời app rồi quay lại thì ở trạng thái tạm dừng, bấm nút chạy để đi tiếp.
- Màn hình luôn sáng trong lúc tự cuộn. Bắt đầu nghe thì tự cuộn tắt, bật tự cuộn thì giọng đọc tạm dừng. "Còn N phút" tính theo tốc độ tự cuộn, và thời gian tự cuộn không làm sai tốc độ đọc app đã học.
- Chỉ có trong Reader của sách trên kệ (gồm cả truyện web đã lưu). Reader truyện tranh và màn đọc online chưa có.
- Kiểm tra: 7 unit test mới và 18 tình huống chạy phần JavaScript với trang giả; trên máy thử cả hai kiểu đọc: ở 900 từ/phút hết một chương mất 33 giây đúng như tính, tự sang chương, chương cuối báo hết sách, xen với giọng đọc (giọng câm), rời app quay lại, nền tối, cỡ chữ 1.3, màn hình ngang, chuyển chương hai chiều bằng tay. Trong lúc trôi, 10 giây app chỉ dựng lại đúng một lần dòng tiến độ. Chưa thử với truyện web lúc phải tải chương mới từ mạng. Cũng chưa đọc thử lâu bằng truyện thật, nên con số từ/phút có thể cần chỉnh theo cảm giác.
- Lưu ý: một lần rời app 2 giây rồi quay lại lúc đang tự cuộn, trang hiện trắng tới khi cuộn tiếp. Thử lại hơn 110 lượt không gặp nữa nên chưa rõ nguyên nhân. Lần đó bấm nút chạy là chữ hiện lại.

### 39. Giọng riêng cho lời thoại, đọc có cảm xúc
- Cá nhân → "Giọng đọc và âm thanh" có thẻ "Giọng cho lời thoại": chọn một giọng cho câu nhân vật nói, và thêm giọng nữ dùng khi truyện cho biết rõ người nói là nữ. Có nút nghe thử một đoạn hội thoại.
- Bật "Đọc có cảm xúc" thì giọng đọc thêm tiếng cười, thở dài, hắng giọng ở chỗ truyện nhắc tới.
- Chỉ dùng được với giọng VieNeu (Nano, Turbo) và mặc định tắt. Người nói được đoán bằng quy tắc chữ, chỗ không rõ thì dùng giọng lời thoại chung. Chưa có giọng riêng cho từng nhân vật.
- Kiểm tra: test mới cho cách tách lời thoại, đoán người nói và lưu cài đặt; trên Galaxy S25+ nghe hết một chương nhiều hội thoại bằng Turbo, các câu nối nhau đều. **Chưa đánh giá bằng tai** giọng và tiếng cười có tự nhiên không.

### 40. "Trước đó có gì?"
- Menu ⋮ trong Reader có mục "Trước đó có gì?": trích nguyên văn vài câu của tối đa 2 chương trước và phần đã qua của chương này, không lấy chữ từ trang đang xem trở đi. Làm ngay trên máy, không cần mạng.
- Có nút Nghe. Đang nghe sách thì sách tạm dừng; rời app hoặc đóng bảng thì tiếng dừng.
- Nghỉ đọc từ 2 ngày thì có thẻ nhắc ở cuối màn hình, hiện khi thanh công cụ đã ẩn.
- Đây là trích câu chứ không phải tóm tắt, nên có thể sót tình tiết, nhất là tình tiết nằm trong lời thoại.
- Kiểm tra: 6 unit test mới; trên Galaxy S25+ thử mở, nghe, dừng, nghe hết, rời app và nghe xen với sách. **Chưa thử** cuộc gọi đến, rút tai nghe, và chưa thấy thẻ nhắc hiện trên máy thật.

### 41. Tên chương ngắn không còn làm giọng đọc im gần một phút
- Bấm nghe ở đầu chương có tên ngắn (ví dụ "Chương 2: Miếu cổ") bằng giọng VieNeu thì im khoảng 50 giây rồi mới đọc tiếp. Giờ đọc ngay.
- Sửa kèm: nghe thử xong thì app không còn bị hệ thống tính là đang phát; giọng đọc thử bị lỗi thì có thông báo.
- Kiểm tra: trên Galaxy S25+ câu tên chương từ 53 giây còn khoảng 2,5 giây. Cách xử lý cho Android dưới 12 mới thử bằng cách ép chạy trên S25+, chưa thử trên máy cũ thật.

Các mục 42 đến 46 đã thử trên Galaxy S25+ với một truyện 799 chương (loa để im lặng nên **chưa đánh giá bằng tai**). Chưa thử: cuộc gọi đến, rút tai nghe, máy chậm, Android cũ, nghe 30 phút để đo pin.

### 42. "Người này là ai?"
- Bôi đen tên trong Reader rồi chọn "Là ai?": app trích nguyên văn chỗ tên xuất hiện lần đầu, vài câu giới thiệu và lần gần nhất, bấm để mở tới chỗ đó. Chỉ tìm trong phần đã đọc nên không lộ truyện.
- Đọc bản AI mà tên được viết khác bản gốc thì có thể không tìm thấy.

### 43. Giọng riêng cho từng nhân vật
- Trong trình phát toàn màn có nút "Giọng nhân vật": app liệt kê tên hay nói trong phần đã đọc, chọn giọng cho từng người, nghe thử, gộp hoặc tách các cách gọi, thêm tên bằng tay. Lưu theo từng sách và có trong bản sao lưu thư viện.
- Chỉ dùng với giọng VieNeu. Không chắc ai nói thì dùng giọng lời thoại chung.
- Kiểm tra: 25 câu mẫu cần nhận người nói thì nhận đúng 21, còn 4 câu bỏ trống; không câu nào gán nhầm trong 61 câu mẫu. Đây là câu tự viết, truyện thật có thể kém hơn.

### 44. Gợi ý dòng rác
- Menu ⋮ → "Gợi ý cho sách này": quét sách tìm dòng quảng cáo, link, xin phiếu và dòng lặp ở nhiều chương. App chỉ gợi ý, người đọc chọn dòng nào mới ẩn dòng đó. File sách không bị sửa.
- Quy tắc lọc có thêm "Phân biệt chữ hoa, chữ thường" và "Chỉ khi trùng cả đoạn".
- Sửa kèm: chỗ đang đọc hoặc dấu trang nằm đúng ở đoạn bị ẩn thì mở ở đoạn kế tiếp, không nhảy về đầu chương; bấm lùi câu bỏ qua được câu đã lọc.
- Kiểm tra: trên câu mẫu tự viết bắt 46/48 dòng rác, không gợi ý nhầm câu nào trong 99 câu truyện. Phần JavaScript đã chạy trên Edge ở cả hai kiểu đọc.

### 45. Nhạc nền theo cảnh
- Cá nhân → "Giọng đọc và âm thanh" có thẻ "Nhạc nền theo cảnh", mặc định tắt. Người nghe tự chọn file nhạc cho bốn loại cảnh; app không kèm nhạc nào.
- Dừng giọng đọc thì nhạc tắt ngay; hẹn giờ hoặc hết sách thì nhỏ dần. Cảnh được đoán bằng từ khóa nên có lúc không khớp.
- Lựa chọn nhạc chỉ có nghĩa trên máy này nên không nằm trong bản sao lưu.
- Cần nghe thử trên máy: nhạc có lấn giọng không, và máy chậm có bị nhạc bật tắt liên tục khi giọng AI chuẩn bị câu lâu hơn 5 giây không.

### 46. Gợi ý cách đọc
- Menu ⋮ → "Gợi ý cho sách này" có thêm tab "Cách đọc": tìm viết tắt trong game, từ tiếng Anh viết hoa, chữ mạng, "Lv" trước số và chữ Hán mà giọng VieNeu đọc sai; sửa cách đọc, nghe thử rồi áp dụng. Chữ trên trang giữ nguyên.
- Danh sách lấy từ kết quả chạy bộ đọc thật trên S25+. Những thứ đọc ổn (số, ngày, tên tiếng Anh, AI, HP, SSS) không bị gợi ý.
- Quy tắc phân biệt hoa thường nên "KO" không đổi chữ "ko". Câu ví dụ chỉ lấy từ phần đã đọc.
- Kiểm tra: quét 200/799 chương dưới 8 giây, bàn phím không che ô gõ. Các truyện đang có trên máy ít viết tắt nên chỉ ra 2 gợi ý.

### 47. Dọn màn nghe và bản 1.0.2 (versionCode 10)
- Bỏ dải sóng ở màn nghe: không theo âm thanh thật mà chiếm chỗ của câu đang đọc. Chữ câu đang đọc to hơn (15 → 18sp).
- Màn thấp hoặc chữ lớn: ẩn thẻ sách để câu đang đọc không bị mất. Xoay ngang: chia hai cột để không mất nút. Nền tối: mũi tên chuyển chương không còn bị đen.
- Sửa sau review: Regex chỉ khác hoa thường (`\d` và `\D`) không còn bị coi là trùng khi khôi phục hoặc thêm quy tắc; gộp/bỏ nhân vật thì dừng nghe thử; nhận "Ko", "Đc" đầu câu.
- Kiểm tra: unit test, 5 test WebView trên S25+, ảnh dựng màn nghe ở 4 cỡ. Bản release đã bấm thử trên S25+: nghe, xoay ngang, giọng nhân vật (chỉ mở bảng), "Là ai?", gợi ý và nghe thử cách đọc, nhạc nền phát rồi dừng cùng giọng; không crash. Chưa nghe bằng tai.

## Hoàn thiện nghe online, liên kết và VietOCR

Các mục 48 đến 51 thử trên Galaxy S25+ (Android 17) bằng bản release ngày 27/12/2026, loa để nhỏ nên chưa đánh giá bằng tai.

### 48. Nghe truyện online khi chưa tải về
- Màn đọc chương online có nút tai nghe: đọc từ chỗ đang xem, tô câu đang đọc, trang tự cuộn theo. Hết chương thì tự sang chương sau, chương kế được tải sẵn.
- Ra màn khác vẫn có thanh đang nghe; bấm mở rộng thì về đúng chương.
- Kiểm tra: phát, tự sang chương, sang chương bằng tay, tạm dừng, ra ngoài rồi mở lại. **Chưa thử** mất mạng giữa chừng, chương chưa dịch, mở lại từ thông báo.

### 49. Bấm được liên kết trong sách EPUB
- Mục lục và chú thích trong sách bấm được: nhảy tới chương khác hoặc tới đúng chỗ trong chương, có nút "Về chỗ vừa đọc". Link web mở bằng trình duyệt. Link nguy hiểm (`javascript:`...) bị bỏ.
- Liên kết giờ có gạch chân mảnh; trước đó trông y như chữ thường.
- Chạm chữ tô nằm trên liên kết thì chỉ mở ghi chú, không nhảy đi (sửa theo code, chưa bấm thử trên máy).
- Kiểm tra bằng sách thử ở kiểu cuộn dọc. **Chưa thử** kiểu lật trang ngang và link web ngoài.

### 50. Bộ nhận dạng chữ tiếng Việt chỉ tải khi cần
- Không còn kèm trong APK. Lần đầu quét sách giấy app tải khoảng 40 MB và hiện tiến độ; không có mạng thì dùng bộ nhận dạng của Google.
- Mạng đứt giữa chừng thì tải tiếp phần còn thiếu; trước đó file dở bị xóa và tải lại từ đầu.
- Kiểm tra: link tải và mã SHA-256 khớp file cũ; tạo sách từ một ảnh thử, sai một dấu trong năm dòng.
- Model tải từ một commit cố định của repo GitHub này, nên repo phải để công khai và không được xóa commit `f2d44e6`.

### 51. APK tách theo loại máy
- Bản arm64 còn 27 MB, bản armeabi-v7a 23 MB; bản cũ đang cài trên máy là 75 MB. Workflow phát hành và `scripts/publish-apk.ps1` đẩy cả hai file; hướng dẫn tester đã sửa theo.
- **Chưa chạy** workflow phát hành và chưa thử bản armeabi-v7a trên máy thật.

### 52. Câu báo lỗi ở truyện online và nền màn nghe
- Màn đọc online và màn chi tiết truyện không còn hiện câu lỗi thô của mạng hay máy chủ, mà báo theo lý do: mất mạng, hết giờ chờ, hết phiên đăng nhập, không có quyền, không tìm thấy, máy chủ bận.
- Không mở được chi tiết truyện thì câu lỗi nằm lại giữa màn; trước đó hiện vài giây rồi bị thay bằng "Không tìm thấy thông tin truyện".
- Màn nghe đầy đủ không còn hai dải xám ở thanh trạng thái và thanh điều hướng.
- Kiểm tra: 1 unit test mới cho các câu lỗi; màn nghe xem trên S25+ nền sáng, dọc, với sách EPUB. **Chưa thử** câu lỗi trên máy, cửa sổ màn nghe khi nền tối, xoay ngang và Android 10 trở xuống.

### 53. Màn nghe không cắt câu đang đọc
- Câu dài (tới 280 ký tự) trước đây chỉ hiện khoảng 6 dòng, dòng cuối bị xén ngang, phải tự cuộn. Giờ chữ tự co từ 18 xuống tối thiểu 14sp để hiện trọn câu; câu ngắn vẫn giữ 18sp.
- Máy thấp dùng chữ lớn mà vẫn không vừa thì phần đáy mờ dần để biết là cuộn được.
- Kiểm tra: ảnh dựng ở 4 cỡ (sáng, tối, máy thấp chữ 1.3x, xoay ngang) và nghe câu 265 ký tự trên S25+.

### 54. Tiếng cười, thở dài đặt đúng người, đúng chỗ
- Mỗi câu thoại lấy tiếng theo lời dẫn của chính người nói câu đó; người khác cười thì không còn chèn nhầm.
- "Cười lạnh", "cười khổ", "cười gằn", "không hề cười"... không phát tiếng cười nữa. Không chắc thì bỏ qua.
- "Ha ha", "Haizz", "Khụ khụ" ở đầu lời thoại được thay bằng tiếng thật.
- Công tắc "Đọc có cảm xúc" đổi tên thành "Tiếng cười, thở dài", vì model chỉ có ba tiếng này, không đổi được giọng theo giận hay buồn.
- Kiểm tra: 7 test mới. Trên S25+ với VieNeu Turbo, máy đọc hết chương thử, qua được cả câu chỉ có "Ha ha ha!". **Chưa thử** với v3-Nano; tiếng nghe có tự nhiên không cần người nghe đánh giá.

### 55. Sửa sau khi review
- Bấm liên kết tới neo nằm sau chỗ xuống dòng trong đoạn, hoặc trên đoạn lồng trong khối có chữ, không còn mở lệch một đoạn.
- Lời dẫn ở đoạn trước ("Hắn cười:") chỉ gắn tiếng cười cho câu thoại đầu tiên, không lặp ở mọi câu.
- Tên truyện, bìa và tên chương ở màn nghe online không thể bị ghi đè về rỗng khi màn vẽ lại.

### 56. Sửa "Trước đó có gì?"
- "Ngay trước chỗ bạn đang đọc" không còn hiện "Hết chương.", dấu ngăn cảnh hay lời xin phiếu; các phần khác cũng không trích quảng cáo và lời lặp ở nhiều chương.
- Câu dài không còn bị trích từ giữa câu.
- Bìa, trang tên quyển không còn chiếm chỗ của chương truyện: lùi tối đa 6 chương để tìm 2 chương có chữ.
- Một chương trước bị hỏng thì bỏ qua chương đó. Nếu vì vậy mà không đủ chữ thì báo chưa đọc được, không báo nhầm là bạn đọc chưa đủ.
- Kiểm tra: 3 test mới; xem bảng và bấm nghe với sách thử trên S25+. **Chưa thử** trên máy trường hợp chương hỏng.

### 57. Nút "Tóm tắt bằng AI" và đổi model Gemini
- Bảng "Trước đó có gì?" có nút "Tóm tắt bằng AI": gửi phần đã đọc của tối đa 3 chương (không quá 60.000 ký tự, dừng trước trang đang xem) tới Gemini, nhận về 2-4 đoạn ngắn. Chỉ gửi khi bấm; có dòng báo trước.
- Có tóm tắt AI thì nút "Nghe" đọc tóm tắt đó. Mở lại bảng ở cùng chỗ trong lúc sách còn mở thì dùng lại, không gọi thêm. Đóng bảng thì hủy lượt đang chờ.
- Chưa có API key thì mở thẳng phần cấu hình AI.
- **Bốn model cũ (2.0 và 1.5) đã bị Google tắt**, "AI thuần Việt" cũng hỏng theo. Đổi sang Gemini 3.5 Flash-Lite (mặc định), 3.6 Flash, 3.8 Flash; bỏ `temperature` theo tài liệu của Google. Bản AI đã lưu vẫn đọc được, có thể kèm nhãn "Được tạo bằng cấu hình cũ".
- Key sai giờ báo đúng "API key không hợp lệ"; bị bộ lọc nội dung chặn thì nói rõ.
- Kiểm tra: test đọc câu trả lời và lỗi của Gemini; trên S25+ nút hiện đúng và mở phần cấu hình khi chưa có key. **Chưa gọi Gemini thật** vì chưa có API key.

### 58. Nhắc lại cho chương toàn lời thoại
- Phần đã đọc từ 300 ký tự trở lên thì bảng "Trước đó có gì?" luôn mở được, kể cả khi không có câu kể nào để trích; khi đó vẫn có hai câu ngay trước chỗ đọc và nút "Tóm tắt bằng AI".
- Chương gồm toàn câu thoại ngắn không còn bị coi là trang bìa và bỏ qua.

## Bản 1.0.4 (commit `eca7fda`)

### 59. App tự báo bản mới
- Mở app hoặc quay lại app thì tự hỏi máy chủ, tối đa một lần mỗi ngày. Có bản mới thì hiện hộp thoại gồm nội dung thay đổi, dung lượng và ba nút: Tải và cài, Để sau (nhắc lại sau một ngày), Bỏ qua bản này.
- Đang đọc thì không chen vào; hộp thoại đợi tới khi về một trong bốn tab chính.
- Tab Cá nhân có hàng "Cập nhật ứng dụng" để kiểm tra ngay, xem tiến độ tải hoặc cài bản đã tải.
- File chỉ được mở để cài khi đúng kích thước, đúng SHA-256, cùng chữ ký, đúng phiên bản và chạy được trên máy. Sai thì xóa.
- Lần đầu phải bật quyền cài ứng dụng cho EpubPro. Android tắt app khi bật quyền này; mở lại thì hộp thoại hiện lại.
- Kiểm tra: 17 test mới cho phần hỏi, tải và nhắc. Trên S25+, một bản thử mang mã 10 nhận ra bản 1.0.3 trên máy chủ thật, tải 84 MB và mở trình cài đặt với câu "Cập nhật ứng dụng này?"; mình dừng ở đó. Bản 1.0.4 báo "Bạn đang dùng bản mới nhất".
- **Chưa thử** trên máy: mất mạng giữa lúc tải, máy hết bộ nhớ, S25 Ultra, và bấm "Cập nhật" tới cùng.
- Bản 1.0.2 và 1.0.3 chưa có tính năng này, nên 1.0.4 phải cài tay một lần.

### 60. Sửa bốn chỗ gọi máy chủ sai
- Dịch chương trên máy chủ: dịch xong không còn bị báo thất bại. Bấm liên tiếp không gọi AI hai lần; dịch lại chương cũ không làm tăng số chương đã dịch.
- Vị trí đọc cũ gửi muộn (máy vừa có mạng lại) không còn đè lên chỗ mới hơn đã đọc ở máy khác.
- Tải EPUB mà máy chủ chưa có file mới thì nói rõ đang dựng hay cần dựng lại, thay cho "HTTP 409".
- Tải sách lên: chặn ngay từ 50 MB như máy chủ, thay vì gửi hết rồi mới bị từ chối.
- Kiểm tra: 4 test mới theo dữ liệu mẫu của backend. **Chưa thử** với máy chủ thật vì dịch tốn lượt AI và cần quyền biên tập.

### 61. Kiểm APK trước khi phát hành
- `scripts/verify-personal-apk.ps1` chỉ nhận APK arm64 đúng gói, đúng chữ ký, mới hơn bản đang phát hành. Bản 1.0.3 trên máy chủ nặng 84 MB vì là APK gộp mọi loại máy; bản 1.0.4 arm64 nặng 27 MB.
- Kiểm tra: một APK đúng và sáu trường hợp sai đều cho kết quả đúng. Script chỉ kiểm, **chưa được nối** vào công cụ tải lên.

## Bản 1.1.0 (mã 13)

### 62. Chỗ đọc và chỗ nghe tách riêng
- Nghe không còn kéo trang đang đọc đi theo. Mở sách thì về đúng trang đọc dở; bấm "Nghe" thì tiếp từ chỗ nghe dở.
- Chỗ nghe mới hơn và cách xa chỗ đọc thì có thẻ "Lần trước đã nghe tới…" với các nút "Đọc ở đó", "Nghe tiếp". Thẻ hiện khi thanh công cụ đã ẩn.
- Kệ sách hiện tiến độ của việc làm gần nhất, đọc hoặc nghe.
- Truyện online cũng vậy; tải truyện về máy thì chỗ nghe online xa hơn vẫn được nhận ra, tính theo chương.
- Kiểm tra: test nâng cơ sở dữ liệu 9 lên 10 chạy trên S25+ (5/5 đạt); cài đè 1.0.4 giữ nguyên thư viện. Trên máy: đọc tới chương 2 trang 3, nghe nền hết chương 3, tắt hẳn app, mở lại vẫn ở chương 2 trang 3.
- Lần thử đầu lộ một lỗi và đã sửa: nghe lúc app chạy nền, giọng dừng rồi mới mở lại app thì chỗ đọc bị ghi theo chỗ nghe.
- **Lưu ý:** chỗ nghe chỉ nằm trên từng máy. Trước đây nghe ở máy này thì máy kia thấy vì nó ghi chung vào chỗ đọc; đồng bộ chỗ nghe để dành cho 1.1.1.

### 63. Hẹn giờ theo số chương
- Menu hẹn giờ có "Hết chương", 2, 3, 5 chương và "Chọn số chương…" (1 tới 99). Chương đang nghe tính là chương đầu; bấm chuyển chương không bị trừ.
- Lần nghe trước dừng vì hết giờ thì được mời "Nghe lại từ lúc hẹn giờ".
- Kiểm tra: trên S25+ hẹn 2 chương hai lần, đều dừng đúng cuối chương thứ hai.

### 64. Giọng đọc riêng cho từng sách
- Bảng "Thiết lập giọng đọc" có công tắc "Chỉ dùng cho sách này" và "Chép từ sách khác". Chỉ phần khác với cài đặt chung được lưu riêng, nên đổi cài đặt chung thì phần còn lại vẫn theo.
- Kiểm tra: trên S25+ đặt giọng hệ thống 2,0x cho sách thử, cài đặt chung vẫn là VieNeu Turbo 1,0x. **Chưa thử** trên máy việc chép giọng từ sách khác.

### 65. Từ điển phát âm
- Có công tắc riêng, không phụ thuộc "Lọc & Thay thế". Bản cũ chỉ có một công tắc nên cập nhật xong cả hai giữ trạng thái cũ.
- Cách đọc có thể chỉ dùng cho một sách (mặc định khi thêm từ trang đọc) hoặc cho mọi sách. Có nút nghe thử ngay trong bảng thêm.
- "NPC trưởng" thắng "NPC" dù thêm trước hay sau; chữ vừa thay không bị quy tắc khác thay tiếp. Quy tắc Regex vẫn chạy lần lượt như trước.
- Đổi cách đọc tên hay dấu câu không còn làm sai người nói, giọng nam nữ và cảm xúc.
- Xóa sách thì xóa luôn cách đọc riêng của sách đó.
- Gợi ý lọc dòng rác chỉ bật phần lọc chữ, gợi ý cách đọc chỉ bật từ điển.
- Kiểm tra: test đủ bốn tổ hợp công tắc, thứ tự ưu tiên, không lẫn sang sách khác. Trên S25+ thêm "NPC" từ trang đọc, nghe thử, xóa sách. **Chưa nghe bằng tai** kết quả phát âm.
- Chưa làm: tìm trong từ điển, xuất/nhập riêng từ điển, thêm cách đọc từ màn đọc online.

### 66. Sao lưu kèm dữ liệu nghe
- Bản sao lưu có thêm chỗ nghe, giọng riêng và cách phát âm riêng của từng sách, kể cả chỗ nghe và giọng của truyện online chưa tải.
- Khôi phục giữ chỗ nghe mới hơn và giọng đã chọn trong máy. Sách không lấy lại được thì cách đọc riêng của nó bị bỏ, không thành cách đọc chung. Chạy lại nhiều lần không tạo bản trùng.
- Bản 1.0.4 vẫn mở được file sao lưu mới, chỉ bỏ qua phần nó chưa biết.
- Kiểm tra: test sao lưu ở máy cũ rồi khôi phục vào máy mới, kể cả sách mang mã khác. **Chưa thử** trên điện thoại.

**Chưa thử** cho cả bản 1.1.0: S25 Ultra, nghe liền nhiều giờ, tai nghe Bluetooth, cuộc gọi đến giữa lúc hẹn giờ.

## Bản 1.1.1 (mã 14)

### 67. Đồng bộ chỗ nghe và giọng giữa các máy
- Hai máy cùng tài khoản giữ giống nhau: chỗ nghe dở, giọng đọc riêng của sách, giọng đã gán cho nhân vật. Tạm dừng là gửi ngay; đang nghe thì khoảng một phút gửi một lần. Mở app, mở sách và đăng nhập là lấy về.
- Máy đang mở phiên nghe thì không bị dời chỗ. Thẻ "Galaxy S25 Ultra đã nghe tới Chương N" hiện ở trang đọc và màn nghe để tự chọn.
- Hai máy sửa hai phần khác nhau của cùng một sách (một máy đổi tốc độ, máy kia đổi giọng) thì giữ cả hai.
- Truyện đã tải và truyện nghe online được coi là một: nghe online ở máy này, máy kia đã tải EPUB vẫn tới đúng chương và đúng câu. Sách riêng nhận ra nhau theo nội dung file, không theo tên.
- Xóa sách ở một máy không xóa chỗ nghe và giọng ở máy kia.
- Tab Cá nhân có mục "Nhiều máy": bật tắt, lần đồng bộ gần nhất, đồng bộ ngay. Đăng nhập tài khoản khác thì tự dừng và hỏi trước khi gộp.
- **Cần cập nhật máy chủ** (EpubBackend `55b7640`) thì mới chạy. Khi chưa có, mục này ghi "Máy chủ chưa có tính năng này", còn lại dùng bình thường.
- Kiểm tra: 13 test cho bộ so và gộp, 9 test cho chỗ nghe; chạy lại cùng các tình huống với backend thật trên máy tính (bắt được lỗi hỏng cả lượt khi có mục đã xóa, đã sửa). Trên S25+ cài hai bản app song song, thử nhận chỗ nghe, nhận giọng, lời mời khi đang mở phiên, mất mạng rồi có lại.

### 68. Phím tai nghe khi dùng giọng hệ thống
- Trước đây đọc bằng giọng hệ thống thì Android không coi EpubPro là app đang phát, nên phím tai nghe bị bỏ qua hoặc đi tới app khác. Giờ tạm dừng, phát tiếp, chuyển câu đều nhận.
- Kiểm tra: trên S25+ bằng phím giả lập.

**Chưa thử** cho cả bản 1.1.1: S25 Ultra, đồng bộ qua máy chủ thật, tai nghe Bluetooth thật.

## Bản 1.2.0 (mã 15)

### 69. Đồng bộ dấu trang, ghi chú, quy tắc, từ điển, cài đặt và chỗ đọc
- Thêm vào phần đồng bộ của 1.1.1: dấu trang, đoạn tô màu và ghi chú, quy tắc lọc, cách phát âm, quy tắc AI, bảng Name và công tắc Convert từng sách, cài đặt đọc và giao diện, các mốc đã nghe gần đây.
- Chỗ **đọc** của sách riêng và truyện lưu từ web nay cũng đi theo. Máy đang mở sách thì hỏi "Chuyển tới", không tự nhảy. Truyện trên máy chủ vẫn dùng đường cũ chung với trang web.
- Ghi chú bị sửa ở cả hai máy thì giữ cả hai bản trong một ghi chú, có ghi tên máy. Một máy xóa còn máy kia vừa sửa thì giữ bản đã sửa.
- Xóa một mục thì máy kia cũng xóa. Xóa cả cuốn sách thì máy kia vẫn giữ mọi thứ; thêm lại sách là lấy về được.
- Hai máy tự tạo cùng một dấu trang hay quy tắc thì vẫn là một. Máy chưa có sách hoặc chưa tải tới chương đó thì mục được giữ chờ.
- Lần đầu đồng bộ, cài đặt nào hai máy khác nhau thì theo máy đã đồng bộ trước.
- Ở riêng từng máy: độ sáng, tốc độ đọc tự đo, từ điển VietPhrase/Names đã nhập (file lớn), model giọng, khóa AI, phiên đăng nhập.
- App chưa có mục yêu thích và theo dõi truyện nên không có gì để đồng bộ ở hai mục đó.
- Kiểm tra: 12 test mới. Trên S25+ cài hai bản app cạnh nhau với backend thật chạy trên máy tính: nhận đủ từng loại, sửa ghi chú ở cả hai, xóa, mở sách rồi nhận chỗ đọc mới, xóa sách.

### 70. Sách ở máy khác
- Mục "Nhiều máy" có dòng "Sách ở máy khác": những cuốn máy kia có mà máy này chưa có. Truyện trên máy chủ thì chạm để đọc hoặc tải, truyện lưu từ web thì mở trang nguồn.
- File sách riêng không tự gửi đi. Muốn lấy thì tải lên từ máy đang có, hoặc chép file sang.
- Kiểm tra: xem trên S25+ và ảnh xem trước nền tối, chữ 1,3 lần.

**Chưa thử** cho cả bản 1.2.0: S25 Ultra, đồng bộ qua máy chủ thật (máy chủ chưa cập nhật).

## Bản 1.2.1 (mã 16)

### 71. Nhịp đọc theo cảnh
- Bảng chọn giọng có mục "Nhịp đọc theo cảnh": Tắt, Nhẹ, Rõ. **Mặc định tắt**, đặt riêng cho từng sách được và đi theo sao lưu, đồng bộ như các mục giọng khác.
- Giọng nghỉ thêm khi chuyển cảnh, đổi người nói, sang đoạn mới, sau câu hỏi, câu bỏ lửng. Một chỗ chỉ nghỉ theo lý do mạnh nhất, không cộng dồn. Mức Rõ còn đọc nhanh hơn ở cảnh đánh nhau, chậm hơn ở cảnh buồn (0,93 đến 1,06 lần).
- Chỉ nghỉ khi đang đọc nối tiếp. Bấm phát, tua câu hay nhảy chương thì đọc ngay.
- Giọng VieNeu Turbo không đổi tốc độ từng câu được, nên mức Rõ chỉ có khoảng nghỉ; bảng chọn có ghi điều này.
- Nút "Nghe thử nhịp này" đọc một đoạn truyện mẫu để so các mức.
- Kiểm tra: test cho quy tắc nhịp, đoạn mẫu, lưu cài đặt. Trên S25+ đọc cùng đoạn mẫu: giọng hệ thống 13,9 / 14,8 / 16,0 giây; VieNeu Turbo 13,3 / 13,6 / 14,5 giây (Tắt / Nhẹ / Rõ). Bật mức Rõ giữa lúc đang nghe vẫn đọc tiếp bình thường.

### 72. Màn Dung lượng
- Tab Cá nhân có mục "Dung lượng": tổng dung lượng, phần dọn được, phần gỡ được (gói giọng, bộ nhận dạng chữ trong ảnh, file cài cũ, file tải dở), phần luôn giữ và dung lượng từng sách.
- "Dọn" chỉ xóa dữ liệu app tự tạo lại được (ảnh mạng, trang web, bản dịch từng trang truyện tranh, dữ liệu mở nhanh) và liệt kê trước khi xóa. File đang dùng trong 10 phút gần nhất và file tải dở dưới một ngày được giữ. Đang có việc tải chạy nền thì chưa cho gỡ.
- Sách, chương AI viết lại, ghi chú, tiến độ, từ điển không bao giờ nằm trong phần dọn. File app không nhận ra thì xếp vào phần giữ.
- Dữ liệu tạm có mức tối đa (mặc định 1 GB); vượt thì tự bỏ phần lâu không dùng nhất.
- Kiểm tra: test cho đo, dọn, giữ file đang dùng và giới hạn. Trên S25+ dọn đúng phần đã liệt kê, gỡ xong thì dung lượng giảm đúng, chương AI và giọng còn nguyên. Xem ảnh nền sáng, tối, chữ 1,3 lần.

**Chưa thử** cho cả bản 1.2.1: so các mức nhịp bằng tai, VieNeu Nano với nhịp đọc, S25 Ultra, nghe liền nhiều giờ.

## Bản 1.3.0 (mã 17)

### 73. Hỏi về truyện, không lộ chuyện phía sau
- Menu trong lúc đọc có "Hỏi về truyện"; bôi đen một chữ rồi bấm "Hỏi" cũng được. Câu trả lời là các đoạn trích trong truyện, chạm vào đoạn nào thì mở đúng chỗ đó và có nút quay về.
- App chỉ tìm trong phần bạn **đã đọc hoặc đã nghe**, tính tới từng câu. Chương nhảy qua thì không dùng, và bảng hỏi ghi rõ còn mấy chương như vậy. Đã đọc ở nơi khác thì bấm "Tôi đã đọc hết phần trước".
- App bắt đầu ghi phần đã đọc từ bản này. Sách đang đọc dở thì lần đầu cần bấm nút đó.
- "Nhờ AI trả lời" bật riêng từng sách, **mặc định tắt**. Khi bật, chỉ vài đoạn trích đã đọc được gửi đi. Câu trả lời không dẫn được nguồn thì bị bỏ, chỉ còn các đoạn trích.
- Câu đã hỏi lưu trong máy, xóa từng câu hoặc xóa hết được.
- Kiểm tra: trên S25+ với sách tự tạo: hỏi không dấu, hỏi trước và sau khi đọc tới đoạn tiết lộ, chương nhảy qua, nghe rồi tạm dừng, xóa câu hỏi.

### 74. Soát lỗi truyện
- App tự soát sách ở nền sau khi mở khoảng 20 giây, và chỉ soát lại khi file đổi. Menu "Soát lỗi truyện" hiện số chỗ có vẻ lỗi: chương trống, ngắn bất thường, trùng nội dung, trùng số, thiếu chương, sai thứ tự, còn chữ Hán, câu quảng cáo.
- App chỉ báo, không tự sửa. Đoạn trích ở phần chưa đọc bị che tới khi bạn bấm xem. Chỗ đã "Bỏ qua" thì lần soát sau không báo lại.
- Truyện lưu từ web: tải lại đúng chương lỗi, so bản cũ với bản mới rồi mới thay. Dấu trang, đoạn tô màu, chỗ đọc và chỗ nghe được dời theo chữ. Trang mở lại là trang chứa chỗ đang đọc, nên có thể lùi vài dòng.
- Truyện trên máy chủ: gửi góp ý cho người biên tập, xem trước đúng những gì sẽ gửi.
- Kiểm tra: test cho từng loại lỗi và cho việc dời vị trí. Trên S25+ sách gài 6 lỗi thì báo đủ 6, không báo thừa; bỏ qua, khôi phục, soát lại; tải lại một chương thật từ Wikisource sau khi gài chữ Hán và cắt đoạn cuối, đoạn tô màu dời đúng.

**Chưa thử** cho cả bản 1.3.0: câu trả lời AI thật (máy thử chưa có khóa Gemini), gửi góp ý thật lên máy chủ, tải lại chương ở trang đòi xác minh, S25 Ultra.

## Bản 1.3.1 (mã 18)

### 75. Từ điển phát âm: tìm, xuất, nhập, báo trùng
- Màn Lọc & Thay thế có ô tìm khi danh sách dài hơn 5 quy tắc; gõ không dấu vẫn ra.
- Menu ba chấm xuất được từ điển phát âm ra file và nhập lại ở máy khác. File tự soạn mỗi dòng `từ gốc=cách đọc` cũng nhập được. Từ đã có thì lấy cách đọc trong file; mục hỏng hoặc của sách không có trên máy thì bỏ qua và báo số lượng.
- Đang nhập một từ đã có quy tắc thì app báo quy tắc cũ trước khi lưu, cả ở màn cài đặt lẫn lúc đang đọc.
- Kiểm tra: test cho gộp, đọc file, tìm. Trên S25+ nhập file tự soạn 7 từ và 1 dòng hỏng, tìm "hat" ra "hát pê", xuất ra file.

### 76. Sửa cách đọc ngay trong truyện online
- Nhấn giữ để chọn chữ trong bản dịch, bấm "Sửa cách đọc", nghe thử rồi lưu cho riêng truyện đó hoặc mọi sách.
- Tải truyện về máy thì cách đọc riêng đi theo sách. File sao lưu nay giữ cả cách đọc riêng của truyện online.
- Kiểm tra: trên S25+ mở đúng màn đọc online với một chương giả, chọn "Klein", nghe thử, lưu; tô câu đang nghe vẫn đúng. Test cho phần chép và sao lưu.

### 77. Nhỏ dần trước khi hẹn giờ dừng
- Cài đặt Âm thanh có "Nhỏ dần trước khi hẹn giờ dừng", **mặc định tắt**. Bật lên thì giọng và nhạc nền nhỏ dần trong khoảng 30 giây cuối, kể cả khi hẹn theo chương. Âm lượng máy không đổi.
- Giọng hệ thống đổi độ to theo từng câu, giọng AI đổi ngay giữa câu.
- Kiểm tra: test cho công thức. Trên S25+ với giọng hệ thống, hẹn "Hết chương": đủ độ to tới câu 32/42, rồi 0,91 / 0,64 / 0,37 và dừng.

**Chưa thử** cho cả bản 1.3.1: nhỏ dần với giọng AI và nhạc nền, nhỏ dần khi hẹn theo phút trên máy thật, độ to khi nghe lại sau khi hẹn giờ dừng, sửa cách đọc với truyện thật trên máy chủ (cần đăng nhập), chép cách đọc khi tải truyện thật, S25 Ultra.

## Bản 1.4.0 (mã 19)

### 78. Biết mục nào chưa đồng bộ được
- Phần đồng bộ ở tab Cá nhân báo số mục đang chờ gửi và các mục máy chủ không nhận, kèm tên sách, loại dữ liệu và lý do.
- Sửa lỗi có thể mất dữ liệu: mục bị từ chối từng bị coi là đã gửi xong, nên khi máy kia đổi cùng mục đó thì bản trên máy này bị ghi đè. Nay hai bản được gộp.
- Kiểm tra: test cho gửi, từ chối, sửa rồi gửi lại, hai máy cùng đổi. Trên Realme xem giao diện sáng, tối, chữ 1,3 lần với dữ liệu giả.

### 79. Khôi phục không gộp nhầm hai bản trùng tên
- File sao lưu ghi thêm khóa nội dung, tên ba chương đầu và phần đã đọc. File cũ vẫn khôi phục được.
- Cùng nội dung thì tự ghép. Trùng tên nhưng khác bản thì app hiện tên chương hai bên cho chọn, **mặc định thêm thành sách riêng**.
- Phần đã đọc chỉ khôi phục khi chắc là cùng một bản, để phần Hỏi về truyện không lộ đoạn chưa đọc.
- Kiểm tra: test cho ghép, đọc file, khôi phục. Trên Realme với hai EPUB tự tạo trùng tên: thêm riêng, khôi phục lần hai không sinh sách thừa, gộp.

### 80. Nghe thử cả câu khi sửa cách đọc
- Bảng Thay thế từ ngữ, khi bật "Chỉ đổi khi đọc thành tiếng", hiện câu đang chọn với hai nút "Nghe bản hiện tại" và "Nghe bản sửa". Dùng đúng giọng của sách, có ở cả sách trong máy và truyện online.
- Đang nghe sách thì sách tạm dừng, đóng bảng thì đọc tiếp đúng câu đang dở.
- Câu thử không áp nhịp đọc theo cảnh.
- Kiểm tra: test cho tìm câu và chuẩn bị câu. Trên Realme với giọng Ngọc Huyền: cả hai nút đều phát tiếng, đóng bảng thì đọc tiếp đúng câu.

### 81. Thẻ "Chưa đọc được" hiện đủ nút
- Trên Realme chữ của hai nút "Chọn giọng khác" và "Thử lại" bị cắt. Nay phần chữ nhường chỗ và tự cuộn, hai nút luôn đủ cao.

**Chưa thử**: đồng bộ thật với máy chủ (cần đăng nhập), nghe thử trong truyện online thật, so hai bản đọc bằng tai, S25+ và S25 Ultra.

## Bản 1.5.0 (mã 20)

### 82. Giữ sẵn chương để đọc và nghe khi mất mạng
- Màn chi tiết truyện online có hàng "Giữ sẵn chương": chọn 5, 10 hoặc 20 chương kế tiếp. Hàng này ghi rõ đang có sẵn những chương nào.
- Khi bạn đọc hoặc nghe tiếp, app tự tải thêm chương mới và xóa chương đã qua (giữ lại hai chương vừa qua). Chỗ đọc và chỗ nghe được giữ sẵn riêng.
- Có mạng thì vẫn lấy bản mới trên máy chủ. Mất mạng, máy chủ bận hoặc sóng yếu quá 4 giây thì dùng bản trên máy. Hết phiên đăng nhập hoặc mất quyền xem thì vẫn báo lỗi.
- Mất mạng thì Kho truyện hiện các truyện có chương giữ sẵn. Hết phần đã giữ thì giọng đọc dừng và báo, có mạng bấm phát là nghe tiếp.
- Chương chưa dịch thì dừng ở đó. Mỗi tài khoản một kho riêng, không vào bản sao lưu của Android, gỡ được trong màn Dung lượng.
- Kiểm tra: test cho tải, mất mạng, sóng yếu, chương được sửa, đổi tài khoản, tắt. Trên Realme với máy chủ giả và giọng Ngọc Huyền: đọc và nghe từ chương 5 sang 6 khi ngắt kết nối, dừng đúng ở chương 7, nối lại thì nghe tiếp. Xem giao diện sáng và chữ 1,3 lần.

**Chưa thử**: truyện thật trên máy chủ (cần đăng nhập), nền tối, S25+ và S25 Ultra.

## Bản 1.6.0 (mã 21), chưa phát hành

### 83. Hỏi về truyện từ cả phần đọc ở máy khác
- Bảng "Hỏi về truyện" có công tắc "Tính cả phần đọc ở máy khác", mặc định tắt, chọn theo từng sách. Bật hay tắt ở một máy là đổi ở mọi máy cùng tài khoản.
- Hai máy gộp phần đã đọc và đã nghe. Chương bỏ qua vẫn là chưa đọc. Chỗ đọc và chỗ nghe của từng máy không bị đổi.
- Chỉ gửi số chương, mã nội dung chương và khoảng đã đọc, không gửi chữ hay tên chương.
- Chỉ ghép khi chương ở cùng vị trí có đúng nội dung đó. Chương khác bản được để dành và báo số lượng; cập nhật sách thành đúng bản đó thì tự ghép.
- Tắt được ghi thành "tắt" trên máy chủ, nên máy mất mạng lâu ngày không tự bật lại. Phần đã ghép vẫn ở trên từng máy.
- Kiểm tra: 9 test hai máy ảo chạy bộ đồng bộ thật. Trên Realme với máy chủ giả, tài khoản giả và một script làm máy thứ hai: đang mở bảng thì số chương tự tăng, hỏi ra đoạn ở chương chỉ đọc bên máy kia, đọc tiếp không làm mất phần của máy kia, tắt được. Xem giao diện sáng và chữ 1,3 lần.

**Giới hạn**: chương đọc dở ở bản AI được tính theo số đoạn như bản gốc, giống cách app đang làm trên một máy.

**Cần chủ máy thử trước khi phát hành**: đăng nhập thật cùng tài khoản trên S25+ và S25 Ultra, mở cùng một sách, bật công tắc ở một máy rồi hỏi ở máy kia. Chưa xem nền tối.

## Bản 1.7.0 (mã 22)

Bản này gồm cả mục 83 của 1.6.0.

### 84. Giữ sẵn đủ nghe cho chuyến đi
- Bảng "Giữ sẵn chương" có thêm nhóm "Đủ nghe trong khoảng": 30 phút, 1 giờ, 1 giờ 30 phút, 3 giờ, 5 giờ. Các mức 5, 10, 20 chương vẫn còn.
- App tải tới khi các chương sau chương đang nghe đủ thời gian đã chọn. Tăng tốc độ đọc thì app tải thêm.
- Dưới hàng này ghi "Nghe liền được khoảng 1 giờ 20 phút: từ chương 1 đến hết chương 17". Chỉ tính tới trước chương thiếu đầu tiên và trừ phần đã nghe của chương hiện tại. Chưa đủ giờ vì các chương sau chưa có bản đọc thì nói rõ.
- Thời gian tính theo tốc độ thật của giọng: app tự đo khi nghe đủ khoảng một phút, tính cả khoảng nghỉ. Giọng chưa đo thì dùng mức nhanh nhất đã biết, cộng khoảng nghỉ của lời thoại và nhịp đọc, nên thường dư chứ không thiếu. Lúc thử, giọng Ngọc Huyền đọc khoảng 20 ký tự một giây; ước tính cũ là 15 nên chọn 90 phút chỉ nghe được khoảng 77 phút.
- Kiểm tra: test cho tải đủ giờ, đổi tốc độ, chương chưa dịch, chương thiếu ở giữa, đo tốc độ. Trên Realme với máy chủ giả 40 chương, chương 18 chưa dịch: chọn 1 giờ 30 phút thì dừng ở chương 17 và báo thiếu; xóa file chương 5 thì chỉ báo tới hết chương 4; nghe tiếp thì tự tải thêm.

### 85. Nghe bù câu bị lỗi
- Câu mà cả giọng đang chọn lẫn giọng hệ thống đều không đọc được sẽ được ghi lại. Màn nghe hiện "Nghe bù 2 câu bị lỗi"; mở ra nghe từng câu hoặc nghe lần lượt tất cả.
- Đang nghe sách thì sách tạm dừng, đóng bảng hoặc nghe bù hết thì phát tiếp từ đúng chỗ cũ. Nghe bù không làm đổi chỗ đang nghe.
- Câu đọc được thì tự ra khỏi danh sách, kể cả khi bạn nghe lại chương bình thường. Câu vẫn lỗi thì ở lại.
- Chỉ ghi khi máy đọc chịu thua. Tua, nhảy câu, chuyển chương không bị ghi. Cả phiên phải dừng vì lỗi thì chỗ nghe lùi về câu lỗi đầu tiên nên các câu đó cũng không bị ghi.
- Kiểm tra: test cho danh sách. Trên Realme dùng giọng hệ thống hỏng thật để tạo câu lỗi, rồi nghe bù bằng giọng Ngọc Huyền lúc sách đang phát ở câu 68: đọc xong hai câu thì sách phát tiếp từ câu 68.

### 86. Đánh dấu bằng tai nghe
- Cài đặt âm thanh có công tắc "Nút sau trên tai nghe để đánh dấu", mặc định tắt. Bật thì nút chuyển bài trên tai nghe hoặc trên xe (cả bấm đúp nút giữa) lưu câu đang nghe và kêu một tiếng ngắn, giọng đọc không dừng.
- Sách trong tủ lưu vào dấu trang. Truyện online xem ở nút lịch sử trong màn nghe, bấm vào là nghe lại từ câu đó.
- Bấm nhiều lần ở cùng một câu chỉ lưu một dấu. Nút trước vẫn lùi câu, nút trên màn hình khóa vẫn chuyển câu hoặc chương.
- Kiểm tra trên Realme bằng phím giả lập khi tắt màn hình: lưu đúng câu, danh sách mở lại đúng, tắt công tắc thì nút chuyển câu như cũ.

**Chưa thử**: gỡ các câu lỗi khỏi danh sách khi cả phiên dừng vì lỗi (sửa sau lần thử trên Realme, mới kiểm bằng đọc code), giữ sẵn theo giờ rồi nghe hết khi mất mạng, tai nghe thật và xe thật, nghe tiếng báo bằng tai, nút trên màn hình khóa khi bật công tắc 86, truyện thật trên máy chủ, nền tối, S25+ và S25 Ultra. Danh sách câu lỗi và câu đánh dấu của truyện online chỉ nằm trên máy đó, chưa đồng bộ và chưa vào bản sao lưu.

**Cần chủ máy thử trước khi phát hành**: (1) mục 83 trên hai máy; (2) chọn 1 giờ 30 phút cho một truyện online, tắt mạng rồi nghe; (3) bật công tắc 86, tắt màn hình, bấm nút sau trên tai nghe đang dùng, nghe tiếng báo rồi mở lại dấu trang; (4) nếu gặp "Nghe bù", mở ra nghe thử.

### 87. Sửa 13 lỗi của đợt review chéo 1.3.0 → 1.7.0
Cả 13 nhận định đều đúng khi đối chiếu với code.

**Đồng bộ và tài khoản**
- Phần đã đọc luôn được gộp với bản trên máy chủ trước khi gửi, nên máy có ít chương hơn không xóa mất phần của máy kia.
- Mỗi lần gửi và nhận gắn với tài khoản đã bắt đầu lượt đồng bộ. Đổi tài khoản giữa chừng thì lượt cũ bị hủy, kết quả không được đưa vào máy và request không đi bằng token của tài khoản mới.
- Mục bị máy chủ từ chối từ 1.3.1 trở về trước được nhận ra và gộp lại, không còn bị bản của máy khác ghi đè. Máy chủ chỉ từ chối vì hết chỗ hoặc quá dài, nên app dò đúng hai trường hợp này. Chỗ nghe đang chờ người dùng chọn thì giữ nguyên.
- Công tắc "Tính cả phần đọc ở máy khác" khi tắt nói rõ: phần đã gộp trước đó vẫn được tính. Cách hoạt động không đổi.

**Sao lưu và khôi phục**
- Dấu trang, ghi chú và quy tắc còn trên máy thì giữ bản trên máy, kể cả khi đã dời chỗ hoặc sửa. Lỗi này có cả ở quy tắc lọc và quy tắc AI, đã sửa luôn.
- File sao lưu ghi mã nội dung của từng chương đã đọc. Sách đã có trên kệ chỉ nhận chương trùng mã. Bản sao lưu cũ không có mã nên phần đã đọc của các sách này bị bỏ qua; sách được thêm từ chính file sao lưu thì vẫn nhận.

**Giữ sẵn chương**
- Lượt tải bị thay, đổi chỗ đọc hoặc đổi tài khoản thì dừng và không xóa chương của lượt mới.
- Bấm tải lại thì tải lại cả chương đã có, vì máy chủ chỉ cho biết số chữ và bản sửa có thể giữ nguyên số chữ. Khi app tự tải thì vẫn chỉ so số chữ.

**Nghe và phát âm**
- Nghe bù hay nghe thử xong thì đọc tiếp đúng câu đang dở, không lùi vài câu.
- Danh sách câu lỗi ghi theo đúng thứ tự, câu đã nghe bù không hiện lại.
- Nút tai nghe chỉ báo thành công khi đã lưu xong. Bấm nhanh nhiều lần chỉ ra một dấu.
- File phát âm xuất được thì nhập lại được, đủ quy tắc. Quá 8 MB thì app báo thay vì xuất ra file không dùng được.
- Đổi từ trong bảng Thay thế thì câu mẫu của từ cũ biến mất ngay.

**Soát truyện**
- Trích đoạn bị che ở mọi chương chưa đọc hết, kể cả chương bị nhảy qua và chương đang đọc dở.

**Kiểm tra**: toàn bộ unit test (gồm test hồi quy mới) và build release đạt.

**Chưa thử**: chưa chạy bản này trên máy thật. Cần thử đổi tài khoản lúc đang đồng bộ, nâng cấp từ 1.3.1 có dữ liệu thật, và nút tai nghe. Các câu chữ mới chưa xem trên màn hình.

### 88. Vá nốt ba điểm sót sau vòng rà lại
- **Khôi phục quy tắc**: quy tắc AI, lọc chữ và phát âm đã đổi phạm vi giữa một sách và mọi sách, hoặc đã sửa mẫu, không còn bị bản sao lưu đè hay thêm lại mẫu cũ. File sao lưu nay ghi mã của quy tắc lọc và phát âm; file cũ không có mã vẫn khôi phục được, nhưng mẫu đã sửa sau lần sao lưu đó vẫn có thể được thêm lại.
- **Giữ sẵn chương khi đổi tài khoản**: cả lượt tải và lượt dọn chỉ đọc, ghi, xóa trong kho của tài khoản đã bắt đầu. Mở màn chi tiết truyện và mở chương cũng theo quy tắc này.
- **Nâng cấp từ 1.3.1**: lần đồng bộ đầu tiên sau khi cập nhật ghi nhớ các mục cũ không chắc đã lên máy chủ. Khi máy khác gửi bản mới của mục đó, hai bản được gộp thay vì ghi đè. Các mục này không tự gửi lại cho tới khi có bản mới hoặc bạn sửa tiếp, vì chúng trông giống hệt chỗ nghe đang chờ bạn chọn.
- **Kiểm tra**: test hồi quy cho cả ba điểm, trong đó sao lưu đi đủ vòng ghi ZIP, đọc lại, khôi phục. Gỡ từng bản vá thì test báo lỗi. Chưa chạy trên máy thật.

### 89. Nghe thử giọng ngay tại chỗ chọn
- **Trước đây**: bảng Giọng nhân vật chỉ hiện nút loa sau khi đã gán giọng. Hai ô giọng lời thoại trong Cài đặt âm thanh và trong bảng thiết lập giọng của sách không nghe riêng được từng giọng.
- **Nay**: cả ba nơi có nút "Nghe thử" cạnh tên, và nút loa ở từng dòng của danh sách chọn giọng. Nghe được trước khi chọn, không lưu gì. Nút đổi thành "Đang tải" rồi "Dừng".
- **Đúng giọng sẽ nghe trong sách**: dùng tốc độ và thông số đang chọn. Nhân vật chưa có giọng riêng thì nghe giọng lời thoại, không có nữa thì giọng người dẫn. Giọng riêng cho nhân vật vẫn chỉ có ở VieNeu Nano và Turbo.
- **Dừng**: bấm giọng khác, đóng danh sách, đóng bảng hoặc rời app thì tiếng dừng. Sách tạm dừng và giữ nguyên câu; trong Cài đặt âm thanh thì sách tự đọc tiếp khi nghe thử xong (trước đây hai tiếng phát chồng nhau).
- **Chưa có gói giọng**: Cài đặt âm thanh ghi rõ cần tải gói trước; bảng Giọng nhân vật báo lỗi của máy đọc.
- Kiểm tra: test cho trạng thái nút, giọng thay thế, đổi giọng giữa chừng, không lưu lựa chọn. Trên Realme với VieNeu Nano: cả ba nơi có tiếng và dừng đúng, sách giữ nguyên câu; xem nền sáng, nền tối và chữ 1,3 lần. Chưa thử VieNeu Turbo trên máy và chưa nghe bằng tai.

### 90. Vá hai lỗi của nút nghe thử trong Cài đặt âm thanh
- **Sách không còn kẹt tạm dừng**: nghe thử VieNeu Turbo bị lỗi giữa chừng, hoặc bấm Dừng đúng lúc sắp có tiếng, thì app luôn đóng tiếng nghe thử và trả loa cho sách. Bấm Dừng trước khi có tiếng thì sách không bị ngắt.
- **Bấm nhanh sang giọng khác**: giọng cũ kết thúc hay báo lỗi muộn không còn xóa trạng thái, hiện lỗi hay tắt tiếng của giọng mới. Đóng danh sách luôn dừng được giọng đang nghe. Áp dụng cho Nano, Turbo và giọng Sherpa.
- **Đổi lại**: giọng mới chờ giọng cũ dừng hẳn rồi mới bắt đầu, nên khi bấm đổi liên tục có thể hiện "Đang tải" lâu hơn một chút.
- Kiểm tra: test hồi quy cho lỗi sau khi mở tiếng, dừng trước và đúng lúc mở, giọng cũ báo muộn ở cả Nano lẫn Turbo. Gỡ từng phần vá thì test báo lỗi. Chưa thử trên máy thật.

### 91. Đổi giọng người dẫn lúc đang nghe thử, và bản 1.7.1
- **Trước đây**: đang nghe thử một giọng lời thoại mà đổi giọng người dẫn thì tiếng dừng nhưng nút vẫn hiện "Đang tải" hoặc "Dừng".
- **Nay**: nút về "Nghe thử" ngay. Đã rà mọi chỗ khác có dừng nghe thử trong Cài đặt âm thanh, không còn chỗ nào giữ trạng thái cũ.
- Kiểm tra: test đổi giọng người dẫn khi đang tải và đang phát, cho cả Nano và Turbo; thêm test Nano lỗi hoặc bị dừng đúng lúc mở tiếng, và Sherpa lỗi muộn. Trả lại đoạn mã cũ thì test báo lỗi. Chưa thử trên máy thật.
- Phiên bản 1.7.1 (mã 23) gồm mục 89, 90 và 91.

### 92. Dọn nền code để thêm tính năng an toàn hơn
Người dùng không thấy gì đổi. Chưa tăng phiên bản.
- **Tự kiểm tra Pull Request**: GitHub chạy unit test, Lint và Detekt cho mỗi PR. Trước đây Lint có lỗi vẫn cho qua. Nay Lint quét mọi module app dùng và chặn lỗi mới. 17 lỗi có từ trước đã xem từng cái, đều là báo nhầm hoặc vô hại, nên ghi vào `app/lint-baseline.xml`. Detekt chỉ chặn khối `catch` rỗng. Commit thẳng lên `master` thì chưa được kiểm tra tự động.
- **Màn Dấu trang**: tách phần vẽ khỏi phần dữ liệu, có bản xem trước cho từng trạng thái và test giao diện.
- **Thông báo của Thư viện và Truyện online**: hai màn dùng chung một đoạn code thay vì chép hai bản.
- **`DESIGN.md`**: ghi cách làm giao diện đang có trong code.
- **Test giao diện chạy trên máy tính** bằng Robolectric (chỉ dùng cho test, không vào APK), nên GitHub cũng chạy được.
- Kiểm tra: cố ý thêm lỗi thì Lint, Detekt và test đều chặn; bỏ lỗi thì đạt lại. Chưa chạy thử trên GitHub vì chưa push, và chưa thử hai màn trên máy thật.
