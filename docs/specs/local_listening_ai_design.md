# Giọng lời thoại, đọc có cảm xúc và "Trước đó có gì?"

Ngày 26/12/2026. Người dùng yêu cầu làm ý 1, 2, 3 trong danh sách AI chạy trên máy.

## Mục tiêu

1. Lời thoại đọc bằng giọng khác người dẫn; tách được giọng nam và nữ khi chữ trong đoạn cho biết rõ.
2. Truyện viết "cười nói", "thở dài", "hắng giọng" thì giọng đọc thể hiện, qua thẻ VieNeu có sẵn.
3. Mở lại sách sau vài ngày thì có lối xem và nghe phần nhắc lại, không lộ đoạn chưa đọc.

Không tải thêm model, không gửi gì ra khỏi máy. Mặc định tắt (1) và (2): người đang nghe không thấy gì thay đổi.

Ngoài phạm vi: giọng riêng cho từng nhân vật có tên, LLM, giọng lời thoại cho Sherpa và giọng hệ thống (mỗi giọng Sherpa là
một model riêng phải nạp lại, đổi giữa câu sẽ khựng).

## Hướng đã chọn

- **Mỗi câu vẫn là một `TtsChunk`**, bên trong có thêm các phần `parts` mang giọng riêng. Hướng tách lời thoại thành
  `TtsChunk` riêng bị loại vì làm lệch chỉ số câu: chỗ nghe đã lưu, tô câu, mốc thời gian đều dựa vào chỉ số này.
- **Quy tắc chữ thay vì model** để nhận lời thoại. Các dự án tham khảo (Finrandojin/alexandria-audiobook,
  prakharsr/audiobook-creator, MJRobillard/Alebrijes) phần lớn dùng LLM chạy trên máy tính; điện thoại không kham nổi khi phát
  nền. Không chép code từ dự án nào.
- **Trích câu có sẵn** cho phần nhắc lại, nên không bịa.
- Không chắc thì về lựa chọn an toàn: không rõ có phải lời thoại thì giọng người dẫn; không rõ nam nữ thì giọng thoại chung.

## A. Lời thoại và cảm xúc

### Domain (`TtsModels.kt`)

- `data class TtsSpeechPart(val text: String, val voiceId: String? = null)`; `voiceId == null` là giọng đang chọn.
- `TtsChunk.parts: List<TtsSpeechPart> = emptyList()`. Rỗng thì đọc `text` như cũ. `text` luôn là toàn bộ câu, không có thẻ
  cảm xúc, để engine không hỗ trợ `parts` vẫn đọc đúng.
- `TtsSettings` thêm `dialogueVoiceId: String? = null`, `femaleDialogueVoiceId: String? = null`,
  `readsWithEmotion: Boolean = false`. Trim và bỏ chuỗi rỗng trong `normalizedForPlayback`.
- Hàm thuần `TtsSettings.playableDialogueVoice(id)`: trả `id` chỉ khi `isAiVoice` và cùng loại VieNeu (Nano với Nano, Turbo
  với Turbo) với `voiceId`; ngược lại `null`. Đổi sang loại giọng khác thì lựa chọn cũ được giữ nhưng không áp dụng.
- `TtsPreferencesManager` lưu và đọc ba trường mới.

### `SpeechPlanner` (`core/playback`, Kotlin thuần, có unit test)

Đầu vào: các câu của đoạn (đã qua bộ lọc hiển thị và phát âm, chưa qua `SpokenTextCleaner`), chỉ số câu cần đọc, đoạn liền
trước, cài đặt. Đầu ra: `List<TtsSpeechPart>`; rỗng khi không có gì khác cách đọc cũ (không có lời thoại và không có thẻ).

Nối các câu của đoạn bằng một khoảng trắng rồi xét cả đoạn, vì ngoặc có thể mở ở câu này và đóng ở câu sau.

Nhận lời thoại bằng ngoặc `“ ”`, `« »`, `「 」`, `『 』` và `"` (mở/đóng luân phiên). Bỏ qua `‘ ’` và `'`. Bỏ qua `【】`, `《》`.
Một đoạn trong ngoặc là lời thoại khi có ít nhất một dấu hiệu:

- ngay trước ngoặc (bỏ khoảng trắng) là `:`;
- chữ cuối cùng bên trong ngoặc là `. ! ? … , ~ —`;
- ngoặc mở ở đầu đoạn và bên trong có từ ba từ trở lên.

Các trường hợp còn lại (`cái gọi là "thiên tài" kia`) là chữ của người dẫn. Ngoặc không đóng: tính tới hết đoạn nếu mở ở đầu
đoạn hoặc sau `:`, ngược lại không phải lời thoại.

Nhận lời thoại bằng gạch đầu dòng: đoạn bắt đầu bằng `-`, `–`, `—` và không có lời thoại bằng ngoặc. Chỉ tính khi đoạn kết
thúc bằng `. ! ? …`, để dòng chỉ số như `- Lực lượng: 15` không thành lời thoại. Trong đoạn, ` - ` (hoặc – —) đứng sau
`. , ! ? … :` chuyển qua lại giữa lời thoại và lời dẫn: `- Đi thôi! - Hắn nói. - Ta chờ.`

Nam hay nữ: chỉ xét lời dẫn trong cùng đoạn; đoạn không có lời dẫn thì xét câu cuối của đoạn trước nếu đoạn đó kết thúc bằng
`:`. Lấy đại từ **đầu tiên** trong mệnh đề có động từ nói (nói, hỏi, đáp, trả lời, kêu, gọi, quát, hét, thì thầm, lẩm bẩm,
cười, than, thở dài, mắng, bảo, lên tiếng, đạo):
nữ = nàng, cô, cô ta, cô ấy, cô gái, bà, bà ta, thiếu nữ, nữ tử; nam = hắn, gã, anh ta, anh ấy, chàng, lão, ông, ông ta,
thiếu niên, nam tử. So khớp theo ranh giới từ Unicode (không dùng `\b`), không phân biệt hoa thường, `Locale.ROOT`. "y", "nó",
tên riêng: không rõ.
Nữ thì dùng `femaleDialogueVoiceId ?: dialogueVoiceId`; còn lại dùng `dialogueVoiceId`. Hai giọng độc lập: chỉ đặt giọng nữ thì
lời thoại không rõ là nữ vẫn đọc bằng giọng người dẫn.

Cảm xúc (`readsWithEmotion`): mỗi lời thoại có tối đa một thẻ, đặt ở đầu lời thoại; không có lời thoại thì không có thẻ.
Không chắc thì không gắn thẻ.

- Chữ mô phỏng ở đầu lời thoại ("Ha ha", "Haizz", "Khụ khụ") được thay bằng thẻ. Âm lặp viết hoa ("Hà Hà") coi là tên.
- Nếu không có, xét lời dẫn của chính lời thoại đó: câu dẫn ngay trước (kết thúc bằng `:`), hoặc câu dẫn đầu tiên ngay sau.
  Chỉ xét mệnh đề nói và những mệnh đề chắc chắn chung chủ ngữ với nó.
- `[cười]`: "cười", trừ câu phủ định và các kiểu cười lạnh, khổ, gằn, nhạt, mỉm...
- `[thở dài]`: "thở dài", "than thở", "thở ra một hơi".
- `[hắng giọng]`: "hắng giọng", "ho khan", "ho nhẹ", "ho khụ khụ".

Model chỉ có ba tiếng này; không đổi được giọng theo giận, buồn hay thì thầm. Chỉ áp dụng cho giọng VieNeu.

Mỗi phần chạy qua `SpokenTextCleaner.clean`; phần không còn chữ để đọc thì bỏ. Bỏ dấu câu và khoảng trắng thừa ở đầu phần lời
dẫn sau ngoặc (`, hắn nói` → `hắn nói`). Hai phần liền nhau cùng giọng và không có thẻ ở giữa thì gộp.

### `TtsService`

`nextSpeech` gom các câu cùng `paragraphIndex` quanh câu đang xét và đoạn trước, gọi `SpeechPlanner`, gắn `parts` vào `spoken`.
Bỏ qua hoàn toàn khi không có giọng thoại dùng được và cảm xúc tắt. Tô câu, mốc thời gian, chỗ nghe không đổi.

### Hai wrapper VieNeu

- Chuẩn bị chunk con theo từng phần, kèm giọng của phần đó. Chunk đầu của phần thứ hai trở đi dùng `ChunkGap.SENTENCE` thay cho
  `FIRST`.
- Khóa prefetch gồm cả `parts`; prefetch chunk đầu bằng giọng của phần đầu.
- `parts` rỗng thì hành vi y như cũ.

### Màn Cài đặt âm thanh

Thẻ mới "Giọng cho lời thoại" ngay dưới thẻ giọng đọc, chỉ hiện khi dùng giọng VieNeu. Có hai ô chọn (giọng lời thoại, giọng
lời thoại nữ), mỗi ô có lựa chọn "Giống giọng người dẫn" / "Giống giọng lời thoại"; công tắc "Tiếng cười, thở dài"; nút "Nghe thử đoạn
hội thoại" phát một đoạn mẫu qua đúng `SpeechPlanner`. Danh sách giọng chỉ gồm giọng cùng loại đang chọn.

## B. "Trước đó có gì?"

### `StoryRecapBuilder` (`feature/reader/recap`, Kotlin thuần, có unit test)

Đầu vào: các chương theo thứ tự (tên, danh sách `TtsChunk` đã lọc chữ); chương cuối đã cắt trước đoạn đầu trang đang xem.
Đầu ra: các phần theo chương, và 2 câu ngay trước chỗ đang đọc. Trả `null` khi chưa đủ chữ.

- Ứng viên: câu 30–220 ký tự, không phải lời thoại, không trùng 2 câu cuối.
- Điểm: độ trung tâm theo tần suất từ (bỏ từ dừng) + tên riêng lặp lại + chương gần hơn; trừ điểm câu mở đầu bằng đại từ và câu
  hỏi.
- Nối lại câu bị cắt đôi vì quá dài; bỏ dấu ngăn cảnh, dòng hết chương, quảng cáo chắc chắn (`JunkLineFinder.isCertainJunk`) và
  đoạn dài lặp y hệt ở nhiều chương.
- Bỏ câu trùng ý (Jaccard trên 0,5). Tối đa 3 câu mỗi chương, xếp lại theo thứ tự truyện.

### Reader

- Nguồn chữ: chương hiện tại (bản đang hiển thị) tới trước đoạn đầu trang, cộng 2 chương gần nhất có chữ truyện (lùi không quá 6 chương). Chương trước lấy cùng
  bản đang đọc (Convert, AI đã lưu, hoặc gốc) và qua bộ lọc hiển thị. **Tuyệt đối không lấy chữ từ chỗ đang đọc trở đi.**
- Mục "Trước đó có gì?" trong menu ⋮, dùng lúc nào cũng được.
- Mở sách sau từ 2 ngày không đọc (mốc = lớn hơn của `book.lastReadAt` và `savedProgress.updatedAt`), không phải mở tới chỗ chỉ
  định, và không ở đầu sách: hiện thẻ nhỏ ở đáy trang, "Bạn đọc lần trước cách đây 5 ngày", nút "Xem lại" và nút đóng. Tự
  ẩn khi mở phần nhắc lại, sang chương khác, bật thanh điều khiển hoặc bắt đầu nghe.
- Bảng nhắc lại: trạng thái đang chuẩn bị, có nội dung, chưa đủ chữ. Ghi rõ "Các câu trích nguyên văn từ truyện". Nút "Nghe" / "Dừng"
  đọc bằng giọng đang chọn; đóng bảng thì dừng.
- Nút "Tóm tắt bằng AI" (thêm sau, tùy chọn): gửi chữ đã làm sạch của các chương trên tới Gemini bằng API key của người đọc. Chỉ gọi
  khi bấm; phần trích câu vẫn chạy hoàn toàn trên máy.
- `TtsService.speakPreview` nhận thêm `onFinished`, và có `stopPreview()` chỉ dừng khi đang nghe thử, không được dừng phiên nghe
  sách.

## Kiểm tra

Unit test cho `SpeechPlanner`, `StoryRecapBuilder`, hai wrapper (nhiều giọng trong một câu, khóa prefetch), lưu cài đặt. Chạy
test của `domain`, `core:storage`, `core:playback`, `feature:profile`, `feature:reader` và `:app:assembleDebug`. Dựng ảnh
preview cho thẻ cài đặt, thẻ nhắc và bảng nhắc lại (sáng, tối, chữ 1.3×). Nghe thật cần máy có giọng VieNeu.
