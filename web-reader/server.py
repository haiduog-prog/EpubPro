#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
EpubPro Web Reader — Local AI TTS Bridge Server
Máy chủ cầu nối phục vụ giao diện Web Reader và tổng hợp giọng đọc AI Tiếng Việt
Tích hợp trực tiếp engine Sherpa-ONNX và mô hình NGHI-TTS đồng bộ 100% từ ứng dụng Android EpubPro.
"""

import os
import re
import sys
import json
import math
import io
import wave
import time
import hashlib
import urllib.parse
import urllib.request
import threading
from http.server import HTTPServer, SimpleHTTPRequestHandler

# Cấu hình encoding UTF-8 cho Windows console để không bị crash khi in ký tự tiếng Việt
if hasattr(sys.stdout, 'reconfigure'):
    try:
        sys.stdout.reconfigure(encoding='utf-8', errors='replace')
        sys.stderr.reconfigure(encoding='utf-8', errors='replace')
    except Exception:
        pass

PORT = 8080
DIRECTORY = os.path.dirname(os.path.abspath(__file__))
TTS_ENGINE_DIR = os.path.join(DIRECTORY, "tts_engine")
MODELS_DIR = os.path.join(TTS_ENGINE_DIR, "models")
ESPEAK_DIR = os.path.join(TTS_ENGINE_DIR, "espeak-ng-data")
TOKENS_PATH = os.path.join(TTS_ENGINE_DIR, "tokens.txt")
PREVIEWS_DIR = os.path.join(DIRECTORY, "previews")
CACHE_DIR = os.path.join(DIRECTORY, "cache_tts")

for d in [TTS_ENGINE_DIR, MODELS_DIR, ESPEAK_DIR, PREVIEWS_DIR, CACHE_DIR]:
    os.makedirs(d, exist_ok=True)

# Danh mục 25 mô hình giọng đọc AI Tiếng Việt đồng bộ 1:1 từ TtsVoiceCatalog.kt của Android
VOICE_CATALOG = {
    "ngoc_ngan": {"file": "ngocngan3701.onnx", "name": "Ngọc Ngạn", "speed": 0.92},
    "quang_minh": {"file": "minhquang.onnx", "name": "Quang Minh", "speed": 0.96},
    "ban_mai": {"file": "banmai.onnx", "name": "Ban Mai", "speed": 1.0},
    "tran_thanh": {"file": "tranthanh3870.onnx", "name": "Trấn Thành", "speed": 1.05},
    "viet_thao": {"file": "vietthao3886.onnx", "name": "Việt Thảo", "speed": 0.95},
    "ngoc_huyen": {"file": "ngochuyen.onnx", "name": "Ngọc Huyền", "speed": 0.95},
    "ngoc_huyen_new": {"file": "ngochuyennew.onnx", "name": "Ngọc Huyền (Bản mới)", "speed": 1.0},
    "minh_thu": {"file": "minhthu.onnx", "name": "Minh Thu", "speed": 1.0},
    "duy": {"file": "duyoryx3175.onnx", "name": "Duy", "speed": 0.95},
    "vais1000": {"file": "minhkhang.onnx", "name": "Minh Khang", "speed": 1.0},
    "phuong_mai": {"file": "maiphuong.onnx", "name": "Phương Mai", "speed": 1.0},
    "lac_phi": {"file": "lacphi.onnx", "name": "Lạc Phi", "speed": 0.95},
    "chieu_thanh": {"file": "chieuthanh.onnx", "name": "Chiếu Thành", "speed": 0.95},
    "manh_dung": {"file": "manhdung.onnx", "name": "Mạnh Dũng", "speed": 1.0},
    "my_tam_2": {"file": "mytam2.onnx", "name": "Mỹ Tâm (Bản 2)", "speed": 1.0},
    "my_tam_2794": {"file": "mytam2794.onnx", "name": "Mỹ Tâm (Bản 2794)", "speed": 1.0},
    "phuong_trang": {"file": "phuongtrang.onnx", "name": "Phương Trang", "speed": 1.0},
    "tai_an_2": {"file": "taian2.onnx", "name": "Tài An (Bản 2)", "speed": 1.0},
    "tai_an_4": {"file": "taian4.onnx", "name": "Tài An (Bản 4)", "speed": 1.0},
    "thanh_phuong": {"file": "thanhphuong2.onnx", "name": "Thanh Phương", "speed": 1.0},
    "thien_tam": {"file": "thientam.onnx", "name": "Thiện Tâm", "speed": 0.95},
    "calm_woman": {"file": "calmwoman3688.onnx", "name": "Calm Woman", "speed": 0.95},
    "deep_man": {"file": "deepman3909.onnx", "name": "Deep Man", "speed": 0.92},
    "adam": {"file": "adam1.onnx", "name": "Adam", "speed": 1.0},
    "yan_new": {"file": "yannew.onnx", "name": "Yan", "speed": 1.05},
}

# Host và Origin được coi là "máy này"
LOCAL_HOSTS = {"localhost", "127.0.0.1"}
LOCAL_ORIGIN = re.compile(r"https?://(localhost|127\.0\.0\.1)(:\d+)?")

# File tĩnh được phép phục vụ
PUBLIC_FILES = {".", "index.html"}
PUBLIC_DIRS = ("css/", "js/", "previews/")

HF_BASE_URL = "https://huggingface.co/doof-ferb/nghitts-copy/resolve/main/sherpa-onnx"

class TtsUnavailableError(Exception):
    """Engine giọng đọc cục bộ chưa sẵn sàng."""


class SherpaTtsManager:
    """
    Trình quản lý Sherpa-ONNX TTS Engine
    Tự động nạp, cache và tổng hợp giọng đọc AI tiếng Việt theo từng model nghệ sĩ
    """
    def __init__(self):
        self.engines = {}
        self.lock = threading.Lock()
        self.sherpa_available = False
        try:
            import sherpa_onnx
            self.sherpa_onnx = sherpa_onnx
            self.sherpa_available = True
            print("[TTS Engine] Đã nạp thành công thư viện sherpa-onnx.")
        except ImportError:
            print("[TTS Engine] Chưa cài đặt sherpa-onnx. /api/tts sẽ trả lỗi 503.")
            self.sherpa_onnx = None

    def ensure_tokens_and_espeak(self):
        """Đảm bảo tokens.txt và espeak-ng-data đã sẵn sàng"""
        if not os.path.exists(TOKENS_PATH) or os.path.getsize(TOKENS_PATH) == 0:
            tokens_url = f"{HF_BASE_URL}/tokens.txt"
            print(f"[TTS Engine] Đang tải tokens.txt từ {tokens_url}...")
            req = urllib.request.Request(tokens_url, headers={'User-Agent': 'Mozilla/5.0'})
            with urllib.request.urlopen(req) as resp, open(TOKENS_PATH, 'wb') as out:
                out.write(resp.read())
            print("[TTS Engine] tokens.txt đã tải xong.")

    def ensure_model_file(self, voice_id):
        """Kiểm tra và tải model ONNX nếu chưa có"""
        info = VOICE_CATALOG.get(voice_id)
        if not info:
            voice_id = "ngoc_ngan"
            info = VOICE_CATALOG[voice_id]

        onnx_file = info["file"]
        model_path = os.path.join(MODELS_DIR, onnx_file)
        if not os.path.exists(model_path) or os.path.getsize(model_path) < 10000000:
            onnx_url = f"{HF_BASE_URL}/{onnx_file}"
            print(f"[TTS Engine] Đang tải model AI {info['name']} ({onnx_file}) từ HuggingFace...")
            req = urllib.request.Request(onnx_url, headers={'User-Agent': 'Mozilla/5.0'})
            temp_path = model_path + ".tmp"
            with urllib.request.urlopen(req, timeout=30) as resp, open(temp_path, 'wb') as out:
                expected = int(resp.headers.get('Content-Length') or 0)
                while True:
                    chunk = resp.read(1024 * 1024)
                    if not chunk:
                        break
                    out.write(chunk)
            # Mất mạng giữa chừng thì read() trả rỗng như khi hết file
            if expected and os.path.getsize(temp_path) != expected:
                raise IOError("Tải model bị ngắt giữa chừng")
            if os.path.exists(model_path):
                try:
                    os.remove(model_path)
                except Exception:
                    pass
            os.rename(temp_path, model_path)
            print(f"[TTS Engine] Đã tải xong model {info['name']} ({os.path.getsize(model_path)} bytes)")
        return model_path

    def delete_model(self, voice_id):
        """
        Xóa tệp mô hình của một giọng và gỡ engine khỏi bộ nhớ.

        @param voice_id: mã giọng đọc, phải có trong VOICE_CATALOG.
        @raise KeyError: khi mã giọng không tồn tại.
        @raise OSError: khi hệ điều hành không cho xóa tệp.
        """
        model_path = os.path.join(MODELS_DIR, VOICE_CATALOG[voice_id]["file"])
        with self.lock:
            self.engines.pop(voice_id, None)
            if os.path.exists(model_path):
                os.remove(model_path)
        print(f"[TTS Engine] Đã xóa model {voice_id}")

    def get_engine(self, voice_id):
        """Khởi tạo hoặc lấy instance OfflineTts đã được cache trong bộ nhớ"""
        if not self.sherpa_available:
            return None

        with self.lock:
            if voice_id in self.engines:
                return self.engines[voice_id]

            self.ensure_tokens_and_espeak()
            model_path = self.ensure_model_file(voice_id)

            print(f"[TTS Engine] Đang khởi tạo mô hình Sherpa-ONNX cho giọng: {voice_id}...")
            start_t = time.time()
            vits_config = self.sherpa_onnx.OfflineTtsVitsModelConfig(
                model=model_path,
                tokens=TOKENS_PATH,
                data_dir=ESPEAK_DIR,
                noise_scale=0.667,
                noise_scale_w=0.8,
                length_scale=1.0,
            )
            model_config = self.sherpa_onnx.OfflineTtsModelConfig(
                vits=vits_config,
                num_threads=2,
                debug=False,
            )
            tts_config = self.sherpa_onnx.OfflineTtsConfig(
                model=model_config,
                max_num_sentences=1,
            )
            tts = self.sherpa_onnx.OfflineTts(tts_config)
            self.engines[voice_id] = tts
            print(f"[TTS Engine] Khởi tạo xong giọng {voice_id} ({time.time() - start_t:.2f}s). SampleRate: {tts.sample_rate}Hz")
            return tts

    def synthesize(self, text, voice_id="ngoc_ngan", user_speed=1.0):
        """
        Tổng hợp câu văn bản thành luồng âm thanh WAV
        Trả về bytes của tệp WAV

        @param text: câu cần đọc.
        @param voice_id: mã giọng đọc trong VOICE_CATALOG.
        @param user_speed: hệ số tốc độ người dùng chọn.
        @return: tuple (bytes WAV, kiểu MIME).
        @raise TtsUnavailableError: khi chưa có engine cục bộ.
        """
        info = VOICE_CATALOG.get(voice_id, VOICE_CATALOG["ngoc_ngan"])
        base_speed = info.get("speed", 1.0)
        effective_speed = max(0.5, min(2.0, base_speed * user_speed))

        # Khóa đệm hash
        text_hash = hashlib.md5(f"{voice_id}_{effective_speed:.2f}_{text}".encode('utf-8')).hexdigest()
        cache_path = os.path.join(CACHE_DIR, f"{text_hash}.wav")

        if os.path.exists(cache_path) and os.path.getsize(cache_path) > 1000:
            with open(cache_path, "rb") as f:
                return f.read(), "audio/wav"

        # Chỉ tổng hợp trên máy: không gửi nội dung sách ra dịch vụ bên ngoài
        engine = self.get_engine(voice_id) if self.sherpa_available else None
        if not engine:
            raise TtsUnavailableError("Chưa cài đặt sherpa-onnx nên không tổng hợp được giọng đọc")

        audio = engine.generate(text, sid=0, speed=effective_speed)
        self.sherpa_onnx.write_wave(cache_path, audio.samples, audio.sample_rate)
        with open(cache_path, "rb") as f:
            return f.read(), "audio/wav"

tts_manager = SherpaTtsManager()

class EpubProServerHandler(SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=DIRECTORY, **kwargs)

    def parse_request(self):
        """
        Đọc request rồi chặn Host lạ ở chế độ chỉ-máy-này (chống DNS rebinding).

        @return: True nếu request được xử lý tiếp.
        """
        if not super().parse_request():
            return False
        if not self.server.lan_mode:
            host = (self.headers.get('Host') or '').strip().lower()
            if host.rsplit(':', 1)[0] not in LOCAL_HOSTS:
                self.send_error(403, "Forbidden host")
                return False
        return True

    def end_headers(self):
        """Chỉ cấp CORS cho Origin localhost/127.0.0.1 (mọi cổng)."""
        headers = getattr(self, 'headers', None)
        origin = headers.get('Origin') if headers else None
        if origin and LOCAL_ORIGIN.fullmatch(origin):
            self.send_header('Access-Control-Allow-Origin', origin)
            self.send_header('Access-Control-Allow-Methods', 'GET, POST, OPTIONS')
            self.send_header('Access-Control-Allow-Headers', 'Content-Type')
        self.send_header('Vary', 'Origin')
        super().end_headers()

    def send_head(self):
        """
        Chỉ phục vụ file giao diện: chặn cache giọng đọc (chứa nội dung sách), model và mã máy chủ.

        @return: đối tượng file, hoặc None nếu đã trả lỗi.
        """
        relative = os.path.relpath(self.translate_path(self.path), DIRECTORY).replace(os.sep, '/').lower()
        if relative not in PUBLIC_FILES and not relative.startswith(PUBLIC_DIRS):
            self.send_error(404, "File not found")
            return None
        return super().send_head()

    def list_directory(self, path):
        """
        Không liệt kê thư mục.

        @param path: thư mục được yêu cầu.
        @return: luôn là None.
        """
        self.send_error(404, "File not found")
        return None

    def send_json(self, status, data):
        """
        Gửi phản hồi JSON.

        @param status: mã HTTP.
        @param data: đối tượng cần tuần tự hóa.
        """
        body = json.dumps(data, ensure_ascii=False).encode('utf-8')
        self.send_response(status)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_OPTIONS(self):
        self.send_response(200)
        self.end_headers()

    def do_POST(self):
        """
        Xóa mô hình giọng đọc. Chỉ nhận từ chính máy này và từ trang chạy ở localhost, để web lạ
        hay thiết bị khác trong mạng (--lan) không xóa được tệp.
        """
        parsed_url = urllib.parse.urlparse(self.path)
        if parsed_url.path != '/api/tts/delete':
            self.send_error(404, "Not found")
            return
        if self.client_address[0] != '127.0.0.1' or not LOCAL_ORIGIN.fullmatch(self.headers.get('Origin') or ''):
            self.send_json(403, {"success": False, "error": "Chỉ xóa được giọng từ chính máy chạy máy chủ"})
            return

        voice_id = urllib.parse.parse_qs(parsed_url.query).get('voice', [''])[0]
        if voice_id not in VOICE_CATALOG:
            self.send_json(400, {"success": False, "error": "Giọng đọc không tồn tại"})
            return
        try:
            tts_manager.delete_model(voice_id)
            self.send_json(200, {"success": True, "voice": voice_id})
        except OSError as e:
            self.send_json(500, {"success": False, "error": str(e)})

    def do_GET(self):
        parsed_url = urllib.parse.urlparse(self.path)

        # 1. Endpoint kiểm tra trạng thái AI TTS Engine & các model đã tải
        if parsed_url.path == '/api/tts/status':
            downloaded = []
            for vid, info in VOICE_CATALOG.items():
                p = os.path.join(MODELS_DIR, info["file"])
                if os.path.exists(p) and os.path.getsize(p) > 10000000:
                    downloaded.append(vid)

            status_data = {
                "status": "online",
                "engine": "Sherpa_ONNX_VITS_Local",
                "sherpa_available": tts_manager.sherpa_available,
                "downloaded_models": downloaded,
                "active_loaded_engines": list(tts_manager.engines.keys()),
                "total_catalog_count": len(VOICE_CATALOG)
            }
            self.send_response(200)
            self.send_header('Content-Type', 'application/json; charset=utf-8')
            self.end_headers()
            self.wfile.write(json.dumps(status_data, ensure_ascii=False).encode('utf-8'))
            return

        # 2. Endpoint tải trước mô hình giọng đọc
        if parsed_url.path == '/api/tts/download':
            query_params = urllib.parse.parse_qs(parsed_url.query)
            voice_id = query_params.get('voice', ['ngoc_ngan'])[0]
            try:
                tts_manager.ensure_model_file(voice_id)
                res = {"success": True, "voice": voice_id, "status": "ready"}
            except Exception as e:
                res = {"success": False, "voice": voice_id, "error": str(e)}

            self.send_response(200)
            self.send_header('Content-Type', 'application/json; charset=utf-8')
            self.end_headers()
            self.wfile.write(json.dumps(res, ensure_ascii=False).encode('utf-8'))
            return

        # 3. Endpoint phát âm thanh TTS trực tiếp
        if parsed_url.path == '/api/tts':
            query_params = urllib.parse.parse_qs(parsed_url.query)
            text = query_params.get('text', [''])[0]
            voice_id = query_params.get('voice', ['ngoc_ngan'])[0]
            try:
                speed = float(query_params.get('speed', ['1.0'])[0])
            except ValueError:
                speed = math.nan
            if not math.isfinite(speed):
                self.send_json(400, {"error": "Tham số speed không hợp lệ"})
                return

            if not text:
                self.send_response(400)
                self.end_headers()
                self.wfile.write(b"Missing text parameter")
                return

            print(f"[TTS Server] Tổng hợp giọng '{voice_id}' (speed={speed}): {text[:60]}...")
            try:
                audio_bytes, mime_type = tts_manager.synthesize(text, voice_id, speed)
                self.send_response(200)
                self.send_header('Content-Type', mime_type)
                self.send_header('Content-Length', str(len(audio_bytes)))
                self.send_header('Cache-Control', 'public, max-age=86400')
                self.end_headers()
                self.wfile.write(audio_bytes)
                return
            except Exception as e:
                print(f"[TTS Server Error] Lỗi: {e}")
                self.send_json(503, {"error": f"Không tổng hợp được giọng đọc: {e}"})
                return

        # 4. Phục vụ các file tĩnh web và thư mục previews
        super().do_GET()

def run_server(lan_mode=False):
    """
    Khởi chạy máy chủ.

    @param lan_mode: True để mở cho mạng nội bộ (cờ --lan); mặc định chỉ nhận kết nối từ máy này.
    """
    server_address = ('0.0.0.0' if lan_mode else '127.0.0.1', PORT)
    httpd = HTTPServer(server_address, EpubProServerHandler)
    httpd.lan_mode = lan_mode
    if lan_mode:
        print("CẢNH BÁO: chế độ --lan mở máy chủ cho mọi thiết bị trong mạng, không có xác thực.")
        print("          Chỉ dùng trên mạng bạn tin cậy.")
    print("=" * 70)
    print("  🚀 EpubPro Web Reader — Sherpa-ONNX AI TTS Server đã khởi chạy!")
    print(f"  👉 Truy cập trình đọc: http://localhost:{PORT}")
    print(f"  👉 Trực tiếp:          http://127.0.0.1:{PORT}")
    print("  ⭐ Đã kích hoạt 25 mô hình giọng đọc AI Tiếng Việt từ HuggingFace")
    print("=" * 70)
    print("Nhấn Ctrl + C để dừng máy chủ.\n")
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\nĐang dừng máy chủ...")
        httpd.server_close()

if __name__ == '__main__':
    run_server(lan_mode='--lan' in sys.argv[1:])
