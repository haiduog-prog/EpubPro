# Kế hoạch: giọng nhân vật, sửa đọc sai, nhạc nền, lọc rác, "Người này là ai?"

Ngày 26/12/2026. Trạng thái: **đã duyệt; cả sáu đợt đã viết xong và thử trên S25+, đã commit (`95b95ca`); các mục cần nghe bằng tai chưa đánh giá**.

Làm ý 1, 2, 4, 6, 9 trong danh sách 10 ý tưởng AI chạy trên máy. Đợt này dùng quy tắc chữ và thống kê: không tải model,
không gửi nội dung ra khỏi máy, không thêm thư viện, không đổi cấu trúc database.

## Nguyên tắc chung

- Mặc định không đổi gì với người đang dùng: nhạc nền và giọng nhân vật chỉ chạy khi được bật hoặc gán.
- App chỉ **gợi ý**, người dùng duyệt. Không tự xóa chữ hay tự đổi cách đọc.
- Không chắc thì giữ như cũ: không rõ ai nói thì dùng giọng lời thoại chung, không rõ cảnh thì giữ nhạc đang phát.
- **Không lộ truyện:** mọi tên, câu trích và danh sách chỉ lấy tới chỗ đang đọc hoặc đang nghe.
- Quét chạy nền, theo lô, hủy được. Không đọc file và không quét chữ trên main thread.
- Truyện thật chỉ dùng để đo tại máy; câu mẫu đưa vào test là câu tự viết, không chép truyện vào repo.

## Đợt 0: phần nền

- **Sửa lỗi có sẵn:** nghe "Trước đó có gì?" không áp dụng quy tắc phát âm. `ReaderViewModel.toggleRecapSpeech` gọi `forSpeech()`
  trên `uiState.filterPreferences`, vốn đã qua `forDisplay()` nên quy tắc phát âm bị bỏ hết. Lấy từ `preferencesManager`, kèm test
  có bật quy tắc phát âm.
- **Nhớ regex đã biên dịch** trong `ContentSanitizer`. Hiện mỗi câu biên dịch lại mọi quy tắc, kể cả trên main thread
  (`TtsService.nextSpeech`); đợt 1 và 3 sẽ nhân chi phí này lên. Đo trước và sau với 100 quy tắc.
- **Đọc chữ đã lập chỉ mục theo khoảng chương**, từng lô, thêm vào `SearchRepository`. Không dùng `searchInBook` vì nó dừng ở 300
  kết quả và trả cả chương chưa đọc. Thiếu chỉ mục thì gọi `BookSearchIndexer.fillGaps`.

## Đợt 1: "Người này là ai?" (ý 9)

- Menu bôi đen chữ thêm "Người này là ai?". Tra **đúng chữ được bôi đen**, không bắt buộc có trong danh sách tên.
- Bảng hiện: lần đầu xuất hiện, 3–5 câu giới thiệu trích nguyên văn, lần gần nhất trước chỗ đang đọc, nút tới chương đó.
  Truyện web lưu từ giữa chừng thì ghi rõ là lần đầu **trong file này**.
- Mốc chặn lộ truyện: đầu vùng bôi đen; không định vị được thì đầu trang. Cắt bằng `StoryRecapBuilder.sentencesBeforePage`, và chờ
  chương tải xong như `openStoryRecap`.
- Nguồn chữ, vì chỉ mục chỉ chứa **bản gốc trong file** và mất ranh giới đoạn:

| Đang đọc | Tìm chương có tên | Câu trích |
|---|---|---|
| Bản gốc | Chỉ mục, sau khi qua bộ lọc hiển thị | HTML chương, cùng đường với trang đọc |
| Bản AI | Chỉ mục bản gốc; tên bị AI đổi thì có thể không thấy | Bản AI đã lưu, chương chưa có thì bản gốc |
| Convert | Đọc file và convert từng lô, dừng khi thấy | Bản convert |

- Chương hiện tại luôn lấy từ `displayedChapterHtml`. "Có mặt ở bao nhiêu chương" chỉ hiện với bản gốc.
- Có trạng thái đang tìm, không thấy, và "lần đầu xuất hiện là ở trang này".
- Không dùng Book Bible: phần đó cần máy chủ và phải cho phép gửi nội dung chương.
- Xong khi: tra được tên một chữ ("Klein") và nhiều chữ, có dấu câu dính kèm; test chứng minh câu từ chỗ bôi đen trở đi không xuất
  hiện ở cả ba bản; đo thời gian tra trên sách dài nhất đang có.

## Đợt 2: mỗi nhân vật một giọng (ý 1)

**Danh sách nhân vật**
- `StoryNameFinder` (Kotlin thuần): cụm viết hoa giữa câu, lặp nhiều, đứng cạnh động từ nói hoặc xưng hô. Nhận cả tên một chữ;
  loại địa danh, môn phái, chức danh. Người dùng tự thêm tên bị sót được.
- Chỉ quét các chương tới chỗ đang đọc hoặc đang nghe.

**Chọn giọng**
- Thứ tự: giọng của nhân vật → giọng nữ → giọng lời thoại chung → giọng người dẫn.
- `SpeechPlanner` chỉ tìm **tên và cách gọi khác đã được gán giọng**, ở vị trí chủ ngữ của mệnh đề nói; không phải đoán mọi tên.
- Tìm tên trên chữ hiển thị, giữ hoa thường. Hiện lời dẫn bị đổi sang chữ thường và đã qua quy tắc phát âm, nên "Klein" → "Clai"
  sẽ làm mất người nói.
- `isNeeded` phải tính cả bảng giọng nhân vật, nếu không người chỉ gán giọng nhân vật sẽ không nghe thấy gì khác.
- Giọng đã gán không còn trên máy hoặc khác loại VieNeu đang dùng thì về giọng lời thoại chung. Hiện máy đọc Turbo tự lấy giọng mặc
  định khi không tìm thấy, nên phải kiểm tra trước khi đưa vào `parts`.
- **Để sau:** luân phiên giọng trong đối đáp không có lời dẫn. Chỉ làm khi số đo ở dưới cho thấy đủ tin cậy.

**Lưu**
- `BookVoiceCastStore` theo mẫu `ListeningHistoryStore`: mỗi sách một file JSON, có khóa ghi, ghi file tạm rồi đổi tên. Xóa cùng sách
  ở `LibraryViewModel.deleteBookData`, vì truyện online tải lại vẫn mang mã cũ.
- Nạp vào bộ nhớ trước câu đầu ở **cả hai đường**: mở từ Reader (`loadContent`) và nghe tiếp từ widget, thông báo
  (`applyRestoredPlayback`). Đổi giọng thì áp dụng từ câu kế.
- Sao lưu: thêm trường tùy chọn vào `BackedUpBook`, không tăng `FORMAT_VERSION`. Khôi phục ghi theo mã sách đích và không đè lựa chọn
  đang có. Cài đặt giọng chung không nằm trong bản sao lưu, nên máy mới phải chọn lại cùng loại giọng thì bảng này mới có tác dụng.

**Giao diện:** mục "Giọng nhân vật" trong trình phát toàn màn: chọn giọng, nghe thử, gộp hai tên là một người. Nghe thử làm sách tạm
dừng và không tự phát lại, nên phải nói rõ hoặc có nút nghe tiếp.

**Xong khi**
- Trên ít nhất 200 câu thoại của 3 truyện, gán tay để đối chiếu: nhầm người không quá 2%; ghi lại tỉ lệ câu nhận ra người nói.
- Nghe trọn một chương có từ ba giọng: khoảng lặng giữa hai câu (log `EpubPro_JS_TTS_HL`) không dài hơn khi dùng một giọng.
- Bỏ hết gán thì `parts` giống hệt hiện nay.

## Đợt 3: sửa chỗ đọc sai (ý 2)

- **Làm trước tiên:** `sea-g2p` đã tự xử lý số, ngày, đơn vị và một phần chữ viết tắt. Chạy `SeaG2pEngine.normalize` với danh sách mẫu
  trên S25+ (thư viện chỉ chạy trên máy arm64), rồi chỉ gợi ý nhóm còn sai. Dự kiến còn chữ viết tắt trong truyện, từ và tên nước
  ngoài, chữ Hán sót.
- Quy tắc phát âm áp dụng cho mọi giọng, còn `sea-g2p` chỉ phục vụ VieNeu. Màn duyệt ghi rõ gợi ý dựa trên giọng nào.
- Thêm `isCaseSensitive` (mặc định `false`) cho `ContentFilterRule`; gợi ý chữ viết tắt đặt `true`. Bộ lọc hiện luôn bỏ qua hoa thường,
  nên quy tắc "AI" sẽ đổi mọi chữ "ai" trong truyện.
- Từ điển nhỏ cho cụm hay gặp (HP, MP, EXP, NPC...). Từ lạ thì để trống ô cách đọc cho người dùng điền. Mỗi dòng nghe thử được.
- Lưu với `isSpeechOnly = true`, chữ trên trang không đổi.
- Xong khi: với mỗi cụm viết tắt trùng từ thường (AI, VI, DI...), test chứng minh từ thường giữ nguyên; nghe lại các mẫu đã sửa.

## Đợt 4: lọc rác (ý 6)

- Hai dấu hiệu: mẫu câu quảng cáo, kêu gọi ủng hộ, link, nhóm; và đoạn giống nhau lặp ở nhiều chương. Quét từ **file sách** qua
  `TtsTextParser`, không dùng chỉ mục vì chỉ mục đã mất ranh giới đoạn.
- Không gợi ý tên chương, `***`, câu thoại lặp ngắn.
- Thêm `isWholeParagraph` cho `ContentFilterRule`: chỉ khớp khi trùng **cả đoạn** sau khi chuẩn hóa khoảng trắng.
  - Lý do: trang lọc theo đoạn còn giọng đọc lọc theo câu. Với quy tắc hiện có, dòng rác ba câu mất trên trang nhưng vẫn bị đọc lên;
    dòng ngắn như "Cảm ơn" lại bị xóa cả trong câu truyện.
  - Áp dụng giống nhau ở ba nơi: `CssInjector`, `TtsService.nextSpeech`, `StoryRecapBuilder.sentences`. Phía giọng đọc phải ghép lại các
    câu cùng đoạn, kể cả đoạn trên 280 ký tự đã bị cắt. Chỉ số đoạn không đổi nên chỗ nghe không lệch.
- Dòng chỉ khác nhau ở số hoặc link: dùng Regex cho cả đoạn, bắt buộc qua `isJavaScriptCompatibleRegex`.
- Lưu vào Cá nhân → "Lọc nội dung", tắt hoặc xóa được. Không sửa file sách. Màn duyệt ghi rõ quy tắc áp dụng cho **mọi sách**.
- Dòng đã bỏ qua lưu theo sách, xóa cùng sách, không gợi ý lại.
- Xong khi: trên bộ mẫu, không đoạn truyện nào bị gợi ý xóa và bắt được ít nhất 80% dòng rác; test chung một bộ câu cho trang và giọng
  đọc, có đoạn nhiều câu và đoạn trên 280 ký tự; nhìn trên máy xem đoạn bị xóa có để lại khoảng trống không.

**Dùng chung cho đợt 3 và 4**
- Một mục "Gợi ý cho sách này" trong menu ⋮ của Reader, hai tab. Mỗi dòng có câu ví dụ, chọn nhiều, "Áp dụng" hoặc "Bỏ qua".
- Hai cờ mới phải đi qua đủ: `ReaderPreferencesManager`, `LibraryBackupCodec`, khóa gộp `filterKey` trong `LibraryBackupMerge`,
  `CssInjector`, chỗ so trùng trong `ReaderViewModel` và màn "Lọc nội dung", màn sửa quy tắc. Thiếu cờ trong dữ liệu cũ nghĩa là `false`.
- Áp dụng khi bộ lọc đang tắt sẽ bật công tắc chung, làm mọi quy tắc cũ chạy lại. Nếu còn quy tắc cũ đang bật thì hỏi: dùng cả quy tắc
  cũ, hay chỉ quy tắc mới (tắt riêng từng quy tắc cũ).

## Đợt 5: nhạc nền theo cảnh (ý 4)

**Chọn cảnh**
- `SceneMoodDetector`: chấm điểm từ khóa theo cửa sổ khoảng 10 đoạn, tính một lần khi mở chương. Bốn loại: yên bình, căng thẳng, chiến
  đấu, buồn. Chỉ đổi khi điểm hơn rõ và nhạc hiện tại đã phát ít nhất một phút. Loại chưa có nhạc thì im lặng.

**Phát nhạc**
- `SceneMusicPlayer` dùng `MediaPlayer` của Android trong `TtsService`: lặp, chuyển bài mờ dần, nhỏ hơn giọng đọc.
- Không tự xin audio focus: `TtsAudioFocusController` sẽ coi là mất focus và tạm dừng sách.
- Bắt đầu khi giọng bắt đầu đọc, giữ qua `Preparing` giữa hai câu và `Loading` khi sang chương nếu `isPlaybackRunning()` còn đúng. Quá 5
  giây chưa có tiếng đọc thì nhỏ dần rồi tắt; giọng treo hiện phải chờ ít nhất 45 giây mới báo lỗi.
- Cập nhật cả trong `pauseChapterTransition` và `resumeChapterTransition`: bấm dừng lúc đang sang chương chỉ đổi cờ, không đổi
  `_playerState`, nên chỉ theo dõi trạng thái là nhạc sẽ chạy tiếp.
- Bấm dừng, có cuộc gọi, rút tai nghe, nghe thử, nghe "Trước đó có gì?": cắt ngay. Hẹn giờ, hết sách, lỗi giọng: mờ nhanh rồi tắt. Giải
  phóng trong `onDestroy`.

**Nguồn nhạc:** xem mục Quyết định. Nếu dùng file trong máy: chọn bằng `OpenDocument` (`audio/*`), giữ quyền đọc bằng
`takePersistableUriPermission`, bỏ chọn thì trả quyền; không cần quyền đọc toàn bộ nhạc. File mất hoặc hỏng thì tắt nhạc và báo trong
cài đặt, không ảnh hưởng giọng đọc.

**Cài đặt** (trong "Giọng đọc và âm thanh"): bật/tắt, âm lượng nhạc, nhạc cho từng loại cảnh.

**Xong khi**
- Nghe 30 phút tắt màn hình: khoảng lặng giữa hai câu không dài hơn khi tắt nhạc; ghi lại mức pin của 30 phút có và không có nhạc.
- Thử từng cách dừng ở trên: sau khi giọng dừng, nhạc tắt trong tối đa 5 giây; bấm dừng thì tắt ngay.

## Thứ tự và cách giao

| Đợt | Phụ thuộc | Ghi chú |
|---|---|---|
| 0 | | Làm trước, nhỏ, có ích ngay |
| 1 | 0 | |
| 2 | 1 | Đụng dữ liệu sao lưu |
| 3 | 0 | Cần S25+ ngay từ bước đầu |
| 4 | 3 (màn duyệt, chỗ lưu quy tắc) | Đụng quy tắc lọc đang dùng |
| 5 | | Độc lập, dời hoặc bỏ được |

- Mỗi đợt: unit test, build, test các module liên quan, `reviewer` soát diff, chụp màn hình sáng, tối và cỡ chữ 1.3, thử trên S25+, rồi
  mới sang đợt sau. Mỗi đợt dùng được riêng.
- Viết code giao subagent `implementer`, phiên chính xem lại diff và kết quả test. Commit và push khi người dùng yêu cầu.
- Giao diện đi qua `ui-design-flow`. Chuỗi hiển thị đặt trong `core/designsystem`.
- Độ tự nhiên của giọng và nhạc cần người dùng nghe.

## Rủi ro

| Rủi ro | Cách giảm |
|---|---|
| Nhận sai người nói, nhất là truyện convert | Chỉ tìm tên đã gán, ở vị trí chủ ngữ; không luân phiên ở bản đầu; sai thì về giọng chung |
| Lọc nhầm câu truyện | Khớp cả đoạn, luôn duyệt tay, có câu ví dụ, tắt lại được |
| Quy tắc đọc phá từ thường | Phân biệt hoa thường cho chữ viết tắt |
| Bản app cũ khôi phục bản sao lưu mới | Bỏ qua hai cờ mới nên quy tắc khớp rộng hơn; chỉ gặp khi hạ phiên bản, chấp nhận |
| Tra tên trong truyện Convert vài nghìn chương chậm | Convert từng lô, dừng khi thấy, có tiến độ và nút hủy |
| Nhạc lấn giọng hoặc còn chạy khi đã dừng | Mặc định tắt, âm lượng thấp, thử từng cách dừng |

## Đã tham khảo

- `booknlp/booknlp` (MIT) và `DrewThomasson/VoxNovel` (MIT): ý tưởng gom tên, gán người nói, mỗi nhân vật một giọng. Mới xem mô tả
  dự án, chưa đọc code.
- `vinhdq842/soe-vinorm` (MIT): phân loại chữ khó đọc tiếng Việt. Mới xem mô tả.
- `gedoor/legado`: ứng dụng đọc truyện có quy tắc thay thế. Không chép code.

## Quyết định cần người dùng chốt

Nguồn nhạc nền (chỉ ảnh hưởng đợt 5, không chặn các đợt trước):
1. **(Đề xuất)** Người dùng chọn file nhạc trong máy cho từng loại cảnh. Không nặng thêm APK, không vướng bản quyền, nhưng phải
   chọn nhạc một lần trước khi dùng.
2. Đóng gói sẵn 4 bản nhạc CC0. Dùng được ngay, APK nặng thêm vài MB. Cần người dùng đồng ý từng file tải về.
