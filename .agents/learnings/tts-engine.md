# Android Text-to-Speech & Background Media Architecture

> Tổng hợp kiến thức về hệ thống TTS Engine, Sherpa-ONNX, VieNeu-TTS v3-Nano / v3 Turbo (`sea-g2p`), Foreground Service, MediaSessionCompat và đồng bộ Highlight trong WebView EPUB Reader.
> Cập nhật lần cuối: 2026-12-26

---

## Architecture

### VieNeu-TTS v3 Turbo: Engine Tự Hồi Quy 48 kHz Chạy Bằng ONNX Runtime Kotlin
- **Ngày**: 2026-11-26
- **Chi tiết**: Backend thứ ba `AiTtsBackend.VIENEU_TURBO` (prefix `vieneu-turbo:`, không trùng `vieneu:` của Nano) port từ `onnx_runtime_lite.py` của SDK `vieneu` 3.8.5 (Apache-2.0). Luồng: prompt (style + phoneme + 91 frame code tham chiếu, cộng anchor x-vector) → `vieneu_prefill.onnx` → mỗi frame: `vieneu_acoustic_cached.onnx` sinh 16 codebook, head chạy bằng một graph `MatMul` dựng sẵn trong code trên trọng số mmap → `vieneu_decode_step.onnx` có KV cache → cứ 4/12 frame giải mã một lần bằng codec streaming `moss_audio_tokenizer_decode_step.onnx`. Phần văn bản dùng chung `VieNeuTextChunker` + `SeaG2pEngine` với Nano (SDK dùng chung `normalize_to_chunks_v3_with_gaps` / `phonemize_text_with_emotions`). Đo trên SM-S936B: RTF 0,40–0,45, audio đầu tiên sau 220–300 ms, native heap ~190 MB. 25 preset chính thức (`voices_v3_turbo.json`) + giọng người dùng (`voices_v3_turbo_user.json`, định dạng `user_voices_v3_turbo.json` do app Gradio của SDK lưu).
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuTurboEngine.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuTurboSupport.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuTurboRuntimeManager.kt`, `core/playback/src/main/java/com/epubpro/core/reader/tts/VieNeuTurboTtsEngineWrapper.kt`

### Cấu Hình Bộ Nhớ ONNX Runtime Cho Model Tự Hồi Quy Lớn
- **Ngày**: 2026-11-26
- **Chi tiết**: Mặc định ORT giữ arena và prepack trọng số int8 riêng cho mỗi session, nên hai graph dùng chung `vieneu_backbone_shared.data` (104 MB) đẩy native heap lên ~486 MB. Đo trên máy thật: tắt `setCPUArenaAllocator(false)` + `setMemoryPatternOptimization(false)` cho mọi session, và thêm `session.disable_prepacking=1` chỉ cho graph prefill (chạy một lần mỗi chunk) → native heap 190 MB mà RTF vẫn ~0,45. Tắt prepack cho mọi session giảm còn 51 MB nhưng RTF tụt 0,69. Trọng số head 50 MB ánh xạ mmap thẳng từ `.npz` không nén (tự đọc End Of Central Directory) và truyền làm input tensor zero-copy, không nạp heap Java.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuTurboEngine.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuTurboSupport.kt`

### Gói Model Dùng Chung Qua Downloader Có Danh Sách File Override Được
- **Ngày**: 2026-11-26
- **Chi tiết**: `VieNeuModelDownloader` giữ nguyên constructor cũ (trailing lambda `VieNeuModelDownloader { dir }` vẫn hợp lệ) và mở `protected open val artifacts`; `VieNeuTurboModelDownloader` override để tải 11 file Turbo (URL ghim revision, ~272 MB) và chép `sea_g2p.bin` từ gói Nano nếu có. `VieNeuTurboDownloadCoordinator` kế thừa coordinator Nano nên dùng lại resume `.tmp`/HTTP Range. Đã kiểm thử tải thật: huỷ ở 20 MB rồi tải tiếp từ 20 MB, xong 11/11 file trong ~81 giây.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuModelDownloader.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuTurboModelDownloader.kt`, `core/tts/src/androidTest/java/com/epubpro/core/tts/VieNeuTurboDownloadInstrumentedTest.kt`

### Không Để Hai Model VieNeu Cùng Nằm Trong RAM
- **Ngày**: 2026-11-26
- **Chi tiết**: `VieNeuTurboRuntimeManager` nhả `VieNeuRuntimeManager` (Nano) trước khi nạp Turbo ở mọi đường có thể nạp engine (khởi tạo, `prepareChunks`, `synthesizeChunk`, nghe thử), không chỉ `ensureLoaded`. `TtsService.applySettingsToEngines` gọi `VieNeuTurboTtsEngineWrapper.releaseForEngineSwitch()` khi giọng đang chọn không phải Turbo để trả ~190 MB.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuTurboRuntimeManager.kt`, `core/playback/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### `PARTIAL_WAKE_LOCK` Theo Vòng Đời State Phát TTS Khi Tắt Màn Hình
- **Ngày**: 2026-11-25
- **Chi tiết**: Khi màn hình tắt, khoảng lặng lúc tổng hợp giọng AI hoặc chuyển chương không có luồng audio nên hệ thống có thể đưa CPU vào giấc ngủ. `TtsPlaybackWakeLock` (tách chính sách thuần `TtsWakeLockPolicy` để unit test không cần Android framework) giữ `PARTIAL_WAKE_LOCK` không đếm tham chiếu (`setReferenceCounted(false)`) với thời hạn an toàn (`10 phút`), tự gia hạn tối đa mỗi `60 giây` khi `_playerState` là `Playing`/`Preparing`/`Loading`, và nhả ngay khi `Idle`/`Paused`/`Completed`/`Error` hoặc `onDestroy()`.
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/TtsPlaybackWakeLock.kt`, `core/playback/src/test/java/com/epubpro/core/reader/tts/TtsWakeLockPolicyTest.kt`, `core/playback/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`, `app/src/main/AndroidManifest.xml`

### Dual AI TTS Backend (`VieNeu v3-Nano` + `Sherpa VITS`) & `arm64-v8a` Guard
- **Ngày**: 2026-11-13
- **Chi tiết**: Giữ nguyên 25 giọng `Sherpa VITS` để đảm bảo tương thích mọi ABI (`arm64-v8a` và `armeabi-v7a`) và bổ sung backend `VieNeu v3-Nano` chạy 4 graph ONNX flow-matching (`text_encoder`, `duration_predictor`, `vector_estimator`, `codec_decoder`) cùng `sea-g2p` JNI/Rust. CMake chỉ biên dịch `sea_g2p_jni` trên `arm64-v8a`, còn runtime chặn an toàn qua `VieNeuDeviceSupportChecker.isSupported()` để máy 32-bit tự fallback về Sherpa/Native mà không crash `UnsatisfiedLinkError`.
- **Files liên quan**: `domain/src/main/java/com/epubpro/domain/model/TtsModels.kt`, `core/tts/build.gradle.kts`, `core/tts/src/main/cpp/CMakeLists.txt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuDeviceSupport.kt`, `core/tts/src/main/java/com/epubpro/core/tts/TtsVoiceCatalog.kt`

### Shared VieNeu Package, Singleton Runtime & Flagship Tuning
- **Ngày**: 2026-11-13
- **Chi tiết**: 11 giọng preset `VieNeu v3-Nano` (`vieneu:` prefix) đọc embedding/style từ asset `voices_v3_nano.json` và dùng chung duy nhất 1 gói tài nguyên ~345 MB tại `files/vieneu-nano/` thay vì tải riêng từng giọng như Sherpa. `@Singleton VieNeuDownloadCoordinator` và `VieNeuRuntimeManager` (khoá `Mutex`) chia sẻ một phiên bản engine (~280 MB native RAM) an toàn giữa `TtsService` và nghe thử trong `AudioSettingsViewModel`, với cấu hình mặc định flagship (`FAST`: `8` bước, `CFG 3.0`, `Sway -1.0`, `4` luồng).
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuDownloadCoordinator.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuRuntimeManager.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuModelDownloader.kt`, `feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsViewModel.kt`

### Cooperatively Cancellable Flow-Matching & Streaming Audio Track
- **Ngày**: 2026-11-13
- **Chi tiết**: `VieNeuNanoEngine` kiểm tra lambda `isCancelled` trong từng bước vòng lặp Euler để Next/Pause/Stop dừng tổng hợp ngay thay vì chờ hết câu. `VieNeuTtsEngineWrapper` chia câu ngắn, chuẩn hoá pause/trim-fade và phát liên tục qua 1 `AudioTrack` PCM float32 24 kHz (`VieNeuPcmPlayer`), đồng thời giữ cache prefetch 1 chunk tiếp theo keyed theo `voice + speed + steps + cfg + sway + threads`.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuNanoEngine.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuPcmPlayer.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuTextChunker.kt`, `core/playback/src/main/java/com/epubpro/core/reader/tts/VieNeuTtsEngineWrapper.kt`

### IndexedDB Database Isolation cho Voice Storage
- **Ngày**: 2026-10-29
- **Chi tiết**: Tách `TtsVoiceStorage` sang cơ sở dữ liệu IndexedDB riêng `EpubPro_Voice_DB` thay vì gộp chung vào `EpubPro_Web_DB`. Việc hai module độc lập cùng mở một database với các version khác nhau (v1 vs v2) sẽ gây ra tình trạng `blocked` vĩnh viễn trên trình duyệt khi kết nối cũ chưa đóng, làm đơ toàn bộ luồng khởi tạo bất đồng bộ.
- **Files liên quan**: `web-reader/js/voice-catalog.js`, `web-reader/js/reader.js`

### Multi-Origin Local TTS Service Discovery & Fallback Cache
- **Ngày**: 2026-10-29
- **Chi tiết**: Cơ chế khám phá mô hình giọng đọc offline tại runtime: client tự động thăm dò danh sách model từ local daemon server qua nhiều origin (`http://127.0.0.1:8080/api/tts/status`, relative `/api/tts/status`, `localhost`) với `AbortController` timeout (1.2s). Đồng thời lưu cache danh sách vào `localStorage` để ứng dụng nhận diện ngay 25 mô hình khi mở từ `file:///` hoặc khi offline.
- **Files liên quan**: `web-reader/js/voice-catalog.js`, `web-reader/server.py`

### Centralized Offline Voice Catalog & Comprehensive Vietnamese Voice Models
- **Ngày**: 2026-08-24
- **Chi tiết**: Metadata giọng AI offline tập trung tại `TtsVoiceCatalog` với 25 model giọng đọc Tiếng Việt ONNX từ repo HuggingFace `doof-ferb/nghitts-copy`. Mỗi model định nghĩa rõ `voiceId`, `displayName`, `language`, `downloadSize`, và `onnxFileName`. Toàn bộ model dùng chung `tokens.txt` và bộ ngữ âm `espeak-ng-data`. Trạng thái đã tải (`isDownloaded`) được tính tại runtime từ filesystem.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/TtsVoiceCatalog.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VoiceModelDownloader.kt`, `core/tts/src/test/java/com/epubpro/core/tts/TtsVoiceCatalogTest.kt`

### Foreground Service with MediaSession & Audio Focus
- **Ngày**: 2026-07-27
- **Chi tiết**: Sử dụng `ForegroundService` kết hợp `MediaSessionCompat` và `NotificationCompat.MediaStyle` để âm thanh phát liên tục khi tắt màn hình hoặc chuyển app. Tự động nhận diện tai nghe Bluetooth, xử lý `AudioFocusRequest` dừng TTS khi có cuộc gọi đến.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`, `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsMediaSessionManager.kt`

### HTML Paragraph Chunking & WebView Highlight Sync
- **Ngày**: 2026-07-27
- **Chi tiết**: `TtsTextParser` phân tách mã HTML của chương thành danh sách `TtsChunk` theo chỉ số đoạn (`paragraphIndex`). Khi TTS phát đến đâu, gửi event qua WebView JS Bridge `window.epubproHighlightTtsParagraph(index)` để thêm CSS class `.tts-active-paragraph` tô sáng và gọi `scrollIntoView({ behavior: 'smooth', block: 'center' })`.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsTextParser.kt`, `core/reader/src/main/java/com/epubpro/core/reader/style/CssInjector.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderScreen.kt`

### Sherpa-ONNX Local AI TTS Engine Integration & Offline Model Download
- **Ngày**: 2026-07-31
- **Chi tiết**: Tích hợp Sherpa-ONNX qua local `.aar` (`sherpa-onnx-1.13.4.aar`). Tải giọng đọc Tiếng Việt offline (Ngọc Ngạn `ngocngan3701.onnx`, Quang Minh `minhquang.onnx`) và `tokens.txt` trực tiếp từ HuggingFace `doof-ferb/nghitts-copy`. Khởi tạo `OfflineTts` với `assetManager = null` để load trực tiếp file từ bộ nhớ máy (`newFromFile`).
- **Files liên quan**: `core/tts/build.gradle.kts`, `core/tts/src/main/java/com/epubpro/core/tts/SherpaTtsEngine.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VoiceModelDownloader.kt`

### TTS Engine Ownership & Async Readiness
- **Ngày**: 2026-08-06
- **Chi tiết**: `TtsService` sở hữu trạng thái phát, index và vòng đời engine của Reader; màn Settings preview phải dùng instance Sherpa riêng để `release()` không phá engine đang đọc. Wrapper của Android TTS và Sherpa giữ yêu cầu phát tạm thời trong lúc khởi tạo, rồi phát sau callback ready để lần bấm Play đầu tiên không bị mất. Native `OfflineTts.generate()` là lời gọi blocking và không hủy giữa chừng, nên mọi lần generate trên cùng engine phải được tuần tự hóa bằng `Mutex`.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`, `core/reader/src/main/java/com/epubpro/core/reader/tts/PiperTtsEngineWrapper.kt`, `core/reader/src/main/java/com/epubpro/core/reader/tts/AndroidNativeTtsEngine.kt`, `core/tts/src/main/java/com/epubpro/core/tts/SherpaTtsEngine.kt`

### HtmlNormalizer Auto-Wrapping Raw Text into <p> Tags
- **Ngày**: 2026-08-07
- **Chi tiết**: Khi nạp chương EPUB thiếu thẻ đoạn văn (sách convert từ web/TXT qua `GetTextFromHtml` không có `<p>`), `HtmlNormalizer` tự động phân tách văn bản nối bởi `<br>` hoặc dấu xuống dòng thành các thẻ `<p>` riêng biệt. Giúp cả WebView hiển thị đẹp, TTS chia đoạn mượt và Highlight tô sáng đúng từng dòng thay vì tô sáng cả trang `<body>`.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/engine/HtmlNormalizer.kt`, `core/reader/src/main/java/com/epubpro/core/reader/engine/EpubEngine.kt`

---

### Centralized Offline Voice Catalog
- **Ngày**: 2026-08-10
- **Chi tiết**: Metadata giọng AI offline phải có một nguồn duy nhất gồm voiceId, tên hiển thị, ngôn ngữ, dung lượng, tên file ONNX và URL tải. TtsVoiceCatalog được dùng chung bởi màn Cài đặt, Reader, downloader và Piper wrapper để không còn danh sách hoặc mapping riêng bị lệch nhau. Trạng thái đã tải không thuộc catalog tĩnh mà được tính tại runtime.
- **Files liên quan**: core/tts/src/main/java/com/epubpro/core/tts/TtsVoiceCatalog.kt, core/tts/src/main/java/com/epubpro/core/tts/VoiceModelDownloader.kt

### Capability-Aware Dual Engine Configuration
- **Ngày**: 2026-08-10
- **Chi tiết**: Android Native và AI Offline có khả năng khác nhau. Native hỗ trợ locale, system voice, tốc độ và cao độ; Piper/Sherpa hiện chỉ hỗ trợ giọng Việt trong catalog và tốc độ, không hỗ trợ cao độ. Domain normalization, engine API và UI phải dùng cùng ma trận khả năng: AI ép ngôn ngữ vi, cao độ 1.0, ẩn điều khiển không có tác dụng; Native lấy danh sách voice theo locale thật của thiết bị.
- **Files liên quan**: domain/src/main/java/com/epubpro/domain/model/TtsModels.kt, core/reader/src/main/java/com/epubpro/core/reader/tts/TtsEngine.kt, feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsScreen.kt

### Persisted Settings Must Represent a Playable Configuration
- **Ngày**: 2026-08-10
- **Chi tiết**: voiceId = null là trạng thái hợp lệ khi người dùng chưa cấu hình AI, nhưng isAiVoice = true chỉ được lưu khi voiceId tồn tại trong catalog. Việc bật tab AI rồi chưa chọn model là draft cục bộ của màn hình, không phải cấu hình playback. Khi đọc dữ liệu cũ không đầy đủ, tự phục hồi về Native với voiceId = null để lần mở sau luôn có cấu hình dùng được.
- **Files liên quan**: feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsViewModel.kt, core/storage/src/main/java/com/epubpro/core/storage/TtsPreferencesManager.kt


### Resilient TTS Foreground Playback Session
- **Ngày**: 2026-08-11
- **Chi tiết**: `TtsService` là chủ sở hữu duy nhất của playback, notification và bubble. Khi bubble tắt, Stop dọn phiên như media service thông thường. Khi bubble bật và còn quyền overlay, Stop chỉ giải phóng engine, AudioFocus, timer và chuyển sang Idle nhưng giữ notification/bubble; `START_STICKY` chỉ dùng trong trạng thái này. Null restart không tự phát mà chỉ phục hồi snapshot tối thiểu. Mỗi lần đổi loại foreground phải có fail-safe vì Android 12+ có thể từ chối promote khi ứng dụng ở nền.
- **Files liên quan**: core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt, core/reader/src/main/java/com/epubpro/core/reader/tts/TtsAudioFocusController.kt, core/reader/src/main/java/com/epubpro/core/reader/tts/TtsChapterPlaybackCoordinator.kt

### System Overlay Audio Bubble
- **Ngày**: 2026-08-11
- **Chi tiết**: Bubble dùng `TYPE_APPLICATION_OVERLAY` nhưng không tạo playback stack riêng. UI overlay chỉ gửi command và render model bất biến từ `TtsService`; reducer quyết định Disabled/Hidden/Collapsed/Expanded dựa trên toggle, quyền, foreground app, khóa màn hình và cờ ẩn phiên hiện tại. Preference vị trí cùng snapshot playback được lưu private, atomic; snapshot chỉ chứa cursor và timeline, không lưu text/HTML. Quyền overlay được theo dõi bằng `AppOpsManager`, không dùng polling khi Idle.
- **Files liên quan**: core/reader/src/main/java/com/epubpro/core/reader/tts/bubble/TtsBubbleRuntime.kt, core/reader/src/main/java/com/epubpro/core/reader/tts/bubble/TtsBubbleOverlayController.kt, core/storage/src/main/java/com/epubpro/core/storage/TtsPlaybackSnapshotStore.kt

### Service Owns Chapter Transition Commands
- **Ngày**: 2026-08-13
- **Chi tiết**: `TtsService` là chủ sở hữu duy nhất của việc chuyển chunk/chapter và `playbackGeneration`. `ReaderViewModel` chỉ đồng bộ chapter hiển thị sau khi service phát `Preparing`/`Playing` của chapter mới. UI không được suy diễn một command Play từ state chuyển tiếp như `Loading`; nếu cần auto-start theo ý định người dùng, phải dùng event/pending intent riêng, có thể consume đúng một lần.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderScreen.kt`

---
## Bugs & Solutions

### Thiếu `DT_SONAME` Trong `libsea_g2p_rs.so` Gây `UnsatisfiedLinkError` Đường Dẫn Windows Trên Android
- **Ngày**: 2026-12-08
- **Vấn đề**: Nghe thử hoặc phát bất kỳ giọng VieNeu v3 Turbo / v3-Nano (ví dụ giọng Thùy Trang) đều lỗi `UnsatisfiedLinkError: dlopen failed: library "D:/work/EpubPro/.../libsea_g2p_rs.so" not found: needed by .../libsea_g2p_jni.so`, và các lần gọi sau báo `NoClassDefFoundError: com.epubpro.core.tts.SeaG2pNative`.
- **Root cause**: Script `scripts/build-sea-g2p.ps1` build lại `libsea_g2p_rs.so` căn 16 KB nhưng thiếu cờ `-Wl,-soname,libsea_g2p_rs.so`. Khi CMake link `sea_g2p_jni` bằng `IMPORTED_LOCATION`, `lld` không thấy `DT_SONAME` nên ghi nguyên đường dẫn tuyệt đối của máy build Windows vào `DT_NEEDED` của `libsea_g2p_jni.so`.
- **Fix**: Thêm `-C link-arg=-Wl,-soname,libsea_g2p_rs.so` và bước kiểm tra `llvm-readelf -dW` trong `scripts/build-sea-g2p.ps1`, khai báo `IMPORTED_SONAME "libsea_g2p_rs.so"` trong `CMakeLists.txt`, build lại `libsea_g2p_rs.so` rồi chạy `:core:tts:externalNativeBuildCleanDebug` để relink `libsea_g2p_jni.so` với `DT_NEEDED: [libsea_g2p_rs.so]`.
- **Files liên quan**: `scripts/build-sea-g2p.ps1`, `core/tts/src/main/cpp/CMakeLists.txt`, `core/tts/src/main/jniLibs/arm64-v8a/libsea_g2p_rs.so`

### Regex ICU Của Android Không Nhận Cờ `UNICODE_CHARACTER_CLASS`
- **Ngày**: 2026-11-26
- **Vấn đề**: `VieNeuTurboTokenizer` qua hết unit test JVM nhưng crash trên máy với `IllegalArgumentException: UNICODE_CHARACTER_CLASS flag not supported` ngay khi nạp class.
- **Root cause**: `java.util.regex` trên Android là ICU; ICU vốn hiểu `\s`/`\p{L}` theo Unicode và từ chối cờ `Pattern.UNICODE_CHARACTER_CLASS`, trong khi JVM cần cờ này để `\s` khớp `fancy-regex` của HF `tokenizers`.
- **Fix**: Compile với cờ trong `try`, bắt `IllegalArgumentException` thì compile lại không cờ. Test instrumented so token id trên máy với SDK để chứng minh đường Android vẫn khớp.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuTurboTokenizer.kt`, `core/tts/src/androidTest/java/com/epubpro/core/tts/VieNeuTurboEngineInstrumentedTest.kt`

### Khoảng Lặng 2–3 Giây Giữa Hai Câu Khi Đọc Bằng Turbo
- **Ngày**: 2026-12-10
- **Vấn đề**: Turbo đọc trơn trong một câu nhưng giữa hai `TtsChunk` có khoảng lặng 2–3 giây.
- **Root cause**: Callback `onAudio` ghi `WRITE_BLOCKING` ngay khi đang giữ `lifecycleMutex`, nên prefetch câu kế chỉ chạy được khi `synthGate` mở, tức lúc `AudioTrack` (đệm 1 giây) chỉ còn khoảng 1,2 giây audio. Prefetch lại gom đủ chunk con đầu (140 ký tự, 8–10 giây audio, mất 3,6–4,5 giây ở RTF 0,45) rồi mới trả, và `speak` phải `await` hết phần đó.
- **Fix**: Prefetch streaming: `PrefetchEntry` gồm `chunks: CompletableDeferred` và `pieces: Channel<FloatArray>(UNLIMITED)`. `onAudio` chỉ `trySend`, còn `speak` đọc kênh và phát ngay khi có mảnh đầu. Nếu kênh lỗi trước khi có mảnh nào thì tổng hợp lại. `finally` của `speak` huỷ job prefetch đã consume. Đệm `AudioTrack` của Turbo tăng lên 2 giây (`VieNeuPcmPlayer(bufferMs = 2_000)`), Nano giữ 1 giây.
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/VieNeuTurboTtsEngineWrapper.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuPcmPlayer.kt`, `core/playback/src/test/java/com/epubpro/core/reader/tts/VieNeuTurboTtsEngineWrapperTest.kt`

### Time-Stretch `AudioTrack` Làm `onChunkDone` Báo Xong Sớm Khi Đọc Chậm
- **Ngày**: 2026-11-26
- **Vấn đề**: Với Turbo ở tốc độ 0,5x, highlight và chuyển câu chạy trước giọng đọc vài giây.
- **Root cause**: Turbo không có tham số tốc độ nên áp `PlaybackParams.setSpeed()` lên `AudioTrack`; `awaitFramePlayed` tính hạn chờ theo `frames / sampleRate` (giả định 1x) và trả `true` khi hết hạn.
- **Fix**: Lưu tốc độ thực sự đã áp (`appliedSpeed`, về 1x nếu thiết bị từ chối time-stretch) và chia hạn chờ cho tốc độ đó. Chỉ đặt `PlaybackParams` khi player từng được đổi tốc độ để track Nano giữ nguyên mặc định.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuPcmPlayer.kt`

### Instrumented Test Của Module Thư Viện Thiếu Quyền `INTERNET`
- **Ngày**: 2026-11-26
- **Vấn đề**: Test tải gói Turbo thật lỗi `SecurityException: Permission denied (missing INTERNET permission?)` / `EAI_NODATA`.
- **Root cause**: APK test của module `core:tts` không merge manifest của `app`, nên không có quyền mạng.
- **Fix**: Thêm `core/tts/src/androidTest/AndroidManifest.xml` khai báo `android.permission.INTERNET` (chỉ ảnh hưởng APK test).
- **Files liên quan**: `core/tts/src/androidTest/AndroidManifest.xml`

### Đẩy `pauseAndFlush()` Ra Coroutine Nền Gây Cắt Mất Câu Mới & Race `_uiState` Khi Preview VieNeu
- **Ngày**: 2026-11-25
- **Vấn đề**: Đẩy `pcmPlayer.pauseAndFlush()` sang `launch` nền làm lệnh dọn cũ chạy muộn tăng `epoch` và giải phóng nhầm `AudioTrack` của câu vừa bắt đầu; trong `AudioSettingsViewModel`, chuyển `playVieNeuPreview` sang `Dispatchers.IO` nhưng giữ `_uiState.value = _uiState.value.copy(...)` gây race read-modify-write và `finally` của job cũ tắt nhầm `isPlaying = false` của preview mới.
- **Root cause**: Tách bất đồng bộ bước tăng `epoch` ra khỏi `stopPlayback()`; cập nhật `MutableStateFlow` không nguyên tử giữa IO và Main thread.
- **Fix**: Gọi `pcmPlayer.pauseAndFlush()` trực tiếp (chỉ đưa bước `releaseTrackQuietly` ra ngoài `trackLock`); dùng `_uiState.update { ... }` và chỉ đặt `isPlaying = false` trong `finally` khi `previewGeneration.get() == generation` (tránh lỗi so sánh `previewJob` chưa kịp gán khi chạy với `Dispatchers.Unconfined`).
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/VieNeuTtsEngineWrapper.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuPcmPlayer.kt`, `feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsViewModel.kt`

### Tách Câu Bất Đồng Bộ Trong `TtsService.loadContent()` Để Lại `chunks` Cũ & Bỏ Qua Pause
- **Ngày**: 2026-11-25
- **Vấn đề**: Chuyển `TtsSentenceSegmenter.segment()` sang `Dispatchers.Default` trong `loadContent()` nhưng vẫn giữ `chunks` chương cũ khi `bookId`/`currentChapterIndex` đã đổi, dễ ghi sai snapshot/widget hoặc tự phát khi người dùng bấm Pause trong lúc đang tách câu.
- **Root cause**: Chưa xóa `chunks` cũ và chưa đưa service vào trạng thái chuyển tiếp trước khi `launch`.
- **Fix**: Gọi `updateActiveChunks(emptyList())`, `currentIndex = 0`, `enterChapterTransitionState()` ngay trước `launch`, và kết thúc bằng `completeChapterTransition()` để tôn trọng trạng thái Pause.
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### Eager Android Fields, Direct `Log.*` Calls & Cross-Module Constructor Visibility Breaking JVM Unit Tests
- **Ngày**: 2026-11-13
- **Vấn đề**: Unit test trên JVM cho `VieNeuTtsEngineWrapper` và `AudioSettingsViewModel` sập với `Method setUsage in android.media.AudioAttributes$Builder not mocked`, `Method d in android.util.Log not mocked`, hoặc không tạo/mock được class cross-module vì `isReturnDefaultValues` chưa bật.
- **Root cause**: `VieNeuPcmPlayer` khởi tạo `AudioAttributes.Builder()` ở field initializer (chạy ngay cả khi subclass fake); `AudioSettingsViewModel` gọi thẳng `Log.d/e`; constructor kiểm thử của `VieNeuModelDownloader`/`VieNeuDownloadCoordinator`/`VieNeuRuntimeManager` để `internal` và `TtsBubblePreferencesManager` thiếu `open`.
- **Fix**: Đổi `AudioAttributes`/`OnAudioFocusChangeListener` thành `by lazy`, bọc `Log` bằng helper bắt `Throwable`, mở `open`/public test constructor cho các class TTS/storage.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuPcmPlayer.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VieNeuRuntimeManager.kt`, `core/storage/src/main/java/com/epubpro/core/storage/TtsBubblePreferencesManager.kt`, `feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsViewModel.kt`

### Cắt đuôi audio dài do timeout drain cứng & thiếu kiểm tra AudioFocus
- **Ngày**: 2026-11-13
- **Vấn đề**: Khi đọc đoạn văn dài hoặc thiết bị có HAL buffer lớn, phần cuối câu có thể bị cắt cụt; khi khởi tạo `AudioTrack` lỗi vẫn giữ object hỏng và không nhường tiếng khi app khác lấy AudioFocus.
- **Root cause**: Cơ chế drain dùng trần timeout cố định (`10_000 ms`) không dựa trên tốc độ rút buffer thật của `playbackHeadPosition`, và bỏ qua `AudioTrack.state != AudioTrack.STATE_INITIALIZED`.
- **Fix**: Theo dõi tiến độ `playbackHeadPosition` kèm deadline động theo frame còn lại (`MAX_STALL_WAIT_MS = 2_500L`), chặn `AudioTrack.state != STATE_INITIALIZED`, và gắn `AudioFocusRequest` (`AUDIOFOCUS_GAIN_TRANSIENT`) có release đồng bộ.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuPcmPlayer.kt`, `samples/vieneu-tts-sample/app/src/main/java/com/vieneu/tts/sample/audio/PcmAudioPlayer.kt`

### Rò rỉ `OrtSession` khi init lỗi một phần & mất cleanup coroutine vì thiếu `NonCancellable`
- **Ngày**: 2026-11-13
- **Vấn đề**: Nạp 4 model ONNX nếu file thứ 3–4 lỗi sẽ rò rỉ các `OrtSession` đã mở trước đó; khi người dùng hủy giữa chừng lúc tải hoặc nạp engine, trạng thái UI/handle native có thể kẹt.
- **Root cause**: Khối init thiếu cleanup rollback các session mở dở; khối `catch`/`finally` gọi `withContext(Dispatchers.IO)` mà thiếu `+ NonCancellable` nên `CancellationException` bỏ qua dọn tài nguyên.
- **Fix**: Đóng toàn bộ session đã mở nếu khởi tạo `VieNeuNanoEngine` thất bại, gắn `NonCancellable` cho cleanup, và log OOV một lần qua `oovWarned` thay vì bỏ qua im lặng.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuNanoEngine.kt`, `samples/vieneu-tts-sample/app/src/main/java/com/vieneu/tts/sample/ui/VieNeuSampleViewModel.kt`

### Trùng lặp UI do `edit_file` dùng anchor ngắn & lỗi `InvalidTestClassError` với `runBlocking`
- **Ngày**: 2026-11-13
- **Vấn đề**: Truyền một dòng phổ biến (`HorizontalDivider()`) làm `Target` khiến `edit_file` chèn trùng khối UI hai chỗ trong `AudioSettingsScreen`; viết instrumentation test `fun test() = runBlocking { ... Log.i(...) }` khiến JUnit4 báo `Method should be void`.
- **Root cause**: `edit_file` thay thế **mọi** lần xuất hiện của `Target` trong file; còn expression-body `= runBlocking { ... }` suy luận kiểu trả về `Int` từ `Log.i(...)` ở dòng cuối.
- **Fix**: Luôn kèm ngữ cảnh nhiều dòng duy nhất cho `Target`, và viết `@Test fun foo() { runBlocking { ... } }` trả về `Unit`.
- **Files liên quan**: `feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsScreen.kt`, `core/tts/src/androidTest/java/com/epubpro/core/tts/VieNeuRuntimeInstrumentedTest.kt`

### Dropdown Giọng AI hiển thị sai model so với audio đang phát do IndexedDB blocked
- **Ngày**: 2026-10-29
- **Vấn đề**: Player đang phát giọng Quang Minh (`selectedAiVoiceId = "quang_minh"`), thông tin trích đoạn hiển thị đúng "Giọng: Quang Minh", nhưng dropdown Giọng AI lại hiển thị "🎙️ Ngọc Ngạn".
- **Root cause**: `TtsVoiceStorage.init()` nâng version IndexedDB từ 1 lên 2 trong khi `EpubStorage` đang giữ connection version 1 mở, làm request `indexedDB.open` bị blocked vĩnh viễn. Hàm `initAiVoiceCatalog()` bị treo trước khi gọi `initTtsVoices()`, khiến dropdown giữ nguyên option HTML tĩnh ban đầu là Ngọc Ngạn.
- **Fix**: Tách riêng DB `EpubPro_Voice_DB` (v1) có xử lý `onversionchange`, thêm các option mặc định vào HTML tĩnh, gọi `initTtsVoices()` đồng bộ khi khởi tạo và ép đồng bộ `this.dom.ttsFullVoiceSelect.value = this.tts.selectedAiVoiceId` trong `updateTtsUi()` và `openFullTtsPlayer()`.
- **Files liên quan**: `web-reader/js/reader.js`, `web-reader/js/voice-catalog.js`, `web-reader/index.html`

### Card giọng đọc vừa hiển thị nhãn ĐANG CHỌN vừa có nút Tải về (60.6 MB)
- **Ngày**: 2026-10-29
- **Vấn đề**: Trong modal Kho Giọng AI, card Quang Minh có viền cam và nhãn "ĐANG CHỌN", nhưng nút hành động bên dưới lại là nút màu đỏ "📥 Tải về (60.6 MB)" thay vì "✓ Đang dùng".
- **Root cause**: `getDownloadedVoiceIds()` fetch thất bại do mở qua `file:///` không gọi được relative URL `/api/tts/status`, fallback về chỉ có `ngoc_ngan`. Biến `isDownloaded` của Quang Minh bị tính là `false`, trong khi `isSelected` là `true`.
- **Fix**: Áp dụng quy tắc invariant `isDownloaded = isSelected || downloadedIds.has(voice.id)`; đồng thời kết nối trực tiếp `http://127.0.0.1:8080/api/tts/status` để nạp đủ 25 model đã có sẵn trên máy chủ local vào `downloadedVoiceIds`.
- **Files liên quan**: `web-reader/js/reader.js`, `web-reader/js/voice-catalog.js`

### Đoạn cuối chapter bị phát lặp và không chuyển sang chapter kế tiếp
- **Ngày**: 2026-08-13
- **Vấn đề**: Khi Reader đang mở, TTS đôi lúc phát lặp vô hạn đoạn cuối của chapter cũ.
- **Root cause**: `TtsService` phát `TtsPlayerState.Loading` trong lúc tự chuyển chapter. `ReaderScreen` có `LaunchedEffect` coi mọi `Loading` là yêu cầu gọi `startTtsServicePlayback()`, nên nạp lại HTML chapter cũ. `loadContent()` tăng `playbackGeneration`, khiến coroutine chuyển chapter mới tự loại bỏ và vòng lặp tái diễn.
- **Fix**: Xóa side effect phát lại dựa trên `TtsPlayerState.Loading`. Các nút người dùng gọi command trực tiếp; UI chỉ gọi `onChapterSelected(nextChapter)` để đồng bộ WebView khi service phát `Preparing`/`Playing` của chapter mới.
- **Files liên quan**: `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderScreen.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt`, `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### Highlight TTS bị lệch đoạn văn so với âm thanh đang đọc
- **Ngày**: 2026-07-31
- **Vấn đề**: Hiệu ứng tô màu đoạn văn (highlight) nhảy sai dòng so với âm thanh.
- **Root cause**: Android dùng Regex tự tách các tag (bắt nhầm cả `<div>`, `<section>`). Còn JS WebView dùng `querySelectorAll` chỉ chọn `p, h1..h6, li, blockquote`. Sự chênh lệch số lượng Element làm `paragraphIndex` giữa Android và JS không khớp 1:1.
- **Fix**: Tích hợp `Jsoup` vào Android. Gọi `document.select("p, h1, h2, h3, h4, h5, h6, li, blockquote")` hệt như JS để đảm bảo số thứ tự index luôn chính xác tuyệt đối ở 2 môi trường.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsTextParser.kt`

### Lỗi mất chữ và sai lệch vị trí đọc TTS khi HTML chứa mã hóa Hex/Dec Unicode Entity
- **Ngày**: 2026-07-31
- **Vấn đề**: Các từ chứa Unicode entity (như `L&#xFD; M&#x1ED9;c &#x110;i&#x1EC1;n`) hiển thị nguyên chuỗi mã hóa thô trong trình phát TTS thay vì tiếng Việt chuẩn có dấu (`Lý Mộc Điền`).
- **Root cause**: Hàm strip HTML thô trước đây không decode mã Hex (`&#x...;`) và Dec (`&#...;`) Unicode point trước khi gửi sang TTS engine.
- **Fix**: Sử dụng `Jsoup.parse(htmlContent)` bóc tách văn bản qua `document.select("p, h1, h2, h3, h4, h5, h6, li, blockquote")`. Jsoup tự động decode toàn bộ HTML entities thành tiếng Việt chuẩn và đảm bảo chỉ số `paragraphIndex` trùng khớp 100% với `querySelectorAll` trong JavaScript.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsTextParser.kt`

### Lỗi Unresolved reference / Builder Pattern không hợp lệ trên Sherpa-ONNX Java/Kotlin Bindings
- **Ngày**: 2026-07-31
- **Vấn đề**: `SherpaTtsEngine.kt` gặp lỗi compile khi dùng Builder Pattern (`OfflineTtsVitsModelConfig.builder()`) và gọi `sampleRate` như một property.
- **Root cause**: Trong `sherpa-onnx-1.13.4.aar`, các class config (`OfflineTtsVitsModelConfig`, `OfflineTtsModelConfig`, `OfflineTtsConfig`) là Kotlin data classes sử dụng constructor mặc định + property setters (hoặc constructor đầy đủ), không cung cấp Builder pattern. Đồng thời `sampleRate()` là phương thức (function).
- **Fix**: Khởi tạo các class config bằng no-arg constructor và gán thuộc tính (`vitsConfig.model = ...`, `vitsConfig.tokens = ...`), gọi `sampleRate()` dưới dạng hàm.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/SherpaTtsEngine.kt`

### Lỗi Unresolved reference: getJsonPath khi chuyển từ Piper sang Sherpa-ONNX
- **Ngày**: 2026-07-31
- **Vấn đề**: `PiperTtsEngineWrapper.kt` gặp lỗi compile `Unresolved reference: getJsonPath`.
- **Root cause**: `VoiceModelDownloader.kt` đã đổi tên và cấu trúc file từ `.json` (Piper) sang `tokens.txt` (`getTokensPath`) cho phù hợp với Sherpa-ONNX.
- **Fix**: Cập nhật `PiperTtsEngineWrapper.kt` đổi `getJsonPath()` thành `getTokensPath()` và truyền tham số dạng named parameters cho `SherpaTtsEngine.initialize(onnxPath = ..., tokensPath = ...)`.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/PiperTtsEngineWrapper.kt`, `core/tts/src/main/java/com/epubpro/core/tts/VoiceModelDownloader.kt`

### Lỗi Failed to set eSpeak-ng voice khi gọi OfflineTts.generate()
- **Ngày**: 2026-08-03
- **Vấn đề**: Khi bấm Nghe thử, C++ nổ lỗi `Failed to set eSpeak-ng voice` và văng app (SIGABRT).
- **Root cause**: Thư viện `espeak-ng` tìm kiếm file voice định nghĩa ngôn ngữ Tiếng Việt theo nhiều đường dẫn khác nhau như `lang/aav/vi`, `voices/vi`, và `voices/!v/vi`. Nếu thiếu bất kỳ đường dẫn nào trong số này, `espeak_SetVoiceByName("vi")` sẽ thất bại và quăng ra `std::runtime_error`.
- **Fix**: Trong `VoiceModelDownloader.kt`, sau khi tải `lang/aav/vi`, tự động thực hiện hàm `ensureVoiceAlias()` tạo bản sao alias đồng thời tại `espeak-ng-data/voices/vi` và `espeak-ng-data/voices/!v/vi`. Cập nhật `isEspeakDataReady()` kiểm tra cả 2 vị trí này.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VoiceModelDownloader.kt`

### Lỗi Trễ UI Sau Khi Đọc Xong Nút "Đang phát..." Mới Đổi Thành "Nghe thử"
- **Ngày**: 2026-08-03
- **Vấn đề**: Sau khi loa đọc hết câu văn, nút bấm UI phải chờ rất lâu (bằng đúng thời lượng audio) mới quay lại trạng thái "Nghe thử".
- **Root cause**: `AudioTrack.write()` ở chế độ `MODE_STREAM` của Android đã là một hàm đồng bộ tự dừng thread trong thời gian phát âm thanh. Việc gọi thêm `delay(durationMs)` phía sau `track.write()` đã làm thời gian chờ bị **nhân đôi** (2x duration).
- **Fix**: Bỏ hàm `delay(durationMs)` thừa trong `SherpaTtsEngine.speak()`, chỉ giữ lại `delay(100L)` nhỏ để flush audio. UI lập tức đổi trạng thái ngay khi loa kết thúc đọc.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/SherpaTtsEngine.kt`

### Lỗi SIGSEGV (SEGV_MAPERR fault addr 0x0) Khi Bấm Tạm Dừng Rồi Bấm Nghe Tiếp
- **Ngày**: 2026-08-03
- **Vấn đề**: Đang nghe đọc sách, bấm Tạm dừng rồi bấm Nghe tiếp làm app văng với lỗi native crash `Fatal signal 11 (SIGSEGV)`.
- **Root cause**: `PiperTtsEngineWrapper.pause()` và `stop()` trước đó để trống (empty). Khi tạm dừng rồi bấm nghe tiếp, coroutine `speak()` cũ vẫn đang chạy ghi PCM vào `AudioTrack` trên background thread, song song đó coroutine `speak()` mới được tạo ra. Hai luồng cùng truy cập đồng thời vào native `AudioTrack` và `OfflineTts` C++ object dẫn đến va chạm vùng nhớ (Race Condition / Null Pointer dereference).
- **Fix**:
  1. Trong `PiperTtsEngineWrapper`, lưu `speakJob: Job?`. Khi gọi `pause()` hoặc `stop()`, thực hiện `speakJob?.cancel()` ngay lập tức để hủy job coroutine cũ và gọi `sherpaTtsEngine.stop()`.
  2. Trong `SherpaTtsEngine.speak()`, thực hiện ghi PCM vào `AudioTrack` theo từng khối nhỏ 4KB (`chunkSize = 4096`) và kiểm tra `coroutineContext.isActive` trong mỗi vòng lặp. Nếu bị cancel, vòng lặp dừng ngay lập tức và xả buffer `AudioTrack.pause() + flush()`.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/PiperTtsEngineWrapper.kt`, `core/tts/src/main/java/com/epubpro/core/tts/SherpaTtsEngine.kt`

### Nút Next/Previous bị kẹt hoặc phát lại đoạn cũ khi qua ranh giới chương
- **Ngày**: 2026-08-11
- **Vấn đề**: Next/Previous liên tiếp trong lúc synthesize có thể bị bỏ qua; ở chunk đầu/cuối, lệnh không chuyển được sang chương kế/trước; chunk rỗng còn tạo vòng coroutine và trạng thái không ổn định.
- **Root cause**: Tác vụ chuyển chương bất đồng bộ vẫn để player ở trạng thái Playing, nhánh index âm trả về sớm, và callback/chuỗi xử lý cũ tiếp tục ghi đè index mới.
- **Fix**: Đặt Loading trước khi invalidate/await, bỏ qua lệnh điều hướng mới trong lúc chuyển chương, kiểm tra generation sau mỗi suspend boundary. Duyệt và bỏ qua chunk rỗng trong cùng lần phát; xử lý cả hai hướng qua chương kế/trước và khôi phục index cũ nếu không có chương trước hợp lệ.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`, `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsChapterPlaybackCoordinator.kt`

### Highlight tô sáng cả trang thay vì từng đoạn văn đang đọc
- **Ngày**: 2026-08-07
- **Vấn đề**: Khi phát TTS trên sách EPUB convert (như tool `GetTextFromHtml`), toàn bộ màn hình (`<body>`) bị bôi màu đỏ highlight cùng lúc.
- **Root cause**: Chương sách không có thẻ `<p>`, toàn bộ văn bản nằm trực tiếp trong `<body>` phân tách bằng `<br>`. `<body>` bị nhận diện là Block Element duy nhất, nên khi highlight `index=0`, thẻ `<body>` bị tô đỏ toàn bộ.
- **Fix**: Thêm `HtmlNormalizer` tự động phân tách văn bản thô bọc thành các thẻ `<p>` chuẩn khi nạp chương trong `EpubEngine.loadChapterHtml()`. Sử dụng thuật toán `TreeWalker` đồng bộ 100% giữa Kotlin (`TtsTextParser.kt`) và JavaScript (`CssInjector.kt`) để bắt đúng index từng đoạn văn.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/engine/HtmlNormalizer.kt`, `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsTextParser.kt`, `core/reader/src/main/java/com/epubpro/core/reader/style/CssInjector.kt`

---

### AI Offline tự chọn cứng giọng ngoc_ngan
- **Ngày**: 2026-08-10
- **Vấn đề**: Mở chế độ AI hoặc tải model khi chưa chọn giọng vẫn ngầm dùng Ngọc Ngạn, trái với yêu cầu mặc định để trống.
- **Root cause**: Giá trị fallback xuất hiện ở nhiều tầng như settings.voiceId ?: ngoc_ngan và currentVoiceId = ngoc_ngan.
- **Fix**: Giữ voiceId nullable xuyên suốt từ preferences, ViewModel, service đến engine; không download, preview hoặc playback nếu chưa chọn model. Không gán model đầu tiên trong catalog làm mặc định.
- **Files liên quan**: core/reader/src/main/java/com/epubpro/core/reader/tts/PiperTtsEngineWrapper.kt, feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsViewModel.kt

### Quay lại màn cài đặt liên tục xuất hiện chưa chọn giọng ở AI Offline
- **Ngày**: 2026-08-10
- **Vấn đề**: Người dùng chỉ chuyển sang AI rồi back; lần mở sau ứng dụng khôi phục isAiVoice = true nhưng voiceId = null và hiển thị cấu hình lỗi.
- **Root cause**: Handler đổi engine tự động lưu ngay một tổ hợp chưa hoàn chỉnh trước khi người dùng chọn model.
- **Fix**: Không persist draft AI thiếu model. Chỉ lưu khi model hợp lệ; nếu preferences cũ chứa tổ hợp không hợp lệ thì migrate về Native. Nhãn trống dùng lời kêu gọi hành động “Chọn giọng AI” thay vì mô tả lỗi “Chưa chọn giọng”.
- **Files liên quan**: feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsViewModel.kt, feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsScreen.kt

### UI cho phép chỉnh cao độ và ngôn ngữ mà AI engine không hỗ trợ
- **Ngày**: 2026-08-10
- **Vấn đề**: Thanh cao độ và lựa chọn tiếng Anh vẫn xuất hiện trong AI Offline nhưng thay đổi không có tác dụng hoặc dẫn đến cấu hình không thể đọc.
- **Root cause**: UI dùng chung controls của Native mà không xét capability của engine.
- **Fix**: Ẩn cao độ ở AI, khóa ngôn ngữ theo catalog hiện có, đồng thời normalize AI pitch về 1.0 và language về vi. Ràng buộc phải tồn tại ở domain/engine, không chỉ ở giao diện.
- **Files liên quan**: domain/src/main/java/com/epubpro/domain/model/TtsModels.kt, feature/reader/src/main/java/com/epubpro/feature/reader/components/TtsSetupBottomSheet.kt

### Danh sách và URL model AI bị lệch giữa các màn hình
- **Ngày**: 2026-08-10
- **Vấn đề**: Profile, Reader, downloader và Piper khai báo giọng riêng, gây thiếu model, URL sai hoặc tên hiển thị không đồng nhất.
- **Root cause**: Metadata model bị sao chép ở nhiều module.
- **Fix**: Chuyển toàn bộ metadata tĩnh vào TtsVoiceCatalog; các consumer chỉ truy vấn catalog và ghép thêm trạng thái tải runtime. Thêm unit test kiểm tra ID, file ONNX và URL duy nhất/hợp lệ.
- **Files liên quan**: core/tts/src/main/java/com/epubpro/core/tts/TtsVoiceCatalog.kt, core/tts/src/test/java/com/epubpro/core/tts/TtsVoiceCatalogTest.kt


### Thanh tiến trình notification đứng yên khi đang phát TTS
- **Ngày**: 2026-08-10
- **Vấn đề**: Notification MediaStyle hiển thị thanh thời lượng nhưng vị trí không chạy, đặc biệt với AI Offline.
- **Root cause**: PlaybackState chỉ được cập nhật khi đổi câu/trạng thái; MediaSession không tự suy ra tiến trình nếu position và update time không được phát lại định kỳ. Callback AI trước đây còn báo Playing trước khi PCM thực sự bắt đầu.
- **Fix**: Cập nhật PlaybackState mỗi giây trong khi Playing; thêm trạng thái Preparing và chỉ bắt đầu đồng hồ khi AudioTrack chuẩn bị phát PCM. Pause giữ vị trí hiện tại, chuyển câu dựng lại timeline, callback cũ bị loại bằng generation token.
- **Files liên quan**: core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt, core/reader/src/main/java/com/epubpro/core/reader/tts/TtsMediaSessionManager.kt, core/tts/src/main/java/com/epubpro/core/tts/SherpaTtsEngine.kt


### Stop xong nhưng coroutine auto-next có thể phát lại
- **Ngày**: 2026-08-10
- **Vấn đề**: Người dùng bấm Stop đúng lúc service đang chuẩn bị chương kế tiếp nhưng audio hoặc trạng thái lỗi có thể xuất hiện lại sau đó.
- **Root cause**: Stop chỉ hủy engine và tăng generation của callback câu; coroutine chuyển chương đã qua điểm await vẫn có thể trả kết quả, ghi chunks mới và gọi Play. Một request prepare sách cũ cũng có thể hoàn tất muộn và ghi đè session mới.
- **Fix**: Truyền expected generation vào tác vụ auto-next, kiểm tra lại sau mọi suspend boundary trước khi ghi state hoặc phát audio. Coordinator dùng AtomicLong và session volatile để chỉ request prepare mới nhất được commit; clear cũng tăng generation. Stop vì thế vô hiệu hóa cả callback engine lẫn I/O đang bay.
- **Files liên quan**: core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt, core/reader/src/main/java/com/epubpro/core/reader/tts/TtsChapterPlaybackCoordinator.kt

### Stop ở Idle không hủy sleep timer cũ
- **Ngày**: 2026-08-11
- **Vấn đề**: Đặt timer khi Idle rồi bấm Stop có thể để job cũ dừng nhầm phiên phát kế tiếp.
- **Root cause**: `stopSession()` return sớm ở nhánh Idle trước khi gọi `resetSleepTimer()`.
- **Fix**: Reset timer phải là bước đầu tiên của Stop, trước mọi early-return; finish playback và đường fail-safe foreground cũng phải dùng cùng cleanup.
- **Files liên quan**: core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt

### Quyền và deep-link bị kẹt sau process death
- **Ngày**: 2026-08-11
- **Vấn đề**: Toggle bubble có thể hiển thị ON giả, notification mở Reader nhưng không mở full player, hoặc Intent mới bị bỏ qua sau khi Android tạo lại process.
- **Root cause**: Pending quyền được đặt quá sớm; trạng thái player chỉ nằm trong `UiState`; Activity dùng một Boolean consumed không gắn với nội dung Intent.
- **Fix**: Chỉ persist pending ở stage overlay và reconcile khi Resume; lưu visibility player vào `SavedStateHandle`; consume request bằng cách dispatch rồi xóa action/extras khỏi Intent. Trạng thái bền và one-shot effect phải được tách riêng.
- **Files liên quan**: app/src/main/java/com/epubpro/app/MainActivity.kt, feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsScreen.kt, feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt

---
## How-To

### Biên dịch chéo Rust C-ABI (`sea-g2p`) + JNI cho Android `arm64-v8a` (2026-11-13, cập nhật 2026-12-08)
- **Khi nào dùng:** Khi build lại hoặc nâng phiên bản thư viện G2P Rust `sea-g2p` cho `VieNeu-TTS` trên Android `arm64-v8a`.
- **Phiên bản đang dùng:** v0.10.0, commit `dae5ca83ea45f356c43bdb70a1bcd42e8729ff16`, rustc 1.100.0, NDK 25.1.8937393. Phải khớp `SEA_G2P_URL` trong `VieNeuModelDownloader.kt` và `sea_g2p.h`.
- **Cách thực hiện:**
  1. Chạy `scripts/build-sea-g2p.ps1`; script checkout commit đã ghim, build `--locked --features capi`, kiểm tra căn 16 KB (`LOAD` `0x4000`) và `DT_SONAME: [libsea_g2p_rs.so]` bằng `llvm-readelf`, rồi chép vào `core/tts/src/main/jniLibs/arm64-v8a/`.
  2. NDK r25 mặc định căn 4 KB và `cargo` không tự gắn `SONAME` cho `.so` Android, nên `RUSTFLAGS` phải truyền đủ `-Wl,-z,max-page-size=16384`, `-Wl,-z,common-page-size=16384` và `-Wl,-soname,libsea_g2p_rs.so`; đồng thời `CMakeLists.txt` đặt `IMPORTED_SONAME "libsea_g2p_rs.so"` và chạy `:core:tts:externalNativeBuildCleanDebug` để đảm bảo `libsea_g2p_jni.so` ghi `DT_NEEDED: [libsea_g2p_rs.so]` thay vì đường dẫn host.
  3. Khi chỉ đổi cờ link, so đầu ra cũ/mới bằng chương trình C nhỏ `dlopen` từng `.so` trên máy thật với cùng `sea_g2p.bin`; hai kết quả phải trùng từng byte.
  4. Kiểm tra `core/tts/consumer-rules.pro` và `app/proguard-rules.pro` giữ lại các symbol JNI trước khi build `:app:assembleRelease`.

### Kiểm thử `VieNeu-TTS` trên thiết bị thật qua ADB không cần tải lại gói model (2026-11-13)
- **Khi nào dùng:** Khi chạy `VieNeuRuntimeInstrumentedTest` trên thiết bị `arm64-v8a` (như `SM_S936B`) để đo E2E synthesis mà không tải lại model từ mạng.
- **Cách thực hiện:**
  1. Dùng `adb push` đẩy thư mục model `vieneu-nano` tạm lên `/data/local/tmp/` trên thiết bị.
  2. Dùng `adb shell run-as com.epubpro.core.tts.test` chép model vào thư mục `files/vieneu-nano` của package test.
  3. Chạy `VieNeuRuntimeInstrumentedTest` và kiểm tra log `VieNeuInstrumented` (`chunks`, `audio`, `total`, `peak`).
  4. Dọn sạch file model tạm trên thiết bị sau khi hoàn tất kiểm thử.

### Đồng bộ danh mục giọng đọc AI giữa Local Python Server và Web Reader
- **Ngày**: 2026-10-29
- **Bước thực hiện**:
  1. Kiểm tra local daemon server tại `http://127.0.0.1:8080/api/tts/status` trả về mảng `downloaded_models`.
  2. Tại client, `TtsVoiceStorage.getDownloadedVoiceIds()` thăm dò endpoint với timeout 1.2s và lưu kết quả vào `localStorage.epubpro_downloaded_voices`.
  3. Bổ sung `selectedAiVoiceId` vào `downloadedVoiceIds` để đảm bảo model đang phát luôn sẵn sàng.
  4. Cập nhật huy hiệu `aiVoiceBadgeCount`, render dropdown nhóm `⭐ Giọng AI Đã Tải Về` và gán `select.value`.
  5. Khi đổi giọng, cập nhật đồng thời state, localStorage, audio source và UI player.
- **Files liên quan**: `web-reader/js/voice-catalog.js`, `web-reader/js/reader.js`, `web-reader/server.py`

### Chẩn đoán vòng lặp state-effect giữa Reader và TTS Service
- **Ngày**: 2026-08-13
- **Bước thực hiện**:
  1. Lập timeline từ callback `onChunkDone` qua `advanceToNextChapter`, state phát ra và observer UI.
  2. Tìm mọi `LaunchedEffect`/collector phản ứng với state chuyển tiếp và kiểm tra chúng có phát command ngược về service hay không.
  3. Theo dõi nơi tăng `playbackGeneration`; nếu command UI tăng generation trong lúc transition đang await, coroutine hợp lệ sẽ bị loại.
  4. Kiểm tra boundary khi Reader foreground, background và service chưa bind vì feedback loop thường phụ thuộc lifecycle UI.
  5. Test final chunk → `Loading` → chapter mới; xác nhận `loadContent()` không bị gọi lại với chapter cũ.
- **Files liên quan**: `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderScreen.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt`, `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### Đồng bộ vị trí bắt đầu nghe TTS với đoạn đang đọc dở trên màn hình
- **Ngày**: 2026-07-31
- **Bước thực hiện**:
  1. Trong JS (`CssInjector.kt`), tạo hàm `getFirstVisibleParagraphIndex()` dùng `getBoundingClientRect()` để tính đoạn văn đầu tiên đang lọt vào khung màn hình khi User lướt (scroll).
  2. Truyền `visibleIndex` qua cầu nối `ReaderJsBridge.onPageChanged` về cho Android mỗi khi cuộn trang.
  3. Ở Android, lưu `visibleIndex` xuống `SharedPreferences` cho từng ID Sách và Chương. (Cũng lưu lại khi TTS tự động đọc sang câu mới).
  4. Lần tới bấm Play TTS, lấy index đã lưu làm `startIndex` thay vì bằng 0, giúp nghe tiếp liền mạch chính xác ngay câu chữ đang nhìn thấy.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/style/CssInjector.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt`

### Chẩn đoán lỗi chuyển đoạn TTS trên thiết bị ADB
- **Ngày**: 2026-08-06
- **Bước thực hiện**:
  1. Xóa logcat, mở đúng chương và phát TTS; đối chiếu tổng số đoạn trên UI với log tag `EpubProTTS`.
  2. Nếu chương chỉ có tiêu đề hoặc `0/0`, kiểm tra tỷ lệ text do selector Jsoup thu được so với `document.body().text()`.
  3. Bấm Next khi đang synthesize; xác nhận audio cũ dừng trước khi request đoạn mới bắt đầu và callback cũ không đổi index.
  4. Chạy unit test parser với HTML dùng `p` và HTML chỉ dùng `div`/`br`, sau đó build APK, cài ADB và smoke-test lại.
- **Files liên quan**: `core/reader/src/test/java/com/epubpro/core/reader/tts/TtsTextParserTest.kt`, `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

---

### Thêm một giọng AI Offline mới
- **Ngày**: 2026-08-10
- **Bước thực hiện**:
  1. Thêm đúng một entry vào TtsVoiceCatalog với ID ổn định, ngôn ngữ, tên file và URL.
  2. Không thêm mapping riêng vào Profile, Reader hay Piper; các lớp này phải tự nhận model từ catalog.
  3. Bổ sung test uniqueness và mapping URL/file.
  4. Kiểm tra trạng thái chưa tải, tải model, preview, chọn làm cấu hình và playback trong Reader.
- **Files liên quan**: core/tts/src/main/java/com/epubpro/core/tts/TtsVoiceCatalog.kt, core/tts/src/test/java/com/epubpro/core/tts/TtsVoiceCatalogTest.kt

### Kiểm thử thay đổi cấu hình TTS
- **Ngày**: 2026-08-10
- **Bước thực hiện**:
  1. Chạy unit test domain normalization, catalog và reader parser.
  2. Compile feature:profile, feature:reader và cuối cùng app để bắt lỗi wiring giữa module.
  3. Smoke-test Native theo locale/voice thật của máy.
  4. Với AI, thử cả chưa chọn, chưa tải, đã tải và đổi model.
  5. Lặp chuỗi mở Settings → chọn tab AI → back → mở lại để chắc chắn draft không bị persist.
- **Lệnh gợi ý**: ./gradlew :domain:testDebugUnitTest :core:tts:testDebugUnitTest :core:reader:testDebugUnitTest :feature:profile:compileDebugKotlin :feature:reader:compileDebugKotlin :app:compileDebugKotlin


### Smoke-test vòng đời playback TTS
- **Ngày**: 2026-08-11
- **Bước thực hiện**:
  1. Phát Native và AI; xác nhận notification chuyển Preparing sang Playing và progress cập nhật mỗi giây.
  2. Thử Home, khóa màn hình, đổi app và vuốt Recent; âm thanh phải tiếp tục.
  3. Thử Pause/Resume, mất AudioFocus tạm thời, cuộc gọi và rút tai nghe; chỉ trường hợp hệ thống tạm dừng mới tự resume khi lấy lại focus.
  4. Đổi tốc độ/giọng khi đang phát; câu hiện tại phải khởi động lại với cấu hình mới.
  5. Bấm Stop lần lượt trên app và notification; service, audio và notification phải dừng hoàn toàn.
  6. Để hết chương; kiểm tra tự chuyển chương, AI cache không hợp lệ fallback nội dung gốc và sleep timer cuối chương.
  7. Bật bubble theo thứ tự notification permission rồi overlay permission; kiểm tra cả grant, deny, process death giữa hai bước và revoke trực tiếp trong Android Settings.
  8. Kiểm tra Idle Play/Previous/Next khôi phục snapshot, Stop không autoplay, mở sách đúng chương/full player, vuốt Recent và mở app lại sau force-stop/reboot.
  9. Trên API 26/30/34, thử portrait/landscape, 3-button navigation, lockscreen và trường hợp foreground promotion bị hệ thống từ chối.
- **Files liên quan**: core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt, feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt

---
## Patterns

### Tối Ưu Compose Cho TTS UI: `produceState` Không Key Theo Lambda
- **Ngày**: 2026-11-25
- **Chi tiết**: Dải sóng `AudioVisualizer` đã bỏ (2026-12-27): chuyển động không theo âm thanh thật, chiếm 52dp của câu đang đọc và vẽ lại liên tục; đừng thêm lại. Với `TtsSetupBottomSheet`, bọc callback đọc danh sách giọng bằng `rememberUpdatedState` và chỉ truyền `key1 = isAiVoice, key2 = language` vào `produceState` (bỏ lambda khỏi key) để tránh nạp lại trên IO và nháy UI mỗi lần recompose.
- **Files liên quan**: `feature/reader/src/main/java/com/epubpro/feature/reader/tts/TtsAudioPlayerScreen.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/tts/TtsSetupBottomSheet.kt`

### Cầu nối JNI `jbyteArray` UTF-8 thay `GetStringUTFChars` (2026-11-13)
- **Áp dụng cho:** Tích hợp thư viện C/C++ hoặc Rust FFI trên Android cần nhận/trả chuỗi tiếng Việt/Unicode chuẩn.
- **Mẫu chuẩn:** Ở `SeaG2pEngine.kt` (`SeaG2pNative`) và `sea_g2p_jni.cpp` (`toStdUtf8`, `toJavaBytes`), luôn mã hoá chuỗi phía Kotlin thành `ByteArray` (`UTF_8`) và dùng `jbyteArray` (`GetByteArrayRegion` / `SetByteArrayRegion`) thay cho `jstring` (`GetStringUTFChars` / `NewStringUTF`).
- **Lý do:** JNI `jstring` dùng Modified UTF-8 nên dễ sai lệch byte với chuỗi UTF-8 chuẩn mà `CStr`/Rust mong đợi; truyền `jbyteArray` giữ nguyên vẹn UTF-8 hai chiều và có thể kiểm tra lỗi native rồi ném `IllegalStateException`.

### Config-Keyed Prefetch Cache kèm Epoch-Guarded PCM Flush (2026-11-13)
- **Áp dụng cho:** TTS neural sinh PCM từng câu có hỗ trợ prefetch câu kế tiếp và seek/stop tức thời (`VieNeuTtsEngineWrapper`).
- **Mẫu chuẩn:** Khóa entry prefetch theo toàn bộ cấu hình (`buildCacheKey` gồm `voiceId`, `steps`, `cfg`, `sway`, `speed`, `threads`, `text`), gọi `clearPrefetch()` khi đổi tham số và `consumePrefetchedIfMatch` để huỷ entry lệch key. Phía phát audio truyền `activeEpoch` từ `pcmPlayer.ensureStarted()` vào `writeSamples`/`writeSilence` và gọi `pauseAndFlush()` khi dừng.
- **Lý do:** Ngăn phát nhầm âm thanh câu/giọng cũ còn kẹt trong buffer khi user tua nhanh hoặc đổi thông số đọc.

### HTTP Range (`.tmp`) Resumable Download với Backoff (2026-11-13)
- **Áp dụng cho:** Tải gói model AI dung lượng lớn trên thiết bị di động (`VieNeuModelDownloader`, `VieNeuDownloadCoordinator`).
- **Mẫu chuẩn:** Tải dữ liệu vào file tạm `.tmp`, đọc kích thước hiện có để gửi header HTTP `Range` xin nối tiếp khi nối lại (hoặc tải lại từ đầu nếu server không trả partial content), thử lại theo backoff khi lỗi mạng tạm thời, và chỉ rename sang file đích sau khi hoàn tất/đối chiếu hợp lệ.
- **Lý do:** Tránh mất công tải lại hàng trăm MB khi rớt mạng và đảm bảo file model hỏng/dở dang không bao giờ làm sập ONNX Runtime.

### Invariant Selected-Is-Downloaded Pattern
- **Ngày**: 2026-10-29
- **Chi tiết**: Khi người dùng đang chọn một model làm giọng đọc (`selectedAiVoiceId`), UI luôn đảm bảo `isDownloaded = true` và `downloadedVoiceIds.add(voiceId)`. Pattern này ngăn chặn triệt để trạng thái mâu thuẫn giao diện (card vừa có viền active "ĐANG CHỌN" vừa hiển thị nút kêu gọi "Tải về").
- **Ví dụ code**:
  ```javascript
  const isSelected = this.tts.selectedAiVoiceId === voice.id;
  const isDownloaded = isSelected || downloadedIds.has(voice.id);
  ```
- **Files liên quan**: `web-reader/js/reader.js`

### Multi-Origin Local Service Fallback Loop
- **Ngày**: 2026-10-29
- **Chi tiết**: Khi web app client cần tương tác với daemon service local (như Python TTS engine), duyệt danh sách các candidate URL (`http://127.0.0.1:PORT`, `/relative/path`, `http://localhost:PORT`) với `AbortController` timeout ngắn. Cache kết quả thành công vào `localStorage` làm fallback cho các lần mở ngoại tuyến hoặc mở qua giao thức `file:///`.
- **Files liên quan**: `web-reader/js/voice-catalog.js`

### Observable State Must Not Implicitly Reissue Playback Commands
- **Ngày**: 2026-08-13
- **Chi tiết**: State từ service (`Loading`, `Preparing`, `Playing`) là projection để UI render, không phải one-shot command. `LaunchedEffect(state)` không được gọi lại `loadContent()`/Play nếu state đó cũng có thể do service tự phát trong lifecycle nội bộ. Command phải bắt nguồn từ thao tác người dùng hoặc event riêng có identity/consume semantics; state observer chỉ đồng bộ giao diện. Pattern này tránh feedback loop, duplicate command và vô hiệu hóa generation token hợp lệ.
- **Files liên quan**: `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderScreen.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt`, `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### DOM-Aligned Jsoup Parsing & Auto-Save Last TTS Paragraph Position
- **Ngày**: 2026-07-31
- **Chi tiết**: Kết hợp `Jsoup` ở phía Kotlin và `document.elementsFromPoint` / `querySelectorAll` ở phía WebView JS. Mỗi khi người dùng cuộn trang, JS phát `onPageChanged(page, totalPages, firstVisibleChunkIndex)` về `ReaderViewModel` để tự động lưu `lastTtsChunkIndex`. Khi bật phát Audio, TTS tự động bắt đầu ngay tại đoạn văn bản đang hiển thị trên màn hình.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsTextParser.kt`, `core/reader/src/main/java/com/epubpro/core/reader/style/CssInjector.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt`

### Synchronized DOM TreeWalker Extraction for Kotlin & JS
- **Ngày**: 2026-08-07
- **Chi tiết**: Sử dụng thuật toán `TreeWalker` (JS) và `NodeVisitor` (Jsoup) để duyệt các TextNode theo đúng thứ tự hiển thị DOM thực tế rồi gom nhóm theo Block Element gần nhất. Cách này đảm bảo số lượng và chỉ số đoạn văn (`paragraphIndex`) khớp 100% tuyệt đối giữa Kotlin TTS Engine và JavaScript Highlight Bridge trong WebView.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsTextParser.kt`, `core/reader/src/main/java/com/epubpro/core/reader/style/CssInjector.kt`

### Single Source of Truth via Service StateFlow
- **Ngày**: 2026-07-27
- **Chi tiết**: `TtsService` nắm giữ `MutableStateFlow<TtsPlayerState>` duy nhất. `ReaderViewModel` và `ReaderScreen` lắng hệ flow này để cập nhật đồng bộ cho cả Fullscreen Player, Mini Player Bar, và vị trí highlight trong WebView.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt`

### Real-Time Audio Settings Synchronization via Preference Flow
- **Ngày**: 2026-07-31
- **Chi tiết**: `TtsPreferencesManager` phát ra `StateFlow<TtsSettings>` mỗi khi thay đổi cài đặt (giọng đọc, tốc độ, cao độ, bật/tắt AI voice). `TtsService` lắng nghe (`collect`) flow me để tự động cập nhật engine đang phát mà không cần restart Service hay truyền Intent thủ công từ UI Tab Cá nhân.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/TtsPreferencesManager.kt`, `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`, `feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsViewModel.kt`

### Atomic Temp File Downloading with Fallback Renaming
- **Ngày**: 2026-08-03
- **Chi tiết**: Khi tải file binary lớn (ONNX model, dict files), luôn tải về file `.tmp` trước. Dùng `renameTo()` và fallback sang `copyTo(overwrite = true) + delete()` để đảm bảo tính nguyên tử, không để lại file hỏng/rác khi gặp ngắt kết nối mạng.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VoiceModelDownloader.kt`

### Playback Generation Token Pattern
- **Ngày**: 2026-08-06
- **Chi tiết**: Mỗi lệnh Play/Next/Previous/Seek tạo một generation mới. Callback hoàn tất chỉ được cập nhật state hoặc tự chuyển đoạn khi generation, expected index và chunk ID vẫn khớp lượt phát hiện tại. Lệnh điều hướng phải invalidate generation và stop engine trước khi đổi index. Pattern này tách ý định mới của người dùng khỏi callback bất đồng bộ đến muộn, tránh nhảy hai đoạn, quay lại đoạn cũ hoặc tự phát tiếp sau khi đã dừng.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`
### Normalize at Persistence and Playback Boundaries
- **Ngày**: 2026-08-10
- **Chi tiết**: Cấu hình đọc từ storage và cấu hình trước khi áp dụng vào engine đều phải đi qua cùng hàm normalization. Giới hạn tốc độ/cao độ, language và capability của AI được đặt ở domain để dữ liệu cũ, UI khác hoặc lời gọi trực tiếp không thể tạo trạng thái ngoài miền hợp lệ. Giữ nguyên key/type SharedPreferences để tương thích dữ liệu đã cài đặt.
- **Files liên quan**: domain/src/main/java/com/epubpro/domain/model/TtsModels.kt, core/storage/src/main/java/com/epubpro/core/storage/TtsPreferencesManager.kt

### Nullable Voice Selection End-to-End
- **Ngày**: 2026-08-10
- **Chi tiết**: Nếu sản phẩm cho phép mặc định “trống”, nullable phải được bảo toàn qua model, persistence, ViewModel, service và engine. Chỉ một fallback ở tầng thấp cũng tái tạo hành vi tự chọn model. Mỗi action cần kiểm tra điều kiện riêng: có thể xem catalog khi null, nhưng download/preview/playback phải yêu cầu một ID hợp lệ.
- **Files liên quan**: domain/src/main/java/com/epubpro/domain/model/TtsModels.kt, core/reader/src/main/java/com/epubpro/core/reader/tts/TtsEngine.kt, core/reader/src/main/java/com/epubpro/core/reader/tts/PiperTtsEngineWrapper.kt

### Transactional Draft for Dependent Settings
- **Ngày**: 2026-08-10
- **Chi tiết**: Với các field phụ thuộc nhau như engine AI và model AI, không autosave từng thay đổi trung gian nếu tổ hợp đó chưa dùng được. Giữ draft trong UI, commit khi đạt invariant, và rollback/khôi phục cấu hình hợp lệ khi màn hình bị đóng. Pattern này tránh lỗi back/reopen và phù hợp cho mọi form có lựa chọn cha-con.
- **Files liên quan**: feature/profile/src/main/java/com/epubpro/feature/profile/audio/AudioSettingsViewModel.kt

### Static Catalog Metadata + Runtime Availability
- **Ngày**: 2026-08-10
- **Chi tiết**: Catalog chỉ chứa sự thật tĩnh của model; isDownloaded được tính từ filesystem/downloader tại thời điểm hiển thị. Nhờ tách hai lớp, cùng một catalog dùng được ở Settings và Reader nhưng UI vẫn phản ánh model bị xóa, tải dở hoặc vừa tải xong mà không làm biến đổi metadata dùng chung.
- **Files liên quan**: core/tts/src/main/java/com/epubpro/core/tts/TtsVoiceCatalog.kt, core/tts/src/main/java/com/epubpro/core/tts/VoiceModelDownloader.kt

### Preparing/Loading vẫn lộ text “Đang chuẩn bị giọng đọc” khi chuyển đoạn
- **Ngày**: 2026-08-11
- **Vấn đề**: Service đã chuyển sang Loading/Preparing nhưng Full Player hoặc Mini Player vẫn hiển thị câu placeholder thay vì đoạn hiện tại trong lúc tải audio của đoạn mới.
- **Root cause**: UI có nhánh fallback hard-code `tts_preparing_voice` cho mọi state ngoài Playing; vì vậy state chuyển tiếp che mất `currentChunk.text`, dù nội dung đoạn đã sẵn sàng.
- **Fix**: Giữ Preparing/Loading là trạng thái nội bộ để MediaSession và progress phản ánh việc synthesize; UI dùng `currentChunk.text` cho Preparing/Playing/Paused và projection hiện tại cho các state còn lại. Notification cũng fallback về text chunk hiện tại, không thay bằng placeholder.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/tts/TtsAudioPlayerScreen.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/tts/TtsMiniPlayerBar.kt`

### Event-Driven Overlay Availability and Durable Cursor State
- **Ngày**: 2026-08-11
- **Chi tiết**: Không giữ timer chỉ để kiểm tra quyền overlay khi Idle. Theo dõi `OPSTR_SYSTEM_ALERT_WINDOW` bằng `AppOpsManager.OnOpChangedListener`, chuyển thành `StateFlow` và chỉ đồng bộ service khi giá trị thực sự đổi. Playback snapshot dùng một record có version, commit đồng bộ để cập nhật logic nguyên tử; chỉ lưu book/chapter/paragraph/sentence/content-version/timeline. UI one-shot như Intent phải consume riêng, còn visibility cần sống qua process death phải nằm trong `SavedStateHandle`.
- **Files liên quan**: core/reader/src/main/java/com/epubpro/core/reader/tts/bubble/TtsOverlayPermissionTracker.kt, core/storage/src/main/java/com/epubpro/core/storage/TtsPlaybackSnapshotStore.kt, feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt

### Explicit Chapter Transition State
- **Ngày**: 2026-08-11
- **Chi tiết**: Mọi chuyển chương phải phát tín hiệu Loading trước khi dừng engine và chờ I/O. State này khóa Previous/Next cạnh tranh, cập nhật MediaSession thành buffering nhưng vẫn giữ tiêu đề và text chunk cuối để notification/bubble không nhấp nháy placeholder. Sau khi load xong, chỉ generation hiện tại mới được commit index/chunk và chuyển sang play.
- **Files liên quan**: `core/reader/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### Câu ngắn hơn đệm AudioTrack không bao giờ phát
- **Ngày**: 2026-12-26
- **Vấn đề**: Nghe bằng VieNeu Turbo từ đầu chương có tên ngắn thì im khoảng 50 giây, log `Chunk failure kind=TIMEOUT`, rồi mới đọc tiếp.
- **Root cause**: `AudioTrack` ở `MODE_STREAM` mặc định chỉ bắt đầu phát khi đệm đầy (Turbo 2 giây). Câu đầu ngắn hơn đệm nên đầu phát đứng yên, `awaitFramePlayed` trả `false`, wrapper không gọi `onChunkDone` lẫn `onError`, phải chờ watchdog.
- **Fix**: `VieNeuPcmPlayer.writeSilence` hạ `setStartThresholdInFrames` khi lời đã ghi xong (API 31+), `ensureStarted` trả ngưỡng về đầy đệm cho câu kế. Dưới API 31 thì `awaitFramePlayed` lấp phần đệm trống bằng im lặng sau 300 ms đứng yên.
- **Lưu ý**: Luồng nào gọi `engine.speak` ngoài phiên nghe sách phải tự có hẹn giờ, vì engine có thể im lặng mà không báo gì (`TtsService.startPreviewWatchdog`). Đọc xong phải đóng track, nếu không hệ thống vẫn coi app đang phát.
- **Files liên quan**: `core/tts/src/main/java/com/epubpro/core/tts/VieNeuPcmPlayer.kt`, `core/playback/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### Nhiều giọng trong một câu
- **Ngày**: 2026-12-26
- **Chi tiết**: Một câu vẫn là một `TtsChunk` để giữ nguyên highlight, tiến độ và snapshot; `parts` mang chữ kèm giọng của từng phần. `SpeechPlanner` là nơi duy nhất đoán lời thoại, người nói và thẻ cảm xúc. Khoá prefetch phải gồm `parts`, nếu không đổi giọng vẫn phát âm thanh cũ.
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/SpeechPlanner.kt`, `core/playback/src/main/java/com/epubpro/core/reader/tts/VoicedChunks.kt`

### Đo mốc phát trên máy thật
- **Ngày**: 2026-12-26
- **Chi tiết**: Dùng `adb logcat | grep EpubPro_JS_TTS_HL` để lấy giờ chuyển câu. Không dựa vào `uiautomator dump` lúc đang phát: giao diện luôn động nên lệnh này có thể thất bại và để lại file cũ.

### Nhạc nền chạy cùng giọng đọc
- **Ngày**: 2026-12-26
- **Chi tiết**: `SceneMusicPlayer` không xin audio focus vì focus của giọng đã bao cả app; xin thêm thì sách tự tạm dừng. Engine chỉ báo lúc bắt đầu và lúc xong câu, nên `Playing` chưa chắc đang có tiếng: `SceneVoice.Speaking.overdueAtMs` (gấp đôi thời lượng ước lượng) dùng để nhận ra giọng treo. Trạng thái đổi mà `_playerState` không đổi (bấm dừng lúc sang chương, nghe thử) phải tự gọi `syncSceneMusic()`.
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/scene/`, `core/playback/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### Lùi câu phải bỏ qua câu đã bị lọc
- **Ngày**: 2026-12-26
- **Root cause**: `nextSpeech` chỉ tìm về phía trước, nên lùi vào câu đã lọc thì máy lại đọc đúng câu vừa rời, và lùi vào cuối chương có dòng rác thì bật lại chương cũ.
- **Fix**: `lastSpokenIndex` tìm ngược câu còn chữ; dùng ở `previousChunk`, `advanceToPreviousChapter` và `loadRestoredPlayback`.
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### `sea-g2p` đánh vần từ tiếng Anh viết HOA (2026-12-27)
- **Đo trên S25+:** `BOSS`, `SKILL`, `WARNING` bị đánh vần từng chữ, viết thường thì đọc đúng; `EXP` "e ích phê", `CP` "cổ phần", `TP` "thành phố", `ko` "kâu", `j` "giây", chữ Hán bị bỏ im lặng. Số, ngày, La Mã, tên tiếng Anh, AI/HP/CEO/SSS đọc ổn.
- **Cách xử lý:** `ReadingFinder` gợi ý quy tắc `isSpeechOnly + isCaseSensitive`. Mẫu `Lv` nuốt khoảng trắng trước số nên chữ thay thế phải có dấu cách cuối; màn sửa quy tắc tự thêm lại.
- **Test:** `onChunkStart` của `VieNeuTurboTtsEngineWrapper` được gọi ngay trước khi ghi mảnh đầu, nên test phải chờ lần ghi, không so ngay.

### Trang chỉ báo vị trí khi được vẽ, có thể rất lâu sau khi giọng đã dừng
- **Ngày**: 2026-12-28
- **Vấn đề**: Nghe lúc app chạy nền, hết hẹn giờ rồi mới mở lại app thì chỗ đọc bị ghi theo chỗ nghe.
- **Root cause**: WebView không vẽ khi ẩn nên vị trí của trang do giọng đọc đưa tới chỉ báo về lúc màn hiện lại, quá thời gian chờ tính từ lúc giọng dừng.
- **Fix**: `ListeningPageHold.onScreenShown()` gọi ở `ON_START` để giữ thêm khi trang vẫn ở chỗ giọng đọc đưa tới. Mọi đường ghi chỗ đọc phải qua `isPageHeldByListening`.
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/ListeningPageHold.kt`, `feature/reader/src/main/java/com/epubpro/feature/reader/ReaderViewModel.kt`

### Phím tai nghe không tới app khi đọc bằng giọng hệ thống
- **Ngày**: 2026-12-28
- **Root cause**: Android chọn phiên nhận phím theo uid vừa phát tiếng; tiếng của giọng hệ thống thuộc uid của app TTS nên `dumpsys media_session` báo "Media button session is null".
- **Fix**: `MediaButtonClaim` phát 200 ms im lặng từ chính app ở đầu mỗi lượt phát của `AndroidNativeTtsEngine`.
- **Khi thử bằng adb**: phím giả lập đi tới app giữ `Last MediaButtonReceiver`, có thể là bản EpubPro thật trên máy. Xem `dumpsys media_session` trước khi gửi phím.

### Đồng bộ giữa các máy
- **Ngày**: 2026-12-28
- `SyncKind.read()` không đọc được thì phải ném lỗi hoặc bỏ mục đó khỏi `covers`; trả về rỗng sẽ bị hiểu là người dùng đã xóa và xóa cả ở máy kia. Xóa sách thì xóa dữ liệu kèm theo **sau khi** sách đã rời kệ.
- Gson báo lỗi khi gặp `null` ở trường kiểu `JsonObject`, phải khai báo `JsonElement`. Máy chủ giả trong test không lộ ra lỗi này; phải chạy thử với backend thật.
- Đọc dữ liệu trước rồi mới đọc kệ sách: sách bị xóa xen giữa sẽ thành "không có sách" chứ không thành "đã xóa mục".
- Hai bản app ký cùng khóa trên một máy có chung `ANDROID_ID`, nên mã máy phải kèm tên package thì mới thử được hai "máy" cạnh nhau.
- Dấu vết câu chỉ so được khi hai bên cắt câu giống nhau, nên đổi `TtsSentenceSegmenter` sẽ làm chỗ nghe cũ rơi về cách tính theo đoạn.
- **Files liên quan**: `core/storage/src/main/java/com/epubpro/core/storage/sync/`, `core/playback/src/main/java/com/epubpro/core/reader/tts/MediaButtonClaim.kt`

### Nhịp đọc theo cảnh
- **Ngày**: 2026-12-28
- Tốc độ của VieNeu Turbo áp lên cả `AudioTrack`, không đổi theo từng câu được: `speedFactor` bị bỏ qua, khoảng lặng ghi thẳng vào track và tự co theo tốc độ.
- Khoảng nghỉ chỉ dùng khi câu nối ngay sau câu vừa đọc xong (`followsSpokenSentence`), nếu không thì bấm phát sẽ có độ trễ.
- **Đo khi thử**: thời lượng một lần đọc thử lấy từ cặp `requestAudioFocus`/`abandonAudioFocus` trong `dumpsys audio`.
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/SpeechRhythm.kt`, `core/playback/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### Nhỏ dần trước khi hẹn giờ dừng
- **Ngày**: 2026-12-28
- Độ to tính lại trước mỗi câu và mỗi giây của hẹn giờ. Khi hẹn giờ về OFF lúc đã dừng thì không trả độ to ngay, nếu không nhạc nền đang tắt dần sẽ to lên; câu kế tiếp tự đặt lại.
- **Đo khi thử**: cột `G db` của track 24000 Hz trong `dumpsys media.audio_flinger` cho biết độ to từng câu.
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/SleepFade.kt`, `core/playback/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

### Nghe thử câu khi sửa cách đọc
- **Ngày**: 2026-12-28
- `tryReading` tạm dừng sách và phải đi kèm `endReadingTrial` khi đóng bảng. Người dùng tự bấm dừng giữa chừng thì cờ nghe tiếp bị xóa.
- `stopPreview` luôn tăng `previewGeneration`, kể cả khi chưa có tiếng, để bỏ lần thử còn đang chuẩn bị.
- Máy Realme (Android 11) không có giọng hệ thống dùng được; muốn thử nghe thì tải một giọng Sherpa VITS (khoảng 60 MB).
- **Files liên quan**: `core/playback/src/main/java/com/epubpro/core/reader/tts/ReadingSample.kt`, `core/playback/src/main/java/com/epubpro/core/reader/tts/TtsService.kt`

## Nghe bù, đánh dấu bằng tai nghe, đo tốc độ (1.7.0)
- Chỉ nhánh `SKIP_CHUNK` trong `handleChunkFailure` là câu bị sót thật. `STOP_WITH_ERROR` lùi về câu lỗi đầu tiên nên phải gỡ các câu vừa ghi (`returnToFirstUnheardChunk`).
- `MediaSession` đổi phím thành `onSkipToNext` ngay trong `super.onMediaButtonEvent` (kể cả bấm đúp nút giữa). Nhờ đó phân biệt được phím tai nghe với nút trên màn hình khóa.
- `ESTIMATED_CHARACTERS_PER_SECOND = 15` chỉ hợp để vẽ thanh thời gian. Giọng Ngọc Huyền đọc khoảng 20 ký tự/giây trên máy thật, nên cái gì hứa thời lượng phải dùng `BookVoiceProfileStore.paceFor`.
- Tạo câu lỗi thật để thử: chọn "Giọng hệ thống" trên Realme, máy này không có bộ đọc dùng được.
- `Dispatchers.IO` kèm `Mutex` không giữ đúng thứ tự gọi; kho ghi nền cần thứ tự thì dùng `limitedParallelism(1)`.
- `android.util.Log` không chạy trong unit test của module này: lớp cần test thì trả kết quả, để `TtsService` ghi log.

## Nút nghe thử giọng dùng chung
- `VoicePreview` và `VoicePreviewTextButton`/`VoicePreviewIconButton` ở `core/designsystem` giữ trạng thái Đang tải/Dừng; giọng thật sự đọc lấy từ `TtsSettings.withDialogueVoice`. Thêm chỗ chọn giọng mới thì dùng lại, đừng tự ghép.
- `speakPreview` gọi `onFinished` của lần trước ngay trong `stopPreview`, nên phải dừng lần cũ **trước** khi ghi trạng thái lần mới.
- Màn Cài đặt âm thanh phát bằng `VieNeuPcmPlayer` riêng, không qua `TtsService`; phải truyền `audioManager` thì sách đang nghe mới tạm dừng.
- Nghe thử trong `AudioSettingsViewModel`: mọi lần ghi trạng thái từ luồng nền phải qua `updatePreview(session)`; mở track phải nằm trong `previewAudioLock` và có `pauseAndFlush` ở `finally`, vì còn track là còn giữ audio focus.
- Test bấm dừng giữa lúc nghe thử phải truyền `mainDispatcher` làm `previewDispatcher`; `Unconfined` chạy trước khi `previewJob` được gán nên lệnh dừng không hủy được gì.
- Mở EPUB trên máy thử bằng adb: quét MediaStore rồi `am start` với `content://media/external/file/<id>` kèm `--grant-read-uri-permission`; `file://` không mở được.
