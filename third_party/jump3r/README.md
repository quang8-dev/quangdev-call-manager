# jump3r — bộ mã hoá MP3 nhúng trong QuangDev Call Manager

- Thư viện: **jump3r 1.0.5** (Java Unofficial MP3 EncodeR), bản chuyển Java của **LAME 3.98.4**.
- Nguồn: Maven Central `de.sciss:jump3r:1.0.5` (gói binary + sources), tải ngày 2026-12-27.
- Giấy phép: **LGPL 2.1 hoặc mới hơn** (như LAME gốc). Toàn văn: https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html
- Vị trí mã nguồn trong repo: `app/src/main/java/de/sciss/jump3r/` (mp3/, mpg/, lowlevel/).
- Thay đổi so với bản gốc:
  - Bỏ `de.sciss.jump3r.Main` (chương trình dòng lệnh) và `lowlevel/LameDecoder` (không dùng).
  - `lowlevel/LameEncoder.java` được rút gọn: bỏ phụ thuộc `javax.sound.sampled.AudioFormat`
    (Android không có) và thay bằng hàm khởi tạo `(sampleRate, channels, bitRateKbps)`.
    Logic mã hoá LAME giữ nguyên.
- Vì mã nguồn thư viện nằm ngay trong repo công khai này, người dùng có thể xem, sửa và
  thay thế thư viện theo điều khoản LGPL.
