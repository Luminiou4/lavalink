# 🎵 Lavalink v4 - HiFi Lossless Audio Server Backup

> **Bản sao lưu cấu hình toàn diện máy chủ Lavalink v4 trên Botkeep Cloud (Node 18).**  
> Tối ưu hóa chuẩn âm thanh **Lossless FLAC 1411kbps** (Deezer HiFi) và **Opus 256kbps** (YouTube Music / TikTok), bypass triệt để các rào cản chống bot và bản quyền.

---

## 📦 Danh Sách Thành Phần & Plugin (`plugins/`)

| Plugin | Phiên Bản | Tính Năng Nổi Bật |
|---|---|---|
| **YouTube Plugin** | `v1.11.5 Snapshot` (`e41dd95f`) | Chống lỗi mã hóa `base.js`, tích hợp OAuth Refresh Token, hỗ trợ đa Client (`MUSIC`, `ANDROID_VR`, `WEB`, `WEBEMBEDDED`, `IOS`, `TV`, `MWEB`) |
| **LavaSrc Plugin** | `v4.8.3` | Nguồn phát **Deezer HiFi Lossless (FLAC 1411kbps)** với Master Decryption Key giải mã trực tiếp, tích hợp **Spotify VN** và **Apple Music** |
| **TikTok Plugin** | `v1.0.0` (Custom build) | Trích xuất luồng audio stream trực tiếp từ URL video TikTok |
| **SponsorBlock Plugin** | `v3.0.1` | Tự động nhận diện và cắt bỏ đoạn quảng cáo tài trợ (sponsor), intro, outro |

---

## ⚙️ Cấu Hình Máy Chủ (`application.yml`)

* **Mạng & Port**:
  * Chạy trên Node 18 Botkeep (`node18.botkeep.cloud:61586`).
  * Bật giao thức **HTTP/2** tăng tốc độ truyền tải audio stream song song.
* **Bộ Đệm & Chất Lượng Âm Thanh**:
  * `opusEncodingQuality`: `9` (Tối ưu cân bằng giữa chất lượng âm thanh và tải CPU)
  * `resamplingQuality`: `MEDIUM` (Giảm spike CPU tránh khựng tiếng)
  * `frameBufferDurationMs`: `12000ms` (Chống giật lag khi mạng biến động)
  * `bufferDurationMs`: `600ms`
  * `trackStuckThresholdMs`: `15000ms`
  * `timeouts`: `connect=10000ms`, `connectionRequest=10000ms`, `socket=20000ms`
* **Nguồn phát kích hoạt**:
  * Deezer HiFi (FLAC, MP3 320kbps)
  * YouTube & YouTube Music
  * TikTok Audio
  * SoundCloud, Bandcamp, Twitch, Vimeo, NicoNico, Direct HTTP

---

## 🚀 Hướng Dẫn Phục Hồi / Triển Khai Lại trên Botkeep

1. Kết nối vào máy chủ qua SFTP (ví dụ: `node18.botkeep.cloud:2039`).
2. Tải toàn bộ các tệp từ repo này lên thư mục gốc của server:
   * `application.yml` -> Thư mục gốc `/`
   * `.botkeep/service.json` -> Thư mục `/.botkeep/`
   * Các tệp `.jar` -> Thư mục `/plugins/`
3. Khởi động lại (Restart) container máy chủ trên Dashboard Botkeep.
4. Kiểm tra endpoint `/v4/info` để đảm bảo đủ 4 plugins đã được nạp thành công:
   ```bash
   curl -H "Authorization: <LAVALINK_PASSWORD>" http://node18.botkeep.cloud:61586/v4/info
   ```

---

*Sao lưu tự động bởi Antinuke Engineering Team.*
